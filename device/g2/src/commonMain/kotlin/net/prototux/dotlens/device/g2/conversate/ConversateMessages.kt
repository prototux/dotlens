package net.prototux.nothingeven.device.g2.conversate

import g2.conversate.ConversateCommandId
import g2.conversate.ConversateControl
import g2.conversate.ConversateCtrlCmd
import g2.conversate.ConversateDataPackage
import g2.conversate.ConversateErrorCode
import g2.conversate.ConversateHeartBeat
import g2.conversate.ConversateInterfaceSwitchResponse
import g2.conversate.ConversateLangItem
import g2.conversate.ConversateLangSwitchResponse
import g2.conversate.ConversateMenuConfig
import g2.conversate.ConversatePrepNote
import g2.conversate.ConversatePrepNoteList
import g2.conversate.ConversatePrepNoteListItem
import g2.conversate.ConversatePrepNotePacket
import g2.conversate.ConversateSettings
import g2.conversate.ConversateTagData
import g2.conversate.ConversateTagType
import g2.conversate.ConversateTranscribeData
import net.prototux.nothingeven.core.device.conversate.ConversateSetup
import net.prototux.nothingeven.core.device.conversate.PrepNoteItem
import net.prototux.nothingeven.device.g2.evenai.ReplyChunks
import okio.ByteString.Companion.encodeUtf8

/**
 * Phone -> glasses Conversate messages (SID 0x0B, `conversate.proto` 2.4.1; table and flow in
 * `PROTOCOL_NATIVE.md` §5 and v1 `docs/CONVERSATE.md` §3). Ported from evenapp v1
 * `android/…/protocol/Native.kt` (`cvControl`, `cvNoteList`, `cvNotePacket`, `cvTranscribe`, `cvTag`,
 * `cvHeartbeat`). [v241] adds the fields only 2.4.1 firmware knows (menu config, languages).
 */
internal object ConversateMessages {
    /** v1's caps (`Native.kt` `utf8(text, n)`); the firmware's own buffer sizes are unverified on hardware. */
    const val NOTE_TITLE_BYTES = 64
    const val NOTE_PACKET_BYTES = 400
    const val TAG_TITLE_BYTES = 120
    const val TAG_TEXT_BYTES = 480
    const val CAPTION_BYTES = 480

    /** v1 lists at most 20 prep notes; the picker's own limit is unknown. */
    const val MAX_NOTES = 20

    fun start(msgId: Int, setup: ConversateSetup, noteTitle: String?, notePackets: Int, v241: Boolean): ByteArray =
        control(msgId, ConversateCtrlCmd.START, setup, noteTitle, notePackets, v241)

    /** `CONFIG` (5) carries the settings like START (v1 `cvControl`: settings for START and 5 only). */
    fun configure(msgId: Int, setup: ConversateSetup, v241: Boolean): ByteArray =
        control(msgId, ConversateCtrlCmd.CONFIG, setup, null, 0, v241)

    fun close(msgId: Int): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_CONTROL,
        magicRandom = msgId,
        ctrl = ConversateControl(cmd = ConversateCtrlCmd.CLOSE),
    ).encode()

    fun noteList(msgId: Int, notes: List<PrepNoteItem>, setup: ConversateSetup, v241: Boolean): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_PREP_NOTE_LIST,
        magicRandom = msgId,
        prepNoteList = ConversatePrepNoteList(
            list = notes.take(MAX_NOTES).map { ConversatePrepNoteListItem(id = it.id, title = fit(it.title, NOTE_TITLE_BYTES)) },
            menuConfig = if (v241) menu(setup) else null,
        ),
    ).encode()

    fun notePacket(msgId: Int, index: Int, text: String): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_PREP_NOTE_PACKET,
        magicRandom = msgId,
        prepNotePacket = ConversatePrepNotePacket(packetIndex = index, text = text.encodeUtf8()),
    ).encode()

    /** A caption longer than the buffer keeps its end: the newest words are the ones being read. */
    fun caption(msgId: Int, text: String, final: Boolean): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_TRANSCRIBE_DATA,
        magicRandom = msgId,
        transcribeData = ConversateTranscribeData(
            transcribeText = tail(text, CAPTION_BYTES).encodeUtf8(),
            transcribeEndFlag = if (final) 1 else 0,
        ),
    ).encode()

    /** v1 `cvTag`: the title in `tagText`, the body in `tagTextExtend`. */
    fun tag(msgId: Int, type: ConversateTagType, id: Int, title: String, text: String): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_TAG_DATA,
        magicRandom = msgId,
        tagData = ConversateTagData(
            tagType = type,
            tagText = fit(title, TAG_TITLE_BYTES),
            tagTextExtend = fit(text, TAG_TEXT_BYTES),
            tagId = id,
        ),
    ).encode()

    fun heartbeat(msgId: Int): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_HEART_BEAT,
        magicRandom = msgId,
        heartBeat = ConversateHeartBeat(),
    ).encode()

    fun interfaceSwitched(msgId: Int, captions: Boolean, cues: Boolean, accepted: Boolean): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_APP_RESPONSE_INTERFACE_SWITCH,
        magicRandom = msgId,
        interfaceSwitchRsp = ConversateInterfaceSwitchResponse(
            errCode = if (accepted) ConversateErrorCode.CONVERSATE_SUCCESS else ConversateErrorCode.CONVERSATE_ERR_FAIL,
            transcribe = flag(captions),
            aiCue = flag(cues),
        ),
    ).encode()

    fun languageSwitched(msgId: Int, accepted: Boolean): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_APP_RESPONSE_LANG_SWITCH,
        magicRandom = msgId,
        langSwitchRsp = ConversateLangSwitchResponse(
            errCode = if (accepted) ConversateErrorCode.CONVERSATE_SUCCESS else ConversateErrorCode.CONVERSATE_ERR_FAIL,
        ),
    ).encode()

    /** The prep note as `PREP_NOTE_PACKET` texts of at most [NOTE_PACKET_BYTES] (v1 streams 400 at a time). */
    fun notePackets(text: String): List<String> = if (text.isEmpty()) emptyList() else ReplyChunks.split(text, NOTE_PACKET_BYTES)

    /** [text] cut to its last [maxBytes] UTF-8 bytes, whole words where one fits. */
    fun tail(text: String, maxBytes: Int): String {
        var t = text
        while (t.encodeToByteArray().size > maxBytes) {
            val space = t.indexOf(' ')
            t = if (space in 0 until t.length - 1) t.substring(space + 1) else t.substring(if (t[0].isHighSurrogate()) 2 else 1)
        }
        return t
    }

    private fun control(
        msgId: Int,
        cmd: ConversateCtrlCmd,
        setup: ConversateSetup,
        noteTitle: String?,
        notePackets: Int,
        v241: Boolean,
    ): ByteArray = ConversateDataPackage(
        commandId = ConversateCommandId.CONVERSATE_CONTROL,
        magicRandom = msgId,
        ctrl = ConversateControl(
            cmd = cmd,
            settings = ConversateSettings(
                aiCue = flag(setup.cues),
                transcribe = flag(setup.captions),
                autoPopEn = flag(setup.autoPop),
                useAudio = flag(setup.glassesMic),
                // Seconds, as v1 sent `cue_seconds`; unverified on hardware.
                cueDuration = setup.cueDuration.inWholeSeconds.toInt(),
            ),
            noteInfo = noteTitle?.let { ConversatePrepNote(title = fit(it, NOTE_TITLE_BYTES), totalPackets = notePackets) },
            langList = if (v241) languages(setup) else emptyList(),
            curLangKey = if (v241) setup.language.orEmpty().encodeUtf8() else okio.ByteString.EMPTY,
        ),
    ).encode()

    private fun menu(setup: ConversateSetup) = ConversateMenuConfig(
        transcribe = flag(setup.captions),
        aiCue = flag(setup.cues),
        langList = languages(setup),
        curLangKey = setup.language.orEmpty().encodeUtf8(),
    )

    private fun languages(setup: ConversateSetup) =
        setup.languages.map { ConversateLangItem(key = it.key.encodeUtf8(), text = it.label.encodeUtf8()) }

    private fun fit(text: String, maxBytes: Int) = ReplyChunks.truncate(text, maxBytes).encodeUtf8()

    private fun flag(on: Boolean) = if (on) 1 else 0
}
