package dev.filippo.groove.desktop

import java.io.File

enum class DesktopOs(val platformName: String) {
    LINUX("linux"),
    WINDOWS("windows"),
    MACOS("macos"),
    ;

    companion object {
        fun detect(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
            val lower = osName.lowercase()
            return when {
                "mac" in lower -> MACOS
                "win" in lower -> WINDOWS
                else -> LINUX
            }
        }
    }
}

/** Platform storage layout: XDG Base Directory on Linux, legacy ~/.groove on Windows and macOS. */
data class DesktopPaths(
    val configDir: File,
    val dataDir: File,
    val cacheDir: File,
    val runtimeDir: File,
) {
    val settingsFile: File get() = File(configDir, "settings.properties")
    val apiCacheDir: File get() = File(cacheDir, "api")
    val coverCacheDir: File get() = File(cacheDir, "covers")
    val downloadsDir: File get() = File(dataDir, "downloads")
    val libraryDbFile: File get() = File(dataDir, "library.db")
    val lockFile: File get() = File(runtimeDir, "instance.lock")
    val portFile: File get() = File(runtimeDir, "instance.port")

    companion object {
        val current: DesktopPaths by lazy { resolve() }

        private val resolvers: Map<DesktopOs, (File, Map<String, String>) -> DesktopPaths> = mapOf(
            DesktopOs.WINDOWS to { home, _ -> legacyPaths(home) },
            DesktopOs.MACOS to { home, _ -> legacyPaths(home) },
            DesktopOs.LINUX to ::resolveLinux,
        )

        fun resolve(
            os: DesktopOs = DesktopOs.detect(),
            home: File = File(System.getProperty("user.home")),
            env: Map<String, String> = System.getenv(),
        ): DesktopPaths = resolvers.getValue(os)(home, env)

        private fun legacyPaths(home: File): DesktopPaths {
            val root = File(home, ".groove")
            return DesktopPaths(
                configDir = root,
                dataDir = root,
                cacheDir = File(root, "cache"),
                runtimeDir = root,
            )
        }

        private fun resolveLinux(home: File, env: Map<String, String>): DesktopPaths {
            val configDir = xdgDir(env["XDG_CONFIG_HOME"], File(home, ".config"))
            val dataDir = xdgDir(env["XDG_DATA_HOME"], File(home, ".local/share"))
            val cacheDir = xdgDir(env["XDG_CACHE_HOME"], File(home, ".cache"))
            val runtimeDir = absoluteOrNull(env["XDG_RUNTIME_DIR"])?.let { File(it, "groove") } ?: cacheDir
            val xdg = DesktopPaths(configDir, dataDir, cacheDir, runtimeDir)
            val legacy = legacyPaths(home)
            // Keep pre-XDG Linux installs coherent if ~/.groove already holds settings and XDG does not.
            return if (legacy.settingsFile.exists() && !xdg.settingsFile.exists()) legacy else xdg
        }

        private fun xdgDir(raw: String?, fallback: File): File =
            File(absoluteOrNull(raw) ?: fallback, "groove")

        private fun absoluteOrNull(raw: String?): File? =
            raw?.takeIf { it.isNotBlank() && it.startsWith("/") }?.let(::File)
    }
}
