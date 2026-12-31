package dev.filippo.groove.desktop

import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsSmtcTest {
    @Test
    fun mapsNowPlayingIntoSmtcSnapshot() {
        val empty = NowPlaying(emptyList(), -1, 0, 0, false, null, null)
        val stopped = SmtcSnapshot.from(empty, null)
        assertEquals(SmtcSnapshot.STATUS_STOPPED, stopped.status)
        assertFalse(stopped.canNext)
        assertFalse(stopped.canPrev)

        val songs = listOf(
            Song("s1", "Track 1", artist = "Artist A", album = "Album X", coverArt = "c1", duration = 200),
            Song("s2", "Track 2", artist = "Artist B", album = "Album Y", coverArt = "c2", duration = 180),
        )
        val playing = NowPlaying(songs, 0, 1_000, 200_000, true, null, null, shuffle = false, repeat = RepeatMode.OFF)
        val snap = SmtcSnapshot.from(playing, "srv-1")
        assertEquals(SmtcSnapshot.STATUS_PLAYING, snap.status)
        assertTrue(snap.canNext)
        assertFalse(snap.canPrev)
        assertEquals("Track 1", snap.title)
        assertEquals("Artist A", snap.artist)
        assertEquals("Album X", snap.album)
        assertEquals("c1", snap.coverArt)
        assertEquals("srv-1", snap.serverId)

        val pausedLast = playing.copy(index = 1, positionMs = 5_000, playing = false)
        val pausedSnap = SmtcSnapshot.from(pausedLast, null)
        assertEquals(SmtcSnapshot.STATUS_PAUSED, pausedSnap.status)
        assertFalse(pausedSnap.canNext)
        assertTrue(pausedSnap.canPrev)

        val repeatAllLast = pausedLast.copy(repeat = RepeatMode.ALL)
        assertTrue(SmtcSnapshot.from(repeatAllLast, null).canNext)
    }
}
