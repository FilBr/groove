package dev.filippo.groove.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepTimerTest {
    @Test
    fun countdownFadesOutPausesAndRestoresVolume() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val track = MutableStateFlow<String?>("0:s1")
        var volume = 80
        val seenVolumes = mutableListOf<Int>()
        var paused = 0
        try {
            val timer = SleepTimer(
                scope = scope,
                trackKey = track,
                onPause = { paused++ },
                localVolume = { volume },
                setLocalVolume = {
                    volume = it
                    seenVolumes += it
                },
                fadeWindowMs = 250L,
            )

            timer.startDuration(350L, fadeOut = true)
            assertEquals(SleepTimerMode.DURATION, timer.state.value.mode)
            assertTrue(timer.state.value.active)

            withTimeout(3_000) { timer.state.first { !it.active } }
            assertEquals(1, paused)
            assertTrue(seenVolumes.any { it < 80 }, "Expected fade-out steps below 80, saw $seenVolumes")
            assertEquals(80, volume, "Expected original volume restored after sleep pause")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun endOfTrackPausesOnTrackChange() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val track = MutableStateFlow<String?>("0:s1")
        var paused = 0
        try {
            val timer = SleepTimer(scope = scope, trackKey = track, onPause = { paused++ })
            timer.startEndOfTrack()
            assertEquals(SleepTimerMode.END_OF_TRACK, timer.state.value.mode)
            assertEquals("End of track", timer.state.value.label)

            delay(80)
            assertEquals(0, paused)

            track.value = "1:s2"
            withTimeout(2_000) { timer.state.first { !it.active } }
            assertEquals(1, paused)
            assertFalse(timer.state.value.active)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun extendAndCancelWorkCleanly() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val track = MutableStateFlow<String?>("0:s1")
        var paused = 0
        try {
            val timer = SleepTimer(scope = scope, trackKey = track, onPause = { paused++ })
            timer.startMinutes(15)
            timer.extendMinutes(10)
            assertTrue(timer.state.value.remainingMs > 24 * 60_000L)
            assertEquals("25:00", SleepTimerState.formatCountdown(25 * 60_000L))
            assertEquals("1:05:00", SleepTimerState.formatCountdown(65 * 60_000L))

            timer.cancel()
            assertFalse(timer.state.value.active)
            assertEquals(0, paused)
        } finally {
            scope.cancel()
        }
    }
}
