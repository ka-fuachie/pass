package pass.link

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** The messages both apps understand. docs/protocol.md says what each one means. */
object Wire {
    const val PORT = 47811
    const val VERSION = 1
    const val MAX_BODY = 1 shl 20
    /** Longer text goes as a file, because a clipboard cannot hold much more. */
    const val MAX_TEXT = 200_000
    const val CHUNK = 1 shl 17
}

class Message(val type: Char, val body: ByteArray, val length: Int = body.size) {
    val json: JsonObject by lazy {
        try { Json.parseToJsonElement(String(body, 0, length, Charsets.UTF_8)).jsonObject }
        catch (e: IllegalArgumentException) { throw IOException("unreadable '$type' message") }
    }
}

internal fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

internal fun json(vararg fields: Pair<String, Any?>): ByteArray = jsonObject(*fields).toString().toByteArray()

internal fun jsonObject(vararg fields: Pair<String, Any?>) = JsonObject(
    fields.filter { it.second != null }.associate { (name, value) ->
        name to when (value) {
            is JsonElement -> value
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
    }
)

internal fun DataOutputStream.write(message: Message) {
    writeByte(message.type.code)
    writeInt(message.length)
    write(message.body, 0, message.length)
    flush()
}

/** The body of a 'D' message is only good until the next one is read, because the buffer is used again. */
internal class Reader(private val input: DataInputStream) {
    private val buffer = ByteArray(Wire.MAX_BODY)

    fun next(): Message {
        val type = input.readUnsignedByte().toChar()
        val length = input.readInt()
        if (length < 0 || length > Wire.MAX_BODY) throw IOException("bad message length $length")
        if (type == 'D') {
            input.readFully(buffer, 0, length)
            return Message(type, buffer, length)
        }
        return Message(type, ByteArray(length).also { input.readFully(it) })
    }
}
