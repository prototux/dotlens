package net.prototux.nothingeven.core.providers.firmware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Known-answer checks for the JDK crypto wrappers (vectors from openssl). */
class JdkCryptoTest {
    @Test
    fun hmacSha256MatchesAReferenceVector() {
        // echo -n hello | openssl dgst -sha256 -hmac key -binary | base64
        assertEquals(
            "kwezuRXvtRcf8U2MtV+8x5jGwO8UVtZt7RpqpyOli3s=",
            JdkHmac.sha256Base64("key".encodeToByteArray(), "hello".encodeToByteArray()),
        )
    }

    @Test
    fun hashVectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", JdkFirmwareHashes.md5(ByteArray(0)))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            JdkFirmwareHashes.sha256("abc".encodeToByteArray()),
        )
    }

    @Test
    fun checkSignComparesMd5AndSha256AndNeverCountsASkipAsAMatch() {
        val bytes = "abc".encodeToByteArray()
        assertEquals(SignCheck.Matched("SHA-256"), JdkFirmwareHashes.checkSign(bytes, JdkFirmwareHashes.sha256(bytes)))
        assertEquals(SignCheck.Matched("MD5"), JdkFirmwareHashes.checkSign(bytes, " " + JdkFirmwareHashes.md5(bytes).uppercase()))
        assertEquals(SignCheck.Mismatched, JdkFirmwareHashes.checkSign(bytes, "0".repeat(64)))
        // Absent, empty, non-hex or another length: nothing compared, so skipped (the client decides), never matched.
        for (sign in listOf(null, "", "  ", "not-hex-value", "abc123")) {
            assertIs<SignCheck.Skipped>(JdkFirmwareHashes.checkSign(bytes, sign), "fileSign=$sign")
        }
    }
}
