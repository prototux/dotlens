package net.prototux.nothingeven.core.providers.decision

import io.ktor.client.plugins.HttpTimeout
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration.Companion.seconds

/**
 * TypeSafe AI's hosted Jev (`POST https://api.typesafe.ai/v1/systemone`, Bearer key, model `jev-latest`;
 * docs.typesafe.ai `api.md`, `SP/research/jev_laya.md` §1a). Proprietary, metered and not self-hostable, so it is
 * opt-in: the Conversate default is the rules, and picking Jev sends every decided transcript window to a
 * third party. Not an Even host (the Even-cloud switch does not cover it); offline mode blocks it like any host.
 * Batching is not documented for Jev: [decideBatch] asks one state at a time.
 */
class JevDecisionModel internal constructor(private val client: SystemOneClient, private val target: String) :
    DecisionModel, ConnectionTest {
    override val id = JevFactory.id

    override suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> =
        client.decide(state, questions)

    override suspend fun testConnection(): ProviderResult<String> = probe(client, target)
}

object JevFactory : ProviderFactory<SystemOneServer, DecisionModel> {
    const val BASE_URL = "https://api.typesafe.ai"
    const val MODEL = "jev-latest"

    override val kind: ProviderKind<DecisionModel> = DecisionModel
    override val id = "jev"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                "api_key", SettingType.Secret, "API key", required = true,
                help = "TYPESAFE_API_KEY. Hosted by TypeSafe AI: transcript windows leave this device",
            ),
            SettingField("base_url", SettingType.Url, "Server", default = SettingValue.Text(BASE_URL)),
            SettingField("model", SettingType.Text, "Model", default = SettingValue.Text(MODEL)),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(DEFAULT_TIMEOUT_S), range = 1.0..60.0),
        ),
    )

    private const val DEFAULT_TIMEOUT_S = 10.0

    override fun config(values: SettingValues): SystemOneServer = SystemOneServer(
        baseUrl = values.text("base_url"),
        apiKey = values.text("api_key"),
        model = values.text("model").ifBlank { MODEL },
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: SystemOneServer, http: HttpFactory): DecisionModel =
        JevDecisionModel(SystemOneClient(cfg, http.client(FeatureId("provider:decision/$id")) { install(HttpTimeout) }), cfg.target)
}
