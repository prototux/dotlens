package net.prototux.nothingeven.platform.android.audio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.platform.android.link.ForegroundType

/**
 * [inner] (the phone mic) only while the link service holds the `microphone` foreground type: in the background
 * Android records silence without it, which the Even AI fallback could not tell from a quiet room.
 */
class ForegroundMic(private val inner: AudioIn, private val foreground: ForegroundType) : AudioIn {
    override val name: String get() = inner.name

    override fun capture(): Flow<Pcm16k> = flow {
        if (!foreground.begin()) throw AudioException("the phone microphone needs the app in the foreground (Android refused the microphone service type)")
        try {
            emitAll(inner.capture())
        } finally {
            foreground.end()
        }
    }
}
