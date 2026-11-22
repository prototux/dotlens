package net.prototux.nothingeven.cli.protosync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** What `ne proto-sync` needs to know about the app file and the checkout before running the Python tools. */
object AppPackage {
    private val VERSION_NAME = Regex(""""version_name"\s*:\s*"([^"]+)"""")

    /**
     * The `version_name` of an APKPure-style xapk (its manifest.json), or null for a plain apk, whose version
     * sits in the binary AndroidManifest.xml (pass `--version` then).
     *
     * @throws IOException when [file] is not a readable zip
     */
    fun xapkVersion(file: Path): String? = try {
        ZipFile(file.toFile()).use { zip ->
            val entry = zip.getEntry("manifest.json") ?: return null
            val text = zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
            VERSION_NAME.find(text)?.groupValues?.get(1)
        }
    } catch (e: ZipException) {
        throw IOException("$file is not an xapk or apk (${e.message})", e)
    }

    /** The NothingEven checkout at or above [start]: the first directory holding tools/re/delta_report.py. */
    fun findRepo(start: Path): Path? =
        generateSequence(start.toAbsolutePath().normalize()) { it.parent }.firstOrNull(::isRepo)

    /** True when [dir] holds the proto-sync tools and proto/g2. */
    fun isRepo(dir: Path): Boolean =
        Files.isRegularFile(dir.resolve(DELTA_REPORT)) && Files.isDirectory(dir.resolve("proto/g2"))

    const val EXTRACT = "tools/re/extract_new.sh"
    const val DELTA_REPORT = "tools/re/delta_report.py"
    const val SNAPSHOTS = "tools/re/snapshots"
}
