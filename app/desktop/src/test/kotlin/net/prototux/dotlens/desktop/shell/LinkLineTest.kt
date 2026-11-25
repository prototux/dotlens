package net.prototux.dotlens.desktop.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.Pairing
import net.prototux.dotlens.core.device.RingStatus
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.ui.graph.BackendMode
import net.prototux.dotlens.ui.home.Connection

class LinkLineTest {
    private val pairing = Pairing(
        GlassesModel.G2,
        mapOf(Lens.Left to BdAddr.parse("AA:BB:CC:00:00:01")!!, Lens.Right to BdAddr.parse("AA:BB:CC:00:00:02")!!),
        pairedAt = Instant.parse("2026-11-22T10:00:00Z"),
    )
    private val bothReady = GlassesStatus(links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Ready))

    @Test
    fun theTitleNamesTheGlassesTheRingAndTheSimulator() {
        val line = LinkLine.of(pairing, bothReady, RingStatus(LinkState.Connecting), BackendMode.Simulator, null)
        assertEquals("DotLens (simulator) — Connected · Ring connecting", line.title)
        assertEquals(LinkGlyph.Connected, line.glyph)
    }

    @Test
    fun withoutAPairingItSaysSo() {
        val line = LinkLine.of(null, GlassesStatus(), null, BackendMode.Bluetooth, null)
        assertEquals("DotLens — Not paired", line.title)
        assertEquals(LinkGlyph.Off, line.glyph)
    }

    @Test
    fun aBackendErrorOrAFailedLinkNeedsAttention() {
        val down = LinkLine(Connection.Disconnected, backendError = "Bluetooth unavailable: no adapter")
        assertEquals("DotLens — Bluetooth unavailable", down.title)
        assertEquals("DotLens — Bluetooth unavailable · Bluetooth unavailable: no adapter", down.tooltip)
        assertEquals(LinkGlyph.Attention, down.glyph)
        assertEquals(LinkGlyph.Attention, LinkLine(Connection.Connected, ring = Connection.Error).glyph)
        assertEquals(LinkGlyph.Connecting, LinkLine(Connection.Connecting).glyph)
    }
}
