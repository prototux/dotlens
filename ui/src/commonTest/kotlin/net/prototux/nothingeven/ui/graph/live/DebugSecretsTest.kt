package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.providers.builtinProviders
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DebugSecretsTest {
    private class Secrets(val map: Map<String, String>, val locked: Boolean = false) : SecretStore {
        override suspend fun get(key: String): String? = if (locked) null else map[key]
        override suspend fun read(key: String): String? = if (locked) throw SecretStoreUnavailableException("locked") else map[key]
        override suspend fun put(key: String, value: String) = Unit
        override suspend fun delete(key: String) = Unit
    }

    @Test
    fun providersBuiltWithoutAPickAreMaskedToo() = runTest {
        // Terminal and the decision models are built with pick = false: never in `[providers] selected`.
        val store = Secrets(mapOf("providers.terminal.even_terminal.token" to "tok-123456", "providers.decision.jev.api_key" to "jev-abcdef"))
        val values = debugSecretValues(store, AppConfig(), builtinProviders())
        assertEquals(setOf("tok-123456", "jev-abcdef"), values.toSet())
    }

    @Test
    fun aStoreThatCannotBeReadStopsTheExport() = runTest {
        assertFailsWith<SecretStoreUnavailableException> { debugSecretValues(Secrets(emptyMap(), locked = true), AppConfig(), builtinProviders()) }
    }
}
