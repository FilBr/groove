package dev.filippo.groove.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.io.File

/** The few libmpv client API calls the engine needs. */
@Suppress("FunctionName")
internal interface Mpv : Library {
    fun mpv_client_api_version(): NativeLong
    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_terminate_destroy(handle: Pointer)
    fun mpv_set_option_string(handle: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(handle: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_command(handle: Pointer, args: Array<String?>): Int
    fun mpv_observe_property(handle: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(handle: Pointer)
    fun mpv_error_string(error: Int): String

    companion object {
        const val FORMAT_FLAG = 3
        const val EVENT_SHUTDOWN = 1
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_PROPERTY_CHANGE = 22
        const val END_EOF = 0
        const val END_ERROR = 4

        internal fun librarySearchPaths(
            os: DesktopOs = DesktopOs.detect(),
            env: Map<String, String> = System.getenv(),
            resourcesDir: String? = System.getProperty("compose.application.resources.dir"),
            existingDir: (String) -> Boolean = { File(it).isDirectory },
        ): List<String> {
            val candidates = buildList {
                resourcesDir?.takeIf { it.isNotBlank() }?.let(::add)
                when (os) {
                    DesktopOs.LINUX -> {
                        env["APPDIR"]?.takeIf { it.isNotBlank() }?.let { add("$it/usr/lib") }
                        env["LD_LIBRARY_PATH"]?.split(':')?.filter { it.isNotBlank() }?.forEach(::add)
                        add("/app/lib")
                        add("/usr/lib/x86_64-linux-gnu")
                        add("/usr/lib/aarch64-linux-gnu")
                        add("/usr/lib64")
                        add("/usr/lib")
                        add("/usr/local/lib")
                    }
                    DesktopOs.MACOS -> {
                        add("/opt/homebrew/lib")
                        add("/usr/local/lib")
                    }
                    DesktopOs.WINDOWS -> Unit
                }
            }
            return candidates.distinct().filter(existingDir)
        }

        internal fun libraryCandidates(os: DesktopOs = DesktopOs.detect()): List<String> = when (os) {
            DesktopOs.LINUX -> listOf("libmpv.so.2", "libmpv.so.1", "mpv")
            DesktopOs.WINDOWS -> listOf("libmpv-2", "mpv-2", "mpv")
            DesktopOs.MACOS -> listOf("libmpv-2", "mpv-2", "mpv")
        }

        /** Loads the bundled libmpv (installer / AppImage / Flatpak), else a system one. */
        fun load(): Mpv {
            val os = DesktopOs.detect()
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val dirs = librarySearchPaths(os = os, resourcesDir = resourcesDir)
            if (dirs.isNotEmpty()) {
                val merged = (dirs + listOfNotNull(System.getProperty("jna.library.path")))
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(File.pathSeparator)
                System.setProperty("jna.library.path", merged)
            }
            val candidates = buildList {
                if (os == DesktopOs.LINUX && !resourcesDir.isNullOrBlank()) {
                    for (name in libraryCandidates(os)) {
                        val bundled = File(resourcesDir, name)
                        if (bundled.isFile) add(bundled.absolutePath)
                    }
                }
                addAll(libraryCandidates(os))
            }
            var error: Throwable? = null
            for (name in candidates) {
                try {
                    return Native.load(name, Mpv::class.java)
                } catch (e: UnsatisfiedLinkError) {
                    error = e
                }
            }
            throw IllegalStateException("libmpv not found", error)
        }
    }
}
