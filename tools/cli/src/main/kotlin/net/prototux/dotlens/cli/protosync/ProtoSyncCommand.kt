package net.prototux.dotlens.cli.protosync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Runs one external tool with the terminal attached and returns its exit status. The seam the tests replace;
 * [ProcessRunner] is the real one.
 */
fun interface Runner {
    /** @throws IOException when the program cannot be started (not installed, not executable) */
    fun run(command: List<String>, dir: Path): Int
}

/** Starts the command in [dir] with inherited stdin/stdout/stderr, so blutter's progress stays visible. */
object ProcessRunner : Runner {
    override fun run(command: List<String>, dir: Path): Int =
        ProcessBuilder(command).directory(dir.toFile()).inheritIO().start().waitFor()
}

/**
 * `dotlens proto-sync`: turns an Even app release into a schema snapshot and a delta report against proto/g2.
 *
 * The work is done by the Python and shell tools in tools/re (docs/PROTO-SYNC.md); this command finds the
 * checkout, works out the app version, and runs them in order:
 *
 * 1. `tools/re/extract_new.sh <version> <app> [work]` — requirements, libapp.so hash, blutter (memory-capped),
 *    `tools/re/snapshots/<version>/`; skipped when the input is already a snapshot directory;
 * 2. `tools/re/delta_report.py <snapshot>` — `DELTA.md` and, when proto/g2 differs, `proto-g2.patch` for a human
 *    to review. Nothing in proto/g2 is changed.
 *
 * Exit status: 0 proto/g2 matches the app (or `--check` passed), 1 it differs (report and patch written),
 * 2 bad arguments, a missing requirement or a failed step.
 */
class ProtoSyncCommand(
    private val args: ProtoSyncArgs,
    private val runner: Runner = ProcessRunner,
    private val cwd: Path = Paths.get("").toAbsolutePath(),
) {
    fun run(): Int {
        val repo = when {
            args.repo == null -> AppPackage.findRepo(cwd) ?: return fail("run this inside the DotLens checkout, or pass --repo <dir>")
            AppPackage.isRepo(cwd.resolve(args.repo)) -> cwd.resolve(args.repo).normalize()
            else -> return fail("${args.repo} is not a DotLens checkout (no ${AppPackage.DELTA_REPORT} or proto/g2)")
        }
        val input = cwd.resolve(args.input).normalize()
        if (!Files.exists(input)) return fail("$input does not exist")
        if (Files.isDirectory(input)) {
            if (args.check) return fail("--check needs an app file, not a snapshot directory")
            return report(repo, input, args.version)
        }
        val version = args.version ?: readVersion(input) ?: return 2

        val extract = listOf("bash", repo.resolve(AppPackage.EXTRACT).toString()) +
            listOfNotNull("--check".takeIf { args.check }) +
            listOf(version, input.toString()) + listOfNotNull(args.work?.let { cwd.resolve(it).toString() })
        println("dotlens proto-sync: extracting Even app $version from ${input.fileName} (blutter can take several minutes)")
        val code = start(extract, repo) ?: return 2
        if (code != 0) return fail("extraction failed (exit $code); its messages are above")
        if (args.check) return 0
        return report(repo, repo.resolve(AppPackage.SNAPSHOTS).resolve(version), version)
    }

    private fun report(repo: Path, snapshot: Path, version: String?): Int {
        val command = listOf("python3", repo.resolve(AppPackage.DELTA_REPORT).toString(), snapshot.toString()) +
            args.previous?.let { listOf("--previous", if (it == "none") it else cwd.resolve(it).toString()) }.orEmpty() +
            version?.let { listOf("--version", it) }.orEmpty()
        val code = start(command, repo) ?: return 2
        when (code) {
            0 -> println("dotlens proto-sync: proto/g2 matches this app; read DELTA.md for the app's other changes")
            1 -> println("dotlens proto-sync: proto/g2 differs; review DELTA.md and proto-g2.patch in $snapshot before applying")
            else -> return fail("delta report failed (exit $code); its messages are above")
        }
        return code
    }

    /** The xapk's version (checked against [ProtoSyncArgs.isVersion]); null after a message when there is none. */
    private fun readVersion(input: Path): String? {
        val version = try {
            AppPackage.xapkVersion(input)
        } catch (e: IOException) {
            fail(e.message ?: "cannot read $input")
            return null
        }
        return when {
            version == null -> null.also {
                fail("cannot tell the app version of $input: pass --version X.Y.Z (a plain apk keeps it in its binary manifest)")
            }
            !ProtoSyncArgs.isVersion(version) -> null.also { fail("app version '$version' is not like 2.4.1; pass --version X.Y.Z") }
            else -> version
        }
    }

    /** Runs [command]; null (after a message) when the program cannot be started. */
    private fun start(command: List<String>, dir: Path): Int? = try {
        runner.run(command, dir)
    } catch (e: IOException) {
        fail("cannot run ${command.first()}: ${e.message} (proto-sync needs bash and python3, see docs/PROTO-SYNC.md)")
        null
    }

    private fun fail(why: String): Int {
        System.err.println("dotlens proto-sync: $why")
        return 2
    }
}
