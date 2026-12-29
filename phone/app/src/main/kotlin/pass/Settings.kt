package pass

import android.content.Context
import android.net.Uri
import pass.link.Paired

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var copyText: Boolean
        get() = store.getBoolean("copyText", true)
        set(value) = store.edit().putBoolean("copyText", value).apply()

    var vibrate: Boolean
        get() = store.getBoolean("vibrate", true)
        set(value) = store.edit().putBoolean("vibrate", value).apply()

    /** Where files go, when that is not Downloads. */
    var folder: Uri?
        get() = store.getString("folder", null)?.let(Uri::parse)
        set(value) = store.edit().putString("folder", value?.toString()).apply()

    /** What is being written in that folder, to remove it after a crash. */
    var half: String?
        get() = store.getString("half", null)
        set(value) { store.edit().putString("half", value).commit() }

    /** The questions that come right after pairing were asked. */
    var introduced: Boolean
        get() = store.getBoolean("introduced", false)
        set(value) = store.edit().putBoolean("introduced", value).apply()

    /** Android only asks twice. After that, only its own settings can change it. */
    var askedCamera: Boolean
        get() = store.getBoolean("askedCamera", false)
        set(value) = store.edit().putBoolean("askedCamera", value).apply()

    var askedNotifications: Boolean
        get() = store.getBoolean("askedNotifications", false)
        set(value) = store.edit().putBoolean("askedNotifications", value).apply()

    var paired: Paired?
        get() = store.getString("mac", null)?.let { Paired(it, store.getString("macName", null) ?: "Mac") }
        // Written at once, because forgetting it would mean pairing again.
        set(value) { store.edit().putString("mac", value?.fingerprint).putString("macName", value?.name).apply { if (value == null) remove("introduced") }.commit() }
}
