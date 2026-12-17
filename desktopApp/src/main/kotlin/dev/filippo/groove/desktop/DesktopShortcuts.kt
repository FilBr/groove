package dev.filippo.groove.desktop

import dev.filippo.groove.ui.AppState
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import javax.swing.SwingUtilities

internal enum class DesktopAction {
    ESCAPE,
    SEARCH,
    BACK,
    FORWARD,
    TOGGLE_PLAY,
    NEXT,
    PREVIOUS,
    REFRESH,
    TOGGLE_SHUFFLE,
    CYCLE_REPEAT,
    QUIT,
}

/** Maps a physical AWT KEY_PRESSED event to a Groove desktop action across Windows, Linux, and macOS. */
internal fun resolveDesktopShortcut(
    keyCode: Int,
    ctrl: Boolean,
    meta: Boolean,
    alt: Boolean,
    shift: Boolean,
    mac: Boolean,
    typing: Boolean,
): DesktopAction? {
    val cmd = if (mac) meta else ctrl
    val noMods = !ctrl && !meta && !alt && !shift
    return when {
        keyCode == KeyEvent.VK_ESCAPE && noMods -> DesktopAction.ESCAPE
        cmd && !alt && !shift && (keyCode == KeyEvent.VK_F || keyCode == KeyEvent.VK_K) -> DesktopAction.SEARCH
        (cmd && !alt && !shift && keyCode == KeyEvent.VK_OPEN_BRACKET) ||
            (!mac && alt && !ctrl && !meta && !shift && keyCode == KeyEvent.VK_LEFT) -> DesktopAction.BACK
        (cmd && !alt && !shift && keyCode == KeyEvent.VK_CLOSE_BRACKET) ||
            (!mac && alt && !ctrl && !meta && !shift && keyCode == KeyEvent.VK_RIGHT) -> DesktopAction.FORWARD
        (cmd && !alt && !shift && keyCode == KeyEvent.VK_R) ||
            (noMods && keyCode == KeyEvent.VK_F5) -> DesktopAction.REFRESH
        ((!mac && ctrl && shift && !alt) || (mac && meta && ctrl && !alt)) && keyCode == KeyEvent.VK_S -> DesktopAction.TOGGLE_SHUFFLE
        ((!mac && ctrl && shift && !alt) || (mac && meta && ctrl && !alt)) && keyCode == KeyEvent.VK_R -> DesktopAction.CYCLE_REPEAT
        cmd && !alt && !shift && keyCode == KeyEvent.VK_Q -> DesktopAction.QUIT
        !typing && noMods && keyCode == KeyEvent.VK_SPACE -> DesktopAction.TOGGLE_PLAY
        !typing && cmd && !alt && !shift && keyCode == KeyEvent.VK_RIGHT -> DesktopAction.NEXT
        !typing && cmd && !alt && !shift && keyCode == KeyEvent.VK_LEFT -> DesktopAction.PREVIOUS
        else -> null
    }
}

/** Installs an AWT KeyEventDispatcher scoped to [mainWindow] so shortcuts work reliably on Windows & Linux even without focused Compose nodes. */
internal fun installDesktopShortcuts(
    windowProvider: () -> Window?,
    app: AppState,
    mac: Boolean,
    onQuit: () -> Unit,
): () -> Unit {
    var suppressNextSpaceTyped = false
    val dispatcher = KeyEventDispatcher { e ->
        val win = windowProvider() ?: return@KeyEventDispatcher false
        val targetWin = e.component?.let { if (it is Window) it else SwingUtilities.getWindowAncestor(it) }
        // Only intercept events targeting the main window so modal Swing/Compose dialogs keep their own Esc/Enter handling.
        if (targetWin != null && targetWin !== win) return@KeyEventDispatcher false

        if (e.id == KeyEvent.KEY_TYPED && suppressNextSpaceTyped && e.keyChar == ' ') {
            suppressNextSpaceTyped = false
            return@KeyEventDispatcher true
        }
        if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
        suppressNextSpaceTyped = false

        val action = resolveDesktopShortcut(
            keyCode = e.keyCode,
            ctrl = e.isControlDown,
            meta = e.isMetaDown,
            alt = e.isAltDown,
            shift = e.isShiftDown,
            mac = mac,
            typing = app.textInputFocused,
        ) ?: return@KeyEventDispatcher false

        val handled = when (action) {
            DesktopAction.ESCAPE -> app.handleEscape()
            DesktopAction.SEARCH -> { app.triggerSearchFocus(); true }
            DesktopAction.BACK -> { app.goBack(); true }
            DesktopAction.FORWARD -> { app.goForward(); true }
            DesktopAction.TOGGLE_PLAY -> {
                if (app.core.nowPlaying.value.current != null) {
                    app.core.toggle()
                    suppressNextSpaceTyped = true
                    true
                } else false
            }
            DesktopAction.NEXT -> { app.core.next(); true }
            DesktopAction.PREVIOUS -> { app.core.previous(); true }
            DesktopAction.REFRESH -> { app.refresh(); true }
            DesktopAction.TOGGLE_SHUFFLE -> { app.core.toggleShuffle(); true }
            DesktopAction.CYCLE_REPEAT -> { app.core.cycleRepeat(); true }
            DesktopAction.QUIT -> { onQuit(); true }
        }
        handled
    }
    val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    manager.addKeyEventDispatcher(dispatcher)
    return { manager.removeKeyEventDispatcher(dispatcher) }
}
