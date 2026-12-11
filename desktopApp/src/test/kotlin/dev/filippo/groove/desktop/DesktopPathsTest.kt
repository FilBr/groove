package dev.filippo.groove.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopPathsTest {
    private lateinit var home: File

    @BeforeTest
    fun setUp() {
        home = Files.createTempDirectory("groove-paths-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        home.deleteRecursively()
    }

    @Test
    fun linuxUsesXdgDefaultsWhenEnvUnset() {
        val paths = DesktopPaths.resolve(DesktopOs.LINUX, home, emptyMap())

        assertEquals(File(home, ".config/groove"), paths.configDir)
        assertEquals(File(home, ".local/share/groove"), paths.dataDir)
        assertEquals(File(home, ".cache/groove"), paths.cacheDir)
        assertEquals(File(home, ".cache/groove"), paths.runtimeDir)
        assertEquals(File(home, ".config/groove/settings.properties"), paths.settingsFile)
        assertEquals(File(home, ".local/share/groove/downloads"), paths.downloadsDir)
        assertEquals(File(home, ".cache/groove/api"), paths.apiCacheDir)
    }

    @Test
    fun linuxRespectsAbsoluteXdgOverrides() {
        val env = mapOf(
            "XDG_CONFIG_HOME" to "/custom/cfg",
            "XDG_DATA_HOME" to "/custom/data",
            "XDG_CACHE_HOME" to "/custom/cache",
            "XDG_RUNTIME_DIR" to "/run/user/1000",
        )
        val paths = DesktopPaths.resolve(DesktopOs.LINUX, home, env)

        assertEquals(File("/custom/cfg/groove"), paths.configDir)
        assertEquals(File("/custom/data/groove"), paths.dataDir)
        assertEquals(File("/custom/cache/groove"), paths.cacheDir)
        assertEquals(File("/run/user/1000/groove"), paths.runtimeDir)
    }

    @Test
    fun linuxIgnoresRelativeOrBlankXdgOverrides() {
        val env = mapOf(
            "XDG_CONFIG_HOME" to "relative/config",
            "XDG_DATA_HOME" to "",
            "XDG_CACHE_HOME" to "   ",
            "XDG_RUNTIME_DIR" to "relative/runtime",
        )
        val paths = DesktopPaths.resolve(DesktopOs.LINUX, home, env)

        assertEquals(File(home, ".config/groove"), paths.configDir)
        assertEquals(File(home, ".local/share/groove"), paths.dataDir)
        assertEquals(File(home, ".cache/groove"), paths.cacheDir)
        assertEquals(File(home, ".cache/groove"), paths.runtimeDir)
    }

    @Test
    fun linuxFallsBackToLegacyGrooveDirWhenLegacySettingsExist() {
        val legacySettings = File(home, ".groove/settings.properties")
        legacySettings.parentFile.mkdirs()
        legacySettings.writeText("server=https://music.example.com\n")

        val paths = DesktopPaths.resolve(DesktopOs.LINUX, home, emptyMap())

        assertEquals(File(home, ".groove"), paths.configDir)
        assertEquals(File(home, ".groove"), paths.dataDir)
        assertEquals(File(home, ".groove/cache"), paths.cacheDir)
        assertEquals(File(home, ".groove"), paths.runtimeDir)
        assertEquals(legacySettings, paths.settingsFile)
    }

    @Test
    fun linuxPrefersXdgOnceXdgSettingsExist() {
        val legacySettings = File(home, ".groove/settings.properties")
        legacySettings.parentFile.mkdirs()
        legacySettings.writeText("server=https://old.example.com\n")

        val xdgSettings = File(home, ".config/groove/settings.properties")
        xdgSettings.parentFile.mkdirs()
        xdgSettings.writeText("server=https://new.example.com\n")

        val paths = DesktopPaths.resolve(DesktopOs.LINUX, home, emptyMap())

        assertEquals(File(home, ".config/groove"), paths.configDir)
        assertEquals(xdgSettings, paths.settingsFile)
    }

    @Test
    fun windowsAndMacosKeepLegacyGrooveLayout() {
        val env = mapOf(
            "XDG_CONFIG_HOME" to "/ignored/cfg",
            "XDG_DATA_HOME" to "/ignored/data",
            "XDG_CACHE_HOME" to "/ignored/cache",
            "XDG_RUNTIME_DIR" to "/ignored/run",
        )
        for (os in listOf(DesktopOs.WINDOWS, DesktopOs.MACOS)) {
            val paths = DesktopPaths.resolve(os, home, env)
            assertEquals(File(home, ".groove"), paths.configDir)
            assertEquals(File(home, ".groove"), paths.dataDir)
            assertEquals(File(home, ".groove/cache"), paths.cacheDir)
            assertEquals(File(home, ".groove"), paths.runtimeDir)
            assertEquals(File(home, ".groove/settings.properties"), paths.settingsFile)
            assertEquals(File(home, ".groove/downloads"), paths.downloadsDir)
            assertEquals(File(home, ".groove/cache/api"), paths.apiCacheDir)
        }
    }
}
