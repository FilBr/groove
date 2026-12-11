package dev.filippo.groove.desktop

import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import kotlin.concurrent.thread

/** Keeps Groove to one running copy; a second launch asks the first to show its window (or quit, for the installer), then exits. */
object SingleInstance {
    private var lock: FileLock? = null

    /** False when another copy is running (and has been asked to come forward). */
    fun claim(
        quit: Boolean,
        onShow: () -> Unit,
        onQuit: () -> Unit,
        dir: File = DesktopPaths.current.runtimeDir,
    ): Boolean {
        dir.mkdirs()
        val portFile = File(dir, "instance.port")
        val channel = RandomAccessFile(File(dir, "instance.lock"), "rw").channel
        lock = runCatching { channel.tryLock() }.getOrNull()
        if (lock == null) {
            portFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull()?.let { port ->
                runCatching { Socket(InetAddress.getLoopbackAddress(), port).use { it.getOutputStream().write(if (quit) 'q'.code else 's'.code) } }
            }
            return false
        }
        if (quit) return false
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        portFile.writeText(server.localPort.toString())
        thread(isDaemon = true, name = "single-instance") {
            while (true) {
                runCatching {
                    server.accept().use { if (it.getInputStream().read() == 'q'.code) onQuit() else onShow() }
                }
            }
        }
        return true
    }
}
