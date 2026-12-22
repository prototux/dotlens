package net.prototux.dotlens.device.g1.ports

import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Layout
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/** Plain text; the wearer turns the pages (left arm back, right arm on). */
internal class G1TextPort(private val transport: G1Transport, private val screens: G1Screens) : TextPort {
    private class Showing(val pages: List<String>, val page: Int)

    private val lock = Mutex()

    @Volatile
    private var showing: Showing? = null

    override suspend fun show(text: String): PortResult = lock.withLock {
        val r = screens.claim(G1Screen.Text)
        if (r != PortResult.Ok) return@withLock r
        if (showing == null) {
            // The message that opens the screen is not drawn (firmware 1.6.6, in emulation), so that one is blank.
            val opened = send(" ", 0, 1)
            if (opened != PortResult.Ok) return@withLock opened.also { screens.close(G1Screen.Text) }
        }
        draw(Showing(G1Layout.pages(G1Text.clean(text)), 0))
    }

    override suspend fun clear(): PortResult = lock.withLock {
        showing = null
        screens.close(G1Screen.Text)
    }

    /** True when this tap turns a page of a text that has several. */
    fun turns(): Boolean = (showing?.pages?.size ?: 0) > 1

    suspend fun turn(lens: Lens) = lock.withLock {
        val s = showing ?: return@withLock
        val page = (s.page + if (lens == Lens.Left) -1 else 1).coerceIn(s.pages.indices)
        if (page != s.page) draw(Showing(s.pages, page))
    }

    /** An arm that was away for a moment has missed the text. */
    suspend fun redraw() = lock.withLock {
        val s = showing ?: return@withLock
        if (send(" ", 0, 1) == PortResult.Ok) draw(s)
    }

    fun closed() {
        showing = null
    }

    /** The microphone does not open while some screens are up: takes the text away for [action], then shows it again. */
    suspend fun aside(action: suspend () -> PortResult): PortResult = lock.withLock {
        val s = showing ?: return@withLock action()
        showing = null
        screens.exit()
        val r = action()
        if (send(" ", 0, 1) == PortResult.Ok) draw(s)
        r
    }

    private suspend fun draw(s: Showing): PortResult =
        send(s.pages[s.page], s.page, s.pages.size).also { if (it == PortResult.Ok) showing = s }

    private suspend fun send(text: String, page: Int, pages: Int): PortResult {
        val seq = transport.seq()
        val chunks = G1Frames.textChunks(text.encodeToByteArray(), CHUNK)
        val position = if (pages > 1) page * FULL / (pages - 1) else 0
        val noBar = if (pages > 1) 0 else 1
        return transport.both(
            chunks.mapIndexed { i, c -> G1Frames.bytes(G1Op.TEXT, seq, chunks.size, i, STAYS, 0, 0, position, noBar) + c },
        )
    }

    private companion object {
        /** Stays until closed and reports taps; 0x70 would not. */
        const val STAYS = 0x30
        const val CHUNK = 191
        const val FULL = 100
    }
}
