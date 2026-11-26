package net.prototux.dotlens.cli

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `dotlens sim-demo` end to end against the simulated G2 (real time, about 12 s: the reconnect waits out the
 * engine's 10 s recovery rate limit). Its notification step needs the demo app on the glasses' allow list (D57).
 */
class SimDemoTest {
    @Test
    fun everyStepHasItsEffectOnTheSimulatedGlasses() {
        assertEquals(0, SimDemo(verbose = false).run())
    }
}
