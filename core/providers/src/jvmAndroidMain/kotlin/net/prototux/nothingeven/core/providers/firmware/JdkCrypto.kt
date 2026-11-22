package net.prototux.nothingeven.core.providers.firmware

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** [Hmac] on the JDK (javax.crypto), available on both desktop and Android. */
object JdkHmac : Hmac {
    override fun sha256Base64(key: ByteArray, message: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return java.util.Base64.getEncoder().encodeToString(mac.doFinal(message))
    }
}

/** [FirmwareHashes] on the JDK (java.security.MessageDigest). */
object JdkFirmwareHashes : FirmwareHashes {
    override fun md5(bytes: ByteArray): String = hex("MD5", bytes)
    override fun sha256(bytes: ByteArray): String = hex("SHA-256", bytes)

    private fun hex(algorithm: String, bytes: ByteArray): String =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
}
