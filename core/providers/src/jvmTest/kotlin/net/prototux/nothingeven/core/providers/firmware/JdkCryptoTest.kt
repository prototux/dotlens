package net.prototux.nothingeven.core.providers.firmware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun matchesSignHonoursMd5Sha256AndSkipsTheRest() {
        val bytes = "abc".encodeToByteArray()
        assertTrue(JdkFirmwareHashes.matchesSign(bytes, JdkFirmwareHashes.sha256(bytes)))
        assertTrue(JdkFirmwareHashes.matchesSign(bytes, JdkFirmwareHashes.md5(bytes).uppercase()))
        assertFalse(JdkFirmwareHashes.matchesSign(bytes, "0".repeat(64)))
        // Empty, non-hex or odd length: cannot check, so the app (and we) skip and allow.
        assertTrue(JdkFirmwareHashes.matchesSign(bytes, ""))
        assertTrue(JdkFirmwareHashes.matchesSign(bytes, "not-hex-value"))
        assertTrue(JdkFirmwareHashes.matchesSign(bytes, null))
    }
}
