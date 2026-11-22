package net.prototux.nothingeven.core.features.teleprompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScriptFollowerTest {
    private val script = "Good morning everyone. Today we talk about the glasses, and how they follow your voice."

    @Test
    fun theRatioIsDifflibs() {
        // difflib.SequenceMatcher(None, "abcd", "bcda").ratio() == 0.75; ("axb", "bxa") == 1/3
        assertEquals(0.75, ScriptFollower.ratio(listOf("a", "b", "c", "d"), listOf("b", "c", "d", "a")))
        assertEquals(1.0 / 3, ScriptFollower.ratio(listOf("a", "x", "b"), listOf("b", "x", "a")), 1e-9)
        assertEquals(1.0, ScriptFollower.ratio(emptyList(), emptyList()))
    }

    @Test
    fun thePositionFollowsTheLastWordSpoken() {
        val f = ScriptFollower(script)
        assertEquals(script.indexOf("morning"), f.heard("Good"))
        // The heard words start before the position; the speaker is at "about", not one word past it (v1 was).
        assertEquals(script.indexOf("about"), f.heard("good morning everyone today we talk"))
        assertEquals(script.indexOf("how"), f.heard("about the glasses and"))
    }

    @Test
    fun speechThatDoesNotMatchOrRepeatsMovesNothing() {
        val f = ScriptFollower(script)
        assertNull(f.heard("completely unrelated chatter here"))
        assertNull(f.heard("   "))
        f.heard("good morning everyone")
        // Repeating the start: the window begins at the position, so nothing behind it matches.
        assertNull(f.heard("good morning"))
        assertEquals(script.indexOf("Today"), f.position)
    }

    @Test
    fun aScrollMovesTheFollowerBothWays() {
        val f = ScriptFollower(script)
        f.jumpTo(script.indexOf("follow"))
        assertEquals(script.indexOf("follow"), f.position)
        assertEquals(script.length, f.heard("follow your voice"))
        f.jumpTo(0)
        assertEquals(script.indexOf("morning"), f.heard("good"))
        f.jumpTo(script.length + 10)
        assertEquals(script.length, f.position)
    }

    @Test
    fun onlyTheWindowAheadIsSearched() {
        val far = (1..200).joinToString(" ") { "w$it" } + " target phrase here"
        val f = ScriptFollower(far)
        assertNull(f.heard("target phrase here"))
        f.jumpTo(far.indexOf("w150"))
        assertEquals(far.length, f.heard("target phrase here"))
    }
}
