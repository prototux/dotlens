package net.prototux.nothingeven.core.sim

/**
 * SID 4 notification control (`PROTOCOL_NATIVE.md` §10, `proto/g2/notification.proto`) and the `c4`/`c5`
 * file push that carries the whitelist and notification JSON (`G2_BLE_PROTOCOL.md` §8).
 */
internal class NotificationService(private val fw: G2Firmware) {
    private var pendingPath: String? = null
    private var buffer = ByteArray(0)

    fun handle(req: Request): List<Reply> = when (req.command) {
        CMD_CTRL -> {
            req.fields.message(3)?.let { c ->
                fw.update { v ->
                    v.copy(notifications = v.notifications.copy(
                        enabled = (c.int(1) ?: 0) != 0,
                        autoDisplay = (c.int(2) ?: 0) != 0,
                        displaySeconds = c.int(3) ?: 0,
                        doNotDisturb = (c.int(5) ?: 0) != 0,
                    ))
                }
            }
            listOf(commRsp(req, CMD_CTRL, ERR_SUCCESS))
        }
        CMD_WHITELIST_CTRL -> {
            val disabled = (req.fields.message(6)?.int(1) ?: 0) != 0
            fw.update { it.copy(notifications = it.notifications.copy(whitelistDisabled = disabled)) }
            listOf(commRsp(req, CMD_WHITELIST_CTRL, ERR_SUCCESS))
        }
        // §10: cmd 2 is glasses->phone only; the glasses answer COMM_RSP{2, NOT_SUPPORT}.
        CMD_IOS -> listOf(commRsp(req, CMD_IOS, ERR_NOT_SUPPORT))
        else -> fw.unmodelled(req)
    }

    /**
     * §8 handshake: `c4` metadata (93 B, path at offset 13, NUL-padded: both v1 layouts agree on that),
     * `c4 [01]` begin, `c5` content, `c4 [02]` end; metadata, content and end are acked `00 00`, `01 00` (on c5)
     * and `02 00` on the file notify char, begin is not (PROTOCOL_NOTES.md, "Handshake sequence per file push").
     * The digest is not checked (its algorithm is unknown, v1 `FilePush.kt`).
     */
    fun file(msg: AaMessage): List<Reply> {
        val p = msg.payload
        return when {
            // PROTOCOL_NOTES.md "Handshake sequence per file push": BEGIN is not acked; the payload is, `01 00` on c5.
            G2Svc.sid(msg.service) == G2Svc.FILE_DATA -> {
                buffer += p
                listOf(fileAck(ACK_PAYLOAD, G2Svc.FILE_DATA))
            }
            p.size == META_SIZE -> {
                pendingPath = p.copyOfRange(PATH_OFFSET, p.size).takeWhile { it != 0.toByte() }.toByteArray().decodeToString()
                buffer = ByteArray(0)
                listOf(fileAck(STEP_META))
            }
            p.contentEquals(byteArrayOf(STEP_BEGIN.toByte())) -> emptyList()
            p.contentEquals(byteArrayOf(STEP_END.toByte())) -> {
                store()
                listOf(fileAck(STEP_END))
            }
            else -> {
                fw.note(null, "unexpected c4 payload of ${p.size} B")
                emptyList()
            }
        }
    }

    private fun store() {
        val path = pendingPath ?: return fw.note(null, "file end without metadata")
        val file = SimFile(path, buffer)
        val shown = file.text().takeIf { NOTIFICATION_KEY in it }
        fw.update { v ->
            v.copy(
                files = v.files + (path to file),
                notifications = if (shown == null) v.notifications else v.notifications.copy(shown = v.notifications.shown + shown),
            )
        }
        pendingPath = null
        buffer = ByteArray(0)
    }

    private fun fileAck(step: Int, sid: Int = G2Svc.FILE_CMD) =
        Reply(G2Svc.reply(sid), byteArrayOf(step.toByte(), 0), fw.timings.nativeAck, G2Gatt.FILE_NOTIFY)

    private fun commRsp(req: Request, cmd: Int, error: Int): Reply {
        val out = PbWriter().varint(1, CMD_COMM_RSP)
        req.msgId?.let { out.varint(2, it) }
        val body = PbWriter().varint(1, cmd)
        if (error != ERR_SUCCESS) body.varint(2, error)
        return Reply(G2Svc.reply(G2Svc.NOTIFICATION), out.msg(5, body).toByteArray(), fw.timings.nativeAck)
    }

    private companion object {
        const val CMD_CTRL = 1
        const val CMD_IOS = 2
        const val CMD_WHITELIST_CTRL = 3
        const val CMD_COMM_RSP = 161
        const val ERR_SUCCESS = 0
        const val ERR_NOT_SUPPORT = 8
        const val META_SIZE = 93
        const val PATH_OFFSET = 13
        const val STEP_META = 0
        const val STEP_BEGIN = 1
        const val STEP_END = 2

        /** `01 00`: "got payload", the ack of the c5 data (not of BEGIN). */
        const val ACK_PAYLOAD = 1

        /** v1 `FilePush.notificationJson` top-level key; content layout per `PROTOCOL_V2.md` §8 (unverified). */
        const val NOTIFICATION_KEY = "\"android_notification\""
    }
}
