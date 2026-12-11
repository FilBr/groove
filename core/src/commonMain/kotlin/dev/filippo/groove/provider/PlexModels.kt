package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.LyricLine
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Serializable
internal data class PlexEnvelope(
    @SerialName("MediaContainer") val container: PlexMediaContainer = PlexMediaContainer(),
)

@Serializable
internal data class PlexMediaContainer(
    val size: Int = 0,
    val totalSize: Int? = null,
    val offset: Int? = null,
    val version: String? = null,
    val machineIdentifier: String? = null,
    val friendlyName: String? = null,
    @SerialName("Directory") val directory: List<PlexSection> = emptyList(),
    @SerialName("Metadata") val metadata: List<PlexMetadata> = emptyList(),
)

@Serializable
internal data class PlexSection(
    val key: String = "",
    val type: String = "",
    val title: String = "",
)

@Serializable
internal data class PlexMetadata(
    val ratingKey: String = "",
    val key: String = "",
    val type: String = "",
    val title: String = "",
    val originalTitle: String? = null,
    val parentRatingKey: String? = null,
    val parentTitle: String? = null,
    val parentThumb: String? = null,
    val parentIndex: Int? = null,
    val parentYear: Int? = null,
    val grandparentRatingKey: String? = null,
    val grandparentTitle: String? = null,
    val grandparentThumb: String? = null,
    val thumb: String? = null,
    val composite: String? = null,
    val summary: String? = null,
    val index: Int? = null,
    val year: Int? = null,
    val duration: Long? = null,
    val viewCount: Long? = null,
    val userRating: Double? = null,
    val lastViewedAt: Long? = null,
    val lastRatedAt: Long? = null,
    val childCount: Int? = null,
    val leafCount: Int? = null,
    val playlistItemID: Long? = null,
    val guid: String? = null,
    @SerialName("Guid") val guids: List<PlexGuid> = emptyList(),
    @SerialName("Genre") val genres: List<PlexTag> = emptyList(),
    @SerialName("Similar") val similar: List<PlexTag> = emptyList(),
    @SerialName("Media") val media: List<PlexMedia> = emptyList(),
) {
    fun primaryPartKey(): String? =
        media.firstOrNull()?.parts?.firstOrNull()?.key?.takeIf { it.isNotBlank() }

    fun lyricStreamKey(): String? = media.asSequence()
        .flatMap { it.parts.asSequence() }
        .flatMap { it.streams.asSequence() }
        .firstOrNull { it.streamType == PLEX_STREAM_TYPE_LYRICS && !it.key.isNullOrBlank() }
        ?.key

    fun toArtist(): Artist = Artist(
        id = ratingKey,
        name = title,
        albumCount = childCount ?: 0,
        coverArt = thumb?.takeIf { it.isNotBlank() },
        musicBrainzId = extractMusicBrainzId(guids, guid),
    )

    fun toAlbum(): Album = Album(
        id = ratingKey,
        name = title,
        artist = parentTitle?.takeIf { it.isNotBlank() },
        artistId = parentRatingKey?.takeIf { it.isNotBlank() },
        coverArt = thumb?.takeIf { it.isNotBlank() } ?: parentThumb?.takeIf { it.isNotBlank() },
        songCount = leafCount ?: 0,
        year = year,
        duration = duration?.let { (it / 1000L).toInt() },
        playCount = viewCount,
        genre = genres.firstOrNull { it.tag.isNotBlank() }?.tag,
        played = epochSecondsToIso(lastViewedAt),
        musicBrainzId = extractMusicBrainzId(guids, guid),
        userRating = plexRatingToStars(userRating),
    )

    fun toSong(): Song {
        val firstMedia = media.firstOrNull()
        val firstPart = firstMedia?.parts?.firstOrNull()
        val audioStream = firstPart?.streams?.firstOrNull { it.streamType == PLEX_STREAM_TYPE_AUDIO }
        val durationMs = duration ?: firstMedia?.duration ?: firstPart?.duration ?: 0L
        val artistName = originalTitle?.takeIf { it.isNotBlank() } ?: grandparentTitle?.takeIf { it.isNotBlank() }
        val artistId = grandparentRatingKey?.takeIf { it.isNotBlank() }
        val suffix = firstPart?.container?.takeIf { it.isNotBlank() }
            ?: firstMedia?.container?.takeIf { it.isNotBlank() }
            ?: firstMedia?.audioCodec?.takeIf { it.isNotBlank() }
            ?: firstPart?.file?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotBlank() }
        val starred = if (userRating != null && userRating >= PLEX_STARRED_THRESHOLD) {
            epochSecondsToIso(lastRatedAt) ?: "1"
        } else {
            null
        }
        return Song(
            id = ratingKey,
            title = title,
            artist = artistName,
            album = parentTitle?.takeIf { it.isNotBlank() },
            albumId = parentRatingKey?.takeIf { it.isNotBlank() },
            coverArt = thumb?.takeIf { it.isNotBlank() }
                ?: parentThumb?.takeIf { it.isNotBlank() }
                ?: grandparentThumb?.takeIf { it.isNotBlank() },
            duration = (durationMs / 1000L).toInt(),
            track = index,
            discNumber = parentIndex,
            suffix = suffix,
            bitRate = firstMedia?.bitrate,
            artistId = artistId,
            year = year ?: parentYear,
            genre = genres.firstOrNull { it.tag.isNotBlank() }?.tag,
            playCount = viewCount?.toInt(),
            userRating = plexRatingToStars(userRating),
            starred = starred,
            played = epochSecondsToIso(lastViewedAt),
            samplingRate = audioStream?.samplingRate,
            bitDepth = audioStream?.bitDepth,
            size = firstPart?.size,
            artists = if (artistId != null && artistName != null) listOf(ArtistRef(artistId, artistName)) else emptyList(),
            displayAlbumArtist = grandparentTitle?.takeIf { it.isNotBlank() },
            musicBrainzId = extractMusicBrainzId(guids, guid),
        )
    }

    fun toPlaylist(): Playlist = Playlist(
        id = ratingKey,
        name = title,
        songCount = leafCount ?: 0,
        coverArt = thumb?.takeIf { it.isNotBlank() } ?: composite?.takeIf { it.isNotBlank() },
        comment = summary?.takeIf { it.isNotBlank() },
    )
}

@Serializable
internal data class PlexGuid(val id: String = "")

@Serializable
internal data class PlexTag(val id: Long? = null, val tag: String = "")

@Serializable
internal data class PlexMedia(
    val bitrate: Int? = null,
    val audioCodec: String? = null,
    val container: String? = null,
    val duration: Long? = null,
    @SerialName("Part") val parts: List<PlexPart> = emptyList(),
)

@Serializable
internal data class PlexPart(
    val key: String? = null,
    val file: String? = null,
    val size: Long? = null,
    val container: String? = null,
    val duration: Long? = null,
    @SerialName("Stream") val streams: List<PlexStream> = emptyList(),
)

@Serializable
internal data class PlexStream(
    val streamType: Int = 0,
    val key: String? = null,
    val codec: String? = null,
    val format: String? = null,
    val samplingRate: Int? = null,
    val bitDepth: Int? = null,
)

internal const val PLEX_STREAM_TYPE_AUDIO = 2
internal const val PLEX_STREAM_TYPE_LYRICS = 4
internal const val PLEX_STARRED_THRESHOLD = 8.0

internal fun plexRatingToStars(userRating: Double?): Int? {
    if (userRating == null || userRating <= 0.0) return null
    return (userRating / 2.0).roundToInt().coerceIn(1, 5)
}

internal fun starsToPlexRating(stars: Int): Int =
    if (stars <= 0) -1 else stars.coerceIn(1, 5) * 2

internal fun extractMusicBrainzId(guids: List<PlexGuid>, legacyGuid: String? = null): String? {
    for (entry in guids) {
        parseMbidUri(entry.id)?.let { return it }
    }
    if (!legacyGuid.isNullOrBlank()) parseMbidUri(legacyGuid)?.let { return it }
    return null
}

private fun parseMbidUri(raw: String): String? {
    val trimmed = raw.trim()
    val prefix = when {
        trimmed.startsWith("mbid://", ignoreCase = true) -> "mbid://"
        trimmed.startsWith("musicbrainz://", ignoreCase = true) -> "musicbrainz://"
        else -> return null
    }
    return trimmed.substring(prefix.length).substringBefore('?').trim().takeIf { it.isNotEmpty() }
}

@OptIn(ExperimentalTime::class)
internal fun epochSecondsToIso(seconds: Long?): String? =
    seconds?.takeIf { it > 0L }?.let { Instant.fromEpochSeconds(it).toString() }

private val LRC_TIMESTAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val LRC_OFFSET = Regex("""^\[offset:([+-]?\d+)]$""", RegexOption.IGNORE_CASE)
private val LRC_META_TAG = Regex("""^\[[a-zA-Z]+:.*]$""")

/** Parses synced LRC lyrics or plain text lyrics into Groove's [Lyrics] model. */
internal fun parseLyricsText(raw: String): Lyrics? {
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
    if (normalized.isBlank()) return null

    var offsetMs = 0L
    val syncedLines = mutableListOf<LyricLine>()
    val plainLines = mutableListOf<String>()

    for (line in normalized.lineSequence()) {
        val trimmed = line.trim()
        val offsetMatch = LRC_OFFSET.matchEntire(trimmed)
        if (offsetMatch != null) {
            offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
            continue
        }
        val matches = LRC_TIMESTAMP.findAll(line).toList()
        if (matches.isNotEmpty()) {
            val text = LRC_TIMESTAMP.replace(line, "").trim()
            for (m in matches) {
                val minutes = m.groupValues[1].toLongOrNull() ?: continue
                val seconds = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val start = ((minutes * 60_000L) + (seconds * 1_000L) + millis + offsetMs).coerceAtLeast(0L)
                syncedLines += LyricLine(start = start, value = text)
            }
        } else if (!LRC_META_TAG.matches(trimmed)) {
            plainLines += line.trimEnd()
        }
    }

    if (syncedLines.isNotEmpty()) {
        return Lyrics(synced = true, lines = syncedLines.sortedBy { it.start })
    }
    val nonEmptyPlain = plainLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
    if (nonEmptyPlain.isEmpty()) return null
    return Lyrics(synced = false, lines = nonEmptyPlain.map { LyricLine(start = 0L, value = it) })
}
