package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.sim.audio.SimMic
import net.prototux.nothingeven.core.sim.surface.HubImageAssembler

/**
 * SID `0xE0`, the EvenHub page (`G2_BLE_PROTOCOL.md` §5-§7). Field numbers from `proto/g2/EvenHub.proto`
 * (`evenhub_main_msg_ctx` and the container messages), confirmed by the §5 catalogue.
 */
internal class HubService(private val fw: G2Firmware) {
    /** Image chunks per container until the BMP is whole (§6.5). */
    private val images = HubImageAssembler { fw.note(null, it) }
    private val timings get() = fw.timings

    fun handle(req: Request): List<Reply> {
        val cmd = req.command ?: CMD_LAUNCH // proto3 omits 0: no f1 means launch (§5)
        if (cmd == CMD_KEEPALIVE) {
            if (fw.keepaliveWedged) return fw.drop(req.peer, req.service, DropReason.KeepaliveWedged)
            // Acked with or without a page: PROTOCOL_NATIVE.md §2.3 sends it "page up or not".
            return listOf(fw.ack(req, timings.keepaliveAck, KEEPALIVE_ACK))
        }
        if (cmd != CMD_LAUNCH && fw.view.value.hub == null) {
            // A dead slot does not answer: this is what lets the fix-12 probe tell "slot dead" from the
            // keepalive wedge (expectbugs report §2 fix 12). Inferred, unverified on hardware.
            return fw.drop(req.peer, req.service, DropReason.NoHubPage)
        }
        return when (cmd) {
            CMD_LAUNCH -> layout(req, LAUNCH_FIELD, timings.launchAck, newPage = true)
            CMD_REBUILD -> layout(req, REBUILD_FIELD, timings.rebuildAck, newPage = false)
            CMD_TEXT -> text(req)
            CMD_IMAGE -> image(req)
            SimMic.CMD_AUDIO -> fw.mic.handle(req)
            CMD_SHUTDOWN -> {
                fw.update { it.copy(hub = null) }
                listOf(fw.ack(req, timings.shutdownAck, CMD_SHUTDOWN + 1))
            }
            else -> fw.unmodelled(req)
        }
    }

    private fun layout(req: Request, field: Int, latency: kotlin.time.Duration, newPage: Boolean): List<Reply> {
        val body = req.fields.message(field) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        val containers = containers(body)
        val token = if (newPage) body.int(5) ?: 0 else fw.view.value.hub?.appToken ?: 0
        val page = HubPage(token, containers.associateBy { it.id }, HubRules.check(containers, body.int(1)))
        images.clear()
        fw.update { it.copy(hub = page) }
        val ack = fw.ack(req, latency, req.command?.plus(1) ?: 1)
        // Stock firmware announces the app switch on 0d-01 ~150 ms after a Hub launch, foregroundAppID absent
        // (G2CC PROBE_V2_LOG_EXCERPT: e0-01 at .325, 0d-01 at .478). The driver must not take it as a page close.
        return if (newPage) listOf(ack, SyncInfo.reply(SyncInfo.HUB_LAUNCH, latency + SyncInfo.AFTER_LAUNCH)) else listOf(ack)
    }

    /** §5 ordering: f2 lists, f3 texts, f4 images. */
    private fun containers(body: List<PbField>): List<HubContainer> =
        body.messages(2).map { l ->
            HubContainer.ListBox(l.int(9) ?: 0, l.string(10).orEmpty(), (l.int(12) ?: 0) != 0, l.message(11)?.strings(4).orEmpty())
        } + body.messages(3).map { t ->
            HubContainer.Text(t.int(9) ?: 0, t.string(10).orEmpty(), (t.int(11) ?: 0) != 0, t.string(12).orEmpty())
        } + body.messages(4).map { i ->
            HubContainer.Image(i.int(5) ?: 0, i.string(6).orEmpty(), i.int(3) ?: 0, i.int(4) ?: 0)
        }

    /** §6.3: without f3/f4 the content is replaced; with them, [offset, offset+length) is. */
    private fun text(req: Request): List<Reply> {
        val u = req.fields.message(TEXT_FIELD) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        val id = u.int(1) ?: 0
        val old = fw.view.value.hub?.containers?.get(id) as? HubContainer.Text
        if (old == null) {
            fw.note(req.peer, "text update for unknown container $id")
        } else {
            val content = u.string(5).orEmpty()
            val offset = u.int(3)
            val updated = if (offset == null && !u.has(4)) content else splice(old.content, offset ?: 0, u.int(4) ?: 0, content)
            replace(old.copy(content = updated))
        }
        return listOf(fw.ack(req, timings.textAck, CMD_TEXT + 1))
    }

    private fun splice(s: String, offset: Int, length: Int, insert: String): String {
        val from = offset.coerceIn(0, s.length)
        val to = (from + length).coerceIn(from, s.length)
        return s.substring(0, from) + insert + s.substring(to)
    }

    /** §6.5: f5 = {f1 id, f2 name, f3 session token, f4 total, f6 fragment index, f7 fragment length, f8 data}. */
    private fun image(req: Request): List<Reply> {
        val u = req.fields.message(IMAGE_FIELD) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        val id = u.int(1) ?: 0
        val session = u.int(3) ?: 0
        val old = fw.view.value.hub?.containers?.get(id) as? HubContainer.Image
        if (old == null) {
            fw.note(req.peer, "image push for unknown container $id")
        } else {
            replace(images.add(old, session, u.int(4) ?: 0, u.int(6) ?: 0, u.bytes(8) ?: ByteArray(0)))
        }
        // Inferred, unverified on hardware: a push for a container the page lacks is answered FAILED (5).
        val echo = PbWriter().varint(1, id).varint(3, session).apply { if (old == null) varint(IMAGE_ERROR_FIELD, IMAGE_FAILED) }
        val ack = fw.ack(req, timings.imageAck, CMD_IMAGE + 1)
        return listOf(Reply(ack.service, ack.payload + PbWriter().msg(IMAGE_ACK_FIELD, echo).toByteArray(), ack.after))
    }

    private fun replace(c: HubContainer) = fw.update { v ->
        val page = v.hub ?: return@update v
        v.copy(hub = page.copy(containers = page.containers + (c.id to c)))
    }

    companion object {
        const val CMD_LAUNCH = 0
        const val CMD_IMAGE = 3
        const val CMD_TEXT = 5
        const val CMD_REBUILD = 7
        const val CMD_SHUTDOWN = 9
        const val CMD_KEEPALIVE = 12

        /**
         * `ack.f1 = req.f1 + 1` (§5) and `OS_RESPONSE_HEARTBEAT_PACKET = 13` (EvenHub.proto); the §5 table
         * lists 12 for the keepalive row. Unverified which one the firmware sends; acks match on msgId anyway.
         */
        const val KEEPALIVE_ACK = 13

        private const val LAUNCH_FIELD = 3
        private const val IMAGE_FIELD = 5
        private const val IMAGE_ACK_FIELD = 6
        private const val IMAGE_ERROR_FIELD = 8
        private const val IMAGE_FAILED = 5
        private const val REBUILD_FIELD = 7
        private const val TEXT_FIELD = 9
    }
}

/** `G2_BLE_PROTOCOL.md` §7 render rules; a page that breaks one is acked but not painted properly. */
internal object HubRules {
    const val MAX_IMAGES = 4
    const val MAX_TEXTS = 8
    const val MAX_CONTAINERS = 12
    const val MAX_IMAGE_W = 288
    const val MAX_IMAGE_H = 144

    fun check(cs: List<HubContainer>, declaredTotal: Int?): List<String> = buildList {
        val texts = cs.count { it is HubContainer.Text }
        val images = cs.filterIsInstance<HubContainer.Image>()
        if (texts == 0) add("no text region (§7.1)")
        if (images.size > MAX_IMAGES) add("${images.size} images > $MAX_IMAGES (§7.3)")
        if (texts > MAX_TEXTS) add("$texts texts > $MAX_TEXTS (§7.3)")
        if (cs.size > MAX_CONTAINERS) add("${cs.size} containers > $MAX_CONTAINERS (§7.3)")
        val captures = cs.count { it.captureEvents }
        if (captures != 1) add("$captures event-capture containers, need exactly 1 (§7.4)")
        images.filter { it.width > MAX_IMAGE_W || it.height > MAX_IMAGE_H }
            .forEach { add("image ${it.id} ${it.width}x${it.height} > ${MAX_IMAGE_W}x$MAX_IMAGE_H (§7.2)") }
        if (declaredTotal != cs.size) add("container count says $declaredTotal, page has ${cs.size} (§5)")
        if (cs.map { it.id }.toSet().size != cs.size) add("duplicate container ids")
    }
}
