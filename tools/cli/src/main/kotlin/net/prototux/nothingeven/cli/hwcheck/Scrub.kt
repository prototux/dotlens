package net.prototux.nothingeven.cli.hwcheck

/**
 * Makes report text safe to share: Bluetooth addresses keep only their last two bytes (enough to tell the left
 * lens from the right one, not enough to identify the device), and the `_YYYYYY` MAC tail in a G2 lens name
 * (`Even G2_32_L_D4DE80`) is masked the same way. The report holds no secrets to start with (this check reads
 * none), so nothing else is masked.
 */
object Scrub {
    // Hex lookarounds, not \b: BlueZ object paths write `dev_E8_9D_...`, where `_` counts as a word character.
    private val ADDRESS = Regex("""(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:_-]){4}([0-9A-Fa-f]{2}[:_-][0-9A-Fa-f]{2})(?![0-9A-Fa-f])""")
    private val LENS_TAIL = Regex("""(G2_[^_\s]+_[LR]_)[0-9A-Fa-f]{2}([0-9A-Fa-f]{4})\b""")

    fun text(text: String): String = text
        .replace(ADDRESS) { "XX:XX:XX:XX:" + it.groupValues[1].replace('_', ':').replace('-', ':').uppercase() }
        .replace(LENS_TAIL) { it.groupValues[1] + "XX" + it.groupValues[2].uppercase() }
}
