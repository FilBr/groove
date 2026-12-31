package dev.filippo.groove.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.desktop.linux.LinuxTray
import dev.filippo.groove.desktop.linux.MprisService
import dev.filippo.groove.subsonic.redact
import dev.filippo.groove.ui.App
import dev.filippo.groove.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.net.InetAddress

@Volatile private var mainWindow: java.awt.Frame? = null
private val windowShown = mutableStateOf(true)

private fun showWindow() = javax.swing.SwingUtilities.invokeLater {
    windowShown.value = true
    val w = mainWindow ?: return@invokeLater
    w.isVisible = true
    if (w.extendedState and java.awt.Frame.ICONIFIED != 0) w.extendedState = w.extendedState and java.awt.Frame.ICONIFIED.inv()
    // Windows only flashes the taskbar on toFront(); a moment on top brings it forward.
    w.isAlwaysOnTop = true
    w.toFront()
    w.isAlwaysOnTop = false
    w.requestFocus()
}

private fun hideWindow() = javax.swing.SwingUtilities.invokeLater {
    windowShown.value = false
}

@Volatile private var quitApp: (() -> Unit)? = null

fun main(args: Array<String>) {
    val os = DesktopOs.detect()
    val platform = os.platformName
    val paths = DesktopPaths.current
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        runCatching {
            val log = java.io.File(paths.cacheDir, "crash.log").apply { parentFile?.mkdirs() }
            log.appendText("${java.time.Instant.now()} [${thread.name}] ${error.stackTraceToString()}\n")
        }
        error.printStackTrace()
    }
    // `Groove --quit` (used by the installer) closes the running copy, saving the session.
    if (!SingleInstance.claim("--quit" in args, ::showWindow, { javax.swing.SwingUtilities.invokeLater { quitApp?.invoke() } }, paths.runtimeDir)) return
    val demo = "--demo" in args || System.getenv("GROOVE_DEMO") == "1"
    val hostName = runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrDefault(platform)
    val engine = MpvEngine()
    val store: dev.filippo.groove.platform.KeyValueStore = if (demo) {
        object : dev.filippo.groove.platform.KeyValueStore {
            private val values = mutableMapOf<String, String>()
            override fun read(key: String): String? = values[key]
            override fun write(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        }
    } else {
        PropertiesStore(paths.settingsFile)
    }
    val core = GrooveCore(
        store = store,
        engine = engine,
        platform = platform,
        defaultDeviceName = hostName,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        cache = if (demo) null else dev.filippo.groove.platform.FileCache(paths.apiCacheDir),
        libraryDbPath = if (demo) dev.filippo.groove.library.LibraryDatabase.IN_MEMORY_PATH else paths.libraryDbFile.apply { parentFile?.mkdirs() }.path,
    )
    if (demo) {
        val demoDir = java.io.File(System.getProperty("java.io.tmpdir"), "groove-demo-downloads").apply { mkdirs() }
        core.downloads.enable(demoDir.path)
        core.enterDemoMode()
    } else {
        core.downloads.enable(paths.downloadsDir.path)
        core.resumeLastSession()
        core.startBackgroundSync()
        watchWifi(core, platform)
    }
    val app = AppState(core, System.getProperty("groove.version") ?: "dev")
    var mpris: MprisService? = null
    var smtc: WindowsSmtc? = null
    app.setVolume = { level ->
        engine.setVolume(level)
        mpris?.updateVolume()
    }
    app.setReplayGain = { engine.setReplayGain(it.mpvValue) }
    engine.setReplayGain(core.replayGain.value.mpvValue)
    app.listAudioDevices = { engine.listAudioDevices() }
    app.setAudioOutputDevice = { engine.setAudioDevice(it) }
    app.setAudioExclusive = { engine.setAudioExclusive(it) }
    engine.setAudioDevice(core.audioOutputDevice.value)
    engine.setAudioExclusive(core.audioExclusive.value)
    app.restoreVolume()
    val systemVolume = if (!demo) SystemVolume.forOs(os) else null
    val initialSysVol = systemVolume?.getPercent()
    var systemVolumeWatch: AutoCloseable? = null
    if (systemVolume != null && initialSysVol != null) {
        app.systemVolumeControlled = true
        core.bindLocalVolume(initialSysVol) { percent ->
            if (systemVolume.setPercent(percent)) {
                core.reportLocalVolume(percent)
                javax.swing.SwingUtilities.invokeLater {
                    if (app.volume < 0.99f) app.changeVolume(1f)
                }
            }
        }
        systemVolumeWatch = systemVolume.watch { percent ->
            core.reportLocalVolume(percent)
        }
    } else {
        core.bindLocalVolume((app.volume * 100f).toInt()) { percent ->
            javax.swing.SwingUtilities.invokeLater { app.changeVolume(percent / 100f) }
        }
    }
    val mac = os == DesktopOs.MACOS
    app.searchShortcut = if (mac) "⌘F" else "Ctrl+F"
    app.preferAppImage = os == DesktopOs.LINUX && !System.getenv("APPIMAGE").isNullOrBlank()
    app.updateDownloadDir = java.io.File(paths.cacheDir, "updates").path
    app.onInstallUpdate = { path ->
        val ok = installDesktopUpdate(os, path) { javax.swing.SwingUtilities.invokeLater { quitApp?.invoke() } }
        if (!ok) app.showMessage("Couldn't launch the update installer.")
    }
    if (!demo) core.updater.checkOnLaunch(app.version, app.preferAppImage)
    if (os == DesktopOs.WINDOWS) {
        smtc = WindowsSmtc.start(core, paths.coverCacheDir)
    }
    if (os == DesktopOs.LINUX) {
        mpris = MprisService.start(
            core = core,
            coverCacheDir = paths.coverCacheDir,
            getVolume = { app.volume },
            onSetVolume = { level -> javax.swing.SwingUtilities.invokeLater { app.changeVolume(level) } },
            onRaise = ::showWindow,
            onQuit = { javax.swing.SwingUtilities.invokeLater { quitApp?.invoke() } },
        )
    }
    val linuxTray: LinuxTray? = if (os == DesktopOs.LINUX) {
        LinuxTray.start(
            core = core,
            windowVisible = windowShown.value,
            onToggleWindow = {
                javax.swing.SwingUtilities.invokeLater {
                    if (windowShown.value) hideWindow() else showWindow()
                }
            },
            onQuit = { javax.swing.SwingUtilities.invokeLater { quitApp?.invoke() } },
        )
    } else null
    // Sign in with a setup code from the command line (for running the desktop build on the Mac).
    System.getenv("GROOVE_JOIN")?.let { code ->
        CoroutineScope(Dispatchers.Default).launch { runCatching { core.setUpFromDevice(code) }.onFailure { println("GROOVE_JOIN failed: ${redact(it.message)}") } }
    }

    val cleanedUp = java.util.concurrent.atomic.AtomicBoolean(false)
    fun cleanupOnShutdown() {
        if (!cleanedUp.compareAndSet(false, true)) return
        GrooveTray.remove()
        linuxTray?.close()
        mpris?.close()
        smtc?.close()
        systemVolumeWatch?.close()
        systemVolume?.close()
        runBlocking { kotlinx.coroutines.withTimeoutOrNull(2_000) { runCatching { core.saveSession() } } }
        engine.release()
    }
    Runtime.getRuntime().addShutdownHook(Thread({ cleanupOnShutdown() }, "groove-shutdown"))

    application {
        fun quit() {
            cleanupOnShutdown()
            exitApplication()
        }
        // Keep Groove playing in the tray on Windows, and on Linux when a StatusNotifierHost is registered.
        quitApp = ::quit
        val windowsTray = os == DesktopOs.WINDOWS && GrooveTray.supported
        val toTray = windowsTray || linuxTray != null
        var trayMenuAt by remember { mutableStateOf<java.awt.Point?>(null) }
        if (windowsTray) LaunchedEffect(Unit) { GrooveTray.install(::showWindow) { trayMenuAt = it } }
        LaunchedEffect(windowShown.value) {
            core.foreground = windowShown.value
            if (!windowShown.value) core.focused = false
            linuxTray?.setWindowVisible(windowShown.value)
        }
        trayMenuAt?.let { at ->
            key(at) {
                TrayMenuWindow(app, at, onShow = { trayMenuAt = null; showWindow() }, onQuit = { trayMenuAt = null; quit() }) { trayMenuAt = null }
            }
        }
        Window(
            onCloseRequest = {
                if (toTray) {
                    windowShown.value = false
                    core.foreground = false
                    core.focused = false
                    runBlocking { runCatching { core.saveQueueNow() } }
                } else {
                    quit()
                }
            },
            visible = windowShown.value,
            title = "Groove",
            icon = remember { BitmapPainter(Image.makeFromEncoded(object {}.javaClass.getResourceAsStream("/groove.png")!!.readBytes()).toComposeImageBitmap()) },
            state = rememberWindowState(width = 1200.dp, height = 800.dp),
        ) {
            LaunchedEffect(Unit) { darkTitleBar(window); mainWindow = window }
            androidx.compose.runtime.DisposableEffect(window) {
                val uninstall = installDesktopShortcuts({ window }, app, mac, ::quit)
                onDispose { uninstall() }
            }
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(focused) { core.focused = focused }
            App(app)
        }
    }
}
