package dev.filippo.groove.ui

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DesktopPolishTest {
    @Test
    fun orderSidebarPlaylistsPlacesNewPlaylistsFirstAndRespectsSavedOrder() {
        val playlists = listOf(
            Playlist("p1", "Chill"),
            Playlist("p2", "Workout"),
            Playlist("p3", "Focus"),
            Playlist("p4", "New Mix"),
        )
        val ordered = orderSidebarPlaylists(playlists, listOf("p3", "p1", "p2", "deleted"))
        assertEquals(listOf("p4", "p3", "p1", "p2"), ordered.map { it.id })
        assertEquals(playlists, orderSidebarPlaylists(playlists, emptyList()))
    }

    @Test
    fun searchTopResultPrefersExactMatchAndArtistOnTies() {
        val result = SearchResult(
            artist = listOf(Artist("a1", "Boards of Canada")),
            album = listOf(Album("al1", "Boards of Canada Live", artist = "Boards of Canada")),
            song = listOf(Song("s1", "Roygbiv", artist = "Boards of Canada")),
        )
        val topArtist = SearchTopResult.pick("boards of canada", result)
        assertIs<SearchTopResult.ArtistHit>(topArtist)
        assertEquals("a1", topArtist.entityId)

        val topSong = SearchTopResult.pick("Roygbiv", result)
        assertIs<SearchTopResult.SongHit>(topSong)
        assertEquals("s1", topSong.entityId)

        assertNull(SearchTopResult.pick("anything", SearchResult()))
    }
}
