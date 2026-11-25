package net.prototux.nothingeven.core.data.config

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore

/**
 * D55: a [ConfigStore] whose file never holds the private calendar and feed links ([PrivateLinks]); they are kept in
 * [secrets] under [SecretKeys.PRIVATE_LINKS] and merged into [config], so the rest of the app reads and edits them
 * as before. Wrap the file store once and pass this one everywhere (the only writer of the file).
 *
 * [open] reads the links and moves the ones still in the file to the store (the migration; an import of an older
 * export goes the same way through [update]). When the store cannot be read (a desktop passphrase declined) or
 * written, nothing is lost: the links stay in the file as before D55 and [problem] says why, until a later start.
 */
class PrivateLinkStore private constructor(
    private val file: ConfigStore,
    private val secrets: SecretStore,
    private val log: (String) -> Unit,
) : ConfigStore {
    private val lock = Mutex()
    private val state = MutableStateFlow(file.config.value)

    /** What the secret store holds; null while it could not be read (the file keeps the links then). */
    private var stored: PrivateLinks? = null

    override val config: StateFlow<AppConfig> = state.asStateFlow()
    override val loadProblem: ConfigProblem? get() = file.loadProblem

    @Volatile
    var problem: String? = null
        private set

    private suspend fun load() = lock.withLock {
        val held = try {
            secrets.read(SecretKeys.PRIVATE_LINKS)?.let { text ->
                PrivateLinks.decode(text) ?: PrivateLinks().also { log("config: the stored private links are not readable; starting from the file's") }
            } ?: PrivateLinks()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = "Private calendar and feed links stay in config.toml for now: the secret store cannot be read (${e.message ?: e::class.simpleName})"
            log("config: $problem")
            state.value = file.config.value
            return@withLock
        }
        val inFile = PrivateLinks.of(file.config.value)
        val merged = held.union(inFile)
        if (!inFile.isEmpty()) {
            if (!write(merged)) {
                state.value = merged.into(file.config.value)
                return@withLock
            }
            when (val r = file.update(PrivateLinks::strip)) {
                is ConfigUpdate.Saved -> log("config: ${inFile.all().size} private calendar and feed links moved to the secret store (D55)")
                else -> log("config: the links are in the secret store, but config.toml could not be rewritten yet: $r")
            }
        }
        stored = merged
        state.value = merged.into(file.config.value)
    }

    override suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate = lock.withLock {
        val next = transform(state.value)
        val problems = next.problems()
        if (problems.isNotEmpty()) return@withLock ConfigUpdate.Invalid(problems)
        val links = PrivateLinks.of(next)
        val known = stored
        // The store is unreadable, or refuses the new links: keep them in the file, as before D55.
        val keepInFile = known == null || (links != known && !write(links))
        val saved = file.update { if (keepInFile) next else PrivateLinks.strip(next) }
        if (saved is ConfigUpdate.Saved) {
            if (!keepInFile) stored = links
            state.value = links.into(saved.config)
            return@withLock ConfigUpdate.Saved(state.value)
        }
        saved
    }

    private suspend fun write(links: PrivateLinks): Boolean = try {
        if (links.isEmpty()) secrets.delete(SecretKeys.PRIVATE_LINKS) else secrets.put(SecretKeys.PRIVATE_LINKS, links.encode())
        problem = null
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        problem = "Private calendar and feed links stay in config.toml: the secret store refused them (${e.message ?: e::class.simpleName})"
        log("config: $problem")
        false
    }

    companion object {
        /** Wraps [file] and reads the links (moving any left in the file); call once at start, before any update. */
        suspend fun open(file: ConfigStore, secrets: SecretStore, log: (String) -> Unit = {}): PrivateLinkStore =
            PrivateLinkStore(file, secrets, log).also { it.load() }
    }
}
