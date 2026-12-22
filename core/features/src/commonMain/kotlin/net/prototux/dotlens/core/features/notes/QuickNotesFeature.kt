package net.prototux.dotlens.core.features.notes

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.FallbackAudioIn
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.notes.QuickNote
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.device.notes.Recording
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider
import net.prototux.dotlens.core.providers.stt.Utterance

/**
 * Notes for glasses that keep some themselves ([QuickNotePort], the G1): the first of the user's notes go to the
 * dashboard, speech recorded on the glasses becomes notes, and a note can be dictated from the phone with its text on
 * the lens. [NotesFeature] holds the notes and is the one for glasses with a notes app.
 */
class QuickNotesFeature(private val notes: NotesFeature, private val deps: NotesDeps) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(QuickNotePort)
    override val settings: SettingsSchema = NotesSettings.schema

    private enum class Phase { Off, Listening, Finishing }

    private val phase = MutableStateFlow(Phase.Off)
    private val dictations = Channel<Unit>(Channel.CONFLATED)
    private val dictated = MutableStateFlow<String?>(null)

    /** The text of the note being dictated so far; null when none is. */
    val dictation: StateFlow<String?> = dictated.asStateFlow()

    /** False when glasses with quick notes are not connected, or a dictation already runs. */
    fun startDictation(): Boolean = running && phase.compareAndSet(Phase.Off, Phase.Listening).also { if (it) dictations.trySend(Unit) }

    /** Ends the dictation and keeps the note. */
    fun finishDictation(): Boolean = phase.compareAndSet(Phase.Listening, Phase.Finishing)

    @kotlin.concurrent.Volatile
    private var running = false

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(QuickNotePort) ?: return
        try {
            running = true
            coroutineScope {
                launch { showNotes(ctx, port) }
                launch { collectRecordings(ctx, port) }
                for (start in dictations) dictate(ctx, port)
            }
        } finally {
            running = false
            phase.value = Phase.Off
            dictated.value = null
        }
    }

    private suspend fun showNotes(ctx: FeatureContext, port: QuickNotePort) {
        val shown = arrayOfNulls<QuickNote>(port.slots)
        var first = true
        while (true) {
            val seen = notes.edits.value
            val list = notes.current()
            if (list != null) {
                val wanted = list.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.modified }).take(port.slots)
                for (slot in shown.indices) {
                    val note = wanted.getOrNull(slot)?.let { QuickNote(it.title, it.body) }
                    if (!first && shown[slot] == note) continue
                    val r = port.show(slot, note)
                    if (r == PortResult.Ok) shown[slot] = note else ctx.log("quick notes: note ${slot + 1} not shown: $r")
                }
                first = false
            }
            // Notes also change on the server, or in another app.
            withTimeoutOrNull(REFRESH) { notes.edits.first { it != seen } }
        }
    }

    /** A recording leaves the glasses only once its text is saved, so nothing is lost while speech to text is down. */
    private suspend fun collectRecordings(ctx: FeatureContext, port: QuickNotePort): Unit = coroutineScope {
        val saved = HashSet<Long>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch { port.recordings.collect { wake.trySend(Unit) } }
        delay(SETTLE)
        while (true) {
            for (r in port.list().orEmpty().sortedBy { it.endedAt }) {
                if (r.key in saved || import(ctx, port, r)) {
                    saved += r.key
                    port.delete(r).let { if (it != PortResult.Ok) ctx.log("quick notes: recording ${r.id} not deleted: $it") }
                }
            }
            withTimeoutOrNull(RETRY) { wake.receive() }
        }
    }

    private suspend fun import(ctx: FeatureContext, port: QuickNotePort, r: Recording): Boolean {
        val stt = stt(ctx) ?: run {
            ctx.log("quick notes: a recording waits on the glasses: no speech to text is set up")
            return false
        }
        val audio = port.fetch(r) ?: return false
        val text = when (val t = stt.transcribe(Utterance(audio, final = true), SttOptions(language = NotesSettings.from(ctx.settings.value).language))) {
            is ProviderResult.Ok -> t.value.text.trim()
            is ProviderResult.Failed -> {
                ctx.log("quick notes: a recording waits on the glasses: ${t.error}")
                return false
            }
        }
        // Silence, or a touch by mistake: nothing to keep.
        if (text.isEmpty()) return true
        return keep(ctx, text)
    }

    private suspend fun dictate(ctx: FeatureContext, port: QuickNotePort) {
        dictated.value = ""
        try {
            val stt = stt(ctx)
            val glasses = ctx.port(MicPort)?.hub
            val phone = deps.audioIn
            val mic = if (glasses != null && phone != null) FallbackAudioIn(glasses, phone) { ctx.log("quick notes: $it") } else glasses ?: phone
            if (stt == null || mic == null) {
                ctx.log("quick notes: no ${if (stt == null) "speech to text" else "microphone"} for a dictation")
                return
            }
            port.startDictation().let { if (it != PortResult.Ok) ctx.log("quick notes: the dictation is not shown: $it") }
            val dictation = Dictation(stt, SttOptions(language = NotesSettings.from(ctx.settings.value).language))
            // Ends the microphone, not the upload of what it heard.
            val speech = mic.capture().takeWhile { phase.value == Phase.Listening }
            val result = dictation.run(speech) { text ->
                dictated.value = text
                port.dictated(text, final = false)
            }
            when (result) {
                is ProviderResult.Ok -> if (result.value.isNotEmpty()) {
                    dictated.value = result.value
                    port.dictated(result.value, final = true)
                    keep(ctx, result.value)
                }
                is ProviderResult.Failed -> {
                    ctx.log("quick notes: the dictation was not understood: ${result.error}")
                    // The last guess is better than nothing.
                    dictated.value?.takeIf { it.isNotEmpty() }?.let { keep(ctx, it) }
                }
            }
        } finally {
            withContext(NonCancellable) { port.stopDictation() }
            dictated.value = null
            phase.value = Phase.Off
        }
    }

    private suspend fun keep(ctx: FeatureContext, text: String): Boolean = when (val w = notes.save(title(text), text)) {
        is NoteWrite.Saved -> true
        else -> false.also { ctx.log("quick notes: a note was not saved: $w") }
    }

    private fun title(text: String): String {
        val line = text.lineSequence().first()
        return if (line.length <= TITLE) line else line.take(TITLE).substringBeforeLast(' ') + "…"
    }

    private suspend fun stt(ctx: FeatureContext): SttProvider? = deps.stt() ?: ctx.providers.first(SttProvider)

    companion object {
        val ID = FeatureId("quick_notes")

        /** Ours, but for the pause after connecting, which is the official app's. */
        private val REFRESH: Duration = 5.minutes
        private val RETRY: Duration = 10.minutes
        private val SETTLE: Duration = 4.seconds
        private const val TITLE = 40
    }
}
