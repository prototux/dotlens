package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.FallbackAudioIn
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.conversate.ConversatePort
import net.prototux.nothingeven.core.device.conversate.ConversateRequest
import net.prototux.nothingeven.core.device.conversate.ConversateSetup
import net.prototux.nothingeven.core.device.conversate.PrepNote
import net.prototux.nothingeven.core.device.conversate.PrepNoteItem
import net.prototux.nothingeven.core.features.FeatureContext

/**
 * The glasses' Conversate screen as a state machine, one input at a time: the prep-note list, starting a
 * session (glasses or phone), the wearer's switches and dwell reports, and the end. The session runs beside it;
 * its wrap-up (summary, insights) runs in [scope] so the next request is not kept waiting.
 */
internal class ConversateHost(
    private val port: ConversatePort,
    private val ctx: FeatureContext,
    private val settings: StateFlow<ConversateSettings>,
    private val deps: ConversateDeps,
    private val state: MutableStateFlow<ConversateState>,
    private val scope: CoroutineScope,
) {
    sealed interface Input {
        data class Request(val request: ConversateRequest) : Input

        data class Start(val noteDocId: Long?) : Input

        data object Stop : Input
    }

    private val inputs = Channel<Input>(Channel.UNLIMITED)
    private var listed: Map<Int, PrepNoteDoc> = emptyMap()
    private var session: ConversateSession? = null
    private var job: Job? = null

    fun post(input: Input): Boolean = inputs.trySend(input).isSuccess

    suspend fun run() {
        for (input in inputs) handle(input)
    }

    /** The feature stopped mid-session (link lost): the transcript so far is saved. */
    suspend fun lost() {
        val s = session ?: return
        session = null
        job?.cancel()
        s.saveRaw()
        state.update { it.copy(running = false, partial = "", problem = "the glasses disconnected during the session") }
    }

    private suspend fun handle(input: Input) {
        when (input) {
            is Input.Start -> start(input.noteDocId?.let { id -> notes().firstOrNull { it.docId == id } })
            Input.Stop -> end(EndReason.Phone)
            is Input.Request -> request(input.request)
        }
    }

    private suspend fun request(r: ConversateRequest) {
        when (r) {
            ConversateRequest.PrepNotesWanted -> listNotes()
            is ConversateRequest.NoteSelected -> start(listed[r.id])
            ConversateRequest.NoteSkipped, ConversateRequest.Started -> start(null)
            ConversateRequest.Closed -> end(EndReason.GlassesClosed)
            ConversateRequest.EndRequested -> end(EndReason.WearerEnded)
            ConversateRequest.Paused -> session?.pause(true)
            ConversateRequest.Resumed -> session?.pause(false)
            is ConversateRequest.SwitchInterface -> {
                session?.switch(r.captions, r.cues)
                answer("interface switch", port.interfaceSwitched(r.captions, r.cues, accepted = session != null))
            }
            is ConversateRequest.SwitchLanguage -> {
                session?.setLanguage(r.key)
                answer("language switch", port.languageSwitched(accepted = session != null))
            }
            is ConversateRequest.CueViewed -> session?.viewed(r.id, r.shown)
            is ConversateRequest.Refused -> ctx.log("conversate: the glasses refused a command (code ${r.code})")
        }
    }

    /** v1: list the prep notes; with none and `autostart_without_notes`, start straight away. */
    private suspend fun listNotes() {
        val notes = notes()
        listed = notes.mapIndexed { i, n -> i + 1 to n }.toMap()
        answer("prep-note list", port.prepNotes(listed.map { (id, n) -> PrepNoteItem(id, n.title) }, setup(settings.value)))
        if (notes.isEmpty() && settings.value.autostartWithoutNotes) start(null)
    }

    private suspend fun start(note: PrepNoteDoc?) {
        if (session != null) return
        val s = settings.value
        val r = port.start(setup(s), note?.let { PrepNote(it.title, it.body) })
        if (r != PortResult.Ok) {
            ctx.log("conversate: the glasses did not start the session: $r")
            state.update { it.copy(problem = "the glasses did not start the session ($r)") }
            return
        }
        val services = try {
            deps.services(ctx.providers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.log("conversate: providers unavailable: ${e::class.simpleName}")
            ConversateServices()
        }
        val created = ConversateSession(port, s, services, deps, note, ctx, state)
        created.open()
        session = created
        val audio = audioIn()
        job = scope.launch { created.run(audio) }
    }

    private suspend fun end(reason: EndReason) {
        val s = session ?: return
        session = null
        job?.cancelAndJoin()
        job = null
        scope.launch { s.finish(reason) }
    }

    private suspend fun notes(): List<PrepNoteDoc> {
        val kb = deps.knowledge ?: return emptyList()
        return try {
            kb.prepNotes(MAX_NOTES)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.log("conversate: prep notes unavailable: ${e::class.simpleName}")
            emptyList()
        }
    }

    /** The glasses' own microphone (they stream it during a session), else the phone's. */
    private fun audioIn(): AudioIn? {
        val glasses = ctx.port(MicPort)?.native
        val phone = deps.phoneMic
        return when {
            glasses != null && phone != null -> FallbackAudioIn(glasses, phone, onFallback = { ctx.log("conversate: $it, using ${phone.name}") })
            else -> glasses ?: phone
        }
    }

    private fun setup(s: ConversateSettings) = ConversateSetup(
        captions = s.captions,
        cues = s.cues,
        glassesMic = ctx.port(MicPort) != null,
        cueDuration = s.cueDuration,
        language = s.language.ifBlank { null },
    )

    private fun answer(what: String, r: PortResult) {
        if (r != PortResult.Ok) ctx.log("conversate: $what not confirmed: $r")
    }

    private companion object {
        /** v1 lists at most 20 prep notes. */
        const val MAX_NOTES = 20
    }
}
