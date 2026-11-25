package net.prototux.dotlens.desktop

import net.prototux.dotlens.core.device.Hand
import net.prototux.dotlens.core.device.InputSource
import net.prototux.dotlens.core.device.ShortcutAction
import net.prototux.dotlens.core.device.ShortcutPattern
import net.prototux.dotlens.device.g2.input.ShortcutPlan
import net.prototux.dotlens.ui.glasses.ShortcutMatrix
import net.prototux.dotlens.ui.glasses.ShortcutSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** What the Glasses screen's matrix sends is a list the G2 driver can express (:ui cannot see :device:g2). */
class ShortcutMatrixPlanTest {
    private fun slot(source: InputSource) = ShortcutSlot(source, ShortcutPattern.LongPress)

    @Test
    fun everyMatrixTheScreenCanBuildIsAcceptedByTheG2Plan() {
        val empty = ShortcutMatrix.from(emptyList())
        val matrices = listOf(
            empty,
            empty.copy(dominantHand = Hand.Left),
            empty.with(slot(InputSource.Ring), ShortcutAction.Menu),
            empty.with(slot(InputSource.LeftTouchpad), ShortcutAction.EvenAi).with(slot(InputSource.RightTouchpad), ShortcutAction.Translate),
            empty.with(slot(InputSource.LeftTouchpad), ShortcutAction.QuickNote).with(slot(InputSource.Ring), ShortcutAction.Terminal),
        )
        matrices.forEach { m -> assertNotNull(ShortcutPlan.of(m.toConfigs()), "rejected: ${m.toConfigs()}") }
        assertEquals(Hand.Left, ShortcutPlan.of(matrices[1].toConfigs())?.dominantHand)
    }
}
