package net.prototux.nothingeven.platform.android.audio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.platform.android.link.ForegroundType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ForegroundMicTest {
    private val phone = object : AudioIn {
        override val name = "phone"
        override fun capture(): Flow<Pcm16k> = flowOf(Pcm16k(ShortArray(160)))
    }

    @Test
    fun recordsOnlyWithTheMicrophoneTypeAndDropsItAfterwards() = runTest {
        val fg = ForegroundType()
        assertFailsWith<AudioException> { ForegroundMic(phone, fg).capture().toList() }

        val applied = mutableListOf<Boolean>()
        fg.attach { applied += it; true }
        assertEquals(1, ForegroundMic(phone, fg).capture().toList().size)
        assertEquals(listOf(true, false), applied)
    }
}
