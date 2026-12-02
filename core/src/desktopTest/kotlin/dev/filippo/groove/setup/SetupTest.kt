package dev.filippo.groove.setup

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SetupTest {
    private class Memory(vararg entries: Pair<String, String>) : KeyValueStore {
        val map = mutableMapOf(*entries)
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private object Silent : AudioEngine {
        override fun setListener(listener: EngineListener) {}
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {}
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {}
        override fun addItems(items: List<EngineItem>) {}
        override fun replaceQueue(items: List<EngineItem>, index: Int) {}
        override fun setRepeat(mode: Int) {}
    }

    private fun withCore(store: Memory, block: (GrooveCore) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try { block(GrooveCore(store, Silent, "test", "Test", scope)) } finally { scope.cancel() }
    }

    @Test
    fun aFreshInstallShowsSetupUntilFinishedAndSigningOutShowsItAgain() {
        val store = Memory()
        withCore(store) { core ->
            assertFalse(core.setupDone.value)
            core.finishSetup()
            assertTrue(core.setupDone.value)
            core.logout()
            assertFalse(core.setupDone.value)
        }
        withCore(store) { core -> assertFalse(core.setupDone.value, "still pending after a relaunch") }
    }

    @Test
    fun runSetupAgainSurvivesARelaunch() {
        val store = Memory("server" to "https://music.example", "username" to "me", "token" to "t", "salt" to "s")
        withCore(store) { core -> core.restartSetup() }
        withCore(store) { core -> assertFalse(core.setupDone.value) }
    }

    @Test
    fun anInstallSignedInBeforeSetupExistedSkipsIt() {
        val store = Memory("server" to "https://music.example", "username" to "me", "token" to "t", "salt" to "s")
        withCore(store) { core -> assertTrue(core.setupDone.value) }
        assertEquals("1", store.map["setupDone"])
    }

    @Test
    fun stepsReportWhatIsAlreadySetUp() {
        withCore(Memory("homeWifi" to "Home", "youtubeApiKey" to "k")) { core ->
            assertTrue(core.isSetUp(SetupStep.HOME))
            assertFalse(core.isSetUp(SetupStep.SPEAKERS))
            assertTrue(core.isSetUp(SetupStep.DISCOVER))
            assertFalse(core.isSetUp(SetupStep.DEVICES))
        }
    }
}
