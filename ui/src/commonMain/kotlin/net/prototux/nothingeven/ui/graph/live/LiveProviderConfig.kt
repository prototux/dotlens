package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.Verdict
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.model.Cleartext
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/**
 * The Providers screen's secrets and test button. Secrets go straight to [secrets] under [secretKey]; which ones
 * exist is found by asking the store for every secret field of every provider (stores have no listing).
 * [feature] gives the id a provider's test request is made for (net policy, Even-cloud toggles). [config] is the
 * saved config: a test of a provider that signs in with a CalDAV account uses the saved account, and [refresh]
 * also looks for the secrets of further instances (`caldav-2`); null (the default) knows neither.
 */
class LiveProviderConfig(
    private val builder: ProviderBuilder,
    private val secrets: SecretStore,
    private val config: () -> AppConfig? = { null },
    private val feature: (ProviderRef) -> FeatureId,
) : ProviderConfig {
    override val registry: ProviderRegistry get() = builder.registry

    private val stored = MutableStateFlow<Set<SecretRef>>(emptySet())
    override val storedSecrets: StateFlow<Set<SecretRef>> = stored.asStateFlow()

    /** Reads which secrets exist; call once at start (the store may prompt for its passphrase). */
    suspend fun refresh() {
        val refs = registry.secretRefs() + config()?.let { registry.instanceSecretRefs(it) }.orEmpty()
        stored.value = refs.filterTo(mutableSetOf()) { ref -> guard { secrets.get(secretKey(ref)) } != null }
    }

    override suspend fun setSecret(ref: SecretRef, value: String?): Outcome = try {
        if (value.isNullOrEmpty()) secrets.delete(secretKey(ref)) else secrets.put(secretKey(ref), value)
        stored.value = if (value.isNullOrEmpty()) stored.value - ref else stored.value + ref
        Outcome.Ok()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The value itself is never part of the message.
        Outcome.Failed("The secret store refused it: ${e.message ?: e::class.simpleName}")
    }

    override suspend fun test(provider: ProviderRef, values: Map<String, SettingValue>, secrets: Map<String, String>): Outcome =
        when (val b = builder.build(provider, values, feature(provider), evenCloud = true, typedSecrets = secrets, saved = saved())) {
            is ProviderBuild.Missing -> Outcome.Failed(b.why)
            is ProviderBuild.Ok -> when (val p = b.provider) {
                is ConnectionTest -> when (val r = p.testConnection()) {
                    is ProviderResult.Ok -> Outcome.Ok(r.value)
                    is ProviderResult.Failed -> Outcome.Failed(r.error.message)
                }
                else -> Outcome.Unsupported("${provider.id} has no connection test; it is tried on its first use")
            }
        }

    /**
     * The network policy's verdict on every URL in [values], from the saved config. It runs on each Providers
     * screen update, so it never does a reverse DNS lookup (an IP literal of an Even server is caught only when
     * the test runs). In offline mode a provider with no URL at all is refused too: its default host (Open-Meteo,
     * say) is remote.
     */
    override fun policyRefusal(provider: ProviderRef, values: Map<String, SettingValue>): String? {
        val net = config()?.netSettings() ?: return null
        val policy = NetPolicy({ net }) { null }
        val urls = values.values.flatMap(::urlsOf).mapNotNull(::hostOf)
        for ((host, secure) in urls) {
            when (policy.decide(host, feature(provider), secure)) {
                Verdict.Allow -> Unit
                Verdict.BlockedOffline -> return OFFLINE
                Verdict.BlockedEvenCloud -> return "$host is an Even server and the Even cloud is closed to this feature"
                Verdict.BlockedCleartext -> return "$host ${Cleartext.NOT_ALLOWED} yet: Allow it on the field or in Settings > Network"
            }
        }
        return if (net.offline && urls.isEmpty()) OFFLINE else null
    }

    private fun urlsOf(v: SettingValue): List<String> = when (v) {
        is SettingValue.Text -> listOf(v.value)
        is SettingValue.TextList -> v.values
        is SettingValue.Pairs -> v.values.map { it.second }
        else -> emptyList()
    }

    /** The host of a `scheme://host...` text and whether the scheme is a secure one; null for anything else. */
    private fun hostOf(text: String): Pair<String, Boolean>? {
        val t = text.trim()
        val scheme = t.substringBefore("://", "").lowercase()
        if (scheme.isEmpty() || scheme.any { !it.isLetter() }) return null
        val host = t.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').let { if (it.startsWith('[')) it.substringBefore(']') + "]" else it.substringBefore(':') }
        return if (host.isEmpty()) null else host to (scheme == "https" || scheme == "wss")
    }

    private fun saved(): SavedProviders = config()?.savedProviders() ?: SavedProviders.None

    private companion object {
        const val OFFLINE = "offline mode is on"
    }

    private suspend fun <T> guard(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
