package net.prototux.nothingeven.core.link

import kotlin.jvm.JvmInline

/** One radio link of a device, named by the driver (for the G2: "L", "R"; the ring has its own engine). */
@JvmInline
value class LinkId(val name: String) {
    override fun toString(): String = name
}

/** Allocated by the driver, unique per engine; reported back in [LinkOutput.FrameDone]. */
@JvmInline
value class FrameToken(val value: Long)

/** Device-specific names the engine passes through untouched; the driver maps them to frames. */
@JvmInline
value class HeartbeatKind(val name: String)

@JvmInline
value class ProbeKind(val name: String)

@JvmInline
value class ReviveStep(val name: String)

/**
 * Hub mode: a phone-drawn (EvenHub) page is up. Native mode: only firmware-native apps run.
 * Heartbeat, probe and revive differ between the two (PLAN §2.2 fixes 12, 15, 17).
 */
enum class LinkMode { Native, Hub }
