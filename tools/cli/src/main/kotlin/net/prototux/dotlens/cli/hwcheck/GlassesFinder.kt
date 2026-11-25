package net.prototux.nothingeven.cli.hwcheck

import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.ui.devices.Discovery
import net.prototux.nothingeven.ui.devices.GlassesCandidate

/** The glasses to check, or why there are none. */
sealed interface Found {
    data class Glasses(val pairing: Pairing, val facts: GlassesFacts) : Found

    data class None(val reason: String) : Found
}

/**
 * Picks the glasses: the desktop app's saved pairing when there is one and the wearer agrees, else a scan for
 * `Even G2_XX_L_…`/`_R_` lenses grouped by [Discovery] (the app's own rules), with a choice when several pairs
 * answer. The scan never bonds (fix 9); the pairing is the two addresses only.
 */
class GlassesFinder(
    private val central: BleCentral,
    private val prompter: Prompter,
    private val scanFor: Duration,
    private val clock: Clock = Clock.System,
) {
    /** [saved] when the wearer confirms it, null to scan instead. */
    fun fromSaved(saved: Pairing?): Found.Glasses? {
        val left = saved?.lenses?.get(Lens.Left)
        val right = saved?.lenses?.get(Lens.Right)
        if (saved == null || saved.model != GlassesModel.G2 || left == null || right == null) return null
        prompter.say("The desktop app has saved a pair of G2 glasses: left $left, right $right.")
        if (prompter.confirm("Check these glasses?") != Answer.Yes) return null
        return Found.Glasses(saved, GlassesFacts(pairKey = null, source = "saved", left = left.toString(), right = right.toString()))
    }

    /** Scans for [scanFor], then lets the wearer pick a complete pair. A Bluetooth failure ends in [Found.None]. */
    suspend fun scan(): Found {
        prompter.say("Scanning for ${scanFor.inWholeSeconds} s. Take the glasses out of the case and keep them close.")
        val seen = mutableListOf<Advert>()
        val failure = try {
            withTimeoutOrNull(scanFor) {
                central.scan(ScanFilter(nameContains = setOf(LENS_MARK))).collect { a ->
                    seen += a
                    prompter.say("  found ${a.name ?: "(no name)"} at ${a.addr} (${a.rssi} dBm)")
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // BluezCentral.scan fails with BluetoothUnavailableException (adapter off, discovery refused).
            "the scan failed: ${e.message ?: e::class.simpleName}"
        }
        failure?.let { return Found.None(it) }
        val complete = Discovery.group(seen).glasses.filter { it.complete }
        if (complete.isEmpty()) return Found.None(nothingFound(seen))
        val pick = pick(complete) ?: return Found.None("no glasses chosen")
        return Found.Glasses(pairing(pick), facts(pick))
    }

    private fun pick(candidates: List<GlassesCandidate>): GlassesCandidate? {
        candidates.forEachIndexed { i, c ->
            val (l, r) = c.left!! to c.right!!
            prompter.say("  ${i + 1}. Even G2 ${c.pairKey}: left ${l.addr} (${l.rssi} dBm), right ${r.addr} (${r.rssi} dBm)")
        }
        if (candidates.size == 1) return candidates.single().takeIf { prompter.confirm("Check these glasses?") == Answer.Yes }
        return prompter.choose("Which glasses?", candidates.size)?.let { candidates[it - 1] }
    }

    private fun pairing(c: GlassesCandidate) = Pairing(
        model = GlassesModel.G2,
        lenses = mapOf(Lens.Left to c.left!!.addr, Lens.Right to c.right!!.addr),
        pairedAt = clock.now(),
    )

    private fun facts(c: GlassesCandidate) =
        GlassesFacts(pairKey = c.pairKey, source = "scan", left = c.left?.addr?.toString(), right = c.right?.addr?.toString())

    private fun nothingFound(seen: List<Advert>): String {
        val lenses = seen.mapNotNull { a -> a.name?.let(Discovery::lensOf) }
        return when {
            seen.isEmpty() -> "no G2 lens answered. Is the official Even app still connected (force-stop it, or turn the " +
                "phone's Bluetooth off)? Are the glasses out of the case and charged?"
            lenses.isEmpty() -> "devices with G2 in their name answered, but none named like a lens (Even G2_XX_L_...)."
            else -> "only ${lenses.joinToString(" and ") { it.name.lowercase() }} lens(es) answered; both are needed. " +
                "The other lens may still be held by another phone or app."
        }
    }

    private companion object {
        /** Discovery's glasses mark; filtering here keeps the scan output to lenses. */
        const val LENS_MARK = "G2"
    }
}
