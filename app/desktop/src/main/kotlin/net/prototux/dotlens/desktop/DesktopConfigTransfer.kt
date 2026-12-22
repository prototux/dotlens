package net.prototux.dotlens.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.BundleImport
import net.prototux.dotlens.core.data.config.ConfigBundle
import net.prototux.dotlens.core.data.config.ConfigStore
import net.prototux.dotlens.core.data.db.AppDatabase
import net.prototux.dotlens.platform.desktop.ui.files.FileFilter
import net.prototux.dotlens.platform.desktop.ui.files.FilePicker
import net.prototux.dotlens.platform.desktop.ui.files.FilePickerException
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.live.ConfigTransfer

/**
 * Export and import of the D5 bundle (config.toml + database dump, never stored secrets) through the desktop's
 * file chooser; the Settings screen and the File menu both use it. An import keeps this device's security keys
 * (Even cloud, cleartext hosts, offline, real flashing) and says so, and lists the servers the file added.
 */
internal class DesktopConfigTransfer(
    private val picker: FilePicker,
    private val store: ConfigStore,
    private val database: AppDatabase?,
    /** D53: deletes the stored secrets of the providers the import repointed and says which ([ImportedSecrets.drop]). */
    private val dropRepointed: (suspend (before: AppConfig, after: AppConfig) -> String)? = null,
    /** Where a copy of this device's settings and rows goes before an import replaces them; null (tests): no copy. */
    private val backups: Path? = null,
    private val today: () -> LocalDate = LocalDate::now,
) : ConfigTransfer {
    override suspend fun export(): Outcome {
        val target = try {
            picker.saveFile("Export DotLens config", "dotlens-config-${today()}.zip", BUNDLE)
        } catch (e: FilePickerException) {
            return noChooser("Export", e)
        } ?: return CANCELLED
        return try {
            ConfigBundle.export(target, store.config.value, database)
            Outcome.Ok("Saved to $target. $EXPORT_NOTE")
        } catch (e: IOException) {
            Outcome.Failed("Export failed: ${e.message ?: e::class.simpleName}")
        }
    }

    override suspend fun import(): Outcome {
        val source = try {
            picker.openFiles("Import DotLens config", BUNDLE).firstOrNull()
        } catch (e: FilePickerException) {
            return noChooser("Import", e)
        } ?: return CANCELLED
        val copy = try {
            backup()
        } catch (e: IOException) {
            return Outcome.Failed("Not imported, nothing changed: no copy of the current settings could be saved (${e.message ?: e::class.simpleName})")
        }
        return when (val r = ConfigBundle.import(source, store, database)) {
            is BundleImport.Refused -> Outcome.Failed("Not imported, nothing changed: ${r.reason}")
            is BundleImport.Imported -> {
                val dropped = r.previous?.let { before -> dropRepointed?.invoke(before, r.config) }.orEmpty()
                Outcome.Ok(listOf(importedText(source.fileName.toString(), r), dropped, copy?.let { "What was here before is in $it." }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" "))
            }
        }
    }

    /** An import replaces every setting and row; the copy is an ordinary bundle, imported the same way. */
    private suspend fun backup(): Path? {
        val dir = backups ?: return null
        val target = withContext(Dispatchers.IO) {
            Files.createDirectories(dir)
            generateSequence(1) { it + 1 }.map { dir.resolve("before-import-${today()}-$it.zip") }.first { Files.notExists(it) }
        }
        ConfigBundle.export(target, store.config.value, database)
        return target
    }

    private fun noChooser(what: String, e: FilePickerException) = Outcome.Failed("$what: no file chooser (${e.message})")

    companion object {
        val BUNDLE = FileFilter("DotLens config bundle", listOf("zip"))

        /** The user closed the chooser: not a failure, and nothing to tell (the File menu shows no notice for it). */
        val CANCELLED = Outcome.Ok("Cancelled; nothing was changed")

        fun importedText(name: String, r: BundleImport.Imported): String = buildString {
            append("Imported $name")
            append(if (r.databaseRestored) " with its history and lists." else " (settings only, no database in it).")
            val (applied, kept) = r.security.partition { it.applied }
            if (kept.isNotEmpty()) {
                append(" Kept this device's security settings: ")
                append(kept.joinToString("; ") { "${it.key} stays ${it.current} (the file has ${it.bundled})" })
                append(". Change them in Settings if you want the file's values.")
            }
            if (applied.isNotEmpty()) {
                append(" New servers from the file: ")
                append(applied.joinToString("; ") { "${it.key}: ${it.bundled} (was ${it.current})" })
                append(". A provider whose server changed does not keep the keys and passwords stored on this device.")
            }
        }

        /** What the export holds besides settings and history (release review: private links are not masked). */
        const val EXPORT_NOTE = "API keys, passwords and private calendar and feed links are not in it; enter them " +
            "again on the other device. Server addresses are: share the file only with yourself."
    }
}
