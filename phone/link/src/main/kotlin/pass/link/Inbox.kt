package pass.link

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/** Something that arrived whole. */
class Received(
    val id: String,
    /** text, link, files, folder or image */
    val kind: String,
    val label: String,
    val text: String? = null,
    val files: List<File> = emptyList(),
    val count: Int = 0,
    val size: Long = 0,
)

class Progress(val id: String, val kind: String, val label: String, val done: Long, val total: Long)

/**
 * Writes what arrives. Files are written in a hidden folder next to where they will end up, and only show there
 * under their own name when all of them are complete.
 */
class Inbox(private val downloads: () -> File, private val images: File, private val safeNames: Boolean = false) {
    internal class Refused(val why: String) : IOException(why)

    private class Transfer(val id: String, val kind: String, val label: String, val count: Int, val total: Long, val target: File, val half: File) {
        val files = mutableListOf<String>()
        var done = 0L
        var out: OutputStream? = null
        var left = 0L
    }

    private var current: Transfer? = null
    val progress: Progress? get() = synchronized(this) { current?.let { Progress(it.id, it.kind, it.label, it.done, it.total) } }

    /** Removes what a crash left behind. */
    fun tidy() {
        (listOf(downloads(), images)).forEach { folder ->
            folder.listFiles { file -> file.name.startsWith(HALF) }?.forEach { it.deleteRecursively() }
        }
    }

    @Synchronized internal fun begin(message: Message) {
        drop()
        val offer = message.json
        val id = offer.text("id") ?: throw IOException("an offer without an id")
        val kind = offer.text("kind") ?: ""
        if (!id.matches(Regex("[A-Za-z0-9-]{1,64}")) || kind !in setOf("files", "folder", "image")) throw Refused("failed")
        val size = offer.long("size") ?: 0
        val target = if (kind == "image") images else downloads()
        target.mkdirs()
        if (size < 0 || target.usableSpace < size + SPARE) throw Refused("space")
        val half = File(target, HALF + id)
        half.deleteRecursively()
        if (!half.mkdirs()) throw Refused("failed")
        current = Transfer(id, kind, offer.text("name") ?: "Files", (offer.long("count") ?: 1).toInt(), size, target, half)
    }

    @Synchronized internal fun file(message: Message) {
        val transfer = current ?: return
        val path = clean(message.json.text("path") ?: "")
        val file = File(transfer.half, path)
        file.parentFile?.mkdirs()
        if (message.json.text("folder") != null) { file.mkdirs(); transfer.files += path; return }
        if (file.exists()) throw Refused("failed")
        transfer.out = FileOutputStream(file)
        transfer.left = message.json.long("size") ?: 0
        transfer.files += path
    }

    @Synchronized internal fun data(message: Message) {
        val transfer = current ?: return
        val out = transfer.out ?: return
        if (message.length > transfer.left) throw Refused("failed")
        out.write(message.body, 0, message.length)
        transfer.left -= message.length
        transfer.done += message.length
    }

    @Synchronized internal fun fileEnd() {
        val transfer = current ?: return
        transfer.out?.close()
        transfer.out = null
        if (transfer.left != 0L) throw Refused("failed")
    }

    @Synchronized internal fun finish(id: String): Received? {
        val transfer = current?.takeIf { it.id == id } ?: return null
        current = null
        // A folder arrives as paths that all start with its name. Loose files each get their own place.
        val moved = transfer.files.map { it.substringBefore('/') }.distinct().map { name ->
            val free = free(transfer.target, name)
            if (!File(transfer.half, name).renameTo(free)) { transfer.half.deleteRecursively(); throw Refused("failed") }
            free
        }
        transfer.half.deleteRecursively()
        val label = if (moved.size == 1 && transfer.kind != "image") moved[0].name else transfer.label
        return Received(transfer.id, transfer.kind, label, null, moved, transfer.count, transfer.done)
    }

    /** Forgets what is on its way. Returns its id, to tell the sender. */
    @Synchronized fun drop(): String? {
        val transfer = current ?: return null
        current = null
        try { transfer.out?.close() } catch (e: IOException) { /* It is deleted anyway. */ }
        transfer.half.deleteRecursively()
        return transfer.id
    }

    private fun clean(path: String): String {
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it.contains('\u0000') || it.toByteArray().size > 255 }) throw Refused("failed")
        return if (safeNames) parts.joinToString("/") { it.replace(Regex("[\\\\:*?\"<>|\u0001-\u001f]"), "_") } else path
    }

    companion object {
        private const val HALF = ".pass-"
        private const val SPARE = 20_000_000L

        /** "demo.mov", then "demo (1).mov", like a browser does. */
        fun free(folder: File, name: String): File {
            val first = File(folder, name)
            if (!first.exists()) return first
            val dot = if (File(folder, name).isDirectory) -1 else name.lastIndexOf('.')
            val (stem, end) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
            return generateSequence(1) { it + 1 }.map { File(folder, "$stem ($it)$end") }.first { !it.exists() }
        }
    }
}
