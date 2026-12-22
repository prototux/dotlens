package net.prototux.dotlens.core.features.transcribe

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import net.prototux.dotlens.core.device.LanguagePair
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TeleprompterMode
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TeleprompterRequest
import net.prototux.dotlens.core.device.TeleprompterScript
import net.prototux.dotlens.core.device.TeleprompterStart
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.device.TranslateLanguage
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.TranslateRequest
import net.prototux.dotlens.core.features.notes.NoteSink
import net.prototux.dotlens.core.features.teleprompt.PromptScript
import net.prototux.dotlens.core.features.teleprompt.ScriptLibrary
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider
import net.prototux.dotlens.core.providers.stt.Transcript
import net.prototux.dotlens.core.providers.stt.Utterance
import net.prototux.dotlens.core.providers.translate.TranslateProvider
import kotlin.time.Instant

/** A final utterance gets the next of [finals] (the last repeats); a growing one the first word of it. */
class ScriptedStt(vararg finals: String) : SttProvider {
    private val queue = ArrayDeque(finals.toList())
    val options = mutableListOf<SttOptions>()
    var fail = false

    override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
        options += o
        if (fail) return ProviderResult.Failed(ProviderError.Network("stt down"))
        val text = if (utterance.final && queue.size > 1) queue.removeFirst() else queue.first()
        return ProviderResult.Ok(Transcript(if (utterance.final) text else text.substringBefore(' '), utterance.final))
    }
}

class FakeTranslator(var fail: Boolean = false) : TranslateProvider {
    val calls = mutableListOf<Triple<String, String?, String?>>()

    override suspend fun translate(text: String, source: String?, target: String?): ProviderResult<String> {
        calls += Triple(text, source, target)
        if (fail) return ProviderResult.Failed(ProviderError.Network("translator down"))
        return ProviderResult.Ok("[$target] $text")
    }
}

class FakeTranslatePort : TranslatePort {
    override val requests = MutableSharedFlow<TranslateRequest>()
    val opens = mutableListOf<Pair<LanguagePair, List<TranslateLanguage>>>()
    val results = mutableListOf<Triple<String, String, Boolean>>()
    var closes = 0
    var openAnswer: PortResult = PortResult.Ok

    override suspend fun open(pair: LanguagePair, languages: List<TranslateLanguage>): PortResult {
        opens += pair to languages
        return openAnswer
    }

    override suspend fun result(source: String, translation: String, final: Boolean): PortResult {
        results += Triple(source, translation, final)
        return PortResult.Ok
    }

    override suspend fun close(): PortResult {
        closes++
        return PortResult.Ok
    }
}

class FakeTranscribePort : TranscribePort {
    override val requests = MutableSharedFlow<TranscribeRequest>()
    val captions = mutableListOf<Pair<String, Boolean>>()
    var opens = 0
    var closes = 0

    /** Set: the close waits for it, like a write on a link that is going away. */
    var closeGate: CompletableDeferred<Unit>? = null
    var openAnswer: PortResult = PortResult.Ok

    override suspend fun open(): PortResult {
        opens++
        return openAnswer
    }

    override suspend fun caption(text: String, final: Boolean): PortResult {
        captions += text to final
        return PortResult.Ok
    }

    override suspend fun close(): PortResult {
        closes++
        closeGate?.await()
        return PortResult.Ok
    }
}

class FakeTeleprompterPort : TeleprompterPort {
    override val requests = MutableSharedFlow<TeleprompterRequest>()
    val lists = mutableListOf<Pair<List<TeleprompterScript>, TeleprompterMode>>()
    val starts = mutableListOf<TeleprompterStart>()
    val follows = mutableListOf<Int>()
    var stops = 0

    override suspend fun list(scripts: List<TeleprompterScript>, mode: TeleprompterMode): PortResult {
        lists += scripts to mode
        return PortResult.Ok
    }

    override suspend fun start(start: TeleprompterStart): PortResult {
        starts += start
        return PortResult.Ok
    }

    override suspend fun follow(position: Int): PortResult {
        follows += position
        return PortResult.Ok
    }

    override suspend fun stop(): PortResult {
        stops++
        return PortResult.Ok
    }
}

class FakeScripts(vararg scripts: PromptScript) : ScriptLibrary {
    val all = scripts.toMutableList()
    val used = mutableListOf<Long>()

    override suspend fun recent(limit: Int): List<PromptScript> = all.take(limit)
    override suspend fun script(id: Long): PromptScript? = all.firstOrNull { it.id == id }
    override suspend fun used(id: Long, at: Instant) {
        used += id
    }
}

class FakeNotes(private val answer: (String, String) -> NoteWrite) : NoteSink {
    val saved = mutableListOf<Pair<String, String>>()

    override suspend fun save(title: String, body: String): NoteWrite {
        saved += title to body
        return answer(title, body)
    }

    companion object {
        fun saving() = FakeNotes { title, body -> NoteWrite.Saved(Note("n1", title, body, pinned = false, Instant.fromEpochSeconds(0), version = null)) }
        fun failing() = FakeNotes { _, _ -> NoteWrite.Failed(ProviderError.Source("notes folder gone")) }
    }
}
