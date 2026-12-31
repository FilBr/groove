package dev.filippo.groove.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SystemVolumeTest {
    @Test
    fun parsesWpctlAndPactlOutput() {
        assertEquals(50, LinuxSystemVolume.parseWpctlVolume("Volume: 0.50\n"))
        assertEquals(100, LinuxSystemVolume.parseWpctlVolume("Volume: 1.25\n"))
        assertEquals(0, LinuxSystemVolume.parseWpctlVolume("Volume: 0.40 [MUTED]\n"))
        assertNull(LinuxSystemVolume.parseWpctlVolume("error: no sink"))

        assertEquals(63, LinuxSystemVolume.parsePactlVolume("Volume: front-left: 41287 /  63% / -12.04 dB,   front-right: 41287 /  63% / -12.04 dB"))
        assertEquals(100, LinuxSystemVolume.parsePactlVolume("Volume: front-left: 80000 / 122% / +5.00 dB"))
        assertNull(LinuxSystemVolume.parsePactlVolume("Failure: No such entity"))
    }
}
