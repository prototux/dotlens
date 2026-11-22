package net.prototux.nothingeven.core.features.quicklist

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class QuickListFeatureTest {
    private fun setUp(scope: kotlinx.coroutines.test.TestScope, backend: FakeTaskBackend): Triple<Harness, FakeQuickListPort, QuickListFeature> {
        val port = FakeQuickListPort()
        val feature = QuickListFeature(QuickListDeps { backend })
        return Triple(Harness(scope, mapOf(QuickListPort to port), feature), port, feature)
    }

    @Test
    fun theBackEndIsPushedOpenTasksFirstAndATickIsWrittenBack() = runTest {
        val backend = FakeTaskBackend("milk", "eggs", "bread")
        backend.edit("id0") { it.copy(done = true) }
        val (h, port, _) = setUp(this, backend)
        h.start()
        h.ready()
        assertEquals(listOf("eggs", "bread", "milk"), port.shows.single().map { it.title })
        val eggs = port.shows.single().first { it.title == "eggs" }
        assertEquals(UidMap.hash("id1"), eggs.uid)

        port.ticks.emit(QuickListTick(eggs.uid, true))
        testScheduler.runCurrent()
        assertTrue(backend.tasks.first { it.id == "id1" }.done)
        assertEquals(1, port.shows.size, "the glasses already show the tick")
    }

    @Test
    fun aTickOnATaskChangedElsewhereLosesAndTheGlassesGetTheStoredCopy() = runTest {
        val backend = FakeTaskBackend("milk")
        val (h, port, _) = setUp(this, backend)
        h.start()
        h.ready()
        backend.edit("id0") { it.copy(title = "oat milk") }
        port.ticks.emit(QuickListTick(UidMap.hash("id0"), true))
        testScheduler.runCurrent()
        assertEquals(false, backend.tasks.single().done)
        assertEquals("oat milk", port.shows.last().single().title)
        assertEquals(false, port.shows.last().single().done)
        assertTrue(h.logs.any { "wins" in it })
    }

    @Test
    fun tasksAddedWithoutGlassesReachThemOnTheNextConnect() = runTest {
        val backend = FakeTaskBackend()
        val (h, port, feature) = setUp(this, backend)
        assertEquals(1, assertIs<ProviderResult.Ok<Int>>(feature.addTitles(listOf("call Alex", "  "))).value)
        h.start()
        h.ready()
        assertEquals(listOf("call Alex"), port.shows.single().map { it.title })
        feature.add(listOf(net.prototux.nothingeven.core.features.conversate.ActionItem("buy stamps")), "Conversation 1")
        testScheduler.runCurrent()
        assertEquals(listOf("call Alex", "buy stamps"), port.shows.last().map { it.title })
    }

    @Test
    fun changesMadeElsewhereArriveWithThePollAndUnchangedListsAreNotPushedAgain() = runTest {
        val backend = FakeTaskBackend("milk")
        val (h, port, _) = setUp(this, backend)
        h.start()
        h.ready()
        testScheduler.advanceTimeBy(301.seconds)
        assertEquals(1, port.shows.size)
        backend.add("eggs")
        testScheduler.advanceTimeBy(301.seconds)
        assertEquals(listOf("milk", "eggs"), port.shows.last().map { it.title })
    }

    @Test
    fun theEvenAiToolsTickByTheGlassesUid() = runTest {
        val backend = FakeTaskBackend("milk")
        val (_, _, feature) = setUp(this, backend)
        val item = feature.tasks.tasks().single()
        assertEquals(UidMap.hash("id0").toLong(), item.id)
        feature.tasks.setDone(item.id, true)
        assertTrue(backend.tasks.single().done)
    }
}
