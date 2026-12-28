package pass

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.util.Log

/** Keeps the app listening while it is closed. The listening itself is in Core. */
class ListenService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startForeground(ID, core.notification())
        core.listen()
    }

    // Never stopped with an id: the access to shared files that came with an intent lasts as long as the service.
    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (core.settings.paired == null) { stopSelf(); return START_NOT_STICKY }
        // Shown again, because the first one is lost when notifications were not allowed yet.
        startForeground(ID, core.notification())
        core.changed()
        return START_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        const val ID = 1
        @Volatile var running = false
            private set

        /** [uris] are files another app shared. The service holds on to the access to them. */
        fun start(context: Context, uris: List<Uri> = emptyList()) {
            val intent = Intent(context, ListenService::class.java)
            if (uris.isNotEmpty()) {
                intent.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try { context.startForegroundService(intent) } catch (e: RuntimeException) { Log.w("Pass", "Could not start listening: $e") }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { if (context.core.settings.paired != null) ListenService.start(context) }
}
