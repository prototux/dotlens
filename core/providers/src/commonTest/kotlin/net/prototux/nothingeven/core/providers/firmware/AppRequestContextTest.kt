package net.prototux.nothingeven.core.providers.firmware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class AppRequestContextTest {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-11-22T10:00:00Z")
    }

    @Test
    fun theCommonValueCarriesTheDevicesVersionsEncoded() {
        val ctx = AppRequestContext("linux", "0.7 beta", region = "EU", clock = clock)
        val common = ctx.commonHeader(FirmwareDeviceState(glassesLeftVersion = "2.2.2.202", glassesRightVersion = "2.2.2.203", ringVersion = "2.2.0.0014"))
        assertEquals(
            "platform=linux&versionName=0.7%20beta&verL=2.2.2.202&verR=2.2.2.203&ringVer=2.2.0.0014&region=EU&ts=2026-11-22T10%3A00%3A00Z",
            common,
        )
        assertEquals("NothingEven/0.7 beta (linux)", ctx.userAgent)
    }

    @Test
    fun eachContextHasAFreshNonce() {
        val a = AppRequestContext("android", "1")
        val b = AppRequestContext("android", "1")
        assertEquals(32, a.nonce.length)
        assertTrue(a.nonce.all { it in "0123456789abcdef" })
        assertNotEquals(a.nonce, b.nonce)
        assertNotEquals(a.requestId, b.requestId)
    }
}
