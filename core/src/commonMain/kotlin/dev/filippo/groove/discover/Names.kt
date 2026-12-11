package dev.filippo.groove.discover

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Song
import kotlin.math.abs

/** Loose title/artist comparison for matching between Navidrome and SoulSync. */
object Names {
    private val brackets = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val suffix = Regex("""\s+-\s+(remaster|deluxe|live|single|radio|edit|mono|stereo|version|bonus|\d{4}).*$""", RegexOption.IGNORE_CASE)
    private val feat = Regex("""\s+(feat\.?|ft\.?|featuring|with)\s+.*$""", RegexOption.IGNORE_CASE)
    private val accents = mapOf(
        'à' to 'a', 'á' to 'a', 'â' to 'a', 'ä' to 'a', 'ã' to 'a', 'å' to 'a', 'ç' to 'c', 'è' to 'e', 'é' to 'e',
        'ê' to 'e', 'ë' to 'e', 'ì' to 'i', 'í' to 'i', 'î' to 'i', 'ï' to 'i', 'ñ' to 'n', 'ò' to 'o', 'ó' to 'o',
        'ô' to 'o', 'ö' to 'o', 'õ' to 'o', 'ø' to 'o', 'ù' to 'u', 'ú' to 'u', 'û' to 'u', 'ü' to 'u', 'ý' to 'y',
    )

    fun normalize(text: String?): String {
        if (text == null) return ""
        val stripped = text.replace(brackets, "").replace(suffix, "").replace(feat, "").lowercase()
            .replace("&", "and").replace("’", "'")
        val base = stripped.ifBlank { text.lowercase() }
        return buildString { base.forEach { c -> val m = accents[c] ?: c; if (m.isLetterOrDigit()) append(m) } }
    }

    fun same(a: String?, b: String?): Boolean {
        val x = normalize(a)
        return x.isNotEmpty() && x == normalize(b)
    }

    fun sameArtist(a: String?, b: String?): Boolean {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return x == y
        return x == y || x.startsWith(y) || y.startsWith(x)
    }

    fun sameTrack(title: String?, artist: String?, otherTitle: String?, otherArtist: String?): Boolean =
        same(title, otherTitle) && sameArtist(artist, otherArtist)

    /** The library song matching a remote track by title, or by exact (disc, track) slot + duration within 5 s. */
    fun librarySong(track: RemoteTrack, songs: List<Song>): Song? =
        songs.firstOrNull { same(it.title, track.title) } ?: matchBySlotAndDuration(track, songs)

    /** Whether the library already has this album (or, for a single, its song). */
    fun owns(album: RemoteAlbum, albums: List<Album>, songs: List<Song>): Boolean =
        albums.any { same(it.name, album.title) && (it.artist == null || sameArtist(it.artist, album.artist)) } ||
            (album.albumType == "single" && songs.any { same(it.title, album.title) })

    /** The tracks of [detail] that aren't among [songs]. */
    fun missing(detail: RemoteAlbumDetail, songs: List<Song>): List<RemoteTrack> {
        val titleMatchedSongIds = detail.tracks.mapNotNull { t -> songs.firstOrNull { same(it.title, t.title) }?.id }.toSet()
        val unmatchedSongs = songs.filter { it.id !in titleMatchedSongIds }
        return detail.tracks.filter { t ->
            songs.none { same(it.title, t.title) } && matchBySlotAndDuration(t, unmatchedSongs) == null
        }.distinctBy { it.id }
    }

    private fun matchBySlotAndDuration(track: RemoteTrack, songs: List<Song>): Song? {
        if (track.number <= 0 || track.durationMs <= 0L) return null
        val wantDisc = track.disc.coerceAtLeast(1)
        return songs.firstOrNull { s ->
            (s.discNumber ?: 1) == wantDisc &&
                s.track == track.number &&
                s.duration > 0 &&
                abs(s.duration * 1_000L - track.durationMs) <= SLOT_DURATION_TOLERANCE_MS
        }
    }

    private const val SLOT_DURATION_TOLERANCE_MS = 5_000L
}
