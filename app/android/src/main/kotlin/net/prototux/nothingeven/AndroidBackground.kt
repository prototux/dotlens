package net.prototux.nothingeven

import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.platform.android.companion.AndroidCompanion
import net.prototux.nothingeven.platform.android.companion.CompanionFilters
import net.prototux.nothingeven.platform.android.companion.DialogEnd
import net.prototux.nothingeven.ui.graph.CompanionDevice
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.AssociateResult
import net.prototux.nothingeven.ui.graph.live.CompanionDevices
import net.prototux.nothingeven.ui.graph.live.CompanionTarget

/** D50: the :ui companion port on [AndroidCompanion]; the glasses by their right lens, the ring as bonded (D49). */
internal class AndroidCompanionDevices(private val companion: AndroidCompanion) : CompanionDevices {
    override val supported: Boolean get() = companion.supported

    override suspend fun associated(): Set<BdAddr> = companion.associations().mapNotNullTo(mutableSetOf()) { BdAddr.parse(it.address) }

    override suspend fun associate(target: CompanionTarget): AssociateResult {
        val filters = when (target.device) {
            CompanionDevice.Glasses -> CompanionFilters.glasses(target.addr)
            CompanionDevice.Ring -> CompanionFilters.ring(target.addr)
        }
        return when (val r = companion.associate(filters, target.addr.value)) {
            is AndroidCompanion.Associated.Ok -> AssociateResult.Associated
            is AndroidCompanion.Associated.Ended -> when (r.end) {
                DialogEnd.Declined -> AssociateResult.Declined
                DialogEnd.NotFound -> AssociateResult.NotFound
                DialogEnd.Failed, DialogEnd.Associated -> AssociateResult.Failed(r.reason)
            }
        }
    }

    override suspend fun disassociate(addr: BdAddr): Boolean = companion.disassociate(addr.value)

    override suspend fun observe(addr: BdAddr): Boolean = companion.observe(addr.value)

    override fun batteryUnrestricted(): Boolean = companion.batteryUnrestricted()

    override suspend fun requestUnrestrictedBattery(): Outcome =
        if (companion.requestUnrestrictedBattery()) Outcome.Ok() else Outcome.Failed(NO_PROMPT)

    private companion object {
        const val NO_PROMPT = "Android did not show its battery prompt. Settings > Apps > NothingEven > Battery > Unrestricted does the same."
    }
}
