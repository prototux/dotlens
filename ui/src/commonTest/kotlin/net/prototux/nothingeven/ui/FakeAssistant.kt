package net.prototux.nothingeven.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.weather.OpenMeteoFactory
import net.prototux.nothingeven.ui.graph.AiHistory
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.AskEvent
import net.prototux.nothingeven.ui.graph.Assistant
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.model.AssistantBackendId
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

class FakeAssistant : Assistant {
    override var backends: Set<AssistantBackendId> = setOf(AssistantBackendId.Pipeline, AssistantBackendId.Lapin)
    override val readiness = MutableStateFlow(mapOf(AssistantBackendId.Pipeline to Readiness(false, "Needs an LLM provider")))
    override val history = FakeHistory()

    val asked = mutableListOf<String>()

    /** What [ask] emits; a test may replace it (a never-ending flow, a throwing one). */
    var answer: (String) -> Flow<AskEvent> = { q ->
        flow {
            emit(AskEvent.Step("searched the web"))
            emit(AskEvent.Reply("Hello, "))
            emit(AskEvent.Reply("you asked: $q"))
            emit(AskEvent.Done(Outcome.Ok("on the glasses")))
        }
    }

    override fun ask(question: String): Flow<AskEvent> = answer(question).also { asked += question }
}

class FakeHistory : AiHistory {
    val saved = MutableStateFlow<List<Pair<AiSessionSummary, List<AiTurnEntry>>>>(emptyList())
    val queries = mutableListOf<String>()
    var failWith: Exception? = null

    override fun sessions(query: String, limit: Int): Flow<List<AiSessionSummary>> {
        queries += query
        failWith?.let { e -> return flow { throw e } }
        return saved.map { all ->
            all.filter { (_, turns) -> query.isEmpty() || turns.any { query in it.question || query in it.answer } }
                .map { it.first }.sortedByDescending { it.startedAt }.take(limit)
        }
    }

    override suspend fun turns(session: Long): List<AiTurnEntry> = saved.value.firstOrNull { it.first.id == session }?.second.orEmpty()

    override suspend fun delete(session: Long): Outcome {
        saved.value = saved.value.filterNot { it.first.id == session }
        return Outcome.Ok("Deleted")
    }
}

/** A stand-in LLM kind with a required URL, a defaulted model, a ranged number and a secret key. */
class FakeLlmProvider : Provider

object FakeLlm : ProviderKind<FakeLlmProvider>("llm") {
    fun factory(factoryId: String, cloud: Boolean = false) = object : ProviderFactory<SettingValues, FakeLlmProvider> {
        override val kind: ProviderKind<FakeLlmProvider> = FakeLlm
        override val id = factoryId
        override val evenCloud = cloud
        override val schema = SettingsSchema(
            listOf(
                SettingField("base_url", SettingType.Url, "Server", required = true),
                SettingField("model", SettingType.Text, "Model", default = SettingValue.Text("small")),
                SettingField("temperature", SettingType.Real, "Temperature", range = 0.0..2.0),
                SettingField("api_key", SettingType.Secret, "API key"),
            ),
        )

        override fun config(values: SettingValues) = values
        override fun create(cfg: SettingValues, http: HttpFactory) = FakeLlmProvider()
    }
}

class FakeProviderConfig : ProviderConfig {
    override val registry = ProviderRegistry(listOf(FakeLlm.factory("openai"), FakeLlm.factory("even", cloud = true), OpenMeteoFactory))
    override val storedSecrets = MutableStateFlow<Set<SecretRef>>(emptySet())

    /** Every value ever written, so a test can check what reached the store (and that nothing else kept it). */
    val secretWrites = mutableListOf<Pair<SecretRef, String?>>()
    var refuseSecrets = false
    val tested = mutableListOf<Triple<ProviderRef, Map<String, SettingValue>, Map<String, String>>>()
    var testAnswer: Outcome = Outcome.Ok("3 models")

    override suspend fun setSecret(ref: SecretRef, value: String?): Outcome {
        if (refuseSecrets) return Outcome.Failed("keyring locked")
        secretWrites += ref to value
        storedSecrets.value = if (value == null) storedSecrets.value - ref else storedSecrets.value + ref
        return Outcome.Ok()
    }

    override suspend fun test(provider: ProviderRef, values: Map<String, SettingValue>, secrets: Map<String, String>): Outcome {
        tested += Triple(provider, values, secrets)
        return testAnswer
    }
}
