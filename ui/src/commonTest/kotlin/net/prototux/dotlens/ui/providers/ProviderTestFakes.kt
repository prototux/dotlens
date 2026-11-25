package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.FakeLlm
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import kotlin.time.Clock
import kotlin.time.Instant

internal val LLM = ProviderRef("llm", "openai")
internal val EVEN_LLM = ProviderRef("llm", "even")
internal val NOW: Instant = Instant.fromEpochSeconds(1_800_000_000)

internal object FixedClock : Clock {
    override fun now(): Instant = NOW
}

/** A provider config whose tests can be held until [release], and whose network policy refuses with [refusal]. */
internal class GatedConfig(
    factories: List<ProviderFactory<*, *>> = listOf(FakeLlm.factory("openai"), FakeLlm.factory("even", cloud = true), OpenMeteoFactory),
) : ProviderConfig {
    override val registry = ProviderRegistry(factories)
    override val storedSecrets = MutableStateFlow<Set<SecretRef>>(emptySet())
    val tested = mutableListOf<ProviderRef>()
    var answer: Outcome = Outcome.Ok("3 models")
    var held = false
    var refusal: String? = null
    private val gate = CompletableDeferred<Outcome>()

    fun release(outcome: Outcome) = gate.complete(outcome)

    override suspend fun setSecret(ref: SecretRef, value: String?): Outcome {
        storedSecrets.value = if (value == null) storedSecrets.value - ref else storedSecrets.value + ref
        return Outcome.Ok()
    }

    override suspend fun test(provider: ProviderRef, values: Map<String, SettingValue>, secrets: Map<String, String>): Outcome {
        tested += provider
        return if (held) gate.await() else answer
    }

    override fun policyRefusal(provider: ProviderRef, values: Map<String, SettingValue>): String? = refusal
}

internal class StatusGraph(
    override val providers: GatedConfig = GatedConfig(),
    val base: FakeGraph = FakeGraph(),
) : AppGraph by base

internal fun StatusGraph.saved(s: AppSettings): StatusGraph = also { base.settings.settings.value = s }

/** The settings with [ref]'s server saved, so it counts as set up. */
internal fun AppSettings.withServer(ref: ProviderRef = LLM, url: String = "https://llm.example/v1"): AppSettings =
    copy(providers = providers.withValues(ref, mapOf("base_url" to SettingValue.Text(url))))

internal fun ProvidersModel.status(kind: String): ProviderStatus = state.value.forms.single { it.kind == kind }.status
