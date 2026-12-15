package dev.filippo.groove.search

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SearchRankingTest {
    @Test
    fun albumTitleMatchRanksAboveSongsFromThatAlbumAndSortsSongsByPopularity() {
        val result = SearchResult(
            album = listOf(Album(id = "al-1", name = "Drukqs", artist = "Aphex Twin", playCount = 12L)),
            song = listOf(
                Song(id = "s-1", title = "Jynweythek", artist = "Aphex Twin", album = "Drukqs", playCount = 1),
                Song(id = "s-2", title = "Vordhosbn", artist = "Aphex Twin", album = "Drukqs", playCount = 9),
                Song(id = "s-3", title = "Avril 14th", artist = "Aphex Twin", album = "Drukqs", playCount = 42, starred = "2025-01-01"),
            ),
        )

        val suggestions = SearchRanking.suggestions("drukqs", result)
        val first = assertIs<SearchSuggestion.AlbumHit>(suggestions.first())
        assertEquals("Drukqs", first.album.name)
        val songTitles = suggestions.filterIsInstance<SearchSuggestion.SongHit>().map { it.song.title }
        assertEquals(listOf("Avril 14th", "Vordhosbn", "Jynweythek"), songTitles)
        assertEquals(SearchSectionKind.ALBUMS, SearchRanking.sectionOrder("drukqs", result).first())
    }

    @Test
    fun exactSongTitleRanksAboveSecondaryAlbumAndArtistMatches() {
        val result = SearchResult(
            artist = listOf(Artist(id = "ar-1", name = "Tame Impala", albumCount = 4)),
            album = listOf(Album(id = "al-1", name = "Currents", artist = "Tame Impala")),
            song = listOf(
                Song(id = "s-1", title = "Nangs", artist = "Tame Impala", album = "Currents", playCount = 20),
                Song(id = "s-2", title = "Let It Happen", artist = "Tame Impala", album = "Currents", playCount = 5),
            ),
        )

        val suggestions = SearchRanking.suggestions("let it happen", result)
        val first = assertIs<SearchSuggestion.SongHit>(suggestions.first())
        assertEquals("Let It Happen", first.song.title)
        assertEquals(SearchSectionKind.SONGS, SearchRanking.sectionOrder("let it happen", result).first())
    }

    @Test
    fun artistWinsExactMatchTieOverSelfTitledAlbum() {
        val result = SearchResult(
            artist = listOf(Artist(id = "ar-1", name = "CASIOPEA", albumCount = 8)),
            album = listOf(Album(id = "al-1", name = "CASIOPEA", artist = "CASIOPEA")),
            song = listOf(Song(id = "s-1", title = "Time Limit", artist = "CASIOPEA", album = "CASIOPEA")),
        )

        val suggestions = SearchRanking.suggestions("casiopea", result, playlists = listOf(Playlist("pl-1", "Casiopea Mix")))
        assertIs<SearchSuggestion.ArtistHit>(suggestions[0])
        assertIs<SearchSuggestion.AlbumHit>(suggestions[1])
        assertIs<SearchSuggestion.PlaylistHit>(suggestions[2])
        assertIs<SearchSuggestion.SongHit>(suggestions[3])
    }
}
