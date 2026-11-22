package net.prototux.nothingeven.device.g2.evenai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplyChunksTest {
    private fun bytes(s: String) = s.encodeToByteArray().size

    @Test
    fun aShortAnswerIsOnePacket() {
        assertEquals(listOf("It is 3 pm."), ReplyChunks.split("It is 3 pm."))
        assertEquals(emptyList(), ReplyChunks.split("").filter { it.isNotEmpty() })
    }

    @Test
    fun aLongAnswerSplitsOnSentencesUnderTheLimitAndConcatenatesBack() {
        val text = (1..40).joinToString(" ") { "Sentence number $it is here." }
        val pieces = ReplyChunks.split(text)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { bytes(it) <= ReplyChunks.MAX_BYTES }, pieces.map { bytes(it) }.toString())
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.dropLast(1).all { it.endsWith(".") }, "each piece ends on a sentence")
    }

    @Test
    fun multiByteCharactersAreNeverCut() {
        val text = "é".repeat(300) + "😀".repeat(200)
        val pieces = ReplyChunks.split(text, 64)
        assertTrue(pieces.all { bytes(it) <= 64 })
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
    }

    @Test
    fun truncateKeepsWholeCharacters() {
        assertEquals("ab", ReplyChunks.truncate("abé", 3))
        assertEquals("abé", ReplyChunks.truncate("abé", 4))
    }

    @Test
    fun anEditKeepsTheCommonPrefix() {
        assertEquals(6 to "there", G2EvenAiPort.edit("Hello world", "Hello there"))
        assertEquals(0 to "Bye", G2EvenAiPort.edit("Hello", "Bye"))
        // A surrogate pair is never split: the edit starts before it.
        assertEquals(1 to "😁", G2EvenAiPort.edit("a😀", "a😁"))
    }
}
