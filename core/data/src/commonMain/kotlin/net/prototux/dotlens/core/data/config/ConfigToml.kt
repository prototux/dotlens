package net.prototux.nothingeven.core.data.config

import com.akuleshov7.ktoml.Toml
import com.akuleshov7.ktoml.TomlInputConfig
import com.akuleshov7.ktoml.TomlOutputConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Why a config file was not used. The store then runs on defaults and keeps the file (see ConfigStore). */
sealed interface ConfigProblem {
    val message: String

    data class Syntax(override val message: String) : ConfigProblem

    /** No `schema_version`: most likely a v1 file, to be imported with [V1Import]. */
    data object NoSchemaVersion : ConfigProblem {
        override val message = "no schema_version (a v1 config.toml? import it instead)"
    }

    data class TooNew(val version: Int) : ConfigProblem {
        override val message = "schema_version $version is newer than this app (${AppConfig.SCHEMA_VERSION})"
    }

    data class Invalid(val problems: List<String>) : ConfigProblem {
        override val message: String get() = problems.joinToString("; ")
    }

    data class Io(override val message: String) : ConfigProblem
}

sealed interface ConfigDecode {
    data class Ok(val config: AppConfig) : ConfigDecode
    data class Failed(val problem: ConfigProblem) : ConfigDecode
}

/**
 * `config.toml` text <-> [AppConfig]. Unknown keys are ignored on read, so they are lost on the next write.
 * A file of an older `schema_version` is upgraded by [ConfigMigrations] and then validated.
 */
object ConfigToml {
    private val toml = Toml(
        inputConfig = TomlInputConfig(ignoreUnknownNames = true),
        outputConfig = TomlOutputConfig(ignoreNullValues = true, ignoreDefaultValues = false),
    )

    private const val HEADER = "# NothingEven configuration. API keys and tokens are kept in the secret store, never in this file.\n\n"

    @Serializable
    private class Version(@SerialName("schema_version") val schemaVersion: Int? = null)

    fun encode(config: AppConfig): String = HEADER + toml.encodeToString(AppConfig.serializer(), config)

    fun decode(text: String): ConfigDecode {
        if (text.isBlank()) return ConfigDecode.Ok(AppConfig())
        val version = attempt({ toml.decodeFromString(Version.serializer(), text).schemaVersion }) { return syntax(it) }
        when {
            version == null -> return ConfigDecode.Failed(ConfigProblem.NoSchemaVersion)
            version > AppConfig.SCHEMA_VERSION -> return ConfigDecode.Failed(ConfigProblem.TooNew(version))
            version < ConfigMigrations.OLDEST ->
                return ConfigDecode.Failed(ConfigProblem.Invalid(listOf("schema_version: $version is not a schema version")))
        }
        val read = attempt({ toml.decodeFromString(AppConfig.serializer(), text) }) { return syntax(it) }
        val config = ConfigMigrations.upgrade(read, from = version)
        val problems = config.problems()
        return if (problems.isEmpty()) ConfigDecode.Ok(config) else ConfigDecode.Failed(ConfigProblem.Invalid(problems))
    }

    private fun syntax(e: Exception): ConfigDecode =
        ConfigDecode.Failed(ConfigProblem.Syntax(e.message ?: e::class.simpleName ?: "unreadable TOML"))
}

// ktoml reports syntax and type errors as SerializationException, but malformed input can also surface as
// other runtime exceptions from its parser; any of them means "this text is not a usable config".
internal inline fun <T> attempt(block: () -> T, onError: (Exception) -> Nothing): T = try {
    block()
} catch (e: Exception) {
    onError(e)
}
