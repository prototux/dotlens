package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.data.SecretKeys
import net.prototux.dotlens.core.data.SecretStore
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.EndpointConfig
import net.prototux.dotlens.core.providers.builtinProviders
import net.prototux.dotlens.ui.model.ProviderRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D53: an imported config that points a provider at another host does not inherit that provider's stored secrets. */
class ImportedSecretsTest {
    private val llm = ProviderRef("llm", "openai")
    private fun withLlm(url: String) = AppConfig(llm = EndpointConfig(url, "m"))

    @Test
    fun aNewHostRepointsTheProviderAndASamesHostOneDoesNot() {
        assertEquals(setOf(llm), ImportedSecrets.repointed(withLlm("https://llm.home/v1"), withLlm("https://evil.example/v1")))
        assertEquals(emptySet(), ImportedSecrets.repointed(withLlm("https://llm.home/v1"), withLlm("https://LLM.home:8443/other")))
        assertEquals(setOf(llm), ImportedSecrets.repointed(withLlm("https://llm.home/v1"), AppConfig()), "emptied: back to the default host")
        assertEquals(setOf(llm), ImportedSecrets.repointed(AppConfig(), withLlm("https://evil.example/v1")), "the default host was in use")
    }

    @Test
    fun aDisguisedHostOrALostTlsRepointsTheProvider() {
        val home = withLlm("https://llm.home/v1")
        assertEquals(setOf(llm), ImportedSecrets.repointed(home, withLlm("https://evil.example\\@llm.home/v1")))
        assertEquals(setOf(llm), ImportedSecrets.repointed(home, withLlm("http://llm.home/v1")), "the key would travel in clear")
    }

    @Test
    fun theSectionApiKeyIsAmongTheRepointedProvidersKeys() {
        val keys = ImportedSecrets.keys(builtinProviders(), setOf(llm))
        assertTrue(SecretKeys.LLM_API_KEY in keys, "$keys")
        assertTrue(SecretKeys.STT_API_KEY !in keys)
    }

    @Test
    fun dropDeletesOnlyStoredSecretsOfRepointedProvidersAndNamesThem() = runTest {
        val store = MapStore(mutableMapOf(SecretKeys.LLM_API_KEY to "sk-1", SecretKeys.STT_API_KEY to "sk-2"))
        val dropped = ImportedSecrets.drop(store, builtinProviders(), withLlm("https://llm.home/v1"), withLlm("https://evil.example/v1"))
        assertEquals(listOf(SecretKeys.LLM_API_KEY), dropped.deleted)
        assertEquals(mapOf(SecretKeys.STT_API_KEY to "sk-2"), store.values)
        assertTrue(SecretKeys.LLM_API_KEY in dropped.text())
        assertTrue("sk-1" !in dropped.text(), "names only, never values")

        val unchanged = ImportedSecrets.drop(store, builtinProviders(), withLlm("https://llm.home/v1"), withLlm("https://llm.home/v1"))
        assertEquals("", unchanged.text())
    }

    private class MapStore(val values: MutableMap<String, String>) : SecretStore {
        override suspend fun get(key: String): String? = values[key]
        override suspend fun put(key: String, value: String) {
            values[key] = value
        }
        override suspend fun delete(key: String) {
            values.remove(key)
        }
    }
}
