package pass

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.io.InputStream
import pass.link.FileSource
import pass.link.Outgoing
import pass.link.Source
import pass.link.Wire

/** Something on this phone that can be sent. */
class Clip(
    /** text, link, files or image */
    val kind: String,
    val label: String,
    val text: String? = null,
    val sources: List<Source> = emptyList(),
    val secret: Boolean = false,
) {
    val size get() = sources.sumOf { it.size }
    val uris get() = sources.mapNotNull { (it as? UriSource)?.uri }

    companion object {
        private val url = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

        fun text(text: String, secret: Boolean = false): Clip {
            val link = text.trim().matches(url)
            return Clip(if (link) "link" else "text", if (secret) "••••••••" else if (link) short(text) else brief(text), if (link) text.trim() else text, secret = secret)
        }

        fun files(context: Context, uris: List<Uri>, image: Boolean = false): Clip? {
            val names = mutableSetOf<String>()
            val sources = uris.mapNotNull { UriSource.of(context, it, names) }
            if (sources.isEmpty()) return null
            if (image) return Clip("image", "Image", sources = sources.take(1))
            return Clip("files", if (sources.size == 1) sources[0].path else "${sources.size} files", sources = sources)
        }

        /** Android only allows this while the app is in front, and shows a message when it does it. With [arrived] also what Pass put there itself. */
        fun board(context: Context, arrived: Boolean = true): Clip? {
            val board = context.getSystemService(ClipboardManager::class.java)
            val clip = try { board.primaryClip } catch (e: SecurityException) { null } ?: return null
            if (!arrived && clip.description.extras?.getBoolean(OURS) == true) return null
            if (clip.itemCount == 0) return null
            val uris = List(clip.itemCount) { clip.getItemAt(it).uri }.filterNotNull().filter { it.scheme == "content" }
            if (uris.isNotEmpty()) return files(context, uris, uris.size == 1 && clip.description.hasMimeType("image/*"))
            val text = clip.getItemAt(0).coerceToText(context)?.toString()
            if (text.isNullOrBlank()) return null
            val secret = clip.description.extras?.getBoolean(SENSITIVE) == true
            return text(text, secret)
        }

        /** Marks what came from the Mac, because nobody wants to send that back. Something else that is copied does not have it. */
        const val OURS = "dev.fuachie.pass.arrived"

        /** ClipDescription.EXTRA_IS_SENSITIVE, which only has a name from Android 13. */
        private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }

    fun outgoing(context: Context): Outgoing {
        val text = text
        if (text == null || text.toByteArray().size <= Wire.MAX_TEXT) return Outgoing(kind = kind, label = label, text = text, sources = sources)
        val file = File(Kept.folder(context), "Text.txt").apply { writeText(text) }
        return Outgoing(kind = "files", label = file.name, sources = listOf(FileSource(file)))
    }
}

/** "https://www.example.com/" as "example.com" */
fun short(url: String): String = brief(url).replace(Regex("^https?://(www\\.)?", RegexOption.IGNORE_CASE), "").removeSuffix("/")

fun brief(text: String): String = text.trim().take(300).replace(Regex("\\s+"), " ")

/** A file another app lets this one read. */
class UriSource private constructor(private val context: Context, val uri: Uri, override val path: String, override val size: Long) : Source {
    override fun open(): InputStream = context.contentResolver.openInputStream(uri) ?: throw IOException("nothing there")

    companion object {
        fun of(context: Context, uri: Uri, taken: MutableSet<String>): UriSource? = try {
            val resolver = context.contentResolver
            var name: String? = null
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
                if (row.moveToFirst()) {
                    name = row.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(row::getString)
                    row.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !row.isNull(it) }?.let { size = row.getLong(it) }
                }
            }
            if (size <= 0) size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1
            // Some apps make the file up while it is read, and then only reading it tells how long it is.
            if (size < 0) size = resolver.openInputStream(uri)?.use { input -> val buffer = ByteArray(1 shl 16); var all = 0L; while (true) { val n = input.read(buffer); if (n < 0) break; all += n }; all } ?: 0
            UriSource(context.applicationContext, uri, free(clean(name ?: madeUp(context, uri)), taken), size)
        } catch (e: Exception) { null }

        private fun madeUp(context: Context, uri: Uri): String {
            val end = context.contentResolver.getType(uri)?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)
            return (uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "File").let { if (end == null || it.contains('.')) it else "$it.$end" }
        }

        private fun clean(name: String) = name.replace('/', '_').trim().ifEmpty { "File" }.let { if (it == "." || it == "..") "File" else it }

        private fun free(name: String, taken: MutableSet<String>): String {
            if (taken.add(name)) return name
            val stem = name.substringBeforeLast('.', name)
            val end = name.removePrefix(stem)
            return generateSequence(1) { it + 1 }.map { "$stem ($it)$end" }.first(taken::add)
        }
    }
}

/** Copies of shared files that have to wait, because the access to them ends when the app does. */
object Kept {
    private const val MOST = 500_000_000L

    fun folder(context: Context) = File(root(context), java.util.UUID.randomUUID().toString()).apply { mkdirs() }
    private fun root(context: Context) = File(context.filesDir, "outbox-files")

    /** Off the main thread. Gives the item back as it is when it is too big to copy. */
    fun keep(context: Context, item: Outgoing): Outgoing {
        val borrowed = item.sources.any { it is UriSource }
        if (!borrowed || item.total > MOST || context.filesDir.usableSpace < item.total + 200_000_000L) return item
        val folder = folder(context)
        return try {
            val copies = item.sources.map { source ->
                val file = File(folder, source.path)
                source.open().use { input -> file.outputStream().use { input.copyTo(it) } }
                FileSource(file)
            }
            Outgoing(item.id, item.kind, item.label, item.text, copies)
        } catch (e: IOException) { folder.deleteRecursively(); item }
    }

    fun forget(context: Context, item: Outgoing) {
        val root = root(context)
        item.sources.forEach { source -> (source as? FileSource)?.file?.parentFile?.takeIf { it.parentFile == root }?.deleteRecursively() }
    }
}
