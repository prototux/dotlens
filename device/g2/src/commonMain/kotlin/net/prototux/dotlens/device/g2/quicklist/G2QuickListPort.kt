package net.prototux.nothingeven.device.g2.quicklist

import g2.quicklist.QuicklistDataPackage
import g2.quicklist.QuicklistItem
import g2.quicklist.eQuicklistCommandId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.time.Duration

/**
 * [QuickListPort] on the G2 (SID 12, v1 `PROTOCOL_NATIVE.md` §8; ported from evenapp v1
 * `python/eveng2/native/quicklist.py`). The glasses echo each push with its magic. Their notifies are ticks
 * (`MULT_ITEMS` with the toggled rows, or `ITEM`) and paging requests (`EVENT` UPDATE_DATA_UP/DOWN with a pivot
 * uid), which the port answers itself from the shown list. There is no start, exit or heartbeat. Only the
 * right lens's notifies count, as for Even AI; that the left lens stays silent is unverified on hardware.
 * [run] must run while the driver runs.
 */
class G2QuickListPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
) : QuickListPort {
    override val capacity: Int = QuickListMessages.MAX_ITEMS

    private val lock = Mutex()
    private val inbound = Channel<QuicklistDataPackage>(INBOUND_BUFFER)
    private val tickFlow = MutableSharedFlow<QuickListTick>(extraBufferCapacity = TICK_BUFFER)
    override val ticks: Flow<QuickListTick> = tickFlow.asSharedFlow()

    // Guarded by [lock].
    private var shown: List<QuickListEntry> = emptyList()

    fun onInbound(lens: Lens, notify: Boolean, p: QuicklistDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("quicklist: inbound queue full, frame dropped")
    }

    suspend fun run() {
        for (p in inbound) handle(p)
    }

    override suspend fun show(entries: List<QuickListEntry>): PortResult = lock.withLock {
        val rows = entries.take(capacity)
        val r = send { QuickListMessages.full(it, rows) }
        if (r == PortResult.Ok) shown = rows
        r
    }

    override suspend fun change(entry: QuickListEntry): PortResult = lock.withLock {
        val index = shown.indexOfFirst { it.uid == entry.uid }
        if (index < 0) return@withLock PortResult.Rejected(null, "quicklist: uid ${entry.uid} is not on the glasses")
        val r = send { QuickListMessages.item(it, entry, index) }
        if (r == PortResult.Ok) shown = shown.toMutableList().also { it[index] = entry }
        r
    }

    private suspend fun handle(p: QuicklistDataPackage) {
        when (p.commandId) {
            eQuicklistCommandId.MULT_ITEMS -> p.multItems?.items.orEmpty().forEach { ticked(it) }
            eQuicklistCommandId.ITEM -> p.item?.let { ticked(it) }
            eQuicklistCommandId.EVENT -> p.event?.let { page(it.uid) }
            else -> log("quicklist: notify ${p.commandId} ignored")
        }
    }

    /** A row whose completion differs from what we showed is a tick; the same state again is an echo. */
    private suspend fun ticked(item: QuicklistItem) {
        val done = item.isCompleted != 0
        val changed = lock.withLock {
            val index = shown.indexOfFirst { it.uid == item.uid }
            if (index < 0) {
                log("quicklist: tick for unknown uid ${item.uid}")
                return@withLock false
            }
            if (shown[index].done == done) return@withLock false
            shown = shown.toMutableList().also { it[index] = it[index].copy(done = done) }
            true
        }
        if (changed) tickFlow.emit(QuickListTick(item.uid, done))
    }

    /** The slice around [pivot], as the official app's `quicklistPageSlice()` (v1 QuickList.on_packet). */
    private suspend fun page(pivot: Int): Unit = lock.withLock {
        val i = shown.indexOfFirst { it.uid == pivot }
        if (i < 0) return@withLock log("quicklist: page request around unknown uid $pivot")
        val from = maxOf(0, i - QuickListMessages.PAGE / 2)
        val rows = shown.subList(from, minOf(shown.size, from + QuickListMessages.PAGE))
        val r = send { QuickListMessages.slice(it, rows, from) }
        if (r != PortResult.Ok) log("quicklist: page answer $r")
    }

    private suspend fun send(build: (Int) -> ByteArray): PortResult =
        transport.send(G2Request(QuickListMessages.SID, timeout = timeout, purpose = FramePurpose.Content, build = build)).toPortResult()

    private companion object {
        const val INBOUND_BUFFER = 64
        const val TICK_BUFFER = 64
    }
}
