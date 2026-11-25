package net.prototux.dotlens.cli.protosync

import java.nio.file.Path
import java.nio.file.Paths

/**
 * Arguments of `dotlens proto-sync`.
 *
 * @property input an `.xapk`/`.apk` to extract, or an existing snapshot directory to report on only
 * @property version app version; read from an xapk's manifest.json when null
 * @property work blutter work directory (extract_new.sh's default when null); must not be on tmpfs
 * @property previous snapshot to compare UI strings and hosts with; "none" skips; delta_report.py picks when null
 * @property repo DotLens checkout holding tools/re; found from the working directory when null
 * @property check only check requirements and the libapp.so hash (extract_new.sh --check)
 */
data class ProtoSyncArgs(
    val input: Path,
    val version: String? = null,
    val work: Path? = null,
    val previous: String? = null,
    val repo: Path? = null,
    val check: Boolean = false,
) {
    companion object {
        const val USAGE = "usage: dotlens proto-sync <app.xapk|app.apk|snapshot-dir> [--version X.Y.Z] [--work <dir>] " +
            "[--previous <snapshot-dir>|none] [--repo <dir>] [--check]"

        private val VALUED = setOf("--version", "--work", "--previous", "--repo")
        private val VERSION = Regex("""\d+(\.\d+)+""")

        /** Parses the words after `proto-sync`; null when they do not fit [USAGE]. */
        fun parse(args: List<String>): ProtoSyncArgs? {
            val options = mutableMapOf<String, String>()
            val positional = mutableListOf<String>()
            var check = false
            var i = 0
            while (i < args.size) {
                val a = args[i]
                when {
                    a in VALUED -> options[a] = args.getOrNull(++i)?.takeUnless { it.startsWith("--") } ?: return null
                    a == "--check" -> check = true
                    a.startsWith("-") -> return null
                    else -> positional += a
                }
                i++
            }
            val version = options["--version"]
            if (positional.size != 1 || (version != null && !isVersion(version))) return null
            return ProtoSyncArgs(
                input = Paths.get(positional.single()),
                version = version,
                work = options["--work"]?.let(Paths::get),
                previous = options["--previous"],
                repo = options["--repo"]?.let(Paths::get),
                check = check,
            )
        }

        /** True for versions like 2.4.1 (what tools/re/VERSIONS and the snapshot directories use). */
        fun isVersion(text: String): Boolean = VERSION.matches(text)
    }
}
