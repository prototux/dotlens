package net.prototux.nothingeven.ui.home

import net.prototux.nothingeven.core.device.Lens

/** Battery and per-lens wording for Home, kept pure so it is tested without Compose. */
object BatteryText {
    /** Shown in place of a level the device has not reported; screen readers get [spoken] instead. */
    const val NONE = "—"

    fun figure(level: Int?): String = level?.let { "$it %" } ?: NONE

    /** "Ring battery 85 percent" rather than "85 %"; "not reported yet" rather than a dash. */
    fun spoken(device: String, level: Int?): String =
        "$device battery " + (level?.let { "$it percent" } ?: "not reported yet")

    fun lensName(lens: Lens): String = when (lens) {
        Lens.Left -> "Left lens"
        Lens.Right -> "Right lens"
    }

    /** One lens on its own line: "Left lens: 90 %, connected" or "Right lens: battery not reported yet, connecting". */
    fun lens(l: LensUi): String {
        val battery = l.battery?.let { "$it %" } ?: "battery not reported yet"
        return "${lensName(l.lens)}: $battery, ${l.connection.label.lowercase()}"
    }

    /** Charging and the case, or null when neither is reported. */
    fun extras(charging: Boolean?, inCase: Boolean?, caseBattery: Int?): String? = buildList {
        if (charging == true) add("Charging")
        if (inCase == true) add("In the case" + (caseBattery?.let { ", case battery $it %" } ?: ""))
    }.joinToString(" · ").ifEmpty { null }
}
