package net.prototux.dotlens.core.data.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UrlHostTest {
    @Test
    fun theHostIsWhereTheRequestGoes() {
        assertEquals("good.example", UrlHost.of("https://good.example/v1")?.host)
        assertEquals("evil.example", UrlHost.of("https://evil.example\\@good.example/v1")?.host, "a backslash ends the authority")
        assertEquals("evil.example", UrlHost.of("https://good.example@evil.example/")?.host)
        assertEquals("evil.example", UrlHost.of("HTTPS://user:p@EVIL.example.:8443?x=@good.example")?.host)
        assertEquals("fd00::5", UrlHost.of("ws://[fd00::5]:9000/ws")?.host)
    }

    @Test
    fun onlyUrlsHaveAHost() {
        assertNull(UrlHost.of("good.example"))
        assertNull(UrlHost.of("https:///path"))
        assertNull(UrlHost.of(""))
        assertEquals(listOf(true, false, true, false), listOf("https", "http", "wss", "ws").map { UrlHost.of("$it://h/")?.secure })
    }
}
