package pass

import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import pass.link.Received

/** One row of the received list. */
data class Entry(
    val id: String,
    /** text, link, files, folder or image */
    val kind: String,
    val label: String,
    val text: String?,
    /** Paths, or addresses that start with content: */
    val files: List<String>,
    val count: Int,
    val size: Long,
    val time: Long,
)

/** The last 100 things that arrived. */
class History(private val file: File) {
    @Volatile var entries: List<Entry> = load()
        private set

    @Synchronized fun add(item: Received) {
        val entry = Entry(item.id, item.kind, if (item.kind == "link") short(item.label) else brief(item.label), item.text, item.files.map { it.where }, item.count, item.size, System.currentTimeMillis())
        keep(listOf(entry) + entries)
    }

    @Synchronized fun clear() = keep(emptyList())

    private fun keep(next: List<Entry>) {
        val dropped = entries.filter { old -> next.take(MOST).none { it.id == old.id } } + next.drop(MOST)
        // A copied image has no other home than this list. Files in Downloads stay.
        dropped.filter { it.kind == "image" }.forEach { entry -> entry.files.forEach { File(it).delete() } }
        entries = next.take(MOST)
        save()
    }

    private fun save() {
        val list = JSONArray(entries.map { entry ->
            JSONObject().put("id", entry.id).put("kind", entry.kind).put("label", entry.label).put("text", entry.text)
                .put("files", JSONArray(entry.files)).put("count", entry.count).put("size", entry.size).put("time", entry.time)
        })
        val half = File(file.path + ".new")
        try { half.writeText(list.toString()); half.renameTo(file) } catch (e: IOException) { /* Full. It is still in memory. */ }
    }

    private fun load(): List<Entry> = try {
        val list = JSONArray(file.readText())
        List(list.length()) { list.getJSONObject(it) }.map { o ->
            val files = o.getJSONArray("files")
            Entry(o.getString("id"), o.getString("kind"), o.getString("label"), if (o.has("text")) o.getString("text") else null,
                List(files.length()) { files.getString(it) }, o.getInt("count"), o.getLong("size"), o.getLong("time"))
        }
    } catch (e: Exception) { emptyList() }

    private companion object { const val MOST = 100 }
}
