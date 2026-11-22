package net.prototux.nothingeven.platform.android.nav

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.providers.nav.Fix
import net.prototux.nothingeven.core.providers.nav.PositionSource
import net.prototux.nothingeven.platform.android.link.ForegroundType

/**
 * [inner] (the phone's GPS) with the link service's `location` foreground type held while the fixes are
 * collected: without it Android stops while-in-use location once the app leaves the screen, and a trip's
 * guidance, mini map and off-route checks would freeze with the phone pocketed. When Android refuses the type
 * the fixes still flow (they do while the app is on screen) and the refusal is logged.
 */
class ForegroundPositions(
    private val inner: PositionSource,
    private val foreground: ForegroundType,
    private val log: (String) -> Unit,
) : PositionSource {
    override fun fixes(): Flow<Fix> = flow {
        val held = foreground.begin()
        if (!held) log("navigate: Android refused the location service type; GPS fixes stop while the app is in the background")
        try {
            emitAll(inner.fixes())
        } finally {
            if (held) foreground.end()
        }
    }
}
