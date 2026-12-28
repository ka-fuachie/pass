package pass

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.concurrent.atomic.AtomicInteger

class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val next = AtomicInteger(100)
    private var shown = ""
    private var movingShown = false

    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(CONNECTION, "Connection", NotificationManager.IMPORTANCE_LOW).apply { description = "Android needs this one to keep Pass listening"; setShowBadge(false) },
            NotificationChannel(MOVING, "Sending and receiving", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            NotificationChannel(ARRIVED, "Something arrived", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
            // Android fixes how a channel vibrates once it exists, so the setting picks between two.
            NotificationChannel(QUIET, "Something arrived, without vibration", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(false); vibrationPattern = longArrayOf(0) },
        ))
    }

    private fun open(): PendingIntent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun build(channel: String, title: String) = Notification.Builder(context, channel).setSmallIcon(R.drawable.mark)
        .setColor(context.getColor(R.color.green)).setContentTitle(title).setContentIntent(open())

    fun connected(state: State): Notification {
        val title = if (state.connected) "Connected to ${state.mac}" else "Not connected"
        return build(CONNECTION, title).setSmallIcon(if (state.connected) R.drawable.mark else R.drawable.mark_off)
            .setContentText(if (state.connected) "Ready to send and receive" else "Waiting for ${state.mac ?: "your Mac"}")
            .setOngoing(true).setShowWhen(false).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    @Synchronized fun connection(state: State) {
        val now = "${state.connected} ${state.mac}"
        if (now == shown || !ListenService.running) return
        shown = now
        manager.notify(ListenService.ID, connected(state))
    }

    @Synchronized fun moving(item: Moving?, coming: Boolean) {
        if (item == null || item.total == 0L) { if (movingShown) manager.cancel(MOVING_ID); movingShown = false; return }
        movingShown = true
        val stop = PendingIntent.getBroadcast(context, 1, Intent(context, Stop::class.java).putExtra("id", item.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val percent = (item.part * 100).toInt()
        manager.notify(MOVING_ID, build(MOVING, (if (coming) "Receiving " else "Sending ") + item.label).setContentText("$percent% of ${size(item.total)}")
            .setProgress(100, percent, false).setOnlyAlertOnce(true).setOngoing(true).addAction(Notification.Action.Builder(null, "Cancel", stop).build()).build())
    }

    fun arrived(entry: Entry, mac: String, copied: Boolean, vibrate: Boolean) {
        val id = next.getAndIncrement()
        val title = when (entry.kind) {
            "text" -> if (copied) "Copied, ready to paste" else "Text from $mac"
            "image" -> "Copied, ready to paste"
            "link" -> "Link from $mac"
            else -> "Saved to Downloads"
        }
        val notice = build(if (vibrate) ARRIVED else QUIET, title)
            .setContentText(if (entry.kind == "image") "Image from $mac" else entry.label).setAutoCancel(true)
        if (entry.kind == "text") notice.setStyle(Notification.BigTextStyle().bigText(entry.text?.take(2000)))
        val tap = Opening.of(context, entry)?.let { PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_IMMUTABLE) }
        if (tap != null) notice.setContentIntent(tap)
        if (entry.kind == "link" && tap != null) notice.addAction(Notification.Action.Builder(null, "Open", tap).build())
        manager.notify(id, notice.build())
    }

    class Stop : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { intent.getStringExtra("id")?.let { context.core.cancel(it) } }
    }

    private companion object {
        const val CONNECTION = "connection"; const val MOVING = "moving"; const val ARRIVED = "arrived"; const val QUIET = "arrived-quiet"
        const val MOVING_ID = 2
    }
}

/** How a row opens in another app. */
object Opening {
    fun of(context: Context, entry: Entry): Intent? = when (entry.kind) {
        "link" -> Intent(Intent.ACTION_VIEW, Uri.parse(entry.text))
        "files", "folder" -> entry.files.singleOrNull()?.let { file ->
            if (file.isDirectory) Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.android.externalstorage.documents/document/" + Uri.encode("primary:Download/${file.name}")), "vnd.android.document/directory")
            else Intent(Intent.ACTION_VIEW).setDataAndType(context.core.share(file), type(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } ?: downloads()
        else -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.takeIf { it.resolveActivity(context.packageManager) != null } ?: if (entry.kind == "files" || entry.kind == "folder") downloads() else null

    private fun downloads() = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun type(name: String): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"
}

/** "3.2 MB" */
fun size(bytes: Long): String = when {
    bytes < 1000 -> "$bytes bytes"
    bytes < 1_000_000 -> "${bytes / 1000} KB"
    bytes < 1_000_000_000 -> (bytes / 1e6).let { if (it < 10) "%.1f MB".format(it) else "${it.toLong()} MB" }
    else -> "%.1f GB".format(bytes / 1e9)
}
