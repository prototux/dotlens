package net.prototux.nothingeven.core.features.firmware

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D47: the app-wide "firmware is being written" signal the feature host pauses on. */
class FlashActivityTest {
    @Test
    fun itFollowsEachRunAndLastsUntilTheLastOneEnds() = runTest {
        val activity = FlashActivity()
        val glasses = MutableStateFlow(false)
        val ring = MutableStateFlow(false)
        backgroundScope.launch { activity.follow(glasses) }
        backgroundScope.launch { activity.follow(ring) }
        runCurrent()
        assertFalse(activity.isActive)

        glasses.value = true
        ring.value = true
        runCurrent()
        assertTrue(activity.isActive)
        glasses.value = false
        runCurrent()
        assertTrue(activity.isActive, "the ring is still being written")
        ring.value = false
        runCurrent()
        assertFalse(activity.isActive)
    }

    @Test
    fun aRunThatIsCancelledWhileFlashingDoesNotLeaveThePauseOn() = runTest {
        val activity = FlashActivity()
        val flashing = MutableStateFlow(true)
        val following = backgroundScope.launch { activity.follow(flashing) }
        runCurrent()
        assertTrue(activity.isActive)
        following.cancel()
        runCurrent()
        assertFalse(activity.isActive)
    }
}
