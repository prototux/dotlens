package net.prototux.nothingeven.device.g2.translate

import g2.translate.TranslateCmd
import g2.translate.TranslateControl
import g2.translate.TranslateDataPackage
import g2.translate.TranslateHeartBeat
import g2.translate.TranslateLangItem
import g2.translate.TranslateLangSwitchResponse
import g2.translate.TranslateResult
import g2.translate.eTranslateCommandId
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.device.TranslateRequest
import net.prototux.nothingeven.device.g2.evenai.ReplyChunks
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import okio.ByteString.Companion.encodeUtf8

/**
 * Phone <-> glasses Translate messages (SID 5, `translate.proto` 2.4.1; commands and flow in evenapp v1
 * `docs/PROTOCOL_NATIVE.md` §6). Ported from evenapp v1 `python/eveng2/protocol/native.py` (`tr_*`).
 */
internal object TranslateMessages {
    /** `service_id_def.proto` SID 5, `ServiceTable` key "translate". */
    const val SID = 5

    /**
     * `useAudio` (f3) asks the glasses to stream their own microphone, which [net.prototux.nothingeven.core.device.audio.MicPort.native]
     * listens to. v1's Kotlin app sent 1; its Python app left it unset and armed the EvenHub mic instead, which
     * needs a Hub page. Unverified on hardware.
     */
    const val USE_GLASSES_MIC = 1

    /** v1 `tr_result`: each text is cut to 480 B (the firmware's buffer size is not known). */
    const val MAX_TEXT_BYTES = 480

    /** `errorCode 66` (`MAGIC_DUPLICATE`, §6): a magic repeated too soon; not in the 2.4.1 enum, so read raw. */
    const val MAGIC_DUPLICATE = 66

    private const val RESP_FIELD = 7

    /**
     * CTRL OPEN with `langList`, `srcKey` and `dstKey`: without the list the glasses' language picker has
     * nothing to show and "closes itself" (v1 README, fixed after the first hardware report).
     */
    fun open(msgId: Int, pair: LanguagePair, languages: List<TranslateLanguage>): ByteArray = TranslateDataPackage(
        commandId = eTranslateCommandId.TRANSLATE_CTRL,
        magicRandom = msgId,
        ctrl = TranslateControl(
            cmd = TranslateCmd.OPEN,
            languagePair = "${pair.source}>${pair.target}".encodeUtf8(),
            useAudio = USE_GLASSES_MIC,
            langList = languages.map { TranslateLangItem(key = it.key.encodeUtf8(), text = it.name.encodeUtf8()) },
            srcKey = pair.source.encodeUtf8(),
            dstKey = pair.target.encodeUtf8(),
        ),
    ).encode()

    fun close(msgId: Int): ByteArray = TranslateDataPackage(
        commandId = eTranslateCommandId.TRANSLATE_CTRL,
        magicRandom = msgId,
        ctrl = TranslateControl(cmd = TranslateCmd.CLOSE),
    ).encode()

    fun result(msgId: Int, source: String, translation: String, final: Boolean): ByteArray = TranslateDataPackage(
        commandId = eTranslateCommandId.TRANSLATE_RESULT,
        magicRandom = msgId,
        result = TranslateResult(
            srcText = ReplyChunks.truncate(source, MAX_TEXT_BYTES).encodeUtf8(),
            dstText = ReplyChunks.truncate(translation, MAX_TEXT_BYTES).encodeUtf8(),
            endFlag = if (final) 1 else 0,
        ),
    ).encode()

    fun heartbeat(msgId: Int): ByteArray = TranslateDataPackage(
        commandId = eTranslateCommandId.TRANSLATE_HEARTBEAT,
        magicRandom = msgId,
        heartbeat = TranslateHeartBeat(),
    ).encode()

    /** The answer a language pick needs before the pair changes (§6). */
    fun languageAccepted(msgId: Int): ByteArray = TranslateDataPackage(
        commandId = eTranslateCommandId.TRANSLATE_APP_RESPONSE_LANG_SWITCH,
        magicRandom = msgId,
        langSwitchRsp = TranslateLangSwitchResponse(),
    ).encode()

    /** A glasses notify as a request; null for frames that need none (mode switch, replies). */
    fun request(p: TranslateDataPackage): TranslateRequest? = when (p.commandId) {
        eTranslateCommandId.TRANSLATE_NOTIFY -> when (p.notify?.cmd) {
            TranslateCmd.OPEN -> TranslateRequest.Opened
            TranslateCmd.RESUME -> TranslateRequest.Resumed
            TranslateCmd.PAUSE -> TranslateRequest.Paused
            TranslateCmd.CLOSE -> TranslateRequest.Closed
            else -> null
        }
        eTranslateCommandId.TRANSLATE_OS_REQUEST_LANG_SWITCH ->
            p.langSwitchReq?.langKey?.utf8()?.trim()?.takeIf { it.isNotEmpty() }?.let { TranslateRequest.LanguagePicked(it) }
        else -> null
    }

    /** The raw COMM_RESP error code of a reply (0 for success or an echo), read past the enum. */
    fun errorCode(reply: G2Reply): Int? {
        val decoded = (reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded ?: return null
        if ((decoded.body as? TranslateDataPackage)?.commandId != eTranslateCommandId.COMM_RESP) return 0
        val resp = ProtoPeek.lengthDelimited(decoded.message.payload, RESP_FIELD) ?: return 0
        return ProtoPeek.topLevelVarints(resp)?.get(1)?.toInt() ?: 0
    }
}
