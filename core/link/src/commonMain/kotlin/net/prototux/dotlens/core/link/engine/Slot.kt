package net.prototux.dotlens.core.link.engine

import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.FrameToken
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkPolicy
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.RecoveryCause
import kotlin.time.Instant

/**
 * Everything the engine knows about one link. [state] is the only state; the other fields are data the
 * current state uses, and [clearTimers] resets them whenever the link leaves Ready/Probing (fix 16).
 */
internal class Slot(val id: LinkId, val addr: BdAddr, policy: LinkPolicy, var state: LinkState) {
    val outbox = Outbox(id, policy)
    var mtu = LinkPolicy.MIN_ATT_MTU
    var mtuRequests = 0

    /** The init steps ran once since [net.prototux.dotlens.core.link.LinkInput.Start]; later connects revive. */
    var initDone = false

    /** Failed init runs since Start; at [LinkPolicy.initRetries] + 1 the link is Error. */
    var initFailures = 0

    /** Non-null while the current connect is a recovery (it is emitted as Reconnect). */
    var reconnectCause: RecoveryCause? = null
    var connectAttempts = 0

    /** When the current Connect/Reconnect cycle began; the recovery rate limit counts from here (fix 13). */
    var cycleStartedAt: Instant? = null
    var retryAt: Instant? = null
    var recoveryDueAt: Instant? = null

    /** When a link that was up went down; reported as downtime once Ready again. */
    var lostAt: Instant? = null

    var badTicks = 0
    
    /** The last write that said anything about the link failed. */
    var writesFailing = false
    var watchdogAt: Instant? = null
    var probeStartedAt: Instant? = null
    var probeDeadline: Instant? = null
    var probeToken: FrameToken? = null

    /** A [net.prototux.dotlens.core.link.LinkOutput.Probe] went out and its frame has not come yet. */
    var probeRequested = false

    val active: Boolean get() = state == LinkState.Ready || state == LinkState.Probing

    /** Ready and Probing send everything; Reviving only the driver's init/revive frames. */
    fun allows(purpose: FramePurpose): Boolean = when (state) {
        LinkState.Ready, LinkState.Probing -> true
        LinkState.Reviving -> purpose == FramePurpose.Init
        else -> false
    }

    fun clearTimers() {
        retryAt = null
        recoveryDueAt = null
        watchdogAt = null
        badTicks = 0
        probeStartedAt = null
        probeDeadline = null
        probeToken = null
        probeRequested = false
    }
}
