package net.prototux.dotlens.core.link

import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

data class Advert(val addr: BdAddr, val name: String?, val rssi: Int, val services: Set<Uuid> = emptySet())

/**
 * Every non-empty criterion must match; an empty filter matches everything. Within one criterion any
 * element may match. Names are matched here only, never by the radio (Android filters exact names only).
 */
data class ScanFilter(
    val namePrefixes: Set<String> = emptySet(),
    val services: Set<Uuid> = emptySet(),
    val addresses: Set<BdAddr> = emptySet(),
    /** Substrings of the advertised name, case-sensitive (the R1's name rule, see [R1Scan]). */
    val nameContains: Set<String> = emptySet(),
) {
    fun matches(a: Advert): Boolean =
        (namePrefixes.isEmpty() || namePrefixes.any { a.name?.startsWith(it) == true }) &&
            (nameContains.isEmpty() || nameContains.any { a.name?.contains(it) == true }) &&
            (services.isEmpty() || services.any { it in a.services }) &&
            (addresses.isEmpty() || a.addr in addresses)
}

/**
 * The platform seam: the only code that touches a radio (Android, BlueZ, simulator).
 * Status is always returned, never thrown. Adapters never create an OS bond on their own (g2cc fix 9); [bond]
 * is the one exception, asked for the R1 ring only (D49).
 */
interface BleCentral {
    /** Cold flow: collecting scans, cancelling stops. Each address is emitted at most once per collection (fix 18). */
    fun scan(filter: ScanFilter): Flow<Advert>

    /** A handle for [addr]; it does not connect. Direct reconnect to a cached address needs no scan (fix 14). */
    fun link(addr: BdAddr): GattLink

    /**
     * Bonds [addr] with the operating system and waits until it is bonded or refused (D49: the R1 ring only, from
     * the Devices screen while the app is in the foreground, so the system pairing prompt shows). A radio that
     * keeps no bonds (BlueZ adapter, simulator) answers [BondResult.NotNeeded].
     */
    suspend fun bond(addr: BdAddr, timeout: Duration = BOND_TIMEOUT): BondResult = BondResult.NotNeeded

    companion object {
        /** Time for the user to answer the system pairing prompt. Ours. */
        val BOND_TIMEOUT: Duration = 60.seconds
    }
}

sealed interface BondResult {
    data object Bonded : BondResult

    /** This radio keeps no OS bonds; nothing was done. */
    data object NotNeeded : BondResult

    data class Failed(val detail: String) : BondResult
}

interface GattLink {
    val addr: BdAddr

    /** Hot flow of link events; [GattEvent.Disconnected] is the only signal of link loss. */
    val events: Flow<GattEvent>

    suspend fun connect(opts: ConnectOpts): ConnectResult

    suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus

    /**
     * Reads [ch] once (the R1's Battery and Device Information, `RING.md`), queued with the other GATT
     * operations of this link. The default is for links without reads (test fakes); every radio adapter has one.
     */
    suspend fun read(ch: CharId): ReadResult = ReadResult.Failed(WriteStatus.Failed(null, "this link has no GATT reads"))

    /**
     * Returns the MTU in effect after the request; a failed request returns the unchanged (often 23) MTU, and a
     * link that is down or drops meanwhile returns null: that says nothing about the MTU the device accepts.
     */
    suspend fun requestMtu(mtu: Int): Int?

    /** Submits connection priority and PHY hints (fixes 2, 3). */
    fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus

    /** Releases the connection; [connect] may be called again afterwards. */
    suspend fun disconnect()
}

/** The value of [ch], or null when it cannot be read (the adapter logs why). */
suspend fun GattLink.readOrNull(ch: CharId): ByteArray? = (read(ch) as? ReadResult.Value)?.bytes
