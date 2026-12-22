package net.prototux.dotlens.device.g1

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.prototux.dotlens.core.device.Lens

class G1WireTest {
    private fun hex(b: ByteArray) = b.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    private fun bytes(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun framesMatchThePublishedLayouts() {
        assertEquals("25 06 00 07 04 07", hex(G1Frames.heartbeat(7)))
        assertEquals("39 05 00 09 01", hex(G1Frames.whichScreen(9)))
        assertEquals("0e 01", hex(G1Frames.mic(true)))
        assertEquals("4d fb", hex(G1Frames.init()))
        assertEquals("4b 00 01 00 7b 7d", hex(G1Frames.notification("{}").single()))
        assertEquals("04 01 00 7b 7d", hex(G1Frames.whitelist("{}").single()))
    }

    @Test
    fun partsAreNumberedFromOneAndCarryTheirOwnLength() {
        var seq = 5
        val parts = G1Frames.parts(G1Op.DASHBOARD, 3, ByteArray(200) { 1 }, 180) { seq++ }
        assertEquals(listOf(189, 29), parts.map { it.size })
        assertEquals("06 bd 00 05 03 02 00 01 00", hex(parts[0].copyOf(9)))
        assertEquals("06 1d 00 06 03 02 00 02 00", hex(parts[1].copyOf(9)))
    }

    @Test
    fun textIsNeverCutInsideACharacter() {
        val text = "a" + "é".repeat(200)
        val chunks = G1Frames.textChunks(text.encodeToByteArray(), 191)
        assertTrue(chunks.all { it.size <= 191 && '\uFFFD' !in it.decodeToString() })
        assertContentEquals(text.encodeToByteArray(), chunks.reduce(ByteArray::plus))
        assertEquals("ab", G1Text.field("abé", 3).decodeToString())
    }

    @Test
    fun aReplyIsMatchedByItsNumberAndTheBusyExitIsKnown() {
        assertEquals(G1Replies.key(bytes("06 07 00 21 06 00 00")), G1Replies.key(bytes("06 07 00 21 06 01")))
        assertTrue(G1Replies.key(bytes("06 07 00 21 06 00 00")) != G1Replies.key(bytes("06 07 00 22 06 00 00")))
        assertEquals(G1Replies.key(bytes("18")), G1Replies.key(bytes("00 c9")))
        // The list of recordings comes with the glasses' own number.
        assertEquals(G1Replies.key(bytes("1e 06 00 03 01 01")), G1Replies.key(bytes("1e 06 00 77 01 00")))
    }

    @Test
    fun successIsReadPerCommand() {
        fun ok(hex: String) = G1Replies.accepted(G1Inbound(Lens.Left, bytes(hex)))
        assertTrue(ok("4e c9") && ok("4e cb") && ok("18 c9") && ok("00 c9"))
        assertTrue(!ok("4e ca") && !ok("0e ca 01"))
        assertTrue(ok("0a 06 00 01 00 00") && !ok("0a 06 00 01 00 01"))
        assertTrue(ok("0a 06 00 01 05 01") && !ok("0a 06 00 01 05 00"))
        assertTrue(ok("26 06 00 01 05 c9") && !ok("26 06 00 01 05 ca"))
        assertTrue(ok("1e 10 00 29 03 01 00 01 00 00") && !ok("1e 10 00 29 03 01 00 01 00 01"))
    }

    @Test
    fun framesThatCouldHarmTheGlassesAreRefused() {
        for (bad in listOf("17", "4a 01", "47", "13 01", "26 06 00 01 01 01", "26 06 00 01 04 20", "23 72")) assertNotNull(G1Guard.refusal(bytes(bad)), bad)
        assertNotNull(G1Guard.refusal(byteArrayOf(4, 1, 1) + "a#cmd@x".encodeToByteArray()))
        assertNotNull(G1Guard.refusal(ByteArray(249) { 1 }))
        assertNull(G1Guard.refusal(bytes("26 06 00 01 05 01")))
        assertNull(G1Guard.refusal(G1Frames.heartbeat(1)))
    }

    @Test
    fun outsideTextIsCleaned() {
        assertEquals("# 1@ # cmd@r #6@ #tag", G1Text.clean("#1@ #cmd@r #6@ #tag"))
        // Hidden characters must not join a command together again.
        assertEquals("# 1@", G1Text.clean("#\u200b1@"))
        assertEquals("a b c", G1Text.clean("a\u00a0b\tc\uD83D\uDE00"))
        assertEquals("5 min", G1Text.label("5 min\u2192", 23).decodeToString())
    }

    @Test
    fun linesBreakAtSpacesAndKnowWhereTheyBegin() {
        val words = List(80) { "word$it" }
        val text = words.joinToString(" ")
        val lines = G1Layout.lines(text)
        assertEquals(words, lines.flatMap { it.text.split(' ') })
        assertTrue(lines.all { text.startsWith(it.text, it.start) })
        val pages = G1Layout.pages(text)
        assertTrue(pages.dropLast(1).all { p -> p.count { it == '\n' } == G1Layout.LINES })
        assertEquals(lines.map { it.text }, pages.flatMap { it.trimEnd('\n').split('\n') })
    }

    @Test
    fun aPageStaysUnderTheSizeThatCrashesTheFirmware() {
        val pages = G1Layout.pages("ж".repeat(39).let { w -> List(20) { w }.joinToString(" ") })
        assertTrue(pages.all { it.encodeToByteArray().size <= G1Layout.MAX_TEXT })
    }

    @Test
    fun emptyTextIsOnePage() = assertEquals(listOf(" "), G1Layout.pages("\n"))
}
