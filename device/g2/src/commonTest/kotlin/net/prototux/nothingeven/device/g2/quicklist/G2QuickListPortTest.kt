package net.prototux.nothingeven.device.g2.quicklist

import g2.quicklist.QuicklistDataPackage
import g2.quicklist.QuicklistEvent
import g2.quicklist.QuicklistItem
import g2.quicklist.QuicklistMultItems
import g2.quicklist.eQuicklistCommandId
import g2.quicklist.eQuicklistDataType
import g2.quicklist.eQuicklistEvent
import g2.quicklist.eQuicklistTsType
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.device.g2.FakeTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class G2QuickListPortTest {
    private val rows = (1..7).map { QuickListEntry(uid = it * 10, title = "task $it", done = it == 3) }

    private fun FakeTransport.packages() = sent.map { QuicklistDataPackage.ADAPTER.decode(it.payload) }

    @Test
    fun theListGoesOutAsOneFullUpdateWithNulTerminatedTitles() = runTest {
        val t = FakeTransport()
        val p = G2QuickListPort(t, 1.seconds)
        assertEquals(PortResult.Ok, p.show(rows + (8..30).map { QuickListEntry(it * 10, "more $it", false) }))
        val multi = t.packages().single().multItems!!
        assertEquals(eQuicklistDataType.FULL_UPDATE, multi.dataType)
        assertEquals(20, multi.totalCount)
        assertEquals((0 until 20).toList(), multi.items.map { it.index })
        assertEquals("task 1\u0000", multi.items[0].title.utf8())
        assertEquals(1, multi.items[2].isCompleted)
        assertEquals(eQuicklistTsType.TIME, multi.items[0].tsType)
        assertEquals(12, t.sent.single().request.sid)
    }

    @Test
    fun titlesAreCutOnACodepointBoundary() {
        val title = QuickListMessages.title("é".repeat(150))
        assertEquals(201, title.size, "200 B of two-byte characters, then the NUL")
        assertEquals("é".repeat(100) + "\u0000", title.utf8())
        assertEquals(200, QuickListMessages.title("a" + "é".repeat(150)).size)
    }

    @Test
    fun ticksFromTheRightLensBecomeTicksAndEchoesDoNot() = runTest {
        val p = G2QuickListPort(FakeTransport(), 1.seconds)
        backgroundScope.launch { p.run() }
        p.show(rows)
        val tick = async { p.ticks.first() }
        runCurrent()
        fun batch(vararg items: QuicklistItem) = QuicklistDataPackage(
            commandId = eQuicklistCommandId.MULT_ITEMS,
            multItems = QuicklistMultItems(dataType = eQuicklistDataType.MODIFY, items = items.toList()),
        )
        // Left-lens copy and an unchanged row (task 3 is already done) are ignored.
        p.onInbound(Lens.Left, true, batch(QuicklistItem(uid = 10, isCompleted = 1)))
        p.onInbound(Lens.Right, true, batch(QuicklistItem(uid = 30, isCompleted = 1), QuicklistItem(uid = 20, isCompleted = 1)))
        runCurrent()
        assertEquals(QuickListTick(20, true), tick.await())
        // The port now shows task 2 as done: the change() of a rename keeps that.
        assertEquals(PortResult.Ok, p.change(rows[1].copy(title = "renamed", done = true)))
    }

    @Test
    fun aPagingRequestIsAnsweredWithTheSliceAroundThePivot() = runTest {
        val t = FakeTransport()
        val p = G2QuickListPort(t, 1.seconds)
        backgroundScope.launch { p.run() }
        p.show(rows)
        p.onInbound(Lens.Right, true, QuicklistDataPackage(commandId = eQuicklistCommandId.EVENT, event = QuicklistEvent(eQuicklistEvent.UPDATE_DATA_DOWN, uid = 50)))
        runCurrent()
        val answer = t.packages().last().multItems!!
        assertEquals(eQuicklistDataType.ADD, answer.dataType)
        assertEquals(listOf(30, 40, 50, 60, 70), answer.items.map { it.uid })
        assertEquals(listOf(2, 3, 4, 5, 6), answer.items.map { it.index })
    }

    @Test
    fun changingARowThatIsNotShownIsRefused() = runTest {
        val p = G2QuickListPort(FakeTransport(), 1.seconds)
        assertIs<PortResult.Rejected>(p.change(QuickListEntry(99, "x", false)))
    }
}
