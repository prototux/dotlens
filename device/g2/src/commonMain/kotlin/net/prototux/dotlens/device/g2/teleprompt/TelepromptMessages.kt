package net.prototux.nothingeven.device.g2.teleprompt

import g2.teleprompt.TelepromptAISync
import g2.teleprompt.TelepromptCommandId
import g2.teleprompt.TelepromptControl
import g2.teleprompt.TelepromptCtrlCmd
import g2.teleprompt.TelepromptDataPackage
import g2.teleprompt.TelepromptFileInfo
import g2.teleprompt.TelepromptFileList
import g2.teleprompt.TelepromptHeartBeat
import g2.teleprompt.TelepromptMenuConfig
import g2.teleprompt.TelepromptMode
import g2.teleprompt.TelepromptModeSwitchResponse
import g2.teleprompt.TelepromptPageData
import g2.teleprompt.TelepromptScrollMode
import g2.teleprompt.TelepromptSetting
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.device.TeleprompterStart
import net.prototux.nothingeven.device.g2.evenai.ReplyChunks
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.teleprompt.TeleprompterLayout.Companion.LINES_PER_PAGE
import net.prototux.nothingeven.device.g2.transport.G2Reply
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt

/**
 * Phone -> glasses Teleprompt messages (SID 6, `teleprompt.proto` 2.4.1, evenapp v1 `docs/PROTOCOL_NATIVE.md`
 * §4). Ported from evenapp v1 `python/eveng2/protocol/native.py` (`tp_*`) and `native/teleprompt.py`.
 */
internal object TelepromptMessages {
    /** `service_id_def.proto` SID 6, `ServiceTable` key "teleprompt". */
    const val SID = 6

    /** §4.1 [F]: the file list holds at most 20 files, ids up to 64 B and names up to 128 B. */
    const val MAX_FILES = 20
    const val MAX_FILE_ID_BYTES = 64
    const val MAX_FILE_NAME_BYTES = 128

    /** v1's floor for the auto speed (`max(30, wpm)`). */
    const val MIN_WPM = 30

    private const val RESP_FIELD = 12

    fun start(msgId: Int, layout: TeleprompterLayout, s: TeleprompterStart, line: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_CONTROL,
        magicRandom = msgId,
        ctrl = TelepromptControl(
            cmd = TelepromptCtrlCmd.START,
            startSettings = TelepromptSetting(
                mode = mode(s.mode),
                startPageId = line / LINES_PER_PAGE,
                startLineId = line % LINES_PER_PAGE,
                totalPages = layout.pageCount,
                totalLines = layout.lines.size,
                displayWidth = TeleprompterLayout.DISPLAY_WIDTH,
                scrollIntervalMs = scrollIntervalMs(s.wordsPerMinute, layout.wordsPerLine),
                countdownSeconds = s.countdown.inWholeSeconds.toInt(),
                displayLines = TeleprompterLayout.DISPLAY_LINES,
                // v1 sends pagination for auto and continuous otherwise; what each does on the glasses is unverified.
                scrollMode = if (s.mode == TeleprompterMode.Auto) TelepromptScrollMode.SCROLL_MODE_PAGINATION else TelepromptScrollMode.SCROLL_MODE_CONTINUOUS,
            ),
        ),
    ).encode()

    fun close(msgId: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_CONTROL,
        magicRandom = msgId,
        ctrl = TelepromptControl(cmd = TelepromptCtrlCmd.CLOSE),
    ).encode()

    fun page(msgId: Int, layout: TeleprompterLayout, index: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_PAGE_DATA,
        magicRandom = msgId,
        pageData = TelepromptPageData(pageId = index, pageLineCount = layout.page(index).size, pageText = layout.pageText(index).encodeUtf8()),
    ).encode()

    /** `charId` stays 0 as in v1: what the firmware does with it is unknown. */
    fun aiSync(msgId: Int, line: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_PAGE_AI_SYNC,
        magicRandom = msgId,
        aiSync = TelepromptAISync(pageId = line / LINES_PER_PAGE, lineId = line % LINES_PER_PAGE),
    ).encode()

    fun fileList(msgId: Int, scripts: List<TeleprompterScript>, menuMode: TeleprompterMode): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_FILE_LIST,
        magicRandom = msgId,
        fileList = TelepromptFileList(
            files = scripts.take(MAX_FILES).map {
                TelepromptFileInfo(
                    fileId = ReplyChunks.truncate(it.id, MAX_FILE_ID_BYTES).encodeUtf8(),
                    filename = ReplyChunks.truncate(it.title, MAX_FILE_NAME_BYTES).encodeUtf8(),
                )
            },
            menuConfig = TelepromptMenuConfig(mode = mode(menuMode)),
        ),
    ).encode()

    fun modeAccepted(msgId: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_APP_RESPONSE_MODE_SWITCH,
        magicRandom = msgId,
        modeSwitchRsp = TelepromptModeSwitchResponse(),
    ).encode()

    /** `HEART_BEAT` with the phone's position (v1 sent it every 5-6 s; the os fields are the glasses'). */
    fun heartbeat(msgId: Int, line: Int): ByteArray = TelepromptDataPackage(
        commandId = TelepromptCommandId.TELEPROMPT_HEART_BEAT,
        magicRandom = msgId,
        heartBeat = TelepromptHeartBeat(appPageId = line / LINES_PER_PAGE, appLineId = line % LINES_PER_PAGE),
    ).encode()

    /** Time per line in auto mode: v1 used 60000 / wpm * 6 (six words a line); we count this script's lines. */
    fun scrollIntervalMs(wordsPerMinute: Int, wordsPerLine: Double): Int =
        (MS_PER_MINUTE / wordsPerMinute.coerceAtLeast(MIN_WPM) * wordsPerLine).roundToInt()

    fun mode(m: TeleprompterMode): TelepromptMode = when (m) {
        TeleprompterMode.Ai -> TelepromptMode.MODE_AI
        TeleprompterMode.Manual -> TelepromptMode.MODE_MANUAL
        TeleprompterMode.Auto -> TelepromptMode.MODE_AUTO
    }

    fun mode(m: TelepromptMode): TeleprompterMode = when (m) {
        TelepromptMode.MODE_AI -> TeleprompterMode.Ai
        TelepromptMode.MODE_MANUAL -> TeleprompterMode.Manual
        TelepromptMode.MODE_AUTO -> TeleprompterMode.Auto
    }

    /** The raw COMM_RESP `errCode` of a reply (0 for success or an echo); `{12:{}}` is success (§4.2). */
    fun errorCode(reply: G2Reply): Int? {
        val decoded = (reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded ?: return null
        if ((decoded.body as? TelepromptDataPackage)?.commandId != TelepromptCommandId.TELEPROMPT_COMM_RESP) return 0
        val resp = ProtoPeek.lengthDelimited(decoded.message.payload, RESP_FIELD) ?: return 0
        return ProtoPeek.topLevelVarints(resp)?.get(1)?.toInt() ?: 0
    }

    private const val MS_PER_MINUTE = 60_000.0
}
