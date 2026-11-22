package net.prototux.nothingeven.device.g2.ring

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import net.prototux.nothingeven.device.g2.protocol.R1Gatt

/**
 * The ring's command channel on one connection: fragments requests out, reassembles answers and pushes in.
 * Only the read-only requests of evenapp v1 `ring.py` (`_ask_ring`) are sent. [ask] and [open] run on one
 * coroutine; [feed] on the connection's event loop.
 */
internal class R1Session(
    private val link: GattLink,
    @kotlin.concurrent.Volatile var mtu: Int,
    private val log: (String) -> Unit,
    private val onFrame: suspend (RingFrame) -> Unit,
) {
    private val assembler = RingAssembler()
    private val framesIn = MutableStateFlow(0)
    private var seq = 0

    /**
     * Sends pairAuth, which opens the command session (`RING.md`), and waits for any frame from the ring.
     * False when nothing comes back: another app holds the ring's session (`RING.md` "One central at a time").
     */
    suspend fun open(timeout: Duration): Boolean {
        val before = framesIn.value
        if (ask(RingFrame.MODULE_SYSTEM, RingFrame.CMD_PAIR_AUTH) != WriteStatus.Ok) return false
        return withTimeoutOrNull(timeout) { framesIn.first { it > before } } != null
    }

    /**
     * Device status, device info and the daily record of every [RingHealth.METRICS], paced as v1 did. The
     * answers arrive through [feed]. systemTime (which v1 also sent, without data) is left out: `RING.md` says
     * it hands the ring the time, a write whose layout is unknown.
     */
    suspend fun sync() {
        for (command in SYSTEM_QUERIES) {
            ask(RingFrame.MODULE_SYSTEM, command)
            delay(REQUEST_GAP)
        }
        for (metric in RingHealth.METRICS) {
            ask(RingFrame.MODULE_HEALTH, metric, RingHealth.HEALTH_SUB_DAILY)
            delay(REQUEST_GAP)
        }
    }

    suspend fun feed(fragment: ByteArray) {
        when (val a = assembler.feed(fragment)) {
            RingAssembly.Pending -> {}
            is RingAssembly.Corrupt -> log("R1: dropped fragment: ${a.reason}")
            is RingAssembly.Complete -> {
                if (!a.batchOk) log("R1: batch id is not the CRC-32C of its ${a.frame.size} B frame")
                when (val p = RingFrame.parse(a.frame)) {
                    is RingFrame.Parsed.NotRing -> log("R1: ${p.reason}")
                    is RingFrame.Parsed.Frame -> {
                        // Any answer proves the session is ours, even one we cannot decode.
                        framesIn.update { it + 1 }
                        if (p.crcOk) onFrame(p.frame) else log("R1: inner CRC bad in ${p.frame}")
                    }
                }
            }
        }
    }

    private suspend fun ask(module: Int, command: Int, sub: Int = 0): WriteStatus {
        seq = seq % MAX_SEQ + 1
        val frame = RingFrame(module, command, sub, seq = seq).encode()
        for (fragment in RingFragments.split(frame, chunk())) {
            val status = link.write(R1Gatt.COMMAND_WRITE, fragment, WriteMode.WithoutResponse)
            if (status != WriteStatus.Ok) {
                log("R1: write of module $module command $command failed: $status")
                return status
            }
        }
        return WriteStatus.Ok
    }

    private fun chunk(): Int = (mtu - ATT_OVERHEAD - RingFragments.HEADER_LEN).coerceIn(1, RingFragments.DEFAULT_CHUNK)

    private companion object {
        val SYSTEM_QUERIES = listOf(RingFrame.CMD_DEVICE_STATUS, RingFrame.CMD_DEVICE_INFO)

        /** v1 `ring.py` paced its requests 200 ms apart; whether the ring needs it is unverified on hardware. */
        val REQUEST_GAP = 200.milliseconds

        const val ATT_OVERHEAD = 3
        const val MAX_SEQ = 0xFFFF
    }
}
