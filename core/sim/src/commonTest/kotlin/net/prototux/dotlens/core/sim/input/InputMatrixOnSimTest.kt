package net.prototux.nothingeven.core.sim.input

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.device.TextPort
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.GlassesView
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.input.CellSetting
import net.prototux.nothingeven.device.g2.input.G2Gestures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The shortcut matrix end to end: config -> :device:g2 encoding -> sim firmware -> what the firmware runs, and
 * the input it forwards back through the real driver. The sim decodes the settings by hand (I13), so a mapping
 * mistake on either side fails here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InputMatrixOnSimTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver)

    private suspend fun TestScope.connected(): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        return Rig(world, glasses, driver)
    }

    /** What the firmware does in a cell nobody configured. */
    private fun default(source: InputSource, pattern: ShortcutPattern) =
        FirmwareGestures.action(GlassesView(), source, pattern, InputContext.Dashboard)

    @Test
    fun everyPatternOnEverySourceRunsWhatWasConfiguredOrKeepsTheFirmwareDefault() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(SettingsPort))
        val input = GlassesInput(r.world, r.glasses)
        for (cell in G2Gestures.cells) {
            for (action in ShortcutAction.entries) {
                val what = "${cell.source} ${cell.pattern} = $action"
                val result = port.apply(SettingChange.Shortcuts(listOf(ShortcutConfig(cell.source, cell.pattern, action, Hand.Left))))
                val runs = input.action(cell.source, cell.pattern)
                when {
                    !cell.accepts(action) -> {
                        assertEquals(PortResult.Unsupported, result, what)
                        assertEquals(default(cell.source, cell.pattern), runs, "$what: the firmware keeps its own action")
                    }
                    cell.setting == CellSetting.LongPressShortcut -> {
                        assertEquals(PortResult.Ok, result, what)
                        val expected = if (action == ShortcutAction.None) FirmwareGestures.DEFAULT_LONG_PRESS else action
                        assertEquals(FirmwareAction.Opens(expected), runs, what)
                    }
                    else -> {
                        assertEquals(PortResult.Ok, result, what)
                        assertEquals(default(cell.source, cell.pattern), runs, what)
                    }
                }
            }
        }
        assertEquals(0, r.glasses.view.value.dominantHand?.hand, "left, sent with every accepted matrix")
    }

    @Test
    fun aFullMatrixSetsOneTouchpadAndTheRingTheOtherTouchpadKeepsItsDefault() = runTest {
        val r = connected()
        val matrix = G2Gestures.cells.map { c ->
            val action = when {
                c.pattern != ShortcutPattern.LongPress -> ShortcutAction.None
                c.source == InputSource.RightTouchpad -> ShortcutAction.Teleprompt
                c.source == InputSource.Ring -> ShortcutAction.QuickList
                else -> ShortcutAction.None
            }
            ShortcutConfig(c.source, c.pattern, action, Hand.Right)
        }
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(SettingsPort)).apply(SettingChange.Shortcuts(matrix)))
        val input = GlassesInput(r.world, r.glasses)
        assertEquals(FirmwareAction.Opens(ShortcutAction.Teleprompt), input.action(InputSource.RightTouchpad, ShortcutPattern.LongPress))
        assertEquals(FirmwareAction.Opens(FirmwareGestures.DEFAULT_LONG_PRESS), input.action(InputSource.LeftTouchpad, ShortcutPattern.LongPress))
        assertEquals(FirmwareAction.Opens(ShortcutAction.QuickList), input.action(InputSource.Ring, ShortcutPattern.LongPress))
        // "Ring: During features" is not customisable, and the ring shortcut stays off while the display is off.
        assertEquals(FirmwareAction.FeatureControl, input.action(InputSource.Ring, ShortcutPattern.LongPress, InputContext.Feature))
        assertEquals(FirmwareAction.NoAction, input.action(InputSource.Ring, ShortcutPattern.LongPress, InputContext.DisplayOff))
        assertEquals(FirmwareAction.FeatureMenu, input.action(InputSource.Ring, ShortcutPattern.TapThenLongPress, InputContext.Feature))
        assertEquals(1, r.glasses.view.value.dominantHand?.hand)
    }

    @Test
    fun onAHubPageOnlyTheStockForwardedPatternsReachThePhone() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(TextPort)).show("page"))
        val input = GlassesInput(r.world, r.glasses)
        val expected = G2Gestures.cells.filterNot { it.configureOnly }
        val events = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            r.driver.events.filter { it is ForwardedInput }.take(expected.size).toList()
        }
        for (cell in G2Gestures.cells) {
            val result = input.gesture(cell.source, cell.pattern, InputContext.HubPage)
            assertEquals(!cell.configureOnly, result.forwarded.isNotEmpty(), "${cell.source} ${cell.pattern}: $result")
            delay(GESTURE_GAP)
        }
        val tapsAndDoubles = expected.map { if (it.pattern == ShortcutPattern.SingleTap) ForwardedInput.Click else ForwardedInput.DoubleClick }
        assertEquals(tapsAndDoubles, withTimeout(STEP) { events.await() })
    }

    @Test
    fun customFirmwareHoldsDecodeAsTheirOwnCodesNeverAsATap() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(TextPort)).show("page"))
        val input = GlassesInput(r.world, r.glasses, customFirmware = true)
        val events = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            r.driver.events.filter { it is ForwardedInput }.take(3).toList()
        }
        input.gesture(InputSource.Ring, ShortcutPattern.LongPress, InputContext.HubPage)
        delay(GESTURE_GAP)
        input.gesture(InputSource.LeftTouchpad, ShortcutPattern.TapThenLongPress, InputContext.HubPage)
        val got = withTimeout(STEP) { events.await() }
        assertEquals(listOf<GlassesEvent>(ForwardedInput.Other(9), ForwardedInput.Other(10), ForwardedInput.Other(11)), got)
    }

    @Test
    fun evenAiTriggersReachTheDriver() = runTest {
        val r = connected()
        val input = GlassesInput(r.world, r.glasses)
        val triggers = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            r.driver.events.filter { it is AiTrigger }.take(4).toList()
        }
        val longPress = input.gesture(InputSource.Ring, ShortcutPattern.LongPress)
        assertTrue(longPress.aiTriggered, "the default long press opens Even AI")
        assertTrue(input.releaseLongPress(long = true))
        assertTrue(input.sayHeyEven())
        assertTrue(input.openEvenAiFromMenu())
        val kinds = withTimeout(STEP) { triggers.await() }.map { (it as AiTrigger).kind }
        assertEquals(listOf(AiTrigger.Kind.LongPress, AiTrigger.Kind.LongLongPress, AiTrigger.Kind.WakeUp, AiTrigger.Kind.Menu), kinds)
    }

    @Test
    fun takingTheGlassesOffAndPuttingThemOnIsReported() = runTest {
        val r = connected()
        val wear = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            r.driver.events.filter { it is GlassesEvent.Wear }.take(2).toList()
        }
        assertTrue(r.glasses.setWorn(false))
        assertTrue(r.glasses.setWorn(true))
        assertEquals(listOf(GlassesEvent.Wear(false), GlassesEvent.Wear(true)), withTimeout(STEP) { wear.await() })
    }

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Instant.fromEpochSeconds(1_700_000_000),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        val STEP = 60.seconds

        /** Past the driver's 250 ms duplicate window (both lenses can report one gesture). */
        val GESTURE_GAP = 300.milliseconds

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
