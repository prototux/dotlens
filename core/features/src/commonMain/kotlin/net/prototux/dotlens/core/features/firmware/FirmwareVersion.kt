package net.prototux.nothingeven.core.features.firmware

/**
 * A dotted numeric firmware version. The G2 reports one string per lens, and on every capture so far the two
 * differ only in the last part ("2.2.2.202" / "2.2.2.208", `G2_BLE_PROTOCOL.md` §10), so lenses and packages are
 * compared by [release], the first three parts. That the fourth part is a per-lens build number is inferred.
 */
data class FirmwareVersion(val parts: List<Int>) {
    val release: List<Int> get() = (parts + List(RELEASE_PARTS) { 0 }).take(RELEASE_PARTS)

    /** Negative when this release is older than [other]'s. */
    fun compareRelease(other: FirmwareVersion): Int =
        release.zip(other.release).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a.compareTo(b) } ?: 0

    override fun toString(): String = parts.joinToString(".")

    companion object {
        private const val RELEASE_PARTS = 3
        private const val MAX_PARTS = 6

        /** Null for anything but 1 to 6 dot-separated non-negative numbers. */
        fun parse(text: String?): FirmwareVersion? {
            val pieces = text?.trim()?.split('.')?.takeIf { it.size in 1..MAX_PARTS } ?: return null
            return FirmwareVersion(pieces.map { p -> p.toIntOrNull()?.takeIf { it >= 0 } ?: return null })
        }
    }
}
