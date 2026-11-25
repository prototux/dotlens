package net.prototux.dotlens.cli.hwcheck

import java.nio.file.Path
import java.nio.file.Paths
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The command line of `dotlens hwcheck`. */
data class HwCheckOptions(
    /** How long the link is held after the first pushes (PLAN H1 asks for 60 min; 10 is the quick check). */
    val hold: Duration = 10.minutes,
    /** How long a scan looks for the glasses when no saved pairing is used. */
    val scan: Duration = 20.seconds,
    /** Ignore the desktop app's saved pairing and scan. */
    val rescan: Boolean = false,
    /** BlueZ adapter name (`hci1`); null: the default adapter. */
    val adapter: String? = null,
    /** Report file; null: `hwcheck-<UTC stamp>.json` in the working directory. */
    val out: Path? = null,
    val verbose: Boolean = false,
    /** How long both lenses may take to become ready. Not on the command line. */
    val connectTimeout: Duration = 90.seconds,
    /** How often the hold prints a status line. Not on the command line. */
    val statusEvery: Duration = 30.seconds,
) {
    companion object {
        const val USAGE = """usage: dotlens hwcheck [--hold <minutes>] [--scan <seconds>] [--rescan] [--adapter <hciN>] [--out <file>] [-v]
  --hold <minutes>   how long to hold the link (default 10, 1-600)
  --scan <seconds>   how long to look for the glasses (default 20, 5-120)
  --rescan           scan even when the desktop app has saved a pairing
  --adapter <hciN>   the Bluetooth adapter to use (default: BlueZ's default)
  --out <file>       where to write the report (default: hwcheck-<time>.json here)
  -v                 print the driver log"""

        private val HOLD_MINUTES = 1..600
        private val SCAN_SECONDS = 5..120

        /** Null when an argument is unknown, a value is missing or out of range. */
        fun parse(args: List<String>): HwCheckOptions? {
            var o = HwCheckOptions()
            var i = 0
            while (i < args.size) {
                val arg = args[i]
                val value = args.getOrNull(i + 1)
                o = when (arg) {
                    "--hold" -> o.copy(hold = value?.toIntOrNull()?.takeIf { it in HOLD_MINUTES }?.minutes ?: return null)
                    "--scan" -> o.copy(scan = value?.toIntOrNull()?.takeIf { it in SCAN_SECONDS }?.seconds ?: return null)
                    "--adapter" -> o.copy(adapter = value?.takeIf { ADAPTER.matches(it) } ?: return null)
                    "--out" -> o.copy(out = value?.takeIf { it.isNotBlank() && !it.startsWith("-") }?.let { Paths.get(it) } ?: return null)
                    "--rescan" -> o.copy(rescan = true)
                    "-v", "--verbose" -> o.copy(verbose = true)
                    else -> return null
                }
                i += if (arg in WITH_VALUE) 2 else 1
            }
            return o
        }

        private val WITH_VALUE = setOf("--hold", "--scan", "--adapter", "--out")
        private val ADAPTER = Regex("hci[0-9]{1,2}")
    }
}
