package net.prototux.nothingeven.core.features

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class FeatureHostTest {
    private class Probe(
        override val requires: Set<PortKey<*>> = emptySet(),
        private val failFirst: Boolean = false,
    ) : Feature {
        override val id = FeatureId("probe")
        override val settings = SettingsSchema(
            listOf(Feature.enabledField(default = true), SettingField("level", SettingType.Integer, "Level", range = 0.0..9.0)),
        )
        var runs = 0
        var cancels = 0

        override suspend fun run(ctx: FeatureContext) {
            runs++
            if (failFirst && runs == 1) error("boom")
            try {
                awaitCancellation()
            } finally {
                cancels++
            }
        }
    }

    private val id = FeatureId("probe")

    @Test
    fun featuresStartWhenThePrimaryLensIsReadyAndRestartAfterItsRevive() = runTest {
        val probe = Probe()
        val h = Harness(this, emptyMap(), probe)
        h.start()
        h.driver.links(LinkState.Ready, LinkState.Reviving)
        testScheduler.runCurrent()
        assertEquals(0, probe.runs)
        assertEquals(FeatureState.Waiting, h.host.states.value[id])

        h.ready()
        assertEquals(1, probe.runs)
        assertEquals(FeatureState.Running, h.host.states.value[id])

        // A watchdog probe keeps writes flowing: no restart.
        h.driver.links(LinkState.Ready, LinkState.Probing)
        testScheduler.runCurrent()
        assertEquals(1, probe.runs)

        h.reconnect()
        assertEquals(1, probe.cancels)
        assertEquals(2, probe.runs)
    }

    @Test
    fun aLeftLensReconnectRestartsNothing() = runTest {
        // Hardware test 1: every left revive relaunched all 14 features and re-pushed the right lens's state (I110).
        val probe = Probe()
        val h = Harness(this, emptyMap(), probe)
        h.start()
        h.driver.links(LinkState.Connecting, LinkState.Ready)
        testScheduler.runCurrent()
        assertEquals(1, probe.runs, "the primary lens alone starts the features")
        for (left in listOf(LinkState.Probing, LinkState.Recovering, LinkState.Connecting, LinkState.Reviving, LinkState.Ready)) {
            h.driver.links(left, LinkState.Ready)
            testScheduler.runCurrent()
        }
        assertEquals(1, probe.runs)
        assertEquals(0, probe.cancels)
        assertEquals(FeatureState.Running, h.host.states.value[id])
    }

    @Test
    fun aFirmwareUpdatePausesEveryFeatureAndTheyStartAgainAfter() = runTest {
        val probe = Probe()
        val h = Harness(this, emptyMap(), probe)
        h.start()
        h.ready()
        assertEquals(1, probe.runs)

        h.paused.value = true
        testScheduler.runCurrent()
        assertEquals(1, probe.cancels, "stopped while firmware is written")
        assertEquals(FeatureState.Paused, h.host.states.value[id])

        // The glasses restart at the end of an update: still nothing runs until the pause ends.
        h.reconnect()
        assertEquals(1, probe.runs)

        h.paused.value = false
        testScheduler.runCurrent()
        assertEquals(2, probe.runs)
        assertEquals(FeatureState.Running, h.host.states.value[id])
    }

    @Test
    fun aFeatureWithoutItsPortIsUnsupported() = runTest {
        val probe = Probe(requires = setOf(MenuPort))
        val h = Harness(this, emptyMap(), probe)
        h.start()
        h.ready()
        assertEquals(0, probe.runs)
        assertEquals(FeatureState.Unsupported(setOf(MenuPort)), h.host.states.value[id])
    }

    @Test
    fun theEnabledFlagAndValidSettingsGateTheFeature() = runTest {
        val probe = Probe()
        val h = Harness(this, emptyMap(), probe)
        h.config[id] = mapOf("level" to SettingValue.Integer(42))
        h.start()
        h.ready()
        assertIs<FeatureState.Misconfigured>(h.host.states.value[id])

        h.config[id] = mapOf(Feature.ENABLED to SettingValue.Flag(false))
        testScheduler.runCurrent()
        assertEquals(FeatureState.Disabled, h.host.states.value[id])
        assertEquals(0, probe.runs)

        h.config[id] = mapOf(Feature.ENABLED to SettingValue.Flag(true))
        testScheduler.runCurrent()
        assertEquals(1, probe.runs)

        // A later invalid edit keeps the feature running on the last valid settings.
        h.config[id] = mapOf("level" to SettingValue.Integer(42))
        testScheduler.runCurrent()
        assertEquals(FeatureState.Running, h.host.states.value[id])
        assertEquals(1, probe.runs)
    }

    @Test
    fun aFailingFeatureIsRestartedAfterTheDelay() = runTest {
        val probe = Probe(failFirst = true)
        val h = Harness(this, emptyMap(), probe)
        h.start()
        h.ready()
        assertEquals(FeatureState.Failed("boom"), h.host.states.value[id])

        testScheduler.advanceTimeBy(29.seconds)
        assertEquals(1, probe.runs)
        testScheduler.advanceTimeBy(2.seconds)
        assertEquals(2, probe.runs)
        assertEquals(FeatureState.Running, h.host.states.value[id])
    }

    @Test
    fun theRegistryRejectsDuplicatesAndFeaturesWithoutAnEnabledFlag() {
        assertFailsWith<IllegalArgumentException> { FeatureRegistry(listOf(Probe(), Probe())) }
        val noFlag = object : Feature {
            override val id = FeatureId("x")
            override val requires = emptySet<PortKey<*>>()
            override val settings = SettingsSchema.Empty
            override suspend fun run(ctx: FeatureContext) = Unit
        }
        assertFailsWith<IllegalArgumentException> { FeatureRegistry(listOf(noFlag)) }
        assertEquals(5, FeatureRegistry.builtIn().features.size)
    }
}
