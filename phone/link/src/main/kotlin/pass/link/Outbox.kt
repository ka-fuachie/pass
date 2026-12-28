package pass.link

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One file to send. [path] is where it goes on the other device. */
interface Source {
    val path: String
    val size: Long
    fun open(): InputStream
}

class FileSource(val file: File, override val path: String = file.name) : Source {
    override val size = file.length()
    override fun open(): InputStream = file.inputStream()
}

enum class SendState { WAITING, SENDING, FAILED }

class Outgoing(
    val id: String = UUID.randomUUID().toString(),
    /** text, link, files or image */
    val kind: String,
    val label: String,
    val text: String? = null,
    val sources: List<Source> = emptyList(),
) {
    @Volatile var state = SendState.WAITING
        internal set
    /** Why it failed: space, cancelled, gone or failed. */
    @Volatile var why = ""
        internal set
    @Volatile var done = 0L
        internal set
    val total = sources.sumOf { it.size }
    internal val quick get() = text != null
}

/** The way to the other device, while there is one. */
internal interface Channel {
    @Throws(IOException::class) fun send(message: Message)
    /** It did not answer. */
    fun broken()
}

/**
 * What is on its way out. An item stays here until the other device says that it has it. When the connection goes,
 * it goes back to waiting and is sent again by itself. Text has its own thread, so it never waits behind a movie.
 */
class Outbox(private val saved: File?, private val events: Events) {
    interface Events {
        fun changed()
        fun sent(item: Outgoing)
        /** It will not be sent any more, so what was kept for it can go. */
        fun left(item: Outgoing)
    }

    private val lock = Object()
    private val items = mutableListOf<Outgoing>()
    private var channel: Channel? = null
    private var stopped = false
    private val replies = ConcurrentHashMap<String, LinkedBlockingQueue<Message>>()

    fun items(): List<Outgoing> = synchronized(lock) { items.toList() }

    fun start() {
        load()
        for (quick in listOf(true, false)) Thread({ work(quick) }, if (quick) "send-text" else "send-files").apply { isDaemon = true }.start()
    }

    fun stop() = synchronized(lock) { stopped = true; channel = null; replies.values.forEach { it.offer(GONE) }; lock.notifyAll() }

    fun add(item: Outgoing) {
        synchronized(lock) { items += item; save(); lock.notifyAll() }
        events.changed()
    }

    fun retry(id: String) {
        synchronized(lock) {
            val item = items.find { it.id == id && it.state == SendState.FAILED } ?: return
            item.why = ""; item.done = 0; item.state = SendState.WAITING
            save(); lock.notifyAll()
        }
        events.changed()
    }

    fun cancel(id: String) {
        val item = synchronized(lock) {
            val item = items.find { it.id == id } ?: return
            items -= item; save()
            item
        }
        replies[id]?.offer(CANCEL)
        events.left(item)
        events.changed()
    }

    fun clear() = items().forEach { cancel(it.id) }

    internal fun connected(next: Channel) = synchronized(lock) { channel = next; lock.notifyAll() }

    internal fun disconnected(old: Channel) = synchronized(lock) {
        if (channel !== old) return
        channel = null
        replies.values.forEach { it.offer(GONE) }
    }

    internal fun reply(id: String?, message: Message) { if (id != null) replies[id]?.offer(message) }

    private fun work(quick: Boolean) {
        while (true) {
            val (item, way) = synchronized(lock) {
                var next: Outgoing?
                while (true) {
                    if (stopped) return
                    next = items.find { it.quick == quick && it.state == SendState.WAITING }
                    if (next != null && channel != null) break
                    lock.wait()
                }
                next!!.state = SendState.SENDING
                next.done = 0
                replies[next.id] = LinkedBlockingQueue()
                next to channel!!
            }
            events.changed()
            val end = try { if (quick) text(item, way) else files(item, way) } catch (e: IOException) { GONE }
            replies.remove(item.id)
            var sent = false
            synchronized(lock) {
                when {
                    item !in items -> Unit
                    end === GONE -> {
                        item.done = 0; item.state = SendState.WAITING
                        if (channel === way) channel = null
                    }
                    end.type == 'A' -> { items -= item; sent = true }
                    else -> { item.why = end.json.text("why") ?: "failed"; item.state = SendState.FAILED }
                }
                save()
            }
            if (sent) { events.sent(item); events.left(item) }
            if (end === GONE) way.broken()
            events.changed()
        }
    }

    private fun wait(id: String, seconds: Long): Message = replies[id]!!.poll(seconds, TimeUnit.SECONDS) ?: GONE

    private fun text(item: Outgoing, way: Channel): Message {
        way.send(Message('T', json("id" to item.id, "kind" to item.kind, "text" to item.text)))
        return wait(item.id, 20)
    }

    private fun files(item: Outgoing, way: Channel): Message {
        way.send(Message('O', json("id" to item.id, "kind" to item.kind, "name" to item.label, "count" to item.sources.size, "size" to item.total)))
        val go = wait(item.id, 60)
        if (go === CANCEL) way.send(stop(item))
        if (go.type != 'G') return go
        val buffer = ByteArray(Wire.CHUNK)
        var told = 0L
        for (source in item.sources) {
            val input = try { source.open() } catch (e: Exception) { way.send(stop(item)); return why("gone") }
            input.use {
                way.send(Message('F', json("path" to source.path, "size" to source.size)))
                var left = source.size
                while (left > 0) {
                    replies[item.id]!!.poll()?.let { said -> if (said === CANCEL) way.send(stop(item)); return said }
                    val n = try { input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt()) } catch (e: IOException) { -1 }
                    if (n < 0) { way.send(stop(item)); return why("gone") }
                    way.send(Message('D', buffer, n))
                    left -= n
                    item.done += n
                    if (item.done - told > item.total / 200) { told = item.done; events.changed() }
                }
                way.send(Message('E', ByteArray(0)))
            }
        }
        way.send(Message('Z', json("id" to item.id)))
        // Everything may still be on its way through the buffers of both devices.
        return wait(item.id, 120)
    }

    private fun stop(item: Outgoing) = Message('X', json("id" to item.id))
    private fun why(text: String) = Message('X', json("why" to text))

    // Kept over a restart: text, and files that are the app's own. Access to shared files ends with the app.

    private fun save() {
        saved ?: return
        val kept = items.filter { item -> item.text != null || item.sources.all { it is FileSource } }
        val list = JsonArray(kept.map { item ->
            jsonObject("id" to item.id, "kind" to item.kind, "label" to item.label, "text" to item.text,
                "failed" to item.why.ifEmpty { null },
                "files" to JsonArray(item.sources.map { JsonArray(listOf(JsonPrimitive((it as FileSource).file.path), JsonPrimitive(it.path))) }))
        })
        val half = File(saved.path + ".new")
        try { half.writeText(list.toString()); half.renameTo(saved) } catch (e: IOException) { /* Full. The items are still in memory. */ }
    }

    private fun load() {
        if (saved?.exists() != true) return
        val list = try { Json.parseToJsonElement(saved.readText()).jsonArray } catch (e: Exception) { return }
        synchronized(lock) {
            items += list.map { it.jsonObject }.map { o ->
                val sources = o["files"]!!.jsonArray.map { pair -> pair.jsonArray.map { it.jsonPrimitive.contentOrNull!! }.let { (file, path) -> FileSource(File(file), path) } }
                Outgoing(o.text("id")!!, o.text("kind")!!, o.text("label")!!, o.text("text"), sources).also {
                    o.text("failed")?.let { why -> it.why = why; it.state = SendState.FAILED }
                }
            }
        }
    }

    private companion object {
        val GONE = Message('!', ByteArray(0))
        val CANCEL = Message('x', "{}".toByteArray())
    }
}
