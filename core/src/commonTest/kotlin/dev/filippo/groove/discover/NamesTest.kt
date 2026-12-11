package dev.filippo.groove.discover

import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals

class NamesTest {
    private val album = RemoteAlbum(
        id = "rg-1",
        title = "CASIOPEA",
        artist = "Casiopea",
        imageUrl = null,
        releaseDate = "1979",
        albumType = "album",
        trackCount = 4,
        source = "musicbrainz",
    )

    @Test
    fun missingMatchesLocalizedTitleBySlotAndDurationButFlagsWrongDurationOrAbsentTrack() {
        val remote = RemoteAlbumDetail(
            album = album,
            tracks = listOf(
                RemoteTrack(id = "r1", title = "Time Limit", artists = listOf("Casiopea"), albumId = "rg-1", albumTitle = "CASIOPEA", imageUrl = null, durationMs = 188_000L, number = 1, disc = 1),
                RemoteTrack(id = "r2", title = "Tears of the Star", artists = listOf("Casiopea"), albumId = "rg-1", albumTitle = "CASIOPEA", imageUrl = null, durationMs = 272_000L, number = 2, disc = 1),
                RemoteTrack(id = "r3", title = "Space Road", artists = listOf("Casiopea"), albumId = "rg-1", albumTitle = "CASIOPEA", imageUrl = null, durationMs = 315_000L, number = 3, disc = 1),
                RemoteTrack(id = "r4", title = "Midnight Rendezvous", artists = listOf("Casiopea"), albumId = "rg-1", albumTitle = "CASIOPEA", imageUrl = null, durationMs = 320_000L, number = 4, disc = 1),
            ),
        )
        val owned = listOf(
            // Track 1: localized Japanese title, exact slot (disc 1, track 1) and matching duration (189 s vs 188 s) -> owned.
            Song(id = "s1", title = "タイム・リミット", artist = "Casiopea", album = "CASIOPEA", duration = 189, track = 1, discNumber = 1),
            // Track 2: wrong/mislabelled song in slot 2 (duration off by 60 s) -> still flagged as missing.
            Song(id = "s2", title = "Bonus Interview", artist = "Casiopea", album = "CASIOPEA", duration = 212, track = 2, discNumber = 1),
            // Track 3: exact normalized title match -> owned.
            Song(id = "s3", title = "Space Road (2002 Remaster)", artist = "Casiopea", album = "CASIOPEA", duration = 315, track = 3, discNumber = 1),
            // Track 4: completely absent -> still flagged as missing.
        )

        val missing = Names.missing(remote, owned)
        assertEquals(listOf("r2", "r4"), missing.map { it.id })
    }
}
