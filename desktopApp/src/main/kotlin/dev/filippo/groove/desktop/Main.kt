package dev.filippo.groove.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.ui.App
import dev.filippo.groove.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import org.jetbrains.skia.Image

@Volatile private var mainWindow: java.awt.Frame? = null

private fun showWindow() = javax.swing.SwingUtilities.invokeLater {
    val w = mainWindow ?: return@invokeLater
    if (w.extendedState and java.awt.Frame.ICONIFIED != 0) w.extendedState = w.extendedState and java.awt.Frame.ICONIFIED.inv()
    // Windows only flashes the taskbar on toFront(); a moment on top brings it forward.
    w.isAlwaysOnTop = true
    w.toFront()
    w.isAlwaysOnTop = false
    w.requestFocus()
}

fun main() {
    if (!SingleInstance.claim(::showWindow)) return
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        "mac" in os -> "macos"
        "win" in os -> "windows"
        else -> "linux"
    }
    val hostName = runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrDefault(platform)
    val engine = MpvEngine()
    val core = GrooveCore(
        store = PropertiesStore(),
        engine = engine,
        platform = platform,
        defaultDeviceName = hostName,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        cache = dev.filippo.groove.platform.FileCache(java.io.File(System.getProperty("user.home"), ".groove/cache/api")),
    )
    core.downloads.enable(java.io.File(System.getProperty("user.home"), ".groove/downloads").path)
    core.resumeLastSession()
    watchWifi(core, platform)
    val app = AppState(core)
    app.setVolume = engine::setVolume
    app.restoreVolume()
    val mac = platform == "macos"
    app.searchShortcut = if (mac) "⌘F" else "Ctrl+F"
    // Sign in with a setup code from the command line (for running the desktop build on the Mac).
    System.getenv("GROOVE_JOIN")?.let { code ->
        CoroutineScope(Dispatchers.Default).launch { runCatching { core.setUpFromDevice(code) }.onFailure { println("GROOVE_JOIN failed: $it") } }
    }

    application {
        Window(
            onCloseRequest = {
                runBlocking { runCatching { core.saveSession() } }
                engine.release()
                exitApplication()
            },
            title = "Groove",
            icon = remember { BitmapPainter(Image.makeFromEncoded(object {}.javaClass.getResourceAsStream("/groove.png")!!.readBytes()).toComposeImageBitmap()) },
            state = rememberWindowState(width = 1200.dp, height = 800.dp),
            onPreviewKeyEvent = { e ->
                val command = if (mac) e.isMetaPressed else e.isCtrlPressed
                val alt = !mac && e.isAltPressed
                when {
                    e.type != KeyEventType.KeyDown -> false
                    command && e.key == Key.LeftBracket || alt && e.key == Key.DirectionLeft -> { app.goBack(); true }
                    command && e.key == Key.RightBracket || alt && e.key == Key.DirectionRight -> { app.goForward(); true }
                    command && e.key == Key.F -> { app.focusSearch = true; true }
                    else -> false
                }
            },
        ) {
            LaunchedEffect(Unit) { darkTitleBar(window); mainWindow = window }
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(focused) { core.focused = focused }
            App(app)
        }
    }
}
