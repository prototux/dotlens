package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.ScanFilter
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

/**
 * Lets each address through at most once per scan (g2cc fix 18). Scan results can arrive on several
 * threads (single results and batches); the atomic set insert makes the first matching sighting win and
 * every later one lose, so a `scan(...).first()` caller gets exactly one result. A sighting that does not
 * match yet (no name in it) does not use up the address.
 */
internal class AdvertGate(private val filter: ScanFilter) {
    private val reported: MutableSet<BdAddr> = ConcurrentHashMap.newKeySet()

    fun admit(advert: Advert): Boolean = filter.matches(advert) && reported.add(advert.addr)
}

/**
 * What the radio filters on. Android ORs a list of `ScanFilter`s and cannot match a name prefix, so one
 * criterion kind goes to the radio and [ScanFilter.matches] checks the rest. A filtered scan also keeps
 * running with the screen off, which an unfiltered one does not.
 */
internal sealed interface RadioFilter {
    data class Addresses(val addresses: Set<BdAddr>) : RadioFilter
    data class Services(val services: Set<Uuid>) : RadioFilter
    data object None : RadioFilter
}

internal fun radioFilterOf(filter: ScanFilter): RadioFilter = when {
    filter.addresses.isNotEmpty() -> RadioFilter.Addresses(filter.addresses)
    filter.services.isNotEmpty() -> RadioFilter.Services(filter.services)
    else -> RadioFilter.None
}
