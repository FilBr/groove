package dev.filippo.groove.search

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.subsonic.Song

enum class SearchSectionKind { ARTISTS, ALBUMS, SONGS }

sealed class SearchSuggestion {
    data class ArtistHit(val artist: Artist) : SearchSuggestion()
    data class AlbumHit(val album: Album) : SearchSuggestion()
    data class SongHit(val song: Song) : SearchSuggestion()
    data class PlaylistHit(val playlist: Playlist) : SearchSuggestion()
}

/** Relevance and popularity ranking shared across search dropdowns and search results on all platforms. */
object SearchRanking {
    private const val EXACT = 100
    private const val PREFIX = 80
    private const val WORD_START = 60
    private const val CONTAINS = 40
    private const val SECONDARY = 15

    fun matchScore(query: String, text: String?): Int {
        val q = query.trim().lowercase()
        val s = text?.trim()?.lowercase().orEmpty()
        if (q.isEmpty() || s.isEmpty()) return 0
        if (s == q) return EXACT
        if (s.startsWith(q)) return PREFIX
        val padded = " $s"
        if (" $q" in padded) return WORD_START
        val words = q.split(' ').filter { it.isNotBlank() }
        if (words.size > 1 && words.all { " $it" in padded }) return WORD_START
        if (q in s) return CONTAINS
        if (words.size > 1 && words.all { it in s }) return CONTAINS
        return 0
    }

    private fun songScore(query: String, song: Song): Int {
        val primary = matchScore(query, song.title)
        if (primary > 0) return primary
        return if (matchScore(query, song.album) > 0 || matchScore(query, song.artist) > 0) SECONDARY else 0
    }

    private fun albumScore(query: String, album: Album): Int {
        val primary = matchScore(query, album.name)
        if (primary > 0) return primary
        return if (matchScore(query, album.artist) > 0) SECONDARY else 0
    }

    private fun engagement(starred: String?, playCount: Long?, rating: Int?): Long {
        val starBoost = if (starred != null) 1_000_000L else 0L
        val plays = (playCount ?: 0L).coerceAtLeast(0L) * 10L
        val stars = (rating ?: 0).coerceAtLeast(0).toLong()
        return starBoost + plays + stars
    }

    /** Re-orders artists, albums, and songs by closest title match, then starred/playCount/rating. */
    fun rank(query: String, result: SearchResult): SearchResult {
        val q = query.trim()
        if (q.isEmpty()) return result
        val artists = result.artist
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Artist>> { matchScore(q, it.value.name) }
                    .thenByDescending { it.value.albumCount }
                    .thenBy { it.index },
            )
            .map { it.value }
        val albums = result.album
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Album>> { albumScore(q, it.value) }
                    .thenByDescending { engagement(null, it.value.playCount, it.value.userRating) }
                    .thenBy { it.index },
            )
            .map { it.value }
        val songs = result.song
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Song>> { songScore(q, it.value) }
                    .thenByDescending { engagement(it.value.starred, it.value.playCount?.toLong(), it.value.userRating) }
                    .thenBy { it.index },
            )
            .map { it.value }
        return SearchResult(artist = artists, album = albums, song = songs)
    }

    /** Orders result sections so the category containing the closest match appears first. */
    fun sectionOrder(query: String, result: SearchResult): List<SearchSectionKind> {
        val q = query.trim()
        val ranked = rank(q, result)
        val candidates = listOf(
            Triple(SearchSectionKind.ARTISTS, ranked.artist.firstOrNull()?.let { matchScore(q, it.name) } ?: -1, 3),
            Triple(SearchSectionKind.ALBUMS, ranked.album.firstOrNull()?.let { albumScore(q, it) } ?: -1, 2),
            Triple(SearchSectionKind.SONGS, ranked.song.firstOrNull()?.let { songScore(q, it) } ?: -1, 1),
        )
        return candidates
            .sortedWith(compareByDescending<Triple<SearchSectionKind, Int, Int>> { it.second }.thenByDescending { it.third })
            .map { it.first }
    }

    /** Produces a single cross-kind relevance-sorted dropdown list with the closest match at the top. */
    fun suggestions(
        query: String,
        result: SearchResult,
        playlists: List<Playlist> = emptyList(),
        limit: Int = 8,
    ): List<SearchSuggestion> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val ranked = rank(q, result)
        val rankedPlaylists = playlists
            .withIndex()
            .sortedWith(compareByDescending<IndexedValue<Playlist>> { matchScore(q, it.value.name) }.thenBy { it.index })
            .map { it.value }

        data class Scored(val suggestion: SearchSuggestion, val score: Int, val kindOrder: Int, val engagement: Long, val slot: Int)
        val items = buildList {
            ranked.artist.take(2).forEachIndexed { i, a ->
                add(Scored(SearchSuggestion.ArtistHit(a), matchScore(q, a.name), 3, a.albumCount.toLong(), i))
            }
            ranked.album.take(3).forEachIndexed { i, a ->
                add(Scored(SearchSuggestion.AlbumHit(a), albumScore(q, a), 2, engagement(null, a.playCount, a.userRating), i))
            }
            rankedPlaylists.take(2).forEachIndexed { i, p ->
                add(Scored(SearchSuggestion.PlaylistHit(p), matchScore(q, p.name), 1, p.songCount.toLong(), i))
            }
            ranked.song.take(3).forEachIndexed { i, s ->
                add(Scored(SearchSuggestion.SongHit(s), songScore(q, s), 0, engagement(s.starred, s.playCount?.toLong(), s.userRating), i))
            }
        }
        return items
            .sortedWith(
                compareByDescending<Scored> { it.score }
                    .thenByDescending { it.kindOrder }
                    .thenByDescending { it.engagement }
                    .thenBy { it.slot },
            )
            .take(limit)
            .map { it.suggestion }
    }
}
