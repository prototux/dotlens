package net.prototux.nothingeven.desktop

import net.prototux.nothingeven.ui.graph.BackendMode

/** Command line of the desktop app. */
internal data class DesktopOptions(
    val mode: BackendMode = BackendMode.Bluetooth,
    /** Also print the driver log to stdout. */
    val verbose: Boolean = false,
    val help: Boolean = false,
) {
    companion object {
        const val USAGE = """Usage: nothingeven [--sim] [--verbose]
  --sim      run against the built-in G2 + R1 simulator instead of BlueZ (already paired)
  --verbose  print the driver log to stdout
  --help     show this text"""

        /** Null when an argument is unknown. */
        fun parse(args: Array<String>): DesktopOptions? = args.fold(DesktopOptions()) { o, arg ->
            when (arg) {
                "--sim" -> o.copy(mode = BackendMode.Simulator)
                "--verbose", "-v" -> o.copy(verbose = true)
                "--help", "-h" -> o.copy(help = true)
                else -> return null
            }
        }
    }
}
