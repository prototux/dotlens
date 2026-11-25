package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.providers.calendar.CalDavConfig
import net.prototux.nothingeven.core.providers.translate.LibreTranslateConfig
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.seconds

/** Provider configs end up in logs and exception messages; their secrets must not (P4 review). */
class ConfigRedactionTest {
    @Test
    fun calDavAndLibreTranslatePrintNoSecret() {
        val caldav = CalDavConfig("https://bob:pw-in-url@dav.lan/cal/token-path", "bob", "hunter2", 10.seconds).toString()
        assertFalse("hunter2" in caldav || "pw-in-url" in caldav || "token-path" in caldav, caldav)
        val libre = LibreTranslateConfig("https://lt.lan", "lt-secret", "en", "fr", 10.seconds).toString()
        assertFalse("lt-secret" in libre, libre)
    }
}
