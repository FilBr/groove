package dev.filippo.groove.subsonic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class Envelope(@SerialName("subsonic-response") val response: Response)

@Serializable
internal class Response(
    val status: String,
    val error: ApiError? = null,
    val type: String? = null,
    val serverVersion: String? = null,
    val albumList2: AlbumList? = null,
    val album: AlbumDetail? = null,
    val artists: ArtistIndex? = null,
    val artist: ArtistDetail? = null,
    val searchResult3: SearchResult? = null,
    val playlists: Playlists? = null,
    val playlist: PlaylistDetail? = null,
    val randomSongs: Songs? = null,
    val lyricsList: LyricsList? = null,
    val lyrics: LegacyLyrics? = null,
    val playQueue: PlayQueue? = null,
    val similarSongs: Songs? = null,
    val similarSongs2: Songs? = null,
    val artistInfo2: ArtistInfo? = null,
    val topSongs: Songs? = null,
    val song: Song? = null,
    val tokenInfo: TokenInfo? = null,
    val starred2: Starred2? = null,
    val genres: GenresList? = null,
    val songsByGenre: Songs? = null,
)

@Serializable
internal class Starred2(val song: List<Song> = emptyList())

@Serializable
internal class GenresList(val genre: List<SubsonicGenre> = emptyList())

@Serializable
internal class SubsonicGenre(val value: String = "", val songCount: Int = 0, val albumCount: Int = 0)

@Serializable
internal class TokenInfo(val username: String? = null)

@Serializable
internal class PlayQueue(
    val entry: List<Song> = emptyList(),
    val current: String? = null,
    val position: Long = 0,
    val changed: String? = null,
    val changedBy: String? = null,
)

@Serializable
internal class ApiError(val code: Int = 0, val message: String = "")

class SubsonicException(message: String) : Exception(message)

@Serializable
data class Album(
    val id: String,
    val name: String,
    val artist: String? = null,
    val artistId: String? = null,
    val coverArt: String? = null,
    val songCount: Int = 0,
    val year: Int? = null,
    val duration: Int? = null,
    val playCount: Long? = null,
    val genre: String? = null,
    val played: String? = null,
    /** OpenSubsonic: e.g. "album", "single", "ep", "compilation", "live". */
    val releaseTypes: List<String> = emptyList(),
    val isCompilation: Boolean? = null,
    /** MusicBrainz release id. */
    val musicBrainzId: String? = null,
    val userRating: Int? = null,
)

@Serializable
data class AlbumDetail(
    val id: String,
    val name: String,
    val artist: String? = null,
    val artistId: String? = null,
    val coverArt: String? = null,
    val year: Int? = null,
    val song: List<Song> = emptyList(),
    /** MusicBrainz release id. */
    val musicBrainzId: String? = null,
    val userRating: Int? = null,
    /** OpenSubsonic: names of individual discs ("Bonus Disc"). */
    val discTitles: List<DiscTitle> = emptyList(),
) {
    fun discTitle(disc: Int): String? = discTitles.firstOrNull { it.disc == disc }?.title?.takeIf { it.isNotBlank() }
}

@Serializable
data class DiscTitle(val disc: Int, val title: String = "")

@Serializable
data class Song(
    val id: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val coverArt: String? = null,
    val duration: Int = 0,
    val track: Int? = null,
    val discNumber: Int? = null,
    val suffix: String? = null,
    val bitRate: Int? = null,
    val artistId: String? = null,
    val year: Int? = null,
    val genre: String? = null,
    val playCount: Int? = null,
    val userRating: Int? = null,
    val starred: String? = null,
    val played: String? = null,
    val samplingRate: Int? = null,
    val bitDepth: Int? = null,
    val size: Long? = null,
    val bpm: Int? = null,
    /** OpenSubsonic: each credited artist with its id. */
    val artists: List<ArtistRef> = emptyList(),
    val displayAlbumArtist: String? = null,
    /** MusicBrainz recording id. */
    val musicBrainzId: String? = null,
    /** OpenSubsonic: the recording's ISRCs. */
    val isrc: List<String> = emptyList(),
)

@Serializable
data class ArtistRef(val id: String, val name: String)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val albumCount: Int = 0,
    val coverArt: String? = null,
    val musicBrainzId: String? = null,
)

@Serializable
data class ArtistDetail(
    val id: String,
    val name: String,
    val coverArt: String? = null,
    val albumCount: Int = 0,
    val album: List<Album> = emptyList(),
    val musicBrainzId: String? = null,
)

@Serializable
data class ArtistInfo(
    val biography: String? = null,
    val musicBrainzId: String? = null,
    val largeImageUrl: String? = null,
    val similarArtist: List<Artist> = emptyList(),
)

@Serializable
internal class AlbumList(val album: List<Album> = emptyList())

@Serializable
internal class ArtistIndex(val index: List<IndexEntry> = emptyList())

@Serializable
internal class IndexEntry(val name: String = "", val artist: List<Artist> = emptyList())

@Serializable
data class SearchResult(
    val artist: List<Artist> = emptyList(),
    val album: List<Album> = emptyList(),
    val song: List<Song> = emptyList(),
)

@Serializable
internal class Playlists(val playlist: List<Playlist> = emptyList())

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val songCount: Int = 0,
    val coverArt: String? = null,
    val comment: String? = null,
    val owner: String? = null,
) {
    /** Per-device mailboxes older Groove builds used for Continuity. */
    val isContinuity: Boolean get() = comment?.startsWith(CONTINUITY_MARKER) == true

    /** The hidden playlist that carries the search history between devices. */
    val isSearchHistory: Boolean get() = comment?.startsWith(SEARCH_HISTORY_MARKER) == true

    /** Groove's own bookkeeping playlists, left out of playlist lists. */
    val isHidden: Boolean get() = isContinuity || isSearchHistory
}

internal const val CONTINUITY_MARKER = "NAVI-CONTINUITY:"
internal const val SEARCH_HISTORY_MARKER = "GROOVE-SEARCH:"

@Serializable
data class PlaylistDetail(
    val id: String,
    val name: String,
    val coverArt: String? = null,
    val entry: List<Song> = emptyList(),
)

@Serializable
internal class Songs(val song: List<Song> = emptyList())

@Serializable
data class LyricLine(val start: Long = 0, val value: String = "")

/** Lyrics for one song; when `synced`, each line's `start` is in milliseconds. */
data class Lyrics(val synced: Boolean, val lines: List<LyricLine>)

@Serializable
internal class StructuredLyrics(
    val synced: Boolean = false,
    val offset: Long = 0,
    val line: List<LyricLine> = emptyList(),
)

@Serializable
internal class LyricsList(val structuredLyrics: List<StructuredLyrics> = emptyList())

@Serializable
internal class LegacyLyrics(val value: String? = null)
