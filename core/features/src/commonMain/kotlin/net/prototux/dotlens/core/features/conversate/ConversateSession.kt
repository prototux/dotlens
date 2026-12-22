package net.prototux.dotlens.core.features.conversate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.conversate.ConversatePort
import net.prototux.dotlens.core.device.conversate.CueCard
import net.prototux.dotlens.core.device.conversate.CueKind
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.conversate.engine.CueEngine
import net.prototux.dotlens.core.features.conversate.engine.CueRequest
import net.prototux.dotlens.core.features.conversate.engine.DwellFeedback
import net.prototux.dotlens.core.features.conversate.engine.GatedWindow
import net.prototux.dotlens.core.features.evenai.LocalTime
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.conversate.SpeakerTurn
import net.prototux.dotlens.core.providers.decision.RuleSignals
import net.prototux.dotlens.core.providers.stt.SttOptions
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Why a session ended. */
enum class EndReason {
    /** The glasses closed it (the wearer, or their idle timeout): nothing more can be drawn. */
    GlassesClosed,

    /** The wearer asked to end it: a closing summary card, then the phone closes it. */
    WearerEnded,

    /** Stopped from the phone or desktop app. */
    Phone,
}

/**
 * One running Conversate session: captions from the microphone, the decision engine and model, cue cards from the
 * user's LLM, dwell feedback, mid-session summaries, and at the end the summary, the insights, the database, the
 * knowledge base and the QuickList. Engine state, captions and cues are guarded by one lock; the glasses calls
 * and model calls run outside it.
 */
internal class ConversateSession(
    private val port: ConversatePort,
    private val s: ConversateSettings,
    private val services: ConversateServices,
    private val deps: ConversateDeps,
    private val note: PrepNoteDoc?,
    private val ctx: FeatureContext,
    private val state: MutableStateFlow<ConversateState>,
) {
    private val started = ctx.timeSource.markNow()
    private val startedAt = ctx.clock.now()
    private val model = services.decision.firstOrNull { it.id == s.decisionModel }
    private val runner = DecisionRunner(model, s.engine.minWords, s.decisionDeadline, s.minAnswerConfidence, ::now, ctx.log)
    private val dwell = DwellFeedback()
    private val engine = CueEngine(s.engine, dwell, allowPreempt = model != null)
    private val writer = services.llm?.let(::CueWriter)
    private val insights = services.llm?.let(::InsightWriter)
    private val store = deps.store.takeIf { s.saveSessions }
    private val knowledge = deps.knowledge.takeIf { s.knowledgeBase }
    private val lock = Mutex()
    private val summaryLock = Mutex()

    // Guarded by [lock].
    private val lines = mutableListOf<CaptionLine>()
    private val cues = mutableListOf<ShownCue>()
    private val turns = mutableListOf<SpeakerTurn>()
    private val summaries = mutableListOf<MidSummary>()
    private var tagId = 0
    private var lastSummaryAt = Duration.ZERO
    private var lastSummaryWords = 0

    @Volatile private var lastSpeech = Duration.ZERO
    @Volatile private var captions = s.captions
    private val paused = MutableStateFlow(false)
    @Volatile private var language = s.language
    @Volatile private var sessionId: Long? = null
    @Volatile private var warned = emptySet<String>()

    /** Which [ConversateState] is ours: a session still wrapping up must not write over the next one's. */
    private var stateId = 0

    /** The running session's scope, for decisions launched from the caption stream. */
    @Volatile private var jobs: CoroutineScope? = null

    val title: String get() = note?.title ?: "Conversation ${LocalTime(deps.utcOffset).stamp(startedAt)}"

    /** Creates the database record; a failing store only costs the record. */
    suspend fun open() {
        engine.enabled = s.cues && writer != null
        if (s.decisionModel != ConversateSettings.RULES && model == null) {
            warn("model", "conversate: decision model '${s.decisionModel}' is not configured; the rules decide")
        }
        if (writer == null) warn("llm", "conversate: no language model configured, captions only")
        sessionId = store?.let { st -> guarded("store") { st.start(startedAt, title, note?.docId, runner.modelId) } }
        stateId = state.value.id + 1
        state.value = ConversateState(id = stateId, running = true, note = note?.title, decisionModel = runner.modelId)
    }

    /** Runs until cancelled. */
    suspend fun run(audio: AudioIn?): Unit = coroutineScope {
        jobs = this
        val stt = services.stt
        if (audio == null || stt == null) {
            warn("audio", "conversate: no ${if (audio == null) "microphone" else "speech-to-text server"}, no captions")
        } else {
            launch { listen(audio, SpeechCaptions(stt, options = { SttOptions(language = language.ifBlank { null }) })) }
            services.diarisation?.let { d ->
                launch { whileNotPaused(audio) { pcm -> d.label(pcm).collect { t -> lock.withLock { turns += t } } } }
            }
        }
        launch { watchPauses() }
        if (s.summaryEvery > Duration.ZERO && insights != null) {
            launch {
                while (true) {
                    delay(s.summaryEvery)
                    midSummary(boundary = false)
                }
            }
        }
    }

    /** The glasses paused or resumed the session: meanwhile the microphone is closed and nothing is shown. */
    fun pause(on: Boolean) {
        // The pause itself is not a silence to react to.
        if (!on) lastSpeech = now()
        paused.value = on
        if (on) show { it.copy(partial = "") }
    }

    /** Runs [use] on the microphone's sound, once more after each pause; what was heard before a pause is finished. */
    private suspend fun whileNotPaused(audio: AudioIn, use: suspend (Flow<Pcm16k>) -> Unit) {
        do {
            paused.first { !it }
            var cut = false
            use(
                channelFlow {
                    val capture = launch { audio.capture().collect { send(it) } }
                    val watch = launch {
                        paused.first { it }
                        cut = true
                        capture.cancel()
                    }
                    capture.join()
                    watch.cancel()
                },
            )
        } while (cut)
    }

    /** The wearer switched captions or cues on the glasses. */
    suspend fun switch(captionsOn: Boolean, cuesOn: Boolean) {
        captions = captionsOn
        lock.withLock { engine.enabled = cuesOn && writer != null }
    }

    fun setLanguage(key: String) {
        language = key
    }

    /** TAG_TRACKING_DATA: how long cue [id] stayed open. */
    suspend fun viewed(id: Int, shown: Duration) {
        val cue = lock.withLock { cues.firstOrNull { it.tagId == id } } ?: return
        lock.withLock { dwell.record(cue.kind, shown, now()) }
        val sid = sessionId ?: return
        store?.let { st -> guarded("store") { st.dwell(sid, id, shown) } }
    }

    /**
     * After the live jobs were cancelled: the save, the closing card, the close, the insights. Saved first: the wearer
     * often puts the glasses away right after ending a session, and the lost link cancels whatever follows.
     */
    suspend fun finish(reason: EndReason) {
        withContext(NonCancellable) { saveRaw() }
        try {
            if (reason == EndReason.WearerEnded) closingCard()
            if (reason != EndReason.GlassesClosed) {
                val r = port.close()
                if (r != PortResult.Ok) ctx.log("conversate: close not confirmed: $r")
            }
            wrapUp()
        } finally {
            show { it.copy(running = false, partial = "") }
        }
    }

    /** The transcript and counters, before any model call (and when the link was lost mid-session). */
    suspend fun saveRaw() {
        val sid = sessionId ?: return
        val raw = lock.withLock { finished(summary = "", insightsJson = null) }
        store?.let { st -> guarded("store") { st.finish(sid, raw) } }
    }

    private suspend fun listen(audio: AudioIn, speech: SpeechCaptions) {
        try {
            whileNotPaused(audio) { pcm -> speech.captions(pcm).collect { onCaption(it) } }
        } catch (e: AudioException) {
            ctx.log("conversate: microphone failed: ${e.message}")
            show { it.copy(problem = "microphone failed: ${e.message}") }
        }
    }

    private suspend fun onCaption(e: CaptionEvent) {
        when (e) {
            is CaptionEvent.Partial -> {
                lastSpeech = now()
                if (captions && !paused.value) captionResult(port.caption(e.text, final = false))
                if (!paused.value) show { it.copy(partial = e.text) }
            }
            is CaptionEvent.Final -> {
                lastSpeech = now()
                if (captions && !paused.value) captionResult(port.caption(e.text, final = true))
                val at = now()
                val heard = lock.withLock {
                    lines += CaptionLine(at, e.speaker, e.text)
                    engine.hear(e.text, at).also { publish() }
                }
                // Decided beside the caption stream, so a slow model never holds captions back.
                heard.window?.let { w -> jobs?.launch { decide(w) } ?: lock.withLock { engine.abandon(w) } }
            }
            is CaptionEvent.Failed -> warn("stt", "conversate: speech to text failed: ${e.error.message}")
        }
    }

    private suspend fun decide(w: GatedWindow) {
        val verdict = try {
            runner.verdict(w)
        } catch (e: CancellationException) {
            lock.withLock { engine.abandon(w) }
            throw e
        }
        val decision = lock.withLock { engine.decided(w, verdict, now()).also { publish() } }
        decision.ask?.let { makeCue(it) }
        if (verdict.boundary) midSummary(boundary = true)
    }

    private suspend fun watchPauses() {
        while (true) {
            delay(s.pauseWatch)
            if (paused.value) continue
            val request = lock.withLock { engine.onSilence(now() - lastSpeech, now()) } ?: continue
            makeCue(request)
        }
    }

    /** One model call for one request; dropped when the talk moved on before or after it (v1 `_make_cue`). */
    private suspend fun makeCue(request: CueRequest) {
        val w = writer ?: return lock.withLock { engine.reject(now()) }
        if (dropIfStale(request)) return
        val snippets = snippets(request)
        val written = when (val r = withTimeoutOrNull(CUE_DEADLINE) { w.write(request, note, snippets) }) {
            null -> null.also { ctx.log("conversate: the cue took longer than $CUE_DEADLINE") }
            is ProviderResult.Failed -> null.also { warn("cue", "conversate: cue request failed: ${r.error.message}") }
            is ProviderResult.Ok -> r.value
        }
        if (written == null) return lock.withLock { engine.reject(now()).also { publish() } }
        if (dropIfStale(request)) return
        val id = lock.withLock { ++tagId }
        val sent = if (paused.value) PortResult.Unsupported else port.cue(CueCard(id, request.kind, written.title, written.text))
        if (sent != PortResult.Ok) {
            ctx.log("conversate: cue not shown: $sent")
            return lock.withLock { engine.reject(now()).also { publish() } }
        }
        val shown = ShownCue(
            id, request.kind, written.title, written.text, request.reason, request.decidedBy, written.citations,
            askedAt = startedAt + request.askedAt, shownAt = ctx.clock.now(),
        )
        lock.withLock {
            engine.accept(request.kind, written.title, written.text, now())
            cues += shown
            publish()
        }
        val sid = sessionId ?: return
        store?.let { st -> guarded("store") { st.cue(sid, shown) } }
    }

    private suspend fun dropIfStale(request: CueRequest): Boolean = lock.withLock {
        engine.stale(request).also { stale ->
            if (stale) {
                engine.dropStale()
                publish()
            }
        }
    }

    private suspend fun snippets(request: CueRequest): List<KbSnippet> {
        val kb = knowledge ?: return emptyList()
        val query = request.segment + " " + request.trigger.joinToString(" ")
        return guarded("kb") { kb.search(query, KB_SNIPPETS) }.orEmpty()
    }

    /**
     * A short summary of what was said since the last one: on a timer, or early when the model saw a topic close
     * ([boundary], at most every third of the period). Kept in the app and the saved insights, not shown on the glasses.
     */
    private suspend fun midSummary(boundary: Boolean) {
        val ins = insights ?: return
        if (!summaryLock.tryLock()) return
        try {
            val asOf = now()
            val (text, words) = lock.withLock {
                val since = lines.filter { it.at >= lastSummaryAt }.joinToString("\n") { it.text }
                since to engine.stats().words
            }
            if (words - lastSummaryWords < MIN_SUMMARY_WORDS) return
            if (boundary && (s.summaryEvery <= Duration.ZERO || now() - lastSummaryAt < s.summaryEvery / 3)) return
            val r = ins.summary(Prompts.MID_SUMMARY, text)
            if (r !is ProviderResult.Ok || r.value.isBlank()) return
            lock.withLock {
                summaries += MidSummary(now(), r.value)
                lastSummaryAt = asOf
                lastSummaryWords = words
                show { it.copy(summaries = summaries.toList()) }
            }
        } finally {
            summaryLock.unlock()
        }
    }

    /** "summary at close": one short card before the phone closes the session; skipped when the model is slow. */
    private suspend fun closingCard() {
        val ins = insights ?: return
        val transcript = lock.withLock { lines.joinToString("\n") { it.text } }
        if (transcript.isBlank()) return
        val r = withTimeoutOrNull(CLOSING_DEADLINE) { ins.summary(Prompts.CLOSING, transcript) }
        if (r !is ProviderResult.Ok || r.value.isBlank()) return
        val id = lock.withLock { ++tagId }
        if (port.cue(CueCard(id, CueKind.Summary, SUMMARY_TITLE, r.value)) == PortResult.Ok) delay(CLOSING_HOLD)
    }

    /** Summary, insights, the record, the knowledge base and the QuickList. Model failures leave those parts empty. */
    private suspend fun wrapUp() {
        val (plain, questions) = lock.withLock {
            lines.joinToString("\n") { it.text } to lines.map { it.text }.filter(RuleSignals::endsWithQuestion)
        }
        var summary = ""
        var result = SessionInsights(questions = questions)
        val ins = insights
        if (ins != null && plain.isNotBlank()) {
            when (val r = ins.summary(s.summaryPrompt, plain)) {
                is ProviderResult.Ok -> summary = r.value
                is ProviderResult.Failed -> ctx.log("conversate: summary failed: ${r.error.message}")
            }
            when (val r = ins.insights(plain, questions)) {
                is ProviderResult.Ok -> result = r.value
                is ProviderResult.Failed -> ctx.log("conversate: insights failed: ${r.error.message}")
            }
        }
        val done = lock.withLock {
            result = result.copy(talk = TalkRatio.of(turns), summaries = summaries.toList())
            finished(summary, result.toJson())
        }
        show { it.copy(running = false, partial = "", summary = summary, insights = result) }
        val sid = sessionId
        if (sid != null) store?.let { st -> guarded("store") { st.finish(sid, done) } }
        if (sid != null && plain.isNotBlank()) {
            knowledge?.let { kb -> guarded("kb") { kb.remember(sid, done.title, summary + "\n\n" + done.transcript, done.endedAt) } }
        }
        val sink = deps.quickList
        if (s.actionItemsToQuickList && sink != null && result.actionItems.isNotEmpty()) {
            when (val r = sink.add(result.actionItems, done.title)) {
                is SinkResult.Added -> ctx.log("conversate: ${r.count} action item(s) added to the QuickList")
                is SinkResult.Failed -> ctx.log("conversate: action items not added: ${r.reason}")
            }
        }
    }

    /** Under [lock]. */
    private fun finished(summary: String, insightsJson: String?) = FinishedSession(
        endedAt = ctx.clock.now(),
        title = title,
        transcript = lines.joinToString("\n") { line ->
            stamp(line.at) + " " + (line.speaker?.let { "$it: " } ?: "") + line.text
        },
        summary = summary,
        insightsJson = insightsJson,
        statsJson = statsJson(engine.stats(), runner.fallbacks),
    )

    /** Under [lock]. */
    private fun publish() {
        val stats = engine.stats()
        val shownLines = lines.takeLast(ConversateState.MAX_LINES)
        val shownCues = cues.toList()
        show { it.copy(stats = stats, lines = shownLines, cues = shownCues, partial = "") }
    }

    private inline fun show(change: (ConversateState) -> ConversateState) =
        state.update { if (it.id == stateId) change(it) else it }

    private fun captionResult(r: PortResult) {
        if (r != PortResult.Ok) warn("caption", "conversate: caption not shown: $r")
    }

    /** Logs [message] once per session for [key]. */
    private fun warn(key: String, message: String) {
        if (key in warned) return
        warned = warned + key
        ctx.log(message)
    }

    /** Store and knowledge-base errors (SQL) are logged once and cost only that part. */
    private suspend fun <T> guarded(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        warn(what, "conversate: $what failed: ${e::class.simpleName}: ${e.message}")
        null
    }

    private fun now(): Duration = started.elapsedNow()

    private fun stamp(at: Duration): String {
        val total = at.inWholeSeconds
        return "[" + (total / 60).toString().padStart(2, '0') + ":" + (total % 60).toString().padStart(2, '0') + "]"
    }

    companion object {
        /** Ours: a cue later than this is useless anyway (the staleness check usually drops it first). */
        val CUE_DEADLINE: Duration = 20.seconds

        /** Ours: how long the closing summary may take, and how long its card stays before the close. */
        val CLOSING_DEADLINE: Duration = 6.seconds
        val CLOSING_HOLD: Duration = 4.seconds
        const val SUMMARY_TITLE = "Summary"

        /** Ours: a mid-session summary needs this many new words. */
        const val MIN_SUMMARY_WORDS = 150

        /** Knowledge-base passages offered with one cue. */
        const val KB_SNIPPETS = 3
    }
}
