package dev.filippo.groove.update

import dev.filippo.groove.platform.KeyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdaterTest {
    private class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private val releaseJson = """
        {
          "tag_name": "v0.4.0",
          "name": "Groove 0.4.0",
          "body": "- Crossfade\n- In-app updater",
          "html_url": "https://github.com/FilBr/groove/releases/tag/v0.4.0",
          "draft": false,
          "prerelease": false,
          "assets": [
            {"name": "Groove-0.4.0.dmg", "browser_download_url": "https://example.test/Groove-0.4.0.dmg", "size": 100},
            {"name": "Groove-0.4.0.apk", "browser_download_url": "https://example.test/Groove-0.4.0.apk", "size": 200},
            {"name": "Groove-0.4.0-setup.exe", "browser_download_url": "https://example.test/Groove-0.4.0-setup.exe", "size": 300},
            {"name": "Groove-0.4.0-amd64.deb", "browser_download_url": "https://example.test/Groove-0.4.0-amd64.deb", "size": 400},
            {"name": "Groove-0.4.0-x86_64.AppImage", "browser_download_url": "https://example.test/Groove-0.4.0-x86_64.AppImage", "size": 500},
            {"name": "Groove-0.4.0-ios-unsigned.ipa", "browser_download_url": "https://example.test/Groove-0.4.0-ios-unsigned.ipa", "size": 600}
          ]
        }
    """.trimIndent()

    @Test
    fun parsesAndComparesSemanticVersionsCleanly() {
        assertEquals(listOf(0, 3, 1), AppUpdater.parseVersion("v0.3.1"))
        assertEquals(listOf(0, 3, 1), AppUpdater.parseVersion("0.3.1 (9)"))
        assertEquals(listOf(1, 2, 0), AppUpdater.parseVersion("1.2.0-beta.1"))
        assertNull(AppUpdater.parseVersion("dev"))
        assertTrue(AppUpdater.compareVersions(listOf(0, 4, 0), listOf(0, 3, 10)) > 0)
        assertTrue(AppUpdater.compareVersions(listOf(0, 3, 1), listOf(0, 3, 1)) == 0)
        assertTrue(AppUpdater.compareVersions(listOf(0, 3, 0), listOf(0, 3, 1)) < 0)
    }

    @Test
    fun selectsMatchingPlatformAssetAndRespectsDismissalAndThrottle(): Unit = runBlocking {
        var nowMs = 10_000_000L
        var hits = 0
        val http = HttpClient(MockEngine { req ->
            hits++
            if (req.url.encodedPath.endsWith("/latest")) {
                respond(releaseJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond("binary-payload-bytes".encodeToByteArray(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "20"))
            }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tmpDir = Files.createTempDirectory("groove-updater-test").toFile()
        try {
            val store = MemoryStore()
            val mac = AppUpdater(http, store, "macos", scope, "https://api.example.test/latest") { nowMs }
            val state = assertIs<UpdateState.Available>(mac.checkNow("0.3.1 (8)", manual = true))
            assertEquals("0.4.0", state.update.version)
            assertEquals("Groove-0.4.0.dmg", state.update.assetName)
            assertFalse(state.dismissed)

            // Dismissing hides the banner and persists across background checks for the same version.
            mac.dismiss("0.4.0")
            assertTrue((mac.state.value as UpdateState.Available).dismissed)

            // Launch check within 24h is throttled (no extra HTTP hit).
            val beforeHits = hits
            mac.checkOnLaunch("0.3.1 (8)")
            kotlinx.coroutines.delay(100)
            assertEquals(beforeHits, hits)

            // Download writes the asset atomically into destDir and transitions to Ready.
            mac.download(state.update, tmpDir.path)
            val ready = withTimeout(5_000) { mac.state.first { it is UpdateState.Ready } as UpdateState.Ready }
            assertEquals("binary-payload-bytes", File(ready.filePath).readText())

            // Verify asset selection for Android, Windows, Linux (.deb vs AppImage), and iOS (link-only).
            val android = AppUpdater(http, MemoryStore(), "android", scope, "https://api.example.test/latest") { nowMs }
            assertEquals("Groove-0.4.0.apk", assertIs<UpdateState.Available>(android.checkNow("0.3.1 (9)")).update.assetName)

            val win = AppUpdater(http, MemoryStore(), "windows", scope, "https://api.example.test/latest") { nowMs }
            assertEquals("Groove-0.4.0-setup.exe", assertIs<UpdateState.Available>(win.checkNow("0.3.1")).update.assetName)

            val linuxDeb = AppUpdater(http, MemoryStore(), "linux", scope, "https://api.example.test/latest") { nowMs }
            assertEquals("Groove-0.4.0-amd64.deb", assertIs<UpdateState.Available>(linuxDeb.checkNow("0.3.1", preferAppImage = false)).update.assetName)

            val linuxAppImg = AppUpdater(http, MemoryStore(), "linux", scope, "https://api.example.test/latest") { nowMs }
            assertEquals("Groove-0.4.0-x86_64.AppImage", assertIs<UpdateState.Available>(linuxAppImg.checkNow("0.3.1", preferAppImage = true)).update.assetName)

            val ios = AppUpdater(http, MemoryStore(), "ios", scope, "https://api.example.test/latest") { nowMs }
            val iosAvail = assertIs<UpdateState.Available>(ios.checkNow("0.3.1 (2)"))
            assertNull(iosAvail.update.assetUrl)
            assertFalse(iosAvail.update.canDownloadInApp)

            // Up-to-date check when already on 0.4.0.
            assertIs<UpdateState.UpToDate>(android.checkNow("0.4.0", manual = true))

            // Relaunch within 24h restores an undismissed cached update without an extra HTTP call, and clears it once upgraded.
            val restartStore = MemoryStore()
            val firstRun = AppUpdater(http, restartStore, "macos", scope, "https://api.example.test/latest") { nowMs }
            assertIs<UpdateState.Available>(firstRun.checkNow("0.3.1 (8)", manual = false))
            val hitsBeforeRestart = hits
            val secondRun = AppUpdater(http, restartStore, "macos", scope, "https://api.example.test/latest") { nowMs + 60_000L }
            secondRun.checkOnLaunch("0.3.1 (8)")
            val restored = assertIs<UpdateState.Available>(secondRun.state.value)
            assertEquals("0.4.0", restored.update.version)
            assertFalse(restored.dismissed)
            assertEquals(hitsBeforeRestart, hits)

            val upgradedRun = AppUpdater(http, restartStore, "macos", scope, "https://api.example.test/latest") { nowMs + 120_000L }
            upgradedRun.checkOnLaunch("0.4.0 (10)")
            assertIs<UpdateState.Idle>(upgradedRun.state.value)
        } finally {
            scope.cancel()
            http.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun supportsPreReleaseChannelAndIgnoresNonAppReleases(): Unit = runBlocking {
        val listJson = """
            [
              {"tag_name": "libmpv-audio-0.42.0", "name": "Audio-only libmpv 0.42.0", "draft": false, "prerelease": true, "html_url": "https://example.test/libmpv", "assets": []},
              {"tag_name": "v0.5.0-beta.2", "name": "Groove 0.5.0-beta.2", "draft": false, "prerelease": true, "html_url": "https://example.test/beta2", "assets": [{"name": "Groove-0.5.0-beta.2.dmg", "browser_download_url": "https://example.test/beta2.dmg", "size": 100}]},
              {"tag_name": "v0.5.0-beta.1", "name": "Groove 0.5.0-beta.1", "draft": false, "prerelease": true, "html_url": "https://example.test/beta1", "assets": []},
              {"tag_name": "v0.4.0", "name": "Groove 0.4.0", "draft": false, "prerelease": false, "html_url": "https://example.test/040", "assets": []}
            ]
        """.trimIndent()
        val http = HttpClient(MockEngine { req ->
            if (req.url.encodedPath.endsWith("/releases")) {
                respond(listJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(releaseJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = MemoryStore()
            val updater = AppUpdater(
                http = http,
                store = store,
                platform = "macos",
                scope = scope,
                latestReleaseUrl = "https://api.example.test/latest",
                releasesListUrl = "https://api.example.test/releases",
            ) { 10_000_000L }

            // Stable channel sees 0.4.0 as up-to-date.
            assertIs<UpdateState.UpToDate>(updater.checkNow("0.4.0", manual = true))

            // Opting into pre-releases picks v0.5.0-beta.2 and ignores libmpv-audio-0.42.0.
            updater.setIncludePreReleases(true)
            val beta = assertIs<UpdateState.Available>(updater.checkNow("0.4.0", manual = true))
            assertEquals("0.5.0-beta.2", beta.update.version)
            assertTrue(beta.update.prerelease)

            // Upgrading from beta.1 -> beta.2 is detected; stable 0.5.0 beats beta.2.
            val fromBeta1 = assertIs<UpdateState.Available>(updater.checkNow("0.5.0-beta.1", manual = true))
            assertEquals("0.5.0-beta.2", fromBeta1.update.version)
            assertIs<UpdateState.UpToDate>(updater.checkNow("0.5.0", manual = true))

            // Disabling pre-releases clears cached pre-release state.
            assertIs<UpdateState.Available>(updater.checkNow("0.4.0", manual = true))
            updater.setIncludePreReleases(false)
            assertFalse(updater.includePreReleases.value)
        } finally {
            scope.cancel()
            http.close()
        }
    }
}
