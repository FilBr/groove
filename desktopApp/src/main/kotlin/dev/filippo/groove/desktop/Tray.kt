package dev.filippo.groove.desktop

import dev.filippo.groove.GrooveCore
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/** Windows tray icon: a click shows Groove; the menu has playback controls and Quit. */
object GrooveTray {
    private var icon: TrayIcon? = null

    val supported: Boolean get() = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    fun install(core: GrooveCore, show: () -> Unit, quit: () -> Unit) {
        if (icon != null || !supported) return
        val tray = SystemTray.getSystemTray()
        val image = Toolkit.getDefaultToolkit().createImage(GrooveTray::class.java.getResource("/groove.png"))
        fun item(label: String, action: () -> Unit) = MenuItem(label).apply { addActionListener { SwingUtilities.invokeLater(action) } }
        val menu = PopupMenu().apply {
            add(item("Show Groove", show))
            addSeparator()
            add(item("Play / Pause") { core.toggle() })
            add(item("Next") { core.next() })
            add(item("Previous") { core.previous() })
            addSeparator()
            add(item("Quit Groove", quit))
        }
        icon = TrayIcon(image, "Groove", menu).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (e.button == MouseEvent.BUTTON1) SwingUtilities.invokeLater(show)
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
