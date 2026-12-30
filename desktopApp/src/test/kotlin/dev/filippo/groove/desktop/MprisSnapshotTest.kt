package dev.filippo.groove.desktop

import dev.filippo.groove.NowPlaying
import dev.filippo.groove.desktop.linux.LinuxTrayState
import dev.filippo.groove.desktop.linux.MprisLoopStatus
import dev.filippo.groove.desktop.linux.MprisPlaybackStatus
import dev.filippo.groove.desktop.linux.MprisSnapshot
import dev.filippo.groove.desktop.linux.resolveMprisVolume
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MprisSnapshotTest {
    private fun song(
        id: String = "song-1",
        title: String = "Instant Crush",
        artist: String? = "Daft Punk",
        album: String? = "Random Access Memories",
        duration: Int = 337,
        track: Int? = 5,
        discNumber: Int? = 1,
        artists: List<ArtistRef> = emptyList(),
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        track = track,
        discNumber = discNumber,
        artists = artists,
    )

    @Test
    fun stoppedStateWhenNothingPlaying() {
        val now = NowPlaying(emptyList(), -1, 0L, 0L, false, null, null)
        val snap = MprisSnapshot.from(now, volume = 0.75f)

        assertEquals(MprisPlaybackStatus.STOPPED, snap.playbackStatus)
        assertEquals(MprisLoopStatus.NONE, snap.loopStatus)
        assertFalse(snap.shuffle)
        assertEquals(0.75, snap.volume, 1e-6)
        assertEquals(0L, snap.positionUs)
        assertNull(snap.metadata)
        assertFalse(snap.canPlay)
        assertFalse(snap.canPause)
        assertFalse(snap.canGoNext)
        assertFalse(snap.canGoPrevious)
        assertFalse(snap.canSeek)
    }

    @Test
    fun playingAndPausedMetadataAndCapabilities() {
        val q = listOf(song("id/1"), song("id/2", title = "Lose Yourself to Dance"))
        val playing = NowPlaying(
            queue = q,
            index = 0,
            positionMs = 42_500L,
            durationMs = 337_000L,
            playing = true,
            remoteDeviceName = null,
            remote = null,
            shuffle = true,
            repeat = RepeatMode.ALL,
        )
        val snap = MprisSnapshot.from(playing, volume = 1.5f, artUrl = "file:///tmp/cover.jpg")

        assertEquals(MprisPlaybackStatus.PLAYING, snap.playbackStatus)
        assertEquals(MprisLoopStatus.PLAYLIST, snap.loopStatus)
        assertTrue(snap.shuffle)
        assertEquals(1.0, snap.volume, 1e-6)
        assertEquals(42_500_000L, snap.positionUs)
        assertTrue(snap.canPlay)
        assertTrue(snap.canPause)
        assertTrue(snap.canGoNext)
        assertTrue(snap.canGoPrevious)
        assertTrue(snap.canSeek)

        val meta = assertNotNull(snap.metadata)
        assertTrue(meta.trackId.startsWith("/dev/filippo/groove/track/"))
        assertFalse("/" in meta.trackId.removePrefix("/dev/filippo/groove/track/"))
        assertEquals("Instant Crush", meta.title)
        assertEquals(listOf("Daft Punk"), meta.artists)
        assertEquals("Random Access Memories", meta.album)
        assertEquals(337_000_000L, meta.lengthUs)
        assertEquals("file:///tmp/cover.jpg", meta.artUrl)
        assertEquals(5, meta.trackNumber)
        assertEquals(1, meta.discNumber)

        val paused = playing.copy(index = 1, playing = false, repeat = RepeatMode.OFF)
        val pausedSnap = MprisSnapshot.from(paused, volume = 0.5f)
        assertEquals(MprisPlaybackStatus.PAUSED, pausedSnap.playbackStatus)
        assertEquals(MprisLoopStatus.NONE, pausedSnap.loopStatus)
        assertFalse(pausedSnap.canGoNext)
    }

    @Test
    fun repeatAndLoopStatusMapping() {
        assertEquals(MprisLoopStatus.NONE, MprisLoopStatus.fromRepeatMode(RepeatMode.OFF))
        assertEquals(MprisLoopStatus.TRACK, MprisLoopStatus.fromRepeatMode(RepeatMode.ONE))
        assertEquals(MprisLoopStatus.PLAYLIST, MprisLoopStatus.fromRepeatMode(RepeatMode.ALL))
        assertEquals(RepeatMode.OFF, MprisLoopStatus.fromDbus("None")?.repeatMode)
        assertEquals(RepeatMode.ONE, MprisLoopStatus.fromDbus("Track")?.repeatMode)
        assertEquals(RepeatMode.ALL, MprisLoopStatus.fromDbus("Playlist")?.repeatMode)
        assertNull(MprisLoopStatus.fromDbus("Invalid"))

        val lastTrackRepeatOne = NowPlaying(listOf(song()), 0, 0L, 100_000L, true, null, null, repeat = RepeatMode.ONE)
        assertTrue(MprisSnapshot.from(lastTrackRepeatOne, 1f).canGoNext)
    }

    @Test
    fun remoteDeviceSubtitleAppendedToArtist() {
        val now = NowPlaying(
            queue = listOf(song(artists = listOf(ArtistRef("a1", "Daft Punk"), ArtistRef("a2", "Julian Casablancas")))),
            index = 0,
            positionMs = 1_000L,
            durationMs = 337_000L,
            playing = true,
            remoteDeviceName = "Living Room",
            remote = null,
        )
        val snap = MprisSnapshot.from(now, volume = 0.8f)

        assertEquals(listOf("Daft Punk, Julian Casablancas · On Living Room"), snap.metadata?.artists)
    }

    @Test
    fun diffPropertiesEmitsOnlyChangesAndExcludesPosition() {
        val base = NowPlaying(listOf(song()), 0, 1_000L, 100_000L, true, null, null)
        val first = MprisSnapshot.from(base, volume = 0.8f)
        val movedPosOnly = MprisSnapshot.from(base.copy(positionMs = 5_000L), volume = 0.8f)

        assertTrue(movedPosOnly.diffProperties(first).isEmpty())

        val pausedAndShuffled = MprisSnapshot.from(base.copy(playing = false, shuffle = true), volume = 0.8f)
        val diff = pausedAndShuffled.diffProperties(first)
        assertEquals(setOf("PlaybackStatus", "Shuffle"), diff.keys)
        assertEquals("Paused", diff["PlaybackStatus"]?.value)
        assertEquals(true, diff["Shuffle"]?.value)
    }

    @Test
    fun linuxTrayStateFormatsTrackAndPlayback() {
        val empty = LinuxTrayState.from(NowPlaying(emptyList(), -1, 0L, 0L, false, null, null), windowVisible = true)
        assertEquals("Nothing playing", empty.trackTitle)
        assertFalse(empty.hasTrack)
        assertFalse(empty.playing)
        assertTrue(empty.windowVisible)

        val active = LinuxTrayState.from(NowPlaying(listOf(song()), 0, 0L, 100_000L, true, null, null), windowVisible = false)
        assertEquals("Instant Crush — Daft Punk", active.trackTitle)
        assertTrue(active.hasTrack)
        assertTrue(active.playing)
        assertFalse(active.windowVisible)
    }

    @Test
    fun resolveMprisVolumeFollowsRemoteAndCastBeforeLocal() {
        assertEquals(0.45f, resolveMprisVolume(isRemote = true, remoteVolume = 45, isCasting = false, castVolume = 80, localVolume = 0.9f), 1e-6f)
        assertEquals(0.0f, resolveMprisVolume(isRemote = true, remoteVolume = null, isCasting = false, castVolume = 80, localVolume = 0.9f), 1e-6f)
        assertEquals(0.60f, resolveMprisVolume(isRemote = false, remoteVolume = 45, isCasting = true, castVolume = 60, localVolume = 0.9f), 1e-6f)
        assertEquals(0.90f, resolveMprisVolume(isRemote = false, remoteVolume = 45, isCasting = false, castVolume = 60, localVolume = 0.9f), 1e-6f)
    }
}
