package net.prototux.dotlens.core.data.config

import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.data.db.AppDatabase
import net.prototux.dotlens.core.data.writeAtomically

/** What an import did; on anything but [Imported] nothing was changed. */
sealed interface BundleImport {
    /** [security]: the security keys the bundle set differently (applied or kept) and the servers it added; show them. */
    data class Imported(
        val config: AppConfig,
        val databaseRestored: Boolean,
        val security: List<SecurityDiff> = emptyList(),
        /** This device's config just before the import, for the caller's D53 check of repointed providers. */
        val previous: AppConfig? = null,
    ) : BundleImport
    data class Refused(val reason: String) : BundleImport
}

/**
 * The export/import bundle (decision D5): a zip of [CONFIG_ENTRY] (the TOML) and [DATABASE_ENTRY] (the
 * database dump, absent when no database is given). Stored secrets are never in it: API keys, tokens and passwords
 * stay in the SecretStore of the device they were entered on, and so do the private calendar (ICS) and feed links
 * since D55. Every other config value is, as typed. The unknown-frame log is not in it (D23).
 */
object ConfigBundle {
    const val CONFIG_ENTRY = "config.toml"
    const val DATABASE_ENTRY = "database.sql"

    /** Entries above these sizes are refused (a zip bomb must not exhaust memory). */
    const val MAX_CONFIG_BYTES = 1L shl 20
    const val MAX_DATABASE_BYTES = 64L shl 20

    /**
     * Writes the bundle to [target], replacing it atomically. Throws [IOException]. The private calendar and feed
     * links are left out like the other secrets (D55: [PrivateLinks]); the other device needs them entered again.
     */
    suspend fun export(target: Path, config: AppConfig, database: AppDatabase?) {
        val shared = PrivateLinks.strip(config)
        val dump = database?.let { db -> StringBuilder().also { db.dump(it) }.toString() }
        withContext(Dispatchers.IO) {
            writeAtomically(target) { out ->
                val zip = ZipOutputStream(out)
                zip.putNextEntry(ZipEntry(CONFIG_ENTRY))
                zip.write(ConfigToml.encode(shared).encodeToByteArray())
                zip.closeEntry()
                if (dump != null) {
                    zip.putNextEntry(ZipEntry(DATABASE_ENTRY))
                    OutputStreamWriter(zip, Charsets.UTF_8).let { w -> w.write(dump); w.flush() }
                    zip.closeEntry()
                }
                zip.finish()
            }
        }
    }

    /**
     * Reads [source] and checks the config (migrating an older schema) and the dump before changing anything,
     * then restores the database (one transaction) and saves the config. The imported file replaces every
     * section except the security keys ([ImportSecurity]): those keep this device's values unless
     * [replaceSecurity] (the user opted in after seeing [BundleImport.Imported.security]; P4 review: a bundle
     * silently turned Even's cloud on or allowed cleartext hosts). The servers the bundle adds are applied and
     * listed in [BundleImport.Imported.security] too.
     */
    suspend fun import(source: Path, configs: ConfigStore, database: AppDatabase?, replaceSecurity: Boolean = false): BundleImport {
        val entries = try {
            withContext(Dispatchers.IO) { readEntries(source) }
        } catch (e: IOException) {
            return BundleImport.Refused("$source: ${e.message ?: e::class.simpleName}")
        }
        val toml = entries[CONFIG_ENTRY] ?: return BundleImport.Refused("$source has no $CONFIG_ENTRY")
        val config = when (val decoded = ConfigToml.decode(toml)) {
            is ConfigDecode.Ok -> decoded.config
            is ConfigDecode.Failed -> return BundleImport.Refused("$CONFIG_ENTRY: ${decoded.problem.message}")
        }
        val dump = entries[DATABASE_ENTRY]
        // The rows as they are now, to go back to when the config then cannot be saved.
        var before: String? = null
        val restored = if (dump != null && database != null) {
            before = StringBuilder().also { database.dump(it) }.toString()
            try {
                database.restore(dump)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // DumpException, or the SQLite error of a row that breaks a constraint; the transaction rolled back.
                return BundleImport.Refused("$DATABASE_ENTRY: ${e.message ?: e::class.simpleName}")
            }
            true
        } else {
            false
        }
        var security = emptyList<SecurityDiff>()
        var previous: AppConfig? = null
        val update = configs.update { current ->
            previous = current
            security = ImportSecurity.diffs(current, config, replaceSecurity)
            ImportSecurity.merge(current, config, replaceSecurity)
        }
        val refused = when (val saved = update) {
            is ConfigUpdate.Saved -> return BundleImport.Imported(saved.config, restored, security, previous)
            is ConfigUpdate.Invalid -> "$CONFIG_ENTRY: ${saved.problems.joinToString("; ")}"
            is ConfigUpdate.WriteFailed -> saved.message
        }
        before?.let { database?.restore(it) }
        return BundleImport.Refused(refused)
    }

    private fun readEntries(source: Path): Map<String, String> {
        val out = mutableMapOf<String, String>()
        try {
            ZipInputStream(Files.newInputStream(source)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val limit = when (entry.name) {
                        CONFIG_ENTRY -> MAX_CONFIG_BYTES
                        DATABASE_ENTRY -> MAX_DATABASE_BYTES
                        else -> continue
                    }
                    out[entry.name] = readCapped(zip, limit, entry.name).decodeToString()
                }
            }
        } catch (e: ZipException) {
            throw IOException("not a zip file (${e.message})", e)
        }
        return out
    }

    private fun readCapped(input: InputStream, limit: Long, name: String): ByteArray {
        val bytes = input.readNBytes((limit + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (bytes.size > limit) throw IOException("$name is larger than $limit bytes")
        return bytes
    }
}
