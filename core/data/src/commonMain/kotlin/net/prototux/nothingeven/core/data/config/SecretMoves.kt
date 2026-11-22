package net.prototux.nothingeven.core.data.config

import kotlinx.coroutines.CancellationException
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException

/**
 * The secret copies a config migration left in `[providers] secret_moves` (`from=to`, [ProvidersMigration]).
 * Several entries may share a `to` (two apps' passwords for one CalDAV account): the first `from` that holds a
 * secret wins. A secret already under `to` is never overwritten. The old secret is kept: deleting it is the user's
 * call, and an older build reading the same store still finds it.
 */
object SecretMoves {
    /** The `from` keys of the moves still pending towards [to], in order. */
    fun sources(moves: List<String>, to: String): List<String> =
        moves.mapNotNull { parse(it) }.filter { it.second == to }.map { it.first }

    /**
     * Copies what it can and returns the entries still pending: those whose store could not be read or written
     * (keyring locked, passphrase declined). A move whose source holds nothing is done (there was no secret).
     */
    suspend fun apply(moves: List<String>, store: SecretStore, log: (String) -> Unit = {}): List<String> {
        val pending = mutableListOf<String>()
        for ((to, entries) in moves.groupBy { parse(it)?.second }) {
            if (to == null) continue // malformed: validation already reports it, nothing to copy
            val done = try {
                copy(entries.mapNotNull { parse(it)?.first }, to, store)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecretStoreUnavailableException) {
                false
            } catch (e: Exception) {
                // Never the value: only the key names and what went wrong.
                log("secrets: moving to $to failed (${e::class.simpleName})")
                false
            }
            if (!done) pending += entries
        }
        return pending
    }

    private suspend fun copy(sources: List<String>, to: String, store: SecretStore) {
        if (store.read(to) != null) return
        for (from in sources) {
            val value = store.read(from) ?: continue
            store.put(to, value)
            return
        }
    }

    private fun parse(entry: String): Pair<String, String>? =
        entry.split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() && it[1].isNotBlank() }?.let { it[0].trim() to it[1].trim() }
}
