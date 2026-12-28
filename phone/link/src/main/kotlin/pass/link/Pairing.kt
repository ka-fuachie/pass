package pass.link

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonObject

/** The device this one is paired with. */
data class Paired(val fingerprint: String, val name: String)

enum class PairingEnd { DONE, WRONG_CODE, USED_CODE, WRONG_QR, TOO_MANY }

/**
 * How two devices that never met make sure of each other. Both ways end with each side knowing that the other has seen
 * the Mac's screen, and that nobody sits in between, because both certificates are part of every proof.
 *
 * QR code: it holds a long secret, and each side proves that it has it.
 *
 * Four digits: too short to prove at once, because a stranger could try all of them offline. So they are proven one
 * at a time, like Bluetooth does with a passkey. Each side first commits to its digit and only then shows it.
 * A wrong digit ends the try, and a new try needs a new code.
 */
object Pairing {
    const val DIGITS = 4
    const val TRIES = 3
    private const val QR = "pass:1:"

    fun secretOf(qr: String): ByteArray? {
        if (!qr.startsWith(QR)) return null
        return try { Base64.getUrlDecoder().decode(qr.removePrefix(QR)).takeIf { it.size == 16 } }
        catch (e: IllegalArgumentException) { null }
    }

    fun qrOf(secret: ByteArray): String = QR + Base64.getUrlEncoder().withoutPadding().encodeToString(secret)

    fun proof(secret: ByteArray, role: String, mac: String, phone: String): String = hmac(secret, "pass-qr|$role|$mac|$phone")

    fun commitment(nonce: ByteArray, role: String, place: Int, digit: Char, mac: String, phone: String): String =
        hmac(nonce, "pass-code|$role|$place|$digit|$mac|$phone")

    fun nonce() = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun hmac(key: ByteArray, text: String): String =
        hex(Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(text.toByteArray()) })
}

/** The phone's side of one try. Give it every 'K' message, and send what it returns. */
internal class PairingTry(private val secret: ByteArray?, private val code: String?, private val mac: String, private val phone: String) {
    var end: PairingEnd? = null
        private set
    private var place = 0
    private var nonce = Pairing.nonce()
    private var theirs = ""

    fun begin(): ByteArray =
        if (secret != null) json("qr" to Pairing.proof(secret, "phone", mac, phone)) else commit()

    private fun commit(): ByteArray {
        nonce = Pairing.nonce()
        return json("place" to place, "commit" to Pairing.commitment(nonce, "phone", place, code!![place], mac, phone))
    }

    fun answer(message: JsonObject): ByteArray? {
        if (message.text("no") != null) return finish(if (secret != null) PairingEnd.WRONG_QR else PairingEnd.WRONG_CODE)
        if (secret != null) {
            val good = Pairing.same(message.text("qr") ?: "", Pairing.proof(secret, "mac", mac, phone))
            return finish(if (good) PairingEnd.DONE else PairingEnd.WRONG_QR)
        }
        message.text("commit")?.let {
            if (theirs.isNotEmpty()) return finish(PairingEnd.WRONG_CODE) // It may only commit once for each digit.
            theirs = it
            return json("place" to place, "nonce" to hex(nonce))
        }
        val shown = try { unhex(message.text("nonce") ?: "") } catch (e: IllegalArgumentException) { ByteArray(0) }
        val good = shown.size == 16 && theirs.isNotEmpty() &&
            Pairing.same(theirs, Pairing.commitment(shown, "mac", place, code!![place], mac, phone))
        if (!good) return finish(PairingEnd.WRONG_CODE)
        theirs = ""
        place++
        return if (place == Pairing.DIGITS) finish(PairingEnd.DONE) else commit()
    }

    private fun finish(end: PairingEnd): ByteArray {
        this.end = end
        return if (end == PairingEnd.DONE) json("saved" to true) else json("no" to true)
    }
}
