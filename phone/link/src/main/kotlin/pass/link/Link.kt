package pass.link

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The phone's end of the connection. It waits for the Mac to dial in, lets in only the Mac it is paired with, and
 * has no Android code, so it can be tested on any computer.
 */
class Link(
    private val identity: Identity,
    private val name: () -> String,
    paired: Paired?,
    private val inbox: Inbox,
    private val outbox: Outbox,
    private val events: Events,
    /** Milliseconds. On the phone this must keep counting during sleep. */
    private val clock: () -> Long,
) {
    interface Events {
        fun log(line: String)
        /** The connection, the pairing or a transfer changed. */
        fun changed()
        /** Called before the sender is told that it arrived. An exception means that it did not. */
        fun received(item: Received)
        fun paired(with: Paired?)
        fun pairing(end: PairingEnd)
    }

    @Volatile var paired: Paired? = paired
        private set
    @Volatile private var peer: Peer? = null
    @Volatile private var guest: Peer? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var pairingUntil = 0L
    private var asked: Pair<ByteArray?, String?>? = null
    private val used = mutableSetOf<String>()
    private var tries = 0
    private val greeting = AtomicInteger()
    private val seen = LinkedHashSet<String>()

    val connected get() = peer != null
    /** A Mac that is not paired yet has found this phone. */
    val met get() = guest != null
    /** This phone's own address on the network it shares with the Mac. */
    val address: InetAddress? get() = peer?.address
    val port get() = server?.localPort ?: 0

    private val tls = SSLContext.getInstance("TLSv1.3").apply { init(identity.keyManagers(), arrayOf(Trust()), SecureRandom()) }

    /** Runs during the handshake, before the other side can send anything. */
    private inner class Trust : X509ExtendedTrustManager() {
        private fun check(chain: Array<X509Certificate>) {
            if (!welcome(Identity.fingerprint(chain[0]))) throw CertificateException("not the paired Mac")
        }
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = check(chain)
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) = check(chain)
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String, engine: SSLEngine) = check(chain)
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) = throw CertificateException()
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String, engine: SSLEngine) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private fun welcome(fingerprint: String) = paired.let { if (it == null) pairingOpen() else it.fingerprint == fingerprint }
    private fun pairingOpen() = clock() < pairingUntil

    @Synchronized fun start(port: Int = Wire.PORT) {
        if (server != null) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(port))
        server = socket
        thread("accept") { accept(socket) }
        events.log("Listening on port ${socket.localPort}")
    }

    @Synchronized fun stop() {
        close(server)
        server = null
        peer?.end("stopped")
        guest?.end("stopped")
    }

    // Pairing

    /** While the pairing screen shows. Call it again every minute to keep it open. */
    fun openPairing() { if (paired == null && tries < Pairing.TRIES) pairingUntil = clock() + PAIRING_MS }

    @Synchronized fun closePairing() {
        pairingUntil = 0
        asked = null
        tries = 0
        used.clear()
        guest?.end("pairing closed")
    }

    fun pairWithSecret(secret: ByteArray) = ask(secret, null)

    fun pairWithCode(code: String) {
        require(code.length == Pairing.DIGITS && code.all { it in '0'..'9' })
        // Trying the same code twice would let somebody in between learn it digit by digit.
        if (synchronized(this) { !used.add(code) }) events.pairing(PairingEnd.USED_CODE) else ask(null, code)
    }

    private fun ask(secret: ByteArray?, code: String?) {
        synchronized(this) { asked = secret to code }
        guest?.tryPairing()
    }

    @Synchronized fun forget() {
        paired = null
        events.paired(null)
        peer?.end("forgotten")
        events.changed()
    }

    /** Stops what is arriving, because somebody pressed cancel. */
    fun cancelIncoming() {
        val id = inbox.drop() ?: return
        thread("cancel") { peer?.trySend('X', json("id" to id, "why" to "cancelled")) }
        events.changed()
    }

    // Connections

    private fun accept(socket: ServerSocket) {
        while (server === socket) {
            try {
                val raw = socket.accept()
                if (greeting.incrementAndGet() > 8) { greeting.decrementAndGet(); close(raw); continue }
                thread("hello") { greet(raw) }
            } catch (e: IOException) {
                if (server === socket) { events.log("Could not accept a connection: ${e.message}"); Thread.sleep(500) }
            }
        }
    }

    private fun greet(raw: Socket) {
        val next = try {
            raw.tcpNoDelay = true
            raw.soTimeout = 8000
            val secure = tls.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket
            secure.useClientMode = false
            secure.needClientAuth = true
            secure.enabledProtocols = arrayOf("TLSv1.3")
            secure.startHandshake()
            val fingerprint = Identity.fingerprint(secure.session.peerCertificates[0] as X509Certificate)
            // Asked again, because a resumed session skips the check in the handshake.
            if (!welcome(fingerprint)) throw IOException("not the paired Mac")
            Peer(raw, secure, fingerprint)
        } catch (e: Exception) {
            close(raw)
            events.log("Turned away ${raw.inetAddress?.hostAddress}: ${e.message}")
            return
        } finally { greeting.decrementAndGet() }
        next.run()
    }

    private inner class Peer(private val raw: Socket, private val secure: SSLSocket, val fingerprint: String) : Channel {
        private val out = DataOutputStream(BufferedOutputStream(secure.outputStream, 1 shl 16))
        val address: InetAddress? = raw.localAddress
        private val since = clock()
        private var reason: String? = null
        private var trying: PairingTry? = null

        override fun send(message: Message) {
            try { synchronized(out) { out.write(message) } } catch (e: IOException) { end("could not send: ${e.message}"); throw e }
        }

        override fun broken() = end("no answer")

        fun trySend(type: Char, body: ByteArray) = try { send(Message(type, body)); true } catch (e: IOException) { false }

        fun end(why: String) {
            synchronized(this) { if (reason == null) reason = why }
            // The plain socket, because closing the secure one can wait for a write that never ends.
            close(raw)
        }

        fun run() {
            val known = paired?.fingerprint == fingerprint
            val greeted = trySend('H', json("version" to Wire.VERSION, "name" to name()))
            if (known) take() else { guest?.end("another Mac came"); guest = this; events.log("A Mac wants to pair"); events.changed() }
            if (greeted && !known) tryPairing()
            try {
                raw.soTimeout = SILENCE_MS
                val reader = Reader(DataInputStream(BufferedInputStream(secure.inputStream, 1 shl 16)))
                while (true) handle(reader.next())
            } catch (e: SocketTimeoutException) { end("nothing heard for ${SILENCE_MS / 1000} s")
            } catch (e: EOFException) { end("closed by the Mac")
            } catch (e: IOException) { end(e.message ?: "broken")
            } catch (e: RuntimeException) { end("could not understand it: $e") }
            if (guest === this) guest = null
            if (peer === this) { inbox.drop(); peer = null }
            outbox.disconnected(this)
            events.log("Disconnected after ${(clock() - since) / 1000} s: $reason")
            events.changed()
        }

        private fun take() {
            peer?.end("replaced by a new connection")
            peer = this
            if (paired?.fingerprint != fingerprint) return end("forgotten just now")
            events.log("Connected to ${raw.inetAddress.hostAddress}")
            outbox.connected(this)
            events.changed()
        }

        // Pairing

        fun tryPairing() {
            val first = synchronized(this@Link) {
                val (secret, code) = asked ?: return
                asked = null
                PairingTry(secret, code, fingerprint, identity.fingerprint).also { trying = it }
            }
            thread("pair") { trySend('K', first.begin()) }
        }

        private fun pairing(message: Message) {
            val now = trying ?: return
            val answer = now.answer(message.json)
            val end = now.end
            if (end == PairingEnd.DONE) {
                val with = Paired(fingerprint, theirName)
                // Not a guest any more, before anybody hears of it and closes the pairing.
                synchronized(this@Link) { paired = with; guest = null; pairingUntil = 0; tries = 0; used.clear() }
                events.paired(with)
            }
            if (answer != null) send(Message('K', answer))
            if (end == null) return
            trying = null
            if (end == PairingEnd.DONE) { take(); events.log("Paired with $theirName"); events.pairing(end); return }
            val last = synchronized(this@Link) { ++tries >= Pairing.TRIES }
            if (last) pairingUntil = 0
            // It cannot be asked again, so a next code waits for a new connection.
            guest = null
            end("pairing failed")
            events.pairing(if (last) PairingEnd.TOO_MANY else end)
        }

        // Messages

        private var theirName = "Mac"

        private fun handle(message: Message) {
            when (message.type) {
                'H' -> {
                    theirName = (message.json.text("name") ?: "Mac").take(60)
                    paired?.let { if (it.fingerprint == fingerprint && it.name != theirName) { paired = it.copy(name = theirName); events.paired(paired); events.changed() } }
                }
                'P' -> send(Message('Q', message.body))
                'K' -> pairing(message)
                // Everything below is only for the paired Mac.
                else -> if (peer === this) deliver(message) else if (guest === this) throw IOException("not paired yet")
            }
        }

        private fun deliver(message: Message) {
            when (message.type) {
                'T' -> {
                    val id = message.json.text("id") ?: throw IOException("text without an id")
                    val text = message.json.text("text") ?: ""
                    val kind = if (message.json.text("kind") == "link") "link" else "text"
                    arrived(id) { Received(id, kind, text, text) }
                }
                'O' -> {
                    val id = message.json.text("id") ?: ""
                    if (known(id)) { send(Message('A', json("id" to id))); return }
                    val no = refusing { inbox.begin(message) }
                    send(if (no == null) Message('G', json("id" to id)) else Message('N', json("id" to id, "why" to no)))
                    events.changed()
                }
                'F' -> writing { inbox.file(message) }
                'D' -> writing { inbox.data(message); tell() }
                'E' -> writing { inbox.fileEnd() }
                'Z' -> {
                    val id = message.json.text("id") ?: ""
                    if (inbox.progress?.id == id) arrived(id) { inbox.finish(id)!! }
                }
                'A', 'G', 'N' -> outbox.reply(message.json.text("id"), message)
                'X' -> {
                    val id = message.json.text("id")
                    if (inbox.progress?.id == id) { inbox.drop(); events.changed() } else outbox.reply(id, message)
                }
            }
        }

        private var told = 0L
        private fun tell() { val now = clock(); if (now - told > 100) { told = now; events.changed() } }

        private fun known(id: String) = synchronized(seen) { id in seen }

        /** The same item can come twice, when the connection broke just before the sender heard that it arrived. */
        private fun arrived(id: String, item: () -> Received) {
            if (!known(id)) {
                val no = refusing { events.received(item()) }
                if (no != null) { send(Message('X', json("id" to id, "why" to no))); events.changed(); return }
                synchronized(seen) { seen += id; if (seen.size > 200) seen.remove(seen.first()) }
            }
            send(Message('A', json("id" to id)))
            events.changed()
        }

        private fun writing(action: () -> Unit) {
            val no = refusing(action) ?: return
            val id = inbox.drop() ?: return
            send(Message('X', json("id" to id, "why" to no)))
            events.changed()
        }

        private fun refusing(action: () -> Unit): String? = try { action(); null }
        catch (e: Inbox.Refused) { events.log("Refused: ${e.why}"); e.why }
        catch (e: Exception) { events.log("Could not save it: $e"); if (e.message?.contains("ENOSPC") == true || e.message?.contains("No space") == true) "space" else "failed" }
    }

    companion object {
        const val SILENCE_MS = 15_000
        const val PAIRING_MS = 120_000L

        private fun thread(name: String, action: () -> Unit) = Thread(action, "link-$name").apply { isDaemon = true }.start()
        private fun close(it: Closeable?) { try { it?.close() } catch (e: IOException) { /* Closed already. */ } }
    }
}
