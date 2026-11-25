package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAIAnalyseInfo
import g2.even_ai.EvenAIAskInfo
import g2.even_ai.EvenAIConfig
import g2.even_ai.EvenAIControl
import g2.even_ai.EvenAIDataPackage
import g2.even_ai.EvenAIHeartbeat
import g2.even_ai.EvenAIHistory
import g2.even_ai.EvenAIHomeInfo
import g2.even_ai.EvenAIPromptInfo
import g2.even_ai.EvenAIReplyInfo
import g2.even_ai.EvenAISkillInfo
import g2.even_ai.EvenAISuggestion
import g2.even_ai.eEvenAICommandId
import g2.even_ai.eEvenAIPrompt
import g2.even_ai.eEvenAIStatus
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.device.Suggestion
import okio.ByteString.Companion.encodeUtf8

/**
 * The 2.4.1 ids of one message: [session] goes in `EvenAIDataPackage.sessionId`, [turn] and [id] in the
 * `turnId`/`id` of ASK, REPLY, SKILL and PROMPT. All zero for 2.3.2 firmware, which proto3 then leaves out,
 * so the bytes are the 2.3.2 shape.
 */
internal data class AiIds(val session: Int = 0, val turn: Long = 0, val id: Long = 0) {
    companion object {
        val NONE = AiIds()
    }
}

/**
 * Phone -> glasses Even AI messages (SID 7, `even_ai.proto` 2.4.1; flow and shapes in `PROTOCOL_NATIVE.md`
 * §1.1-§1.4). Each package carries exactly the payload its command names (§0.2).
 */
internal object EvenAiMessages {
    /** `EvenAIConfig.streamSpeed` the official app sends (§1.3, VERIFIED by sniffing in [M]). */
    const val STREAM_SPEED = 32

    /** `voiceSwitch` is left out when off, as the official app does (§1.3); proto3 drops the 0 itself. */
    fun config(msgId: Int, wakeWord: Boolean, autoExitS: Int?): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.CONFIG,
        magicRandom = msgId,
        config = EvenAIConfig(voiceSwitch = if (wakeWord) 1 else 0, streamSpeed = STREAM_SPEED, autoExitTimeoutS = autoExitS ?: 0),
    ).encode()

    fun ctrl(msgId: Int, status: eEvenAIStatus, session: Int): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.CTRL,
        magicRandom = msgId,
        ctrl = EvenAIControl(status = status),
        sessionId = session,
    ).encode()

    /** `sendAsr` (§1.3). [replaceFrom] 0 means [text] is the whole question. */
    fun ask(msgId: Int, text: String, replaceFrom: Int, ids: AiIds): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.ASK,
        magicRandom = msgId,
        askInfo = EvenAIAskInfo(text = text.encodeUtf8(), replaceFrom = replaceFrom, turnId = ids.turn, id = ids.id),
        sessionId = ids.session,
    ).encode()

    /** `sendAnalyzeLoading` (§1.3, INFERRED): the card's thinking state. An empty payload, `32 00`. */
    fun analyse(msgId: Int, session: Int): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.ANALYSE,
        magicRandom = msgId,
        analyseInfo = EvenAIAnalyseInfo(),
        sessionId = session,
    ).encode()

    /**
     * `sendAIReplay`: text and `fTextEnd` on the last packet only, no `cmdCnt` or `streamEnable`, as the official
     * app sends it (v1 `ai_reply_text`). That packets append to each other is v1's reading; unverified by a capture.
     */
    fun reply(msgId: Int, text: String, end: Boolean, ids: AiIds): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.REPLY,
        magicRandom = msgId,
        replyInfo = EvenAIReplyInfo(text = text.encodeUtf8(), fTextEnd = if (end) 1 else 0, turnId = ids.turn, id = ids.id),
        sessionId = ids.session,
    ).encode()

    fun skill(msgId: Int, info: EvenAISkillInfo, session: Int): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.SKILL,
        magicRandom = msgId,
        skillInfo = info,
        sessionId = session,
    ).encode()

    fun prompt(msgId: Int, prompt: AiPrompt, ids: AiIds): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.PROMPT,
        magicRandom = msgId,
        promptInfo = EvenAIPromptInfo(promptType = promptType(prompt), turnId = ids.turn, id = ids.id),
        sessionId = ids.session,
    ).encode()

    /** `sendEvenHeartbeat` (§1.4 step 9); the glasses echo it. */
    fun heartbeat(msgId: Int, count: Int, session: Int): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.HEARTBEAT,
        magicRandom = msgId,
        heartbeat = EvenAIHeartbeat(hbCnt = count),
        sessionId = session,
    ).encode()

    fun home(msgId: Int, greeting: String, suggestions: List<Suggestion>): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.HOME,
        magicRandom = msgId,
        homeInfo = EvenAIHomeInfo(
            greeting = greeting.encodeUtf8(),
            suggestions = suggestions.map { EvenAISuggestion(suggestionId = it.id, text = it.text.encodeUtf8()) },
        ),
    ).encode()

    fun history(msgId: Int, history: EvenAIHistory, session: Int): ByteArray = EvenAIDataPackage(
        commandId = eEvenAICommandId.HISTORY,
        magicRandom = msgId,
        history = history,
        sessionId = session,
    ).encode()

    fun promptType(p: AiPrompt): eEvenAIPrompt = when (p) {
        AiPrompt.NetworkError -> eEvenAIPrompt.NETWORK_ERR
        AiPrompt.Disconnected -> eEvenAIPrompt.BLE_DISCONNECT
        AiPrompt.ServerError -> eEvenAIPrompt.SERVER_ERR
        AiPrompt.NotUnderstood -> eEvenAIPrompt.TROUBLE_UNDERSTAND
        AiPrompt.Unsupported -> eEvenAIPrompt.COMMAND_UNSUPPORT
        AiPrompt.AudioError -> eEvenAIPrompt.AUDIO_ERROR
        AiPrompt.SpeechServerError -> eEvenAIPrompt.ASR_SERVER_ERR
        AiPrompt.AiServerError -> eEvenAIPrompt.AI_SERVER_ERR
        AiPrompt.ActionFailed -> eEvenAIPrompt.COMMAND_EXE_FAIL
    }
}
