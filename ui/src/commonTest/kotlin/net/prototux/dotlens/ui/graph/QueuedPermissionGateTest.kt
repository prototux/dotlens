package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class QueuedPermissionGateTest {
    private val mic = "android.permission.RECORD_AUDIO"
    private val location = "android.permission.ACCESS_FINE_LOCATION"

    /** A system prompt that stays up until [answer] completes, and counts how many were up at once. */
    private class PromptGate(ids: List<String>) : PermissionGate {
        override val items = MutableStateFlow(ids.map { PermissionTexts.item(it, granted = false) })
        val answer = CompletableDeferred<Unit>()
        var showing = 0
        var mostAtOnce = 0
        val prompts = mutableListOf<String>()

        override suspend fun request(id: String): Outcome {
            prompts += id
            showing++
            mostAtOnce = maxOf(mostAtOnce, showing)
            answer.await()
            showing--
            items.update { list -> list.map { if (it.id == id) it.copy(granted = true) else it } }
            return Outcome.Ok()
        }

        override suspend fun refresh() = Unit
    }

    @Test
    fun requestsWaitForThePromptOnScreenAndAGrantedOneIsNotAskedAgain() = runTest {
        val platform = PromptGate(listOf(mic, location))
        val gate = QueuedPermissionGate(platform)
        val first = async { gate.request(mic) }
        val second = async { gate.request(location) }
        val again = async { gate.request(mic) }
        runCurrent()
        assertEquals(listOf(mic), platform.prompts, "one prompt at a time")
        platform.answer.complete(Unit)
        runCurrent()
        assertEquals(listOf(mic, location), platform.prompts, "the microphone was granted meanwhile: not asked twice")
        assertEquals(1, platform.mostAtOnce)
        assertEquals(Outcome.Ok(), first.await())
        assertEquals(Outcome.Ok(), second.await())
        assertEquals(Outcome.Ok("Already allowed"), again.await())
    }

    @Test
    fun aPlatformWithoutASettingsPageSaysSo() = runTest {
        val gate = QueuedPermissionGate(PromptGate(listOf(mic)))
        assertEquals(true, gate.openSettings(mic) is Outcome.Unsupported)
    }
}
