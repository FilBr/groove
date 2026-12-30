package dev.filippo.groove.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrossfadeTest {
    @Test
    fun effectiveDurationCapsToOneThirdAndSkipsShortTracks() {
        assertEquals(0L, Crossfade.effectiveMs(0L, 180_000L))
        assertEquals(0L, Crossfade.effectiveMs(5_000L, 4_000L))
        assertEquals(3_000L, Crossfade.effectiveMs(10_000L, 9_000L))
        assertEquals(6_000L, Crossfade.effectiveMs(6_000L, 180_000L))
    }

    @Test
    fun equalPowerCurveMaintainsConstantPower() {
        assertEquals(1f, Crossfade.outgoingGain(0f), 1e-4f)
        assertEquals(0f, Crossfade.incomingGain(0f), 1e-4f)
        assertEquals(0f, Crossfade.outgoingGain(1f), 1e-4f)
        assertEquals(1f, Crossfade.incomingGain(1f), 1e-4f)
        for (step in 0..10) {
            val t = step / 10f
            val out = Crossfade.outgoingGain(t)
            val inc = Crossfade.incomingGain(t)
            assertTrue(abs(out * out + inc * inc - 1f) < 1e-4f, "Expected constant power at t=$t")
        }
    }

    @Test
    fun triggerRespectsRepeatModeQueueBoundsAndWindow() {
        assertFalse(Crossfade.shouldTrigger(176_000L, 180_000L, 5_000L, 0, 2, RepeatMode.ONE))
        assertFalse(Crossfade.shouldTrigger(176_000L, 180_000L, 5_000L, 1, 2, RepeatMode.OFF))
        assertTrue(Crossfade.shouldTrigger(176_000L, 180_000L, 5_000L, 1, 2, RepeatMode.ALL))
        assertEquals(0, Crossfade.nextIndex(1, 2, RepeatMode.ALL))
        assertFalse(Crossfade.shouldTrigger(170_000L, 180_000L, 5_000L, 0, 2, RepeatMode.OFF))
        assertTrue(Crossfade.shouldTrigger(175_500L, 180_000L, 5_000L, 0, 2, RepeatMode.OFF))
    }
}
