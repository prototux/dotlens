package net.prototux.dotlens.ui.devices

import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.link.Advert

/** Both lenses of one pair of glasses as found by a scan; either may still be missing. */
data class GlassesCandidate(
    val pairKey: String,
    val left: Advert?,
    val right: Advert?,
    val model: GlassesModel = GlassesModel.G2,
) {
    val complete: Boolean get() = left != null && right != null
    val bestRssi: Int get() = maxOf(left?.rssi ?: Int.MIN_VALUE, right?.rssi ?: Int.MIN_VALUE)
}

data class ScanResults(
    val glasses: List<GlassesCandidate> = emptyList(),
    val rings: List<Advert> = emptyList(),
    val other: List<Advert> = emptyList(),
)

/**
 * Groups adverts into G1 or G2 pairs and R1 rings by name. Ported from evenapp v1
 * android/app/src/main/java/net/prototux/eveng2/ble/Scanner.kt (grouping rules only).
 *
 * Lenses advertise `Even G2_XX_L_YYYYYY` / `_R_` (v1 docs/ble-uuids.md). YYYYYY is the lens's own MAC tail
 * (v1 REPORT_BLE_PROTOCOL.md: `Even G2_32_R_D4DE80` at `02:00:00:D4:DE:80`), so both lenses share only XX;
 * v1 pairs on XX. Unverified on hardware: two G2 with the same XX in range would be merged (the best RSSI
 * per side wins). The G1 uses the same pattern, `Even G1_XX_L_YYYYY` (MentraOS `G1.kt`).
 */
object Discovery {
    /** v1: a G2 lens has "G2" in its name; a ring has "R1" or "Ring" (any case). */
    private fun modelOf(name: String): GlassesModel? = GlassesModel.entries.firstOrNull { it.name in name }

    private const val RING_MARK = "R1"
    private const val RING_WORD = "Ring"

    fun group(adverts: Collection<Advert>): ScanResults {
        val lenses = mutableListOf<Found>()
        val rings = mutableListOf<Advert>()
        val other = mutableListOf<Advert>()
        for (a in adverts) {
            val name = a.name.orEmpty()
            val lens = lensOf(name)
            val model = modelOf(name)
            when {
                model != null && lens != null && pairKey(name) != null -> lenses += Found(a, lens, model, pairKey(name)!!)
                model == null && (RING_MARK in name || name.contains(RING_WORD, ignoreCase = true)) -> rings += a
                else -> other += a
            }
        }
        val glasses = lenses.groupBy { it.model to it.pairKey }.map { (pair, found) ->
            fun best(side: Lens) = found.filter { it.lens == side }.maxByOrNull { it.advert.rssi }?.advert
            GlassesCandidate(pair.second, best(Lens.Left), best(Lens.Right), pair.first)
        }
        return ScanResults(
            glasses = glasses.sortedWith(compareByDescending<GlassesCandidate> { it.complete }.thenByDescending { it.bestRssi }),
            rings = rings.sortedByDescending { it.rssi },
            other = other.sortedByDescending { it.rssi },
        )
    }

    private class Found(val advert: Advert, val lens: Lens, val model: GlassesModel, val pairKey: String)

    fun lensOf(name: String): Lens? = when {
        "_L_" in name -> Lens.Left
        "_R_" in name -> Lens.Right
        else -> null
    }

    /** `Even G2_32_L_D4DE80` -> `32`; null when the name has fewer than four `_` parts (v1 `pairKey`). */
    fun pairKey(name: String): String? = name.split('_').takeIf { it.size >= 4 }?.get(1)?.takeIf { it.isNotEmpty() }
}
