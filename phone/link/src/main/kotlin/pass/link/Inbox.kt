package pass.link

import java.io.IOException
import java.io.OutputStream

/** Something that arrived whole. */
class Received(
    val id: String,
    /** text, link, files, folder or image */
    val kind: String,
    val label: String,
    val text: String? = null,
    val files: List<Saved> = emptyList(),
    val count: Int = 0,
    val size: Long = 0,
)

class Progress(val id: String, val kind: String, val label: String, val done: Long, val total: Long)

/** Writes what arrives. It only shows under its own name when all of it is complete. */
class Inbox(private val downloads: () -> Place, private val images: Place, private val safeNames: Boolean = false) {
    internal class Refused(val why: String) : IOException(why)

    private class Transfer(val id: String, val kind: String, val label: String, val count: Int, val total: Long, val half: Half) {
        var done = 0L
        var out: OutputStream? = null
        var left = 0L
    }

    private var current: Transfer? = null
    val progress: Progress? get() = synchronized(this) { current?.let { Progress(it.id, it.kind, it.label, it.done, it.total) } }

    /** Removes what a crash left behind. */
    fun tidy() { downloads().tidy(); images.tidy() }

    @Synchronized internal fun begin(message: Message) {
        drop()
        val offer = message.json
        val id = offer.text("id") ?: throw IOException("an offer without an id")
        val kind = offer.text("kind") ?: ""
        if (!id.matches(Regex("[A-Za-z0-9-]{1,64}")) || kind !in setOf("files", "folder", "image")) throw Refused("failed")
        val size = offer.long("size") ?: 0
        val target = if (kind == "image") images else downloads()
        if (size < 0 || target.space < size + SPARE) throw Refused("space")
        current = Transfer(id, kind, offer.text("name") ?: "Files", (offer.long("count") ?: 1).toInt(), size, trying { target.start(id) })
    }

    @Synchronized internal fun file(message: Message) {
        val transfer = current ?: return
        val path = clean(message.json.text("path") ?: "")
        if (message.json.text("folder") != null) { trying { transfer.half.folder(path) }; return }
        transfer.out = trying { transfer.half.file(path) }
        transfer.left = message.json.long("size") ?: 0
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
        val saved = try { transfer.half.keep() } catch (e: IOException) { transfer.half.drop(); throw Refused("failed") }
        val label = if (saved.size == 1 && transfer.kind != "image") saved[0].name else transfer.label
        return Received(transfer.id, transfer.kind, label, null, saved, transfer.count, transfer.done)
    }

    /** Forgets what is on its way. Returns its id, to tell the sender. */
    @Synchronized fun drop(): String? {
        val transfer = current ?: return null
        current = null
        try { transfer.out?.close() } catch (e: IOException) { /* It is deleted anyway. */ }
        transfer.half.drop()
        return transfer.id
    }

    private fun clean(path: String): String {
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it.contains('\u0000') || it.toByteArray().size > 255 }) throw Refused("failed")
        return if (safeNames) parts.joinToString("/") { it.replace(Regex("[\\\\:*?\"<>|\u0001-\u001f]"), "_") } else path
    }

    private fun <T> trying(what: () -> T): T = try { what() } catch (e: Refused) { throw e } catch (e: IOException) { throw Refused("failed") }

    private companion object { const val SPARE = 20_000_000L }
}
