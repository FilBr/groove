package dev.filippo.groove.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import dev.filippo.groove.ui.AppState
import dev.filippo.groove.ui.TrayMenu
import dev.filippo.groove.ui.TrayMenuHeight
import dev.filippo.groove.ui.TrayMenuWidth
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/** Windows tray icon: a left click shows Groove, a right click opens Groove's own menu at [onMenu]'s point. */
object GrooveTray {
    private var icon: TrayIcon? = null

    val supported: Boolean get() = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    fun install(show: () -> Unit, onMenu: (java.awt.Point) -> Unit) {
        if (icon != null || !supported) return
        val tray = SystemTray.getSystemTray()
        val image = Toolkit.getDefaultToolkit().createImage(GrooveTray::class.java.getResource("/groove.png"))
        icon = TrayIcon(image, "Groove").apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(e: MouseEvent) {
                    // The pointer location is in the same scaled units as windows, unlike the event's.
                    val at = runCatching { MouseInfo.getPointerInfo().location }.getOrNull() ?: e.point
                    when {
                        e.isPopupTrigger || e.button == MouseEvent.BUTTON3 -> SwingUtilities.invokeLater { onMenu(at) }
                        e.button == MouseEvent.BUTTON1 -> SwingUtilities.invokeLater(show)
                    }
                }
            })
            runCatching { tray.add(this) }
        }
    }

    fun remove() {
        icon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
        icon = null
    }
}

/** Groove's tray menu in a borderless window just above the pointer; closes when it loses focus. */
@Composable
fun TrayMenuWindow(app: AppState, at: java.awt.Point, onShow: () -> Unit, onQuit: () -> Unit, onDismiss: () -> Unit) {
    val w = TrayMenuWidth.value.toInt()
    val h = TrayMenuHeight.value.toInt()
    val bounds = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val x = (at.x - w + 12).coerceIn(bounds.x, bounds.x + bounds.width - w)
    val y = (if (at.y - h - 8 >= bounds.y) at.y - h - 8 else at.y + 8).coerceIn(bounds.y, bounds.y + bounds.height - h)
    val state = rememberDialogState(position = WindowPosition(x.dp, y.dp), size = DpSize(TrayMenuWidth, TrayMenuHeight))
    DialogWindow(
        onCloseRequest = onDismiss, state = state, title = "Groove", undecorated = true, transparent = true, resizable = false,
        onPreviewKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onDismiss(); true } else false },
    ) {
        LaunchedEffect(Unit) {
            window.isAlwaysOnTop = true
            window.toFront()
            window.requestFocus()
        }
        DisposableEffect(Unit) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) = onDismiss()
            }
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }
        TrayMenu(app, onShow, onQuit)
    }
}
