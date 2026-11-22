package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnPriority
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.PhyPref
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.core.link.TuneStatus
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus

/**
 * A ring that connects and accepts writes but never answers: what the R1 looks like while the official app
 * holds its command session (`RING.md` "One central at a time").
 */
internal class SilentRingCentral : BleCentral {
    override fun scan(filter: ScanFilter): Flow<Advert> = MutableSharedFlow()

    override fun link(addr: BdAddr): GattLink = object : GattLink {
        override val addr = addr
        override val events: Flow<GattEvent> = MutableSharedFlow()

        override suspend fun connect(opts: ConnectOpts) = ConnectResult.Connected(MTU)

        override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode) = WriteStatus.Ok

        override suspend fun requestMtu(mtu: Int) = MTU

        override fun tune(priority: ConnPriority, phy: PhyPref) = TuneStatus.Applied

        override suspend fun disconnect() {}
    }

    private companion object {
        const val MTU = 247
    }
}

internal class RingPairing(private val ring: BdAddr = BdAddr.of("C0:FF:EE:00:00:01")) : PairingStore {
    override suspend fun load() = Pairing(GlassesModel.G2, emptyMap(), ring, Instant.fromEpochSeconds(0))

    override suspend fun save(pairing: Pairing) {}

    override suspend fun clear() {}
}
