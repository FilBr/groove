package dev.filippo.groove.desktop

import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopShortcutsTest {
    @Test
    fun resolvesWindowsAndLinuxShortcutsAndRespectsTextInputFocus() {
        // Escape, Search, Back/Forward, Refresh, Shuffle/Repeat work on Windows & Linux.
        assertEquals(DesktopAction.ESCAPE, resolveDesktopShortcut(KeyEvent.VK_ESCAPE, ctrl = false, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.ESCAPE, resolveDesktopShortcut(KeyEvent.VK_ESCAPE, ctrl = false, meta = false, alt = false, shift = false, mac = false, typing = true))
        assertEquals(DesktopAction.SEARCH, resolveDesktopShortcut(KeyEvent.VK_F, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.SEARCH, resolveDesktopShortcut(KeyEvent.VK_K, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = true))
        assertEquals(DesktopAction.BACK, resolveDesktopShortcut(KeyEvent.VK_LEFT, ctrl = false, meta = false, alt = true, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.FORWARD, resolveDesktopShortcut(KeyEvent.VK_RIGHT, ctrl = false, meta = false, alt = true, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.BACK, resolveDesktopShortcut(KeyEvent.VK_OPEN_BRACKET, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.FORWARD, resolveDesktopShortcut(KeyEvent.VK_CLOSE_BRACKET, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.REFRESH, resolveDesktopShortcut(KeyEvent.VK_R, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.REFRESH, resolveDesktopShortcut(KeyEvent.VK_F5, ctrl = false, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertEquals(DesktopAction.TOGGLE_SHUFFLE, resolveDesktopShortcut(KeyEvent.VK_S, ctrl = true, meta = false, alt = false, shift = true, mac = false, typing = false))
        assertEquals(DesktopAction.CYCLE_REPEAT, resolveDesktopShortcut(KeyEvent.VK_R, ctrl = true, meta = false, alt = false, shift = true, mac = false, typing = false))

        // Space and Ctrl+Left/Right control playback when not typing, and never hijack text editing when typing.
        assertEquals(DesktopAction.TOGGLE_PLAY, resolveDesktopShortcut(KeyEvent.VK_SPACE, ctrl = false, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertNull(resolveDesktopShortcut(KeyEvent.VK_SPACE, ctrl = false, meta = false, alt = false, shift = false, mac = false, typing = true))
        assertEquals(DesktopAction.NEXT, resolveDesktopShortcut(KeyEvent.VK_RIGHT, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertNull(resolveDesktopShortcut(KeyEvent.VK_RIGHT, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = true))
        assertEquals(DesktopAction.PREVIOUS, resolveDesktopShortcut(KeyEvent.VK_LEFT, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = false))
        assertNull(resolveDesktopShortcut(KeyEvent.VK_LEFT, ctrl = true, meta = false, alt = false, shift = false, mac = false, typing = true))
    }
}
