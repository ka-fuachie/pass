package pass

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings.Global
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pass.link.FolderPlace
import pass.link.Identity
import pass.link.Inbox
import pass.link.Link
import pass.link.Outbox
import pass.link.Outgoing
import pass.link.Paired
import pass.link.PairingEnd
import pass.link.Place
import pass.link.Received
import pass.link.SendState

/** What the screens show. */
data class State(
    val mac: String? = null,
    val connected: Boolean = false,
    /** hotspot or Wi-Fi */
    val over: String = "",
    val incoming: Moving? = null,
    val outgoing: List<Moving> = emptyList(),
    val received: List<Entry> = emptyList(),
    /** An unpaired Mac has found this phone. */
    val met: Boolean = false,
)

data class Moving(val id: String, val kind: String, val label: String, val state: SendState, val why: String, val done: Long, val total: Long, val count: Int,
    /** When it began to move, on the clock that goes on during sleep. */
    val since: Long) {
    val part get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Everything the app does while no screen is open. */
class Core(private val context: Context) : Link.Events, Outbox.Events {
    val settings = Settings(context)
    private val history = History(File(context.filesDir, "received.json"))
    private val images = File(context.filesDir, "images")
    private val downloads = FolderPlace { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }
    private val inbox = Inbox(::place, FolderPlace { images }, safeNames = true)
    private val outbox = Outbox(File(context.filesDir, "outbox.json"), this)
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val notices = Notices(context)
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val awake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pass:transfer").apply { setReferenceCounted(false) }

    private val link by lazy {
        Link(Identity.loadOrCreate(File(context.filesDir, "identity")), { name() }, settings.paired, inbox, outbox, this, SystemClock::elapsedRealtime)
    }

    private val flow = MutableStateFlow(State(settings.paired?.name, received = history.entries))
    val state: StateFlow<State> = flow.asStateFlow()
    private val ends = MutableStateFlow<PairingEnd?>(null)
    /** How the last try to pair went, until somebody has seen it. */
    val pairingEnd: StateFlow<PairingEnd?> = ends.asStateFlow()

    /** A screen of the app is in front. */
    @Volatile var onScreen = false
    /** Sent from another app or the tile, which want to hear when it is done. */
    private val announced = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var showsLost: Runnable? = null
    private val began = mutableMapOf<String, Long>()
    private var listening = false
    private var announcement: NsdManager.RegistrationListener? = null

    init {
        work.execute {
            downloads.tidy(); FolderPlace { images }.tidy()
            settings.folder?.let { TreePlace(context, it, settings).tidy() }
            outbox.start()
            // Again after an update, which can look different.
            Shares.offer(context, settings.paired)
        }
    }

    /** The folder that was chosen, or Downloads when there is none or it is gone. */
    private fun place(): Place {
        val chosen = TreePlace(context, settings.folder ?: return downloads, settings)
        if (chosen.works) return chosen
        log("The chosen folder is gone")
        settings.folder = null
        return downloads
    }

    private fun name(): String = Global.getString(context.contentResolver, Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // Listening

    /** Safe to call again at any time. */
    fun listen() = work.execute {
        if (listening) return@execute
        try { link.start(); listening = true; announce() } catch (e: Exception) { log("Could not listen: $e") }
    }

    /** For when both are on the same Wi-Fi. On the hotspot the Mac knows where the phone is. */
    private fun announce() {
        val service = NsdServiceInfo().apply { serviceName = "Pass"; serviceType = "_pass._tcp"; port = link.port }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { log("Could not announce the phone: $error") }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
        }
        try { nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener); announcement = listener } catch (e: Exception) { log("Could not announce the phone: $e") }
    }

    // Pairing

    fun openPairing() = work.execute { link.openPairing() }
    fun closePairing() = work.execute { link.closePairing(); ends.value = null }
    fun pairWithSecret(secret: ByteArray) { ends.value = null; work.execute { link.pairWithSecret(secret) } }
    fun pairWithCode(code: String) { ends.value = null; work.execute { link.pairWithCode(code) } }
    fun sawPairingEnd() { ends.value = null }
    fun forget() = work.execute { outbox.clear(); link.forget() }

    // Sending

    /** [announce] shows a message when it arrived, for when no screen of the app is open. */
    fun send(clip: Clip, announce: Boolean = false) = work.execute {
        var item = clip.outgoing(context)
        if (announce) announced += item.id
        if (!link.connected) {
            item = Kept.keep(context, item)
            if (announce) toast("Waiting for ${settings.paired?.name ?: "your Mac"}")
        }
        outbox.add(item)
    }

    fun cancel(id: String) = work.execute { if (inbox.progress?.id == id) link.cancelIncoming() else outbox.cancel(id) }
    fun retry(id: String) = work.execute { outbox.retry(id) }
    fun clearReceived() = work.execute { history.clear(); changed() }

    /** Puts a row of the list on the clipboard. */
    fun copy(entry: Entry) = copy(entry.text, entry.files.firstOrNull()?.let(::File))

    private fun copy(text: String?, image: File?) {
        main.post {
            val clip = if (text != null) ClipData.newPlainText("From your Mac", text)
            else ClipData.newUri(context.contentResolver, "Image", share(image ?: return@post))
            clip.description.extras = PersistableBundle().apply { putBoolean(Clip.OURS, true) }
            try { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }
            catch (e: RuntimeException) { log("Could not copy: $e") } // Too long for Android to pass on.
        }
    }

    fun share(file: File): android.net.Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    private fun toast(text: String) = main.post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }

    // What the link says. Not on the main thread.

    override fun log(line: String) { Log.i("Pass", line) }

    @Synchronized override fun changed() {
        val connected = link.connected
        val out = outbox.items().map { Moving(it.id, it.kind, it.label, it.state, it.why, it.done, it.total, it.sources.size, if (it.state == SendState.SENDING) since(it.id) else 0) }
        val coming = inbox.progress?.let { Moving(it.id, it.kind, it.label, SendState.SENDING, "", it.done, it.total, 0, since(it.id)) }
        began.keys.retainAll((out.filter { it.state == SendState.SENDING } + listOfNotNull(coming)).map { it.id }.toSet())
        val before = flow.value
        // Pairing goes over the connection that stays, which only counts a moment later.
        val justPaired = before.mac == null && link.paired != null
        flow.value = State(link.paired?.name, connected || showsLost != null || before.connected || justPaired, if (connected) over() else before.over, coming, out, history.entries, link.met)
        // A short gap is not worth showing.
        if (connected) { showsLost?.let(main::removeCallbacks); showsLost = null }
        else if ((before.connected || justPaired) && showsLost == null) {
            showsLost = Runnable { showsLost = null; if (!link.connected) { flow.value = flow.value.copy(connected = false); notices.connection(flow.value) } }.also { main.postDelayed(it, 5000) }
        }
        val moving = coming != null || out.any { it.state == SendState.SENDING }
        if (moving) awake.acquire(600_000) else if (awake.isHeld) awake.release()
        notices.connection(flow.value)
        notices.moving(if (onScreen) null else coming ?: out.find { it.state == SendState.SENDING && it.total > 0 }, coming != null)
    }

    private fun since(id: String) = began.getOrPut(id, SystemClock::elapsedRealtime)

    private fun over(): String {
        val mine = link.address ?: return ""
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val wifi = connectivity.activeNetwork?.let(connectivity::getLinkProperties)?.linkAddresses?.any { it.address == mine } == true
        return if (wifi) "Wi-Fi" else "hotspot"
    }

    override fun received(item: Received) {
        history.add(item)
        when (item.kind) {
            "text" -> if (settings.copyText) copy(item.text, null)
            "image" -> copy(null, File(item.files.first().where))
            "files", "folder" -> MediaScannerConnection.scanFile(context, item.files.filter { Where.isPath(it.where) }.flatMap { File(it.where).walk().filter(File::isFile).take(1000).map(File::getPath) }.toTypedArray(), null, null)
        }
        if (!onScreen) notices.arrived(history.entries.first(), link.paired?.name ?: "your Mac", settings.copyText, settings.vibrate)
    }

    override fun paired(with: Paired?) {
        settings.paired = with
        if (with != null) context.startForegroundService(Intent(context, ListenService::class.java)) else context.stopService(Intent(context, ListenService::class.java))
        Shares.offer(context, with)
        SendTile.refresh(context)
        if (with == null) { flow.value = flow.value.copy(connected = false) }
        changed()
    }

    // When it worked, the screens see that there is a Mac.
    override fun pairing(end: PairingEnd) { if (end != PairingEnd.DONE) ends.value = end }

    override fun sent(item: Outgoing) { if (announced.remove(item.id) && !onScreen) toast("Sent to ${link.paired?.name ?: "your Mac"}") }

    override fun left(item: Outgoing) { announced.remove(item.id); Kept.forget(context, item) }

    fun notification() = notices.connected(flow.value)
}
