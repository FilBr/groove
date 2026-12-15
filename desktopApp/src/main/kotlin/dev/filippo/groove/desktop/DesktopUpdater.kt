package dev.filippo.groove.desktop

import java.awt.Desktop
import java.io.File

/** Launches the downloaded platform installer or replaces an AppImage in place, then exits if needed. */
internal fun installDesktopUpdate(os: DesktopOs, filePath: String, onBeforeExit: () -> Unit): Boolean {
    val file = File(filePath)
    if (!file.isFile) return false
    return when (os) {
        DesktopOs.WINDOWS -> runCatching {
            ProcessBuilder(file.absolutePath).start()
            onBeforeExit()
            true
        }.getOrDefault(false)

        DesktopOs.LINUX -> {
            val currentAppImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)
            if (currentAppImage != null && file.name.endsWith(".AppImage", ignoreCase = true) && currentAppImage.parentFile?.canWrite() == true) {
                runCatching {
                    file.setExecutable(true, false)
                    val script = """sleep 1; mv -f "$1" "$2" && chmod +x "$2" && exec "$2" >/dev/null 2>&1 &"""
                    ProcessBuilder("/bin/sh", "-c", script, "groove-update", file.absolutePath, currentAppImage.absolutePath).start()
                    onBeforeExit()
                    true
                }.getOrDefault(false)
            } else {
                // For .deb installs (or non-writable AppImage paths), copy to ~/Downloads and open in the distro installer.
                runCatching {
                    val downloads = File(System.getProperty("user.home"), "Downloads")
                    val target = if (downloads.isDirectory && downloads.canWrite()) {
                        File(downloads, file.name).also { file.copyTo(it, overwrite = true) }
                    } else file
                    ProcessBuilder("xdg-open", target.absolutePath).start()
                    true
                }.getOrDefault(false)
            }
        }

        DesktopOs.MACOS -> runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file)
            true
        }.getOrDefault(false)
    }
}
