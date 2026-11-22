package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import kotlin.time.Duration

internal sealed interface Attempt {
    /** Final: no further attempt (connected, missing characteristics, adapter unavailable). */
    data class Done(val result: ConnectResult) : Attempt

    data class Retry(val code: Int?, val detail: String) : Attempt
}

/**
 * Runs up to [ConnectOpts.attempts] attempts [ConnectOpts.retryDelay] apart (g2cc fix 4: 10 x 500 ms, so a
 * body-block of a few seconds does not end the connect) and reports every attempt in [ConnectResult.Failed]
 * (decision I1: the engine does not multiply these retries).
 */
internal suspend fun retryConnect(
    opts: ConnectOpts,
    sleep: suspend (Duration) -> Unit,
    log: (String) -> Unit,
    attempt: suspend (number: Int) -> Attempt,
): ConnectResult {
    var last = Attempt.Retry(null, "no attempt made")
    for (n in 1..opts.attempts) {
        when (val r = attempt(n)) {
            is Attempt.Done -> return r.result
            is Attempt.Retry -> {
                last = r
                log("connect attempt $n/${opts.attempts} failed: ${r.detail}")
                if (n < opts.attempts) sleep(opts.retryDelay)
            }
        }
    }
    return ConnectResult.Failed(opts.attempts, last.code, last.detail)
}
