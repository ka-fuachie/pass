package pass.link

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The phone's connection against a pretend Mac. The real Mac app is tested against it in check/. */
class LinkTest {
    private val folder = Files.createTempDirectory("pass").toFile()
    private val downloads = File(folder, "Download")
    private val phones = mutableListOf<Phone>()
    private val macs = mutableListOf<Mac>()

    @After fun clean() { macs.forEach { it.close() }; phones.forEach { it.link.stop(); it.outbox.stop() }; folder.deleteRecursively() }

    inner class Phone(paired: Paired? = null, val identity: Identity = Identity.loadOrCreate(File(folder, "phone${phones.size}"))) : Link.Events, Outbox.Events {
        val got = LinkedBlockingQueue<Received>()
        val ends = LinkedBlockingQueue<PairingEnd>()
        val sent = LinkedBlockingQueue<Outgoing>()
        val outbox = Outbox(File(folder, "outbox"), this)
        val inbox = Inbox({ FolderPlace { downloads } }, FolderPlace { File(folder, "images") })
        val link = Link(identity, { "Test phone" }, paired, inbox, outbox, this, { System.nanoTime() / 1_000_000 })
        init { phones += this; outbox.start(); link.start(0) }
        override fun log(line: String) = println("phone: $line")
        override fun changed() {}
        override fun received(item: Received) { got += item }
        /** The app leaves its pairing screen as soon as it hears this, before the connection has settled. */
        override fun paired(with: Paired?) { if (with != null) link.closePairing() }
        override fun pairing(end: PairingEnd) { ends += end }
        override fun sent(item: Outgoing) { sent += item }
        override fun left(item: Outgoing) {}
        fun next() = got.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("nothing arrived")
    }

    inner class Mac(phone: Phone, val identity: Identity = Identity.loadOrCreate(File(folder, "mac${macs.size}"))) {
        val phoneFingerprint: String
        private val socket: SSLSocket
        private val input: DataInputStream
        val out: DataOutputStream
        init {
            macs += this
            val any = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val tls = SSLContext.getInstance("TLSv1.3").apply { init(identity.keyManagers(), arrayOf(any), SecureRandom()) }
            socket = tls.socketFactory.createSocket(Socket("127.0.0.1", phone.link.port), "127.0.0.1", phone.link.port, true) as SSLSocket
            socket.soTimeout = 5000
            socket.startHandshake()
            phoneFingerprint = Identity.fingerprint(socket.session.peerCertificates[0] as X509Certificate)
            input = DataInputStream(socket.inputStream)
            out = DataOutputStream(socket.outputStream.buffered())
        }
        fun send(type: Char, vararg fields: Pair<String, Any?>) = out.write(Message(type, json(*fields)))
        fun data(bytes: ByteArray) = out.write(Message('D', bytes))
        fun read(): Message { val type = input.readUnsignedByte().toChar(); return Message(type, ByteArray(input.readInt()).also { input.readFully(it) }) }
        fun expect(type: Char): JsonObject { while (true) { val m = read(); if (m.type == type) return if (m.length == 0) JsonObject(emptyMap()) else m.json; if (m.type != 'H') fail("wanted $type, got ${m.type} ${String(m.body)}") } }
        fun close() = try { socket.close() } catch (e: Exception) {}

        /** The Mac's side of the four digits. Returns false when the phone's digit was wrong. */
        fun code(code: String): Boolean {
            for (i in code.indices) {
                val theirs = expect('K').text("commit")!!
                val nonce = Pairing.nonce()
                send('K', "commit" to Pairing.commitment(nonce, "mac", i, code[i], identity.fingerprint, phoneFingerprint))
                val shown = unhex(expect('K').text("nonce")!!)
                if (theirs != Pairing.commitment(shown, "phone", i, code[i], identity.fingerprint, phoneFingerprint)) { send('K', "no" to true); return false }
                send('K', "nonce" to hex(nonce))
            }
            return expect('K').text("saved") != null
        }
    }

    private fun pair(): Pair<Phone, Mac> {
        val identity = Identity.loadOrCreate(File(folder, "known"))
        val phone = Phone(Paired(identity.fingerprint, "Mac"))
        return phone to Mac(phone, identity).also { it.expect('H') }
    }

    private fun until(what: String, test: () -> Boolean) { repeat(100) { if (test()) return; Thread.sleep(50) }; fail(what) }

    @Test fun keyIsKept() {
        val file = File(folder, "me")
        assertEquals(Identity.loadOrCreate(file).fingerprint, Identity.loadOrCreate(file).fingerprint)
    }

    @Test fun scanningPairs() {
        val phone = Phone(); phone.link.openPairing()
        val mac = Mac(phone); val secret = Pairing.nonce()
        assertArrayEquals(secret, Pairing.secretOf(Pairing.qrOf(secret)))
        phone.link.pairWithSecret(secret)
        assertEquals(Pairing.proof(secret, "phone", mac.identity.fingerprint, mac.phoneFingerprint), mac.expect('K').text("qr"))
        mac.send('K', "qr" to Pairing.proof(secret, "mac", mac.identity.fingerprint, mac.phoneFingerprint))
        assertNotNull(mac.expect('K').text("saved"))
        assertEquals(PairingEnd.DONE, phone.ends.poll(5, TimeUnit.SECONDS))
        assertEquals(mac.identity.fingerprint, phone.link.paired!!.fingerprint)
        mac.send('T', "id" to "a", "kind" to "text", "text" to "hello")
        assertEquals("hello", phone.next().text)
    }

    @Test fun aMacThatDidNotShowTheCodeIsNotPaired() {
        val phone = Phone(); phone.link.openPairing()
        val mac = Mac(phone); phone.link.pairWithSecret(Pairing.nonce())
        mac.expect('K')
        mac.send('K', "qr" to Pairing.proof(Pairing.nonce(), "mac", mac.identity.fingerprint, mac.phoneFingerprint))
        assertEquals(PairingEnd.WRONG_QR, phone.ends.poll(5, TimeUnit.SECONDS))
        assertNull(phone.link.paired)
    }

    @Test fun typingPairs() {
        val phone = Phone(); phone.link.openPairing()
        phone.link.pairWithCode("4827") // Typed before the Mac was found.
        assertTrue(Mac(phone).code("4827"))
        assertEquals(PairingEnd.DONE, phone.ends.poll(5, TimeUnit.SECONDS))
    }

    @Test fun threeWrongCodesCloseIt() {
        val phone = Phone(); phone.link.openPairing()
        val ends = listOf("4828", "1111", "2222").map { code ->
            phone.link.pairWithCode(code)
            assertFalse(Mac(phone).code("4827"))
            phone.ends.poll(5, TimeUnit.SECONDS)
        }
        assertEquals(listOf(PairingEnd.WRONG_CODE, PairingEnd.WRONG_CODE, PairingEnd.TOO_MANY), ends)
        try { Mac(phone).expect('H'); fail("still open") } catch (e: java.io.IOException) { }
    }

    @Test fun aCodeWorksOnce() {
        val phone = Phone(); phone.link.openPairing()
        phone.link.pairWithCode("4828")
        assertFalse(Mac(phone).code("4827"))
        assertEquals(PairingEnd.WRONG_CODE, phone.ends.poll(5, TimeUnit.SECONDS))
        phone.link.pairWithCode("4828")
        assertEquals(PairingEnd.USED_CODE, phone.ends.poll(5, TimeUnit.SECONDS))
    }

    @Test fun strangersStayOut() {
        val (phone, _) = pair()
        for (stranger in 0..1) {
            try { Mac(phone).run { send('T', "id" to "x", "kind" to "text", "text" to "hi"); expect('H') }; fail("a stranger got in") } catch (e: java.io.IOException) { }
            phone.link.openPairing() // Does nothing while paired.
        }
        assertNull(phone.got.poll(300, TimeUnit.MILLISECONDS))
        assertTrue(phone.link.connected)
    }

    @Test fun aGuestCannotSend() {
        val phone = Phone(); phone.link.openPairing()
        val mac = Mac(phone); mac.expect('H')
        mac.send('T', "id" to "x", "kind" to "text", "text" to "hi")
        assertNull(phone.got.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test fun textBothWaysAndOnlyOnce() {
        val (phone, mac) = pair()
        repeat(2) { mac.send('T', "id" to "a", "kind" to "text", "text" to "café ✓ \u0000 \"q\""); mac.expect('A') }
        assertEquals("café ✓ \u0000 \"q\"", phone.next().text)
        assertNull(phone.got.poll(200, TimeUnit.MILLISECONDS))
        phone.outbox.add(Outgoing(kind = "link", label = "x", text = "https://example.com"))
        val item = mac.expect('T')
        assertEquals("https://example.com", item.text("text"))
        assertEquals(1, phone.outbox.items().size)
        mac.send('A', "id" to item.text("id"))
        until("still there") { phone.outbox.items().isEmpty() }
    }

    private fun Mac.file(path: String, bytes: ByteArray) { send('F', "path" to path, "size" to bytes.size); bytes.toList().chunked(50_000).forEach { data(it.toByteArray()) }; out.write(Message('E', ByteArray(0))) }

    @Test fun filesFoldersAndNamesThatExist() {
        val (phone, mac) = pair()
        val bytes = ByteArray(180_000) { it.toByte() }
        for (id in listOf("one", "two")) {
            mac.send('O', "id" to id, "kind" to "files", "name" to "a.b.mov", "count" to 1, "size" to bytes.size); mac.expect('G')
            mac.file("a.b.mov", bytes); mac.send('Z', "id" to id); mac.expect('A')
        }
        assertEquals(listOf("a.b.mov", "a.b (1).mov"), listOf(phone.next().label, phone.next().label))
        assertArrayEquals(bytes, File(downloads, "a.b (1).mov").readBytes())
        mac.send('O', "id" to "dir", "kind" to "folder", "name" to "Höliday ✓", "count" to 2, "size" to 4); mac.expect('G')
        mac.file("Höliday ✓/x.txt", "ab".toByteArray()); mac.file("Höliday ✓/in/.y", "cd".toByteArray())
        mac.send('F', "path" to "Höliday ✓/empty", "folder" to true)
        mac.send('Z', "id" to "dir"); mac.expect('A')
        assertEquals("Höliday ✓", phone.next().label)
        assertEquals("cd", File(downloads, "Höliday ✓/in/.y").readText())
        assertTrue(File(downloads, "Höliday ✓/empty").isDirectory)
        assertTrue(downloads.list()!!.none { it.startsWith(".pass") })
    }

    @Test fun pathsCannotLeaveTheFolder() {
        val (phone, mac) = pair()
        for (path in listOf("../x", "a/../../x", "/etc/x", "a//b", "")) {
            mac.send('O', "id" to "p", "kind" to "files", "name" to "x", "count" to 1, "size" to 1); mac.expect('G')
            mac.send('F', "path" to path, "size" to 1)
            assertEquals("failed", mac.expect('X').text("why"))
        }
        assertNull(phone.got.poll(200, TimeUnit.MILLISECONDS))
        assertEquals(0, downloads.list()!!.size)
    }

    @Test fun aCutOffFileLeavesNothing() {
        val (phone, mac) = pair()
        mac.send('O', "id" to "p", "kind" to "files", "name" to "x", "count" to 1, "size" to 100); mac.expect('G')
        mac.send('F', "path" to "x", "size" to 100); mac.data(ByteArray(50))
        until("no progress") { phone.inbox.progress?.done == 50L }
        mac.close()
        until("still there") { downloads.list()!!.isEmpty() && !phone.link.connected }
    }

    @Test fun tooBigForTheDisk() {
        val (_, mac) = pair()
        mac.send('O', "id" to "p", "kind" to "files", "name" to "x", "count" to 1, "size" to Long.MAX_VALUE / 2)
        assertEquals("space", mac.expect('N').text("why"))
    }

    @Test fun waitsAndSendsAgainByItself() {
        val identity = Identity.loadOrCreate(File(folder, "known"))
        val phone = Phone(Paired(identity.fingerprint, "Mac"))
        val file = File(folder, "photo.jpg").apply { writeBytes(ByteArray(12_000_000) { 7 }) }
        phone.outbox.add(Outgoing(kind = "files", label = "photo.jpg", sources = listOf(FileSource(file))))
        assertEquals(SendState.WAITING, phone.outbox.items()[0].state)
        Mac(phone, identity).run {
            expect('H'); val id = expect('O').text("id"); send('G', "id" to id)
            expect('F'); assertEquals('D', read().type)
            close()
        }
        until("did not go back to waiting") { phone.outbox.items()[0].state == SendState.WAITING }
        Mac(phone, identity).run {
            expect('H'); val id = expect('O').text("id"); send('G', "id" to id); expect('F')
            // Text goes in between.
            phone.outbox.add(Outgoing(kind = "text", label = "hi", text = "hi"))
            var got = 0; var texts = 0
            while (true) { val m = read(); when (m.type) { 'D' -> got += m.length; 'T' -> { texts++; send('A', "id" to m.json.text("id")) }; 'Z' -> break } }
            assertEquals(12_000_000, got); assertEquals(1, texts)
            send('A', "id" to id)
        }
        until("still there") { phone.outbox.items().isEmpty() }
    }

    @Test fun otherProblemsNeedRetry() {
        val (phone, mac) = pair()
        val file = File(folder, "photo.jpg").apply { writeBytes(ByteArray(10)) }
        phone.outbox.add(Outgoing(kind = "files", label = "photo.jpg", sources = listOf(FileSource(file))))
        mac.send('N', "id" to mac.expect('O').text("id"), "why" to "space")
        until("did not fail") { phone.outbox.items()[0].state == SendState.FAILED }
        assertEquals("space", phone.outbox.items()[0].why)
        // Another start of the app still knows it.
        val again = Outbox(File(folder, "outbox"), phone); again.start()
        assertEquals(SendState.FAILED, again.items().single().state)
        phone.outbox.retry(phone.outbox.items()[0].id)
        assertNotNull(mac.expect('O'))
    }

    @Test fun cancelling() {
        val (phone, mac) = pair()
        val file = File(folder, "big").apply { writeBytes(ByteArray(30_000_000)) }
        phone.outbox.add(Outgoing(kind = "files", label = "big", sources = listOf(FileSource(file))))
        val id = mac.expect('O').text("id"); mac.send('G', "id" to id); mac.expect('F')
        phone.outbox.cancel(id!!)
        while (true) { val m = mac.read(); if (m.type == 'X') break; assertEquals('D', m.type) }
        assertTrue(phone.outbox.items().isEmpty())
        // And the other way.
        mac.send('O', "id" to "p", "kind" to "files", "name" to "x", "count" to 1, "size" to 100); mac.expect('G')
        mac.send('F', "path" to "x", "size" to 100); mac.data(ByteArray(50))
        until("no progress") { phone.inbox.progress?.done == 50L }
        phone.link.cancelIncoming()
        assertEquals("cancelled", mac.expect('X').text("why"))
        mac.send('T', "id" to "after", "kind" to "text", "text" to "still fine"); assertEquals("still fine", phone.next().text)
    }

    @Test fun aNewConnectionTakesOver() {
        val (phone, mac) = pair()
        val next = Mac(phone, mac.identity); next.expect('H')
        until("not connected") { phone.link.connected }
        next.send('T', "id" to "b", "kind" to "text", "text" to "new"); assertEquals("new", phone.next().text)
    }

    @Test fun forgetting() {
        val (phone, mac) = pair()
        phone.link.forget()
        until("still connected") { !phone.link.connected }
        try { Mac(phone, mac.identity).expect('H'); fail("still let in") } catch (e: java.io.IOException) { }
    }
}
