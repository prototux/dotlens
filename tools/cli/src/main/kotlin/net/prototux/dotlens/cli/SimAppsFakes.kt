package net.prototux.nothingeven.cli

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.conversate.Prompts
import net.prototux.nothingeven.core.features.navigate.HandoffApp
import net.prototux.nothingeven.core.features.navigate.NavUpdate
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.decision.Answer
import net.prototux.nothingeven.core.providers.decision.AnswerMeta
import net.prototux.nothingeven.core.providers.decision.CueQuestions
import net.prototux.nothingeven.core.providers.decision.CueWindow
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.decision.Question
import net.prototux.nothingeven.core.providers.llm.ChatDelta
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.Polyline
import net.prototux.nothingeven.core.providers.nav.RasterTile
import net.prototux.nothingeven.core.providers.nav.Route
import net.prototux.nothingeven.core.providers.nav.RouteStep
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.PromptAccepted
import net.prototux.nothingeven.core.providers.terminal.ServerInfo
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.core.providers.translate.TranslateProvider
import java.util.Collections
import kotlin.time.Duration.Companion.milliseconds

// `ne sim-apps`' stand-ins for the user's servers and the phone's other apps. Nothing here leaves the process.

/** A second of "speech" then a second of quiet, [utterances] times, then quiet: what the energy gates expect. */
internal class Talker(private val utterances: Int) : AudioIn {
    override val name = "fake microphone"

    override fun capture(): Flow<Pcm16k> = flow {
        var n = 0
        while (true) {
            val loud = n % BLOCKS_PER_UTTERANCE < SPEECH_BLOCKS && n < utterances * BLOCKS_PER_UTTERANCE
            val level: Short = if (loud) LOUD else 0
            emit(Pcm16k(ShortArray(SAMPLES) { if (it % 2 == 0) level else (-level).toShort() }))
            n++
            delay(100.milliseconds)
        }
    }

    private companion object {
        const val SAMPLES = 1_600
        const val SPEECH_BLOCKS = 10
        const val BLOCKS_PER_UTTERANCE = 20
        const val LOUD: Short = 8_000
    }
}

/** A final utterance gets the next of [finals] (the last repeats); a growing one the first word of it. */
internal class ScriptedStt(vararg finals: String) : SttProvider {
    private val queue = ArrayDeque(finals.toList())

    override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
        val text = synchronized(queue) { if (utterance.final && queue.size > 1) queue.removeFirst() else queue.first() }
        return ProviderResult.Ok(Transcript(if (utterance.final) text else text.substringBefore(' '), utterance.final))
    }
}

/** The user's LLM for Conversate: a cue card, the closing card, the summary and the insights. */
internal class ConversateLlm : LlmProvider {
    override fun chat(r: ChatRequest): Flow<ChatDelta> = flow {
        val system = r.messages.first().content.orEmpty()
        val answer = when {
            system == Prompts.CLOSING -> "Marek presents the Q3 plan on Friday."
            system == Prompts.SUMMARY -> "They agreed Marek presents the Q3 plan; the deck goes out Thursday."
            system == Prompts.INSIGHTS ->
                """{"topics": ["Q3 plan"], "questions": ["who presents?"], "action_items": [{"text": "Send Marek the deck", "owner": "me"}]}"""
            else -> """{"title": "Presenter", "text": "Marek: he owns the Q3 numbers.", "sources": []}"""
        }
        emit(ChatDelta.Text(answer))
        emit(ChatDelta.Done("stop"))
    }
}

/** A Laya server that is sure a question was put to the wearer; [calls] counts its decisions. */
internal class FakeLaya : DecisionModel {
    override val id = "laya"
    val calls = Collections.synchronizedList(mutableListOf<String>())
    private val sure = AnswerMeta(answerConfidence = 0.92, route = AnswerMeta.ROUTE_AUTO)

    override suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> {
        calls += state[CueWindow.SEGMENT].toString()
        return ProviderResult.Ok(
            mapOf(
                CueQuestions.WORTH_A_CUE to Answer.Noul(0.9, sure),
                CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.QUESTION, sure),
                CueQuestions.RHETORICAL to Answer.Noul(0.05, sure),
                CueQuestions.ADDRESSED to Answer.Noul(0.9, sure),
                CueQuestions.LLM_NEEDED to Answer.Noul(0.9, sure),
                CueQuestions.URGENCY to Answer.Score(CueQuestions.ANSWER_SOON, sure),
            ).filterKeys { it in questions },
        )
    }
}

internal class FakeTranslator : TranslateProvider {
    override suspend fun translate(text: String, source: String?, target: String?): ProviderResult<String> =
        ProviderResult.Ok(FRENCH[text] ?: "[$target] $text")

    private companion object {
        val FRENCH = mapOf("where is the station" to "où est la gare", "thank you very much" to "merci beaucoup")
    }
}

/** A short walk: north 111 m on Rue A, right onto Rue B for 112 m. */
internal object DemoRoute {
    val A = LatLon(48.8566, 2.3522)
    val B = LatLon(48.8576, 2.3522)
    val C = LatLon(48.8576, 2.3537)

    val route = Route(
        Polyline(listOf(A, B, C)),
        listOf(
            RouteStep("Head north onto Rue A", "depart", "", "Rue A", A, 111.0, 80.0),
            RouteStep("Turn right onto Rue B", "turn", "right", "Rue B", B, 112.0, 80.0),
            RouteStep("Arrive at destination", "arrive", "", "Rue B", C, 0.0, 0.0),
        ),
        distance = 223.0,
        duration = 160.0,
    )
}

internal class DemoRouter : RouterProvider {
    override suspend fun route(from: LatLon, to: LatLon, profile: TravelProfile): ProviderResult<Route> = ProviderResult.Ok(DemoRoute.route)
}

internal class DemoGeocoder : GeocoderProvider {
    override suspend fun search(query: String, near: LatLon?, limit: Int): ProviderResult<List<Place>> =
        ProviderResult.Ok(listOf(Place("Rue B, Paris", DemoRoute.C)))
}

/** 256 px tiles of vertical stripes, standing in for the user's tile server. */
internal class StripeTiles : MapTileProvider {
    var fetched = 0
    override val attribution = "demo tiles"
    override val tileSize = 256

    override suspend fun tile(z: Int, x: Int, y: Int): ProviderResult<RasterTile> {
        fetched++
        return ProviderResult.Ok(RasterTile(256, 256, ByteArray(256 * 256) { i -> (if ((i % 256) % 32 < 4) 255 else 190).toByte() }))
    }
}

/** OsmAnd as its AIDL callback would look: asked to navigate, it reports two maneuvers and then ends. */
internal class FakeOsmAnd : HandoffApp {
    override val id = "osmand"
    val asked = Collections.synchronizedList(mutableListOf<Place>())
    private val updates = MutableSharedFlow<NavUpdate>(extraBufferCapacity = 8)

    override fun guidance(): Flow<NavUpdate> = updates

    override suspend fun navigate(to: Place, profile: TravelProfile): Boolean {
        asked += to
        return true
    }

    override suspend fun stop() {}

    suspend fun report(update: NavUpdate) = updates.emit(update)
}

/** An even-terminal server with one session and a hot event stream; every call the app makes is recorded. */
internal class FakeTerminal : TerminalServer {
    override val agents = listOf("claude", "codex")
    val calls = Collections.synchronizedList(mutableListOf<String>())
    val events = MutableSharedFlow<StreamItem>(extraBufferCapacity = 64)

    override suspend fun info(provider: String?) = ProviderResult.Ok(ServerInfo("claude", "0.10.4", "opus"))
    override suspend fun sessions(limit: Int) = ProviderResult.Ok(listOf(AgentSession("uuid-a", "Fix the build", "claude", AgentState.Idle)))
    override suspend fun status(sessionId: String, provider: String?) = ProviderResult.Ok(AgentState.Idle)
    override suspend fun prompt(text: String, sessionId: String?, provider: String?) =
        ProviderResult.Ok(PromptAccepted(sessionId ?: "new", provider ?: "claude")).also { calls += "prompt $text" }
    override suspend fun permission(sessionId: String, decision: String, provider: String?, toolUseId: String?) =
        ProviderResult.Ok(Unit).also { calls += "permission $decision" }
    override suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?, toolUseId: String?) = ProviderResult.Ok(Unit)
    override suspend fun interrupt(sessionId: String, provider: String?) = ProviderResult.Ok(Unit).also { calls += "interrupt" }
    override fun events(sessionId: String, provider: String?): Flow<StreamItem> = events.onStart { emit(StreamItem.Connected) }
}
