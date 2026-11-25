package net.prototux.nothingeven.core.providers.firmware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EvenSignatureTest {
    @Test
    fun canonicalSortsComponentsAndJoinsWithNewlines() {
        val canonical = EvenSignature.canonicalOf(
            EvenSignatureInput(
                method = "GET",
                query = linkedMapOf("nonce" to "ab", "authv" to "2", "common" to "x=1"),
                scalars = listOf("/v2/g/check_latest_firmware", "tok"),
            ),
        )
        // Components: method, "/v2/g/...", "tok", and the sorted "authv=2&common=x=1&nonce=ab", all sorted, "\n"-joined.
        assertEquals(
            listOf(
                "/v2/g/check_latest_firmware",
                "GET",
                "authv=2&common=x=1&nonce=ab",
                "tok",
            ).sorted().joinToString("\n"),
            canonical,
        )
    }

    @Test
    fun queryParamsAreSortedByKey() {
        val canonical = EvenSignature.canonicalOf(
            EvenSignatureInput(method = "GET", query = linkedMapOf("b" to "2", "a" to "1", "c" to "3")),
        )
        assertTrue(canonical.contains("a=1&b=2&c=3"), canonical)
    }

    @Test
    fun bodyIsIncludedOnlyForPostPutPatch() {
        val withBody = { method: String ->
            EvenSignature.canonicalOf(EvenSignatureInput(method = method, query = emptyMap(), body = "BODY"))
        }
        assertTrue(withBody("POST").contains("BODY"))
        assertTrue(withBody("put").contains("BODY"))
        assertTrue(withBody("PATCH").contains("BODY"))
        assertTrue(!withBody("GET").contains("BODY"))
        assertTrue(!withBody("DELETE").contains("BODY"))
    }

    @Test
    fun emptyScalarsAreDropped() {
        val canonical = EvenSignature.canonicalOf(
            EvenSignatureInput(method = "GET", query = emptyMap(), scalars = listOf("", "keep", "")),
        )
        assertTrue(canonical.contains("keep"))
        assertTrue(!canonical.startsWith("\n") && !canonical.contains("\n\n"), canonical)
    }

    @Test
    fun signFeedsTheKeyAndCanonicalMessageToTheHmac() {
        var seenKey: String? = null
        var seenMsg: String? = null
        val signer = EvenSignature("the-key", { key, msg ->
            seenKey = key.decodeToString(); seenMsg = msg.decodeToString(); "SIG"
        })
        val input = EvenSignatureInput(method = "GET", query = mapOf("a" to "1"))
        assertEquals("SIG", signer.sign(input))
        assertEquals("the-key", seenKey)
        assertEquals(EvenSignature.canonicalOf(input), seenMsg)
    }
}
