package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.AppSecrets
import net.prototux.nothingeven.ui.graph.Outcome

/** The apps' CalDAV passwords in [store] under [AppSecret.key]; which exist is learnt by [refresh]. */
class LiveAppSecrets(private val store: SecretStore) : AppSecrets {
    private val present = MutableStateFlow<Set<AppSecret>>(emptySet())
    override val stored: StateFlow<Set<AppSecret>> = present.asStateFlow()

    /** Call once at start (the store may prompt for its passphrase); an unreadable secret counts as absent. */
    suspend fun refresh() {
        present.value = AppSecret.entries.filterTo(mutableSetOf()) { s -> readable { store.get(s.key) } != null }
    }

    override suspend fun set(secret: AppSecret, value: String?): Outcome = try {
        if (value.isNullOrEmpty()) {
            store.delete(secret.key)
            present.update { it - secret }
            Outcome.Ok("${secret.label} removed")
        } else {
            store.put(secret.key, value)
            present.update { it + secret }
            Outcome.Ok("${secret.label} saved")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The value itself is never part of the message.
        Outcome.Failed("The secret store refused it: ${e.message ?: e::class.simpleName}")
    }

    private suspend fun <T> readable(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
