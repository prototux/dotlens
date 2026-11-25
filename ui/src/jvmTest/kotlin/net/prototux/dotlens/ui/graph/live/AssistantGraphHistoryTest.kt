package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.config.EvenAiConfig
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.builtinProviders
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

/** `[even_ai] save_history` as the apps wire it: off, nothing reaches the database (and so the export bundle). */
class AssistantGraphHistoryTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)

    @AfterTest
    fun close() = db.close()

    private fun TestScope.graph(saveHistory: Boolean) = AssistantGraph(
        config = MutableStateFlow(AppConfig(llm = EndpointConfig("https://llm.example/v1", "m"), evenAi = EvenAiConfig(saveHistory = saveHistory))),
        registry = builtinProviders(),
        secrets = NoSecrets,
        http = FailingHttp,
        history = db.history,
        scope = backgroundScope,
        audioIn = null,
        audioOut = null,
        utcOffset = { Duration.ZERO },
        currentFeature = { null },
        log = {},
    )

    @Test
    fun withSaveHistoryOffATypedQuestionLeavesTheDatabaseEmpty() = runTest {
        graph(saveHistory = false).use { it.assistant.ask("What time is it?").toList() }
        assertTrue(db.history.sessions(10).first().isEmpty())

        graph(saveHistory = true).use { it.assistant.ask("And now?").toList() }
        assertEquals(1, db.history.sessions(10).first().size, "on (the default), the failed question is kept")
    }

    private object NoSecrets : SecretStore {
        override suspend fun get(key: String): String? = null
        override suspend fun put(key: String, value: String) = Unit
        override suspend fun delete(key: String) = Unit
    }

    private object FailingHttp : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine { respondError(HttpStatusCode.InternalServerError) }) { configure() }
    }
}
