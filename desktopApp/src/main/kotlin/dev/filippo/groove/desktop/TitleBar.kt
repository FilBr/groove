package dev.filippo.groove.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.Window

private interface Dwm : Library {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
}

/** Dark Windows title bar in the app's background colour instead of the default white. */
fun darkTitleBar(window: Window) {
    if ("win" !in System.getProperty("os.name").lowercase()) return
    runCatching {
        val dwm = Native.load("dwmapi", Dwm::class.java)
        val hwnd = Native.getWindowPointer(window)
        dwm.DwmSetWindowAttribute(hwnd, 20, IntByReference(1), 4) // immersive dark mode (Windows 10 20H1+)
        dwm.DwmSetWindowAttribute(hwnd, 35, IntByReference(0x180A12), 4) // caption colour, BGR of #120A18 (Windows 11)
        dwm.DwmSetWindowAttribute(hwnd, 36, IntByReference(0xFFFFFF), 4) // caption text
    }
}
