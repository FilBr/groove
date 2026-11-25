package dev.filippo.navi.downloads

import kotlin.test.Test
import kotlin.test.assertEquals

class FileUriTest {
    @Test
    fun encodesSpacesOnMac() = assertEquals(
        "file:///Users/me/Library/Application%20Support/x/tracks/a1.flac",
        fileUri("/Users/me/Library/Application Support/x/tracks/a1.flac"),
    )

    @Test
    fun windowsPaths() = assertEquals(
        "file:///C:/Users/Me/.navi-player/downloads/tracks/a1.flac",
        fileUri("C:\\Users\\Me\\.navi-player\\downloads\\tracks\\a1.flac"),
    )

    @Test
    fun nonAscii() = assertEquals("file:///home/j%C3%BCrgen/a.mp3", fileUri("/home/jürgen/a.mp3"))
}
