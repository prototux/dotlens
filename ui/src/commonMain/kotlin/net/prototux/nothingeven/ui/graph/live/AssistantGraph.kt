package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.db.AssistantHistory
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.AudioOut
import net.prototux.nothingeven.core.features.evenai.BackendChoice
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.evenai.history.DbHistoryStore
import net.prototux.nothingeven.core.features.evenai.history.OptionalHistoryStore
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.ui.providers.ProviderLabels
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The P4 pieces both apps wire the same way: providers from config.toml plus the secret store, the Even AI
 * feature's dependencies (history in the database unless `save_history` is off, the platform's microphone and
 * speaker, lapin), and the screens' [assistant] and [providerConfig]. [currentFeature] is the running session's
 * Even AI feature.
 */
class AssistantGraph(
    config: StateFlow<AppConfig>,
    registry: ProviderRegistry,
    secrets: SecretStore,
    http: HttpFactory,
    history: AssistantHistory,
    scope: CoroutineScope,
    audioIn: AudioIn?,
    audioOut: AudioOut?,
    utcOffset: (Instant) -> Duration,
    currentFeature: () -> EvenAiFeature?,
    log: (String) -> Unit,
) : AutoCloseable {
    private val builder = ProviderBuilder(registry, secrets, http, log)
    private val providers = AssistantProviders(config, builder, scope, log)

    /** For `featureSession(evenAi = ...)`: one per app, shared by every session. */
    val deps = EvenAiDeps(
        history = OptionalHistoryStore(DbHistoryStore(history) { config.value.evenAi.backend }) { config.value.evenAi.saveHistory },
        audioIn = audioIn,
        audioOut = audioOut,
        services = { providers.services() },
        backends = mapOf(BackendChoice.Lapin to providers.lapin),
        utcOffset = utcOffset,
    )

    val assistant = LiveAssistant(config, providers, deps, DbAiHistory(history), currentFeature, scope, log)

    val providerConfig = LiveProviderConfig(builder, secrets, { config.value }) { ref -> ProviderLabels.feature(ref.kind).id }

    override fun close() = builder.close()
}
