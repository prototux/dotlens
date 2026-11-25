package net.prototux.nothingeven.device.g2.input

import g2.g2_setting.ShortcutApplicationType
import g2.g2_setting.Shortcut_Glasses_Target
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShortcutPlanTest {
    private fun cfg(source: InputSource, pattern: ShortcutPattern, action: ShortcutAction, hand: Hand = Hand.Right) =
        ShortcutConfig(source, pattern, action, hand)

    /** What the UI sends: every cell, unset ones as None. */
    private fun fullMatrix(vararg set: ShortcutConfig): List<ShortcutConfig> =
        G2Gestures.cells.map { c -> set.firstOrNull { it.source == c.source && it.pattern == c.pattern } ?: cfg(c.source, c.pattern, ShortcutAction.None) }

    @Test
    fun everyPatternOnEverySourceHasOneCell() {
        assertEquals(InputSource.entries.size * ShortcutPattern.entries.size, G2Gestures.cells.size)
        assertEquals(G2Gestures.cells.size, G2Gestures.cells.map { it.source to it.pattern }.toSet().size)
    }

    @Test
    fun onlyTapsAreForwardedByStockFirmwareTheRestIsConfigureOnly() {
        val forwarded = G2Gestures.cells.filterNot { it.configureOnly }.map { it.pattern }.toSet()
        assertEquals(setOf(ShortcutPattern.SingleTap, ShortcutPattern.DoubleTap), forwarded)
        for (p in listOf(ShortcutPattern.TripleTap, ShortcutPattern.TapThenLongPress)) {
            assertTrue(InputSource.entries.all { G2Gestures.cell(it, p).forwarding == Forwarding.None }, "$p")
        }
        assertEquals(Forwarding.Unverified, G2Gestures.cell(InputSource.Ring, ShortcutPattern.LongPress).forwarding)
    }

    @Test
    fun onlyLongPressIsConfigurablePressHoldBelongsToItsSide() {
        val configurable = G2Gestures.cells.filter { it.setting == CellSetting.LongPressShortcut }.map { it.pattern }.toSet()
        assertEquals(setOf(ShortcutPattern.LongPress), configurable)
        assertEquals(CellSetting.Fixed, G2Gestures.cell(InputSource.LeftTouchpad, ShortcutPattern.PressHoldLeft).setting)
        assertEquals(CellSetting.NotApplicable, G2Gestures.cell(InputSource.RightTouchpad, ShortcutPattern.PressHoldLeft).setting)
        assertEquals(CellSetting.NotApplicable, G2Gestures.cell(InputSource.Ring, ShortcutPattern.PressHoldRight).setting)
    }

    @Test
    fun aFullMatrixWithOneShortcutPerSideIsExpressed() {
        val plan = assertNotNull(
            ShortcutPlan.of(
                fullMatrix(
                    cfg(InputSource.RightTouchpad, ShortcutPattern.LongPress, ShortcutAction.Teleprompt),
                    cfg(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.QuickNote),
                ),
            ),
        )
        assertEquals(Shortcut_Glasses_Target.SHORTCUT_GLASSES_RIGHT, plan.setting.glasses!!.target)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_TELEPROMPT, plan.setting.glasses!!.application)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_QUICK_NOTE, plan.setting.ring!!.application)
        assertEquals(Hand.Right, plan.dominantHand)
    }

    @Test
    fun theFirmwareDefaultIsAcceptedInEveryCell() {
        for (c in G2Gestures.cells) {
            assertNotNull(ShortcutPlan.of(listOf(cfg(c.source, c.pattern, ShortcutAction.None))), "${c.source} ${c.pattern}")
        }
        val reset = assertNotNull(ShortcutPlan.of(fullMatrix()))
        assertEquals(Shortcut_Glasses_Target.SHORTCUT_GLASSES_NONE, reset.setting.glasses!!.target)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_NONE, reset.setting.ring!!.application)
    }

    @Test
    fun whatTheFirmwareCannotExpressIsNamed() {
        fun problem(vararg c: ShortcutConfig) = assertNotNull(ShortcutPlan.problem(c.toList()))
        assertTrue("fixed" in problem(cfg(InputSource.Ring, ShortcutPattern.TapThenLongPress, ShortcutAction.EvenAi)))
        assertTrue("fixed" in problem(cfg(InputSource.Ring, ShortcutPattern.PressHoldLeft, ShortcutAction.Menu)))
        assertTrue(
            "one touchpad" in problem(
                cfg(InputSource.LeftTouchpad, ShortcutPattern.LongPress, ShortcutAction.Menu),
                cfg(InputSource.RightTouchpad, ShortcutPattern.LongPress, ShortcutAction.EvenAi),
            ),
        )
        assertTrue(
            "twice" in problem(
                cfg(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.Menu),
                cfg(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.Menu),
            ),
        )
        assertTrue(
            "dominant hand" in problem(
                cfg(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.Menu, Hand.Left),
                cfg(InputSource.LeftTouchpad, ShortcutPattern.SingleTap, ShortcutAction.None, Hand.Right),
            ),
        )
        assertNull(ShortcutPlan.of(listOf(cfg(InputSource.Ring, ShortcutPattern.DoubleTap, ShortcutAction.Menu))))
    }
}
