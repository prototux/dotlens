package net.prototux.nothingeven.core.providers

/** A data or service backend of one [ProviderKind]. */
interface Provider

/**
 * The settings screen's "test connection" button. [testConnection] makes one small real request with the
 * provider's settings (a list of models, half a second of silence, one search) and says in a line what it saw.
 */
interface ConnectionTest {
    suspend fun testConnection(): ProviderResult<String>
}

/**
 * Typed key of a provider SPI, like `PortKey` for ports: each SPI's companion object is its kind, so callers
 * write `providers.all(WeatherProvider)`. Kinds compare by identity.
 */
abstract class ProviderKind<P : Provider>(val name: String) {
    override fun toString(): String = "ProviderKind($name)"
}

/** Result of every provider call: failures are returned, never thrown. */
sealed interface ProviderResult<out T> {
    /** [problems] lists sources that failed while others answered (one dead feed of three). */
    data class Ok<T>(val value: T, val problems: List<ProviderError> = emptyList()) : ProviderResult<T>
    data class Failed(val error: ProviderError) : ProviderResult<Nothing>
}

sealed interface ProviderError {
    val message: String

    /**
     * The server answered with a non-2xx status; [message] holds the start of the body. [code]: the machine-readable
     * reason when the server sends one beside its message (agentd's 409 `code`); null otherwise.
     */
    data class Http(val status: Int, override val message: String, val code: String? = null) : ProviderError

    /** No answer: DNS, connect, TLS, timeout, or a host the net policy blocked. */
    data class Network(override val message: String) : ProviderError

    /** An answer we could not read (malformed JSON/XML/ICS, a missing field). */
    data class BadResponse(override val message: String) : ProviderError

    /** A platform source failed (e.g. the calendar permission was revoked). */
    data class Source(override val message: String) : ProviderError
}

inline fun <T, R> ProviderResult<T>.map(f: (T) -> R): ProviderResult<R> = when (this) {
    is ProviderResult.Ok -> ProviderResult.Ok(f(value), problems)
    is ProviderResult.Failed -> this
}

/**
 * Merges per-source results: Ok with every value that arrived (and the failures as problems), or Failed with
 * the first error when no source answered. An empty [results] list is Ok with nothing.
 */
fun <T> mergeSources(results: List<ProviderResult<List<T>>>): ProviderResult<List<T>> {
    val ok = results.filterIsInstance<ProviderResult.Ok<List<T>>>()
    val problems = results.flatMap {
        when (it) {
            is ProviderResult.Ok -> it.problems
            is ProviderResult.Failed -> listOf(it.error)
        }
    }
    if (ok.isEmpty() && problems.isNotEmpty()) return ProviderResult.Failed(problems.first())
    return ProviderResult.Ok(ok.flatMap { it.value }, problems)
}
