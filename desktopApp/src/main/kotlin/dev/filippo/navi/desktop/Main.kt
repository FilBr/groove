package dev.filippo.navi.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.filippo.navi.NaviCore
import dev.filippo.navi.ui.App
import dev.filippo.navi.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.net.InetAddress

fun main() {
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        "mac" in os -> "macos"
        "win" in os -> "windows"
        else -> "linux"
    }
    val hostName = runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrDefault(platform)
    val engine = VlcEngine()
    val core = NaviCore(
        store = PropertiesStore(),
        engine = engine,
        platform = platform,
        defaultDeviceName = hostName,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    )
    core.downloads.enable(java.io.File(System.getProperty("user.home"), ".navi-player/downloads").path)
    core.resumeLastSession()
    val app = AppState(core)

    application {
        Window(
            onCloseRequest = {
                runBlocking { runCatching { core.saveSession() } }
                engine.release()
                exitApplication()
            },
            title = "Navi Player",
            state = rememberWindowState(width = 1200.dp, height = 800.dp),
        ) {
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(focused) { core.focused = focused }
            App(app)
        }
    }
}
