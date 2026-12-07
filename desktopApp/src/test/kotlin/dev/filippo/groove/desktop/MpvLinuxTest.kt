package dev.filippo.groove.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MpvLinuxTest {
    @Test
    fun linuxLibraryCandidatesPreferVersionedSoname() {
        assertEquals(listOf("libmpv.so.2", "libmpv.so.1", "mpv"), Mpv.libraryCandidates(DesktopOs.LINUX))
    }

    @Test
    fun linuxLibrarySearchPathsIncludeBundledAppDirLdPathAndStandardDirs() {
        val env = mapOf(
            "APPDIR" to "/tmp/.mount_Groove",
            "LD_LIBRARY_PATH" to "/opt/custom/lib:/usr/lib64",
        )
        val paths = Mpv.librarySearchPaths(
            os = DesktopOs.LINUX,
            env = env,
            resourcesDir = "/opt/groove/lib/app/resources",
            existingDir = { true },
        )

        assertEquals(
            listOf(
                "/opt/groove/lib/app/resources",
                "/tmp/.mount_Groove/usr/lib",
                "/opt/custom/lib",
                "/usr/lib64",
                "/app/lib",
                "/usr/lib/x86_64-linux-gnu",
                "/usr/lib/aarch64-linux-gnu",
                "/usr/lib",
                "/usr/local/lib",
            ),
            paths,
        )
    }

    @Test
    fun linuxLibrarySearchPathsFilterNonExistentDirectories() {
        val existing = setOf("/usr/lib/x86_64-linux-gnu", "/usr/lib")
        val paths = Mpv.librarySearchPaths(
            os = DesktopOs.LINUX,
            env = emptyMap(),
            resourcesDir = null,
            existingDir = { it in existing },
        )

        assertEquals(listOf("/usr/lib/x86_64-linux-gnu", "/usr/lib"), paths)
    }

    @Test
    fun macosAndWindowsLibraryResolutionUnchanged() {
        assertEquals(listOf("libmpv-2", "mpv-2", "mpv"), Mpv.libraryCandidates(DesktopOs.WINDOWS))
        assertEquals(listOf("libmpv-2", "mpv-2", "mpv"), Mpv.libraryCandidates(DesktopOs.MACOS))

        val macPaths = Mpv.librarySearchPaths(
            os = DesktopOs.MACOS,
            env = emptyMap(),
            resourcesDir = "/app/res",
            existingDir = { true },
        )
        assertEquals(listOf("/app/res", "/opt/homebrew/lib", "/usr/local/lib"), macPaths)

        val winPaths = Mpv.librarySearchPaths(
            os = DesktopOs.WINDOWS,
            env = emptyMap(),
            resourcesDir = "C:\\Program Files\\Groove\\resources",
            existingDir = { true },
        )
        assertTrue(winPaths == listOf("C:\\Program Files\\Groove\\resources"))
    }

    @Test
    fun loadfileArgsRespectLibmpvClientApiVersion() {
        assertEquals(
            listOf("loadfile", "http://x/1", "replace"),
            MpvEngine.loadfileArgs("http://x/1", "replace", "", takesIndex = false).toList(),
        )
        assertEquals(
            listOf("loadfile", "http://x/1", "replace", "start=1.5"),
            MpvEngine.loadfileArgs("http://x/1", "replace", "start=1.5", takesIndex = false).toList(),
        )
        assertEquals(
            listOf("loadfile", "http://x/1", "replace", "-1", "start=1.5"),
            MpvEngine.loadfileArgs("http://x/1", "replace", "start=1.5", takesIndex = true).toList(),
        )
    }
}
