package net.prototux.nothingeven.core.sim

import kotlin.time.Duration

/**
 * Faults for the g2cc failure modes (behaviour from the expectbugs report §2; no g2cc code). Each call
 * logs a [SimRecord.Note] so a scenario's timeline shows when it struck.
 */
class FaultInjector internal constructor(private val world: SimWorld) {
    private val env get() = world.env

    /** End of the current phone Doze window, see [dozing] and [DozeTimer]. */
    internal var dozeUntil: Duration = Duration.ZERO

    /**
     * A body-block (2.4 GHz absorbed by the wearer, report §2 fix 2): for [duration], packets both ways
     * are lost and the device does not answer connects. Lasting at least the supervision timeout
     * (`G2_BLE_PROTOCOL.md` §1.2) it drops every connection with HCI 0x08, as the controller would.
     */
    suspend fun signalLoss(target: SimPeripheral, duration: Duration) = env.locked {
        val now = env.now()
        target.faults.blockedUntil = maxOf(target.faults.blockedUntil, now + duration)
        note(target, "signal loss for $duration")
        if (duration >= SimTimings.SUPERVISION_TIMEOUT) {
            env.after(SimTimings.SUPERVISION_TIMEOUT) {
                if (target.faults.blocked(env.now())) {
                    target.dropAll(SimTimings.HCI_CONNECTION_TIMEOUT, "supervision timeout")
                }
            }
        }
    }

    /** The peripheral ends every connection now with HCI [code]. */
    suspend fun dropLink(target: SimPeripheral, code: Int = SimTimings.HCI_CONNECTION_TIMEOUT) = env.locked {
        note(target, "link drop 0x${code.toString(16)}")
        target.dropAll(code, "injected drop")
    }

    /** The next [count] writes to [target] fail with [code] while the link stays up (report §2 fix 5). */
    suspend fun writeErrors(target: SimPeripheral, count: Int, code: Int? = GATT_ERROR) = env.locked {
        target.faults.writeErrors = count
        target.faults.writeErrorCode = code
        note(target, "$count write errors")
    }

    /** MTU requests leave the MTU at 23 (the v1 `GattDevice.kt:104` failure that fix 1 guards). */
    suspend fun refuseMtu(target: SimPeripheral, refuse: Boolean = true) = env.locked {
        target.faults.mtuRefused = refuse
        note(target, "MTU requests ${if (refuse) "refused" else "accepted"}")
    }

    /**
     * The firmware stops acking keepalives (`e0-20 f1=12` and `80-00` sync) while the link and the app slot
     * stay alive and other requests are still acked (report §2 fix 12, the "keepalive-ack wedge").
     */
    suspend fun wedgeKeepaliveAcks(glasses: GlassesSim, wedged: Boolean = true) = env.locked {
        glasses.firmware.keepaliveWedged = wedged
        env.record(SimRecord.Note(env.now(), glasses.right.addr, "keepalive acks ${if (wedged) "wedged" else "restored"}"))
    }

    /**
     * The phone enters Doze for [duration]: timers taken from [DozeTimer] fire late (report §2 fix 11,
     * `delay()` gapping 13-28 s on a 10 s cadence). The radio and the glasses are unaffected.
     */
    suspend fun doze(duration: Duration) = env.locked {
        dozeUntil = maxOf(dozeUntil, env.now() + duration)
        env.record(SimRecord.Note(env.now(), null, "phone dozes for $duration"))
    }

    internal fun dozing(): Boolean = env.now() < dozeUntil

    private fun note(target: SimPeripheral, text: String) = env.record(SimRecord.Note(env.now(), target.addr, text))

    private companion object {
        /** Android `GATT_ERROR` (133), the usual status of a transient write failure. */
        const val GATT_ERROR = 133
    }
}
