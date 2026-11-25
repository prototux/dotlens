package net.prototux.nothingeven.core.data.config

import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.writeAtomically

/**
 * [ConfigStore] on a `config.toml`. A file that cannot be used ([loadProblem]) is never overwritten: the
 * first [update] renames it to `config.toml.unused-<epoch ms>` first.
 */
class FileConfigStore private constructor(
    private val file: Path,
    initial: AppConfig,
    override val loadProblem: ConfigProblem?,
    private val clock: Clock,
) : ConfigStore {
    private val state = MutableStateFlow(initial)
    private val mutex = Mutex()
    private var keepAside = loadProblem != null

    override val config: StateFlow<AppConfig> = state.asStateFlow()

    override suspend fun update(transform: (AppConfig) -> AppConfig): ConfigUpdate = mutex.withLock {
        val next = transform(state.value)
        val problems = next.problems()
        if (problems.isNotEmpty()) return@withLock ConfigUpdate.Invalid(problems)
        try {
            withContext(Dispatchers.IO) {
                if (keepAside) moveAside()
                writeAtomically(file, ConfigToml.encode(next).encodeToByteArray())
            }
        } catch (e: IOException) {
            return@withLock ConfigUpdate.WriteFailed("${file}: ${e.message ?: e::class.simpleName}")
        }
        keepAside = false
        state.value = next
        ConfigUpdate.Saved(next)
    }

    private fun moveAside() {
        if (Files.exists(file)) Files.move(file, file.resolveSibling("${file.fileName}.unused-${clock.now().toEpochMilliseconds()}"))
    }

    companion object {
        /** Reads [file] (absent or blank: defaults). Never throws; a problem is reported in [loadProblem]. */
        suspend fun open(file: Path, clock: Clock = Clock.System): FileConfigStore {
            val decoded = withContext(Dispatchers.IO) {
                try {
                    ConfigToml.decode(Files.readAllBytes(file).decodeToString())
                } catch (e: NoSuchFileException) {
                    ConfigDecode.Ok(AppConfig())
                } catch (e: IOException) {
                    ConfigDecode.Failed(ConfigProblem.Io("${file}: ${e.message ?: e::class.simpleName}"))
                }
            }
            return when (decoded) {
                is ConfigDecode.Ok -> FileConfigStore(file, decoded.config, null, clock)
                is ConfigDecode.Failed -> FileConfigStore(file, AppConfig(), decoded.problem, clock)
            }
        }
    }
}
