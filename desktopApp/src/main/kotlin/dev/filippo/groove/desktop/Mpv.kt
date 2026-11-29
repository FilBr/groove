package dev.filippo.groove.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/** The few libmpv client API calls the engine needs. */
@Suppress("FunctionName")
internal interface Mpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_terminate_destroy(handle: Pointer)
    fun mpv_set_option_string(handle: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(handle: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_command(handle: Pointer, args: Array<String?>): Int
    fun mpv_observe_property(handle: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer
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

        /** Loads the bundled libmpv (Windows installer), else a system one (Homebrew on the Mac, distro package on Linux). */
        fun load(): Mpv {
            val dirs = listOfNotNull(
                System.getProperty("compose.application.resources.dir"),
                "/opt/homebrew/lib",
                "/usr/local/lib",
            ).filter { File(it).isDirectory }
            System.setProperty("jna.library.path", (dirs + listOfNotNull(System.getProperty("jna.library.path"))).joinToString(File.pathSeparator))
            val names = listOf("libmpv-2", "mpv-2", "mpv")
            var error: Throwable? = null
            for (name in names) {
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
