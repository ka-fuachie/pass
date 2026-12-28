package pass.link

import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory

/** This device's own key and certificate. Made once, and the key never leaves the device. */
class Identity(private val key: PrivateKey, val certificate: X509Certificate) {
    val fingerprint: String = fingerprint(certificate)

    fun keyManagers(): Array<KeyManager> {
        val password = CharArray(0)
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        store.setKeyEntry("pass", key, password, arrayOf(certificate))
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(store, password)
        return factory.keyManagers
    }

    companion object {
        fun fingerprint(certificate: X509Certificate): String = hex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

        fun loadOrCreate(file: File): Identity {
            if (file.exists()) {
                val (key, certificate) = file.readLines().map { Base64.getDecoder().decode(it) }
                return read(key, certificate)
            }
            val pair = KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
                generateKeyPair()
            }
            val signed = selfSigned(pair.private, pair.public.encoded)
            val encoder = Base64.getEncoder()
            // Under another name first, so a phone that dies here does not leave half a key.
            val half = File(file.path + ".new")
            half.writeText(encoder.encodeToString(pair.private.encoded) + "\n" + encoder.encodeToString(signed) + "\n")
            check(half.renameTo(file)) { "Could not save the key" }
            return read(pair.private.encoded, signed)
        }

        private fun read(key: ByteArray, certificate: ByteArray) = Identity(
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key)),
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certificate)) as X509Certificate,
        )

        /** Android has no public way to make a certificate, so its few fields are written out here. */
        private fun selfSigned(key: PrivateKey, publicKey: ByteArray): ByteArray {
            val algorithm = der(0x30, bytes(0x06, 0x08, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x04, 0x03, 0x02)) // ecdsa-with-SHA256
            val name = der(0x30, der(0x31, der(0x30, bytes(0x06, 0x03, 0x55, 0x04, 0x03), der(0x0C, "Pass".toByteArray()))))
            val valid = der(0x30, der(0x17, "200101000000Z".toByteArray()), der(0x18, "20991231235959Z".toByteArray()))
            val serial = der(0x02, BigInteger(63, SecureRandom()).add(BigInteger.ONE).toByteArray())
            val body = der(0x30, der(0xA0, bytes(0x02, 0x01, 0x02)), serial, algorithm, name, valid, name, publicKey)
            val signature = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(body); sign() }
            return der(0x30, body, algorithm, der(0x03, byteArrayOf(0), signature))
        }

        private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val size = parts.sumOf { it.size }
            val length = when {
                size < 0x80 -> bytes(size)
                size < 0x100 -> bytes(0x81, size)
                else -> bytes(0x82, size shr 8, size and 0xFF)
            }
            return parts.fold(bytes(tag) + length) { all, part -> all + part }
        }
    }
}

internal fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

internal fun unhex(text: String): ByteArray {
    require(text.length % 2 == 0)
    return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
