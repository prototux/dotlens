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
 * A self-hosted Laya (`pip install laya[serve]`, `laya-serve`; Apache-2.0, `SP/research/jev_laya.md` §1b):
 * `/v1/systemone` and its batch. `laya-serve` binds 0.0.0.0:8000 without auth unless `LAYA_API_KEY` is set
 * (Laya `README.md:957-1015`): bind it to localhost or set the key, which this provider sends as a Bearer token.
 * The base models score ~0.35 out of the box; fine-tune with `laya-train` on labelled windows (PLAN §5 P5).
 */
class LayaDecisionModel internal constructor(private val client: SystemOneClient, private val target: String) :
    DecisionModel, ConnectionTest {
    override val id = LayaFactory.id

    override suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> =
        client.decide(state, questions)

    override suspend fun decideBatch(states: List<JsonObject>, questions: Map<String, Question>): ProviderResult<List<Map<String, Answer>>> =
        client.decideBatch(states, questions)

    override suspend fun testConnection(): ProviderResult<String> = probe(client, target)
}

object LayaFactory : ProviderFactory<SystemOneServer, DecisionModel> {
    override val kind: ProviderKind<DecisionModel> = DecisionModel
    override val id = "laya"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("base_url", SettingType.Url, "Server", required = true, help = "laya-serve, e.g. http://127.0.0.1:8000"),
            SettingField("api_key", SettingType.Secret, "API key", help = "LAYA_API_KEY on the server; needed when it is not on localhost"),
            SettingField("model", SettingType.Text, "Model", default = SettingValue.Text(""), help = "Empty = the server's default checkpoint"),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(DEFAULT_TIMEOUT_S), range = 1.0..60.0),
        ),
    )

    /** Ours: the feature applies its own, much shorter deadline per decision; this bounds the eval's batches. */
    private const val DEFAULT_TIMEOUT_S = 10.0

    override fun config(values: SettingValues): SystemOneServer = SystemOneServer(
        baseUrl = values.text("base_url"),
        apiKey = values.textOrNull("api_key")?.takeIf { it.isNotBlank() },
        model = values.text("model"),
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: SystemOneServer, http: HttpFactory): DecisionModel =
        LayaDecisionModel(SystemOneClient(cfg, http.client(FeatureId("provider:decision/$id")) { install(HttpTimeout) }), cfg.target)
}

/** One tiny decision: the server is up and speaks System One. */
internal suspend fun probe(client: SystemOneClient, target: String): ProviderResult<String> {
    val q = mapOf(CueQuestions.WORTH_A_CUE to CueQuestions.all.getValue(CueQuestions.WORTH_A_CUE))
    return when (val r = client.decide(CueWindow("what time is it?", "").toState(), q)) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok("$target answered ${r.value.size} question(s)")
    }
}
