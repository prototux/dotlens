package net.prototux.nothingeven.core.sim.transcribe

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranscribePort
import net.prototux.nothingeven.core.device.TranscribeRequest
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import net.prototux.nothingeven.core.sim.translate.AppState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TranscribeOnSimTest {
    @Test
    fun captionsReachTheGlassesAndTheWearerClosesTheApp() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TranscribePort))
        assertEquals(PortResult.Ok, port.open())
        port.caption("good", final = false)
        assertEquals("good", r.glasses.transcribe.view.value.partial)
        port.caption("good morning", final = true)
        assertEquals(listOf("good morning"), r.glasses.transcribe.view.value.lines)

        val closed = async { port.requests.first() }
        runCurrent()
        assertTrue(r.glasses.transcribe.close())
        assertEquals(TranscribeRequest.Closed, withTimeout(STEP) { closed.await() })
        assertEquals(AppState.Closed, r.glasses.transcribe.view.value.state)
        assertIs<PortResult.Rejected>(port.caption("later", final = true))
    }

    @Test
    fun firmwareWithoutTranscribeLeavesTheOpenUnanswered() = runTest {
        val r = connected()
        r.glasses.transcribe.setSupported(false)
        assertIs<PortResult.Rejected>(assertNotNull(r.driver.port(TranscribePort)).open())
        assertEquals(AppState.Closed, r.glasses.transcribe.view.value.state)
    }
}
