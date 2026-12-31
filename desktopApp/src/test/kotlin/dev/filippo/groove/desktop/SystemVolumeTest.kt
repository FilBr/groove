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

    @Test
    fun parsesMpvAudioDeviceListJson() {
        val raw = """
            [
              {"name": "auto", "description": "Autoselect device"},
              {"name": "pipewire/alsa_output.pci", "description": "Built-in Audio Analog Stereo"},
              {"name": "wasapi/{1234}", "description": "Headphones (USB DAC)"}
            ]
        """.trimIndent()
        val devices = MpvEngine.parseAudioDevicesJson(raw)
        assertEquals(3, devices.size)
        assertEquals("auto" to "System default", devices[0].id to devices[0].label)
        assertEquals("pipewire/alsa_output.pci" to "Built-in Audio Analog Stereo", devices[1].id to devices[1].label)
        assertEquals("wasapi/{1234}" to "Headphones (USB DAC)", devices[2].id to devices[2].label)

        val empty = MpvEngine.parseAudioDevicesJson(null)
        assertEquals(1, empty.size)
        assertEquals("auto", empty[0].id)
    }
}
