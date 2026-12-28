package pass

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import kotlin.concurrent.thread
import pass.link.Paired

/** Takes what another app shares, sends it and is gone again. */
class ShareActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (saved != null) return finish()
        if (core.settings.paired == null) {
            Toast.makeText(this, "Pair with your Mac first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return finish()
        }
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }.filter { it.scheme == "content" }
        val text = (intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()
        ListenService.start(this, uris)
        val app = applicationContext
        // Asking for names and sizes can take a while when the files are in the cloud.
        thread {
            val clip = if (uris.isNotEmpty()) Clip.files(app, uris) else text?.takeIf { it.isNotBlank() }?.let { Clip.text(it) }
            if (clip != null) app.core.send(clip, announce = true)
            runOnUiThread {
                if (clip == null) Toast.makeText(app, "There was nothing to send", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}

/** Android only lets an app read the clipboard while it is in front, so the tile opens this for a moment. */
class ClipboardActivity : Activity() {
    private var done = false

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus || done) return
        done = true
        val clip = Clip.board(this)
        if (clip == null) Toast.makeText(this, "Nothing is copied", Toast.LENGTH_SHORT).show()
        else { ListenService.start(this, clip.uris); core.send(clip, announce = true) }
        finish()
    }
}

/** "Send clipboard" in the quick settings. */
class SendTile : TileService() {
    override fun onStartListening() {
        val mac = core.settings.paired?.name
        qsTile?.apply {
            state = if (mac == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
            subtitle = if (mac == null) "Not paired" else "To $mac"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, ClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(intent)
    }

    companion object { fun refresh(context: Context) = requestListeningState(context, ComponentName(context, SendTile::class.java)) }
}

/** Puts the Mac itself into the share sheet, under its own name. */
object Shares {
    fun offer(context: Context, mac: Paired?) {
        if (mac == null) return ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        val shortcut = ShortcutInfoCompat.Builder(context, "mac").setShortLabel(mac.name).setLongLived(true)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.icon)).setCategories(setOf("pass.category.MAC"))
            .setIntent(Intent(Intent.ACTION_MAIN).setClass(context, MainActivity::class.java)).build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }
}
