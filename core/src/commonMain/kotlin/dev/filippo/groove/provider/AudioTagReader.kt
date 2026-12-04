package dev.filippo.groove.provider

import dev.filippo.groove.discover.Names
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song

data class AudioMetadata(
    val title: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val track: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationSec: Int = 0,
    val samplingRate: Int? = null,
    val bitDepth: Int? = null,
    val bitRate: Int? = null,
)

internal data class DiscoveredAudioFile(
    val relativePath: String,
    val metadata: AudioMetadata,
    val sizeBytes: Long,
    val suffix: String,
    val coverRelativePath: String? = null,
)

internal data class DiscoveredPlaylistFile(
    val relativePath: String,
    val name: String,
    val content: String,
)

object AudioTagReader {
    const val HEADER_READ_BYTES = 65_536

    val AUDIO_EXTENSIONS: Set<String> = setOf(
        "flac", "mp3", "m4a", "aac", "ogg", "opus", "wav", "alac", "aiff", "wv", "ape",
    )

    val COVER_FILE_NAMES: List<String> = listOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png",
    )

    val PLAYLIST_EXTENSIONS: Set<String> = setOf("m3u", "m3u8")

    fun isAudioFile(name: String): Boolean = extensionOf(name) in AUDIO_EXTENSIONS

    fun isPlaylistFile(name: String): Boolean = extensionOf(name) in PLAYLIST_EXTENSIONS

    fun coverPriority(name: String): Int = COVER_FILE_NAMES.indexOf(name.lowercase())

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** Parses FLAC (STREAMINFO + VORBIS_COMMENT) or ID3v2.3/v2.4 headers from raw file bytes. */
    fun parseTags(bytes: ByteArray, fileSizeBytes: Long? = null): AudioMetadata {
        if (bytes.size < 4) return AudioMetadata()
        return when {
            bytes[0] == 0x66.toByte() && bytes[1] == 0x4C.toByte() &&
                bytes[2] == 0x61.toByte() && bytes[3] == 0x43.toByte() -> parseFlac(bytes, fileSizeBytes)
            bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() &&
                bytes[2] == 0x33.toByte() -> parseId3v2(bytes, fileSizeBytes)
            else -> parseMpegFrameInfo(bytes, 0, fileSizeBytes)
        }
    }

    /** Extracts artist, album, disc, track, year, and title from a relative path like `Artist/2020 - Album/01 - Title.flac`. */
    fun parsePathMetadata(relativePath: String): AudioMetadata {
        val normalized = relativePath.replace('\\', '/').trim('/')
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return AudioMetadata()

        val fileName = segments.last()
        val stem = fileName.substringBeforeLast('.').ifBlank { fileName }
        var dirs = segments.dropLast(1)

        var dirDisc: Int? = null
        if (dirs.isNotEmpty()) {
            val discMatch = DISC_FOLDER_RE.matchEntire(dirs.last().trim())
            if (discMatch != null) {
                dirDisc = discMatch.groupValues[1].toIntOrNull()
                dirs = dirs.dropLast(1)
            }
        }

        val rawAlbum = dirs.lastOrNull()
        val rawArtist = if (dirs.size >= 2) dirs[dirs.size - 2] else null
        val (albumName, albumYear) = rawAlbum?.let(::extractAlbumAndYear) ?: (null to null)
        val parsedFile = parseFileName(stem)

        return AudioMetadata(
            title = parsedFile.title ?: stem,
            artist = parsedFile.artist ?: rawArtist,
            albumArtist = rawArtist,
            album = albumName,
            track = parsedFile.track,
            discNumber = parsedFile.discNumber ?: dirDisc,
            year = albumYear,
        )
    }

    /** Combines parsed tags with path/filename fallback; non-blank tags take precedence. */
    fun merge(tags: AudioMetadata, fallback: AudioMetadata): AudioMetadata = AudioMetadata(
        title = tags.title?.takeIf { it.isNotBlank() } ?: fallback.title,
        artist = tags.artist?.takeIf { it.isNotBlank() } ?: fallback.artist,
        albumArtist = tags.albumArtist?.takeIf { it.isNotBlank() } ?: fallback.albumArtist,
        album = tags.album?.takeIf { it.isNotBlank() } ?: fallback.album,
        track = tags.track ?: fallback.track,
        discNumber = tags.discNumber ?: fallback.discNumber,
        year = tags.year ?: fallback.year,
        genre = tags.genre?.takeIf { it.isNotBlank() } ?: fallback.genre,
        durationSec = if (tags.durationSec > 0) tags.durationSec else fallback.durationSec,
        samplingRate = tags.samplingRate ?: fallback.samplingRate,
        bitDepth = tags.bitDepth ?: fallback.bitDepth,
        bitRate = tags.bitRate ?: fallback.bitRate,
    )

    /** Parses M3U / M3U8 playlist lines into normalized relative paths resolved against [playlistRelDir]. */
    fun parseM3uEntries(content: String, playlistRelDir: String): List<String> {
        val baseSegments = playlistRelDir.replace('\\', '/').trim('/').split('/').filter { it.isNotEmpty() }
        val entries = mutableListOf<String>()
        for (rawLine in content.lines()) {
            val line = rawLine.trim().removePrefix("\uFEFF")
            if (line.isEmpty() || line.startsWith("#")) continue
            val cleaned = line.removePrefix("file://").replace('\\', '/')
            val resolved = resolveRelativeSegments(baseSegments, cleaned)
            if (resolved.isNotEmpty()) entries += resolved
        }
        return entries
    }

    private fun resolveRelativeSegments(baseDir: List<String>, ref: String): String {
        val stack = if (ref.startsWith("/")) mutableListOf() else baseDir.toMutableList()
        for (part in ref.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                else -> stack += part
            }
        }
        return stack.joinToString("/")
    }

    private fun parseFlac(bytes: ByteArray, fileSizeBytes: Long?): AudioMetadata {
        var pos = 4
        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var track: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var durationSec = 0
        var samplingRate: Int? = null
        var bitDepth: Int? = null
        var bitRate: Int? = null

        while (pos + 4 <= bytes.size) {
            val header = bytes[pos].toInt() and 0xFF
            val isLast = (header and 0x80) != 0
            val blockType = header and 0x7F
            val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            pos += 4
            if (length < 0 || pos + length > bytes.size) break

            when (blockType) {
                0 -> if (length >= 34) {
                    val b10 = bytes[pos + 10].toInt() and 0xFF
                    val b11 = bytes[pos + 11].toInt() and 0xFF
                    val b12 = bytes[pos + 12].toInt() and 0xFF
                    val b13 = bytes[pos + 13].toInt() and 0xFF
                    val b14 = bytes[pos + 14].toInt() and 0xFF
                    val b15 = bytes[pos + 15].toInt() and 0xFF
                    val b16 = bytes[pos + 16].toInt() and 0xFF
                    val b17 = bytes[pos + 17].toInt() and 0xFF

                    val sr = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                    val bps = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                    val totalSamples = ((b13 and 0x0F).toLong() shl 32) or
                        (b14.toLong() shl 24) or
                        (b15.toLong() shl 16) or
                        (b16.toLong() shl 8) or
                        b17.toLong()

                    if (sr > 0) samplingRate = sr
                    if (bps in 4..32) bitDepth = bps
                    if (sr > 0 && totalSamples > 0) {
                        durationSec = ((totalSamples + sr / 2) / sr).toInt()
                        if (fileSizeBytes != null && durationSec > 0) {
                            bitRate = ((fileSizeBytes * 8L) / (durationSec * 1000L)).toInt().takeIf { it > 0 }
                        }
                    }
                }
                4 -> {
                    val end = pos + length
                    var p = pos
                    if (p + 4 <= end) {
                        val vendorLen = readIntLE(bytes, p)
                        p += 4 + vendorLen
                        if (vendorLen >= 0 && p + 4 <= end) {
                            val count = readIntLE(bytes, p)
                            p += 4
                            for (i in 0 until count) {
                                if (p + 4 > end) break
                                val commentLen = readIntLE(bytes, p)
                                p += 4
                                if (commentLen < 0 || p + commentLen > end) break
                                val comment = bytes.decodeToString(p, p + commentLen)
                                p += commentLen
                                val eq = comment.indexOf('=')
                                if (eq <= 0) continue
                                val key = comment.substring(0, eq).trim().uppercase()
                                val value = comment.substring(eq + 1).trim()
                                if (value.isEmpty()) continue
                                when (key) {
                                    "TITLE" -> if (title == null) title = value
                                    "ARTIST" -> if (artist == null) artist = value
                                    "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                                    "ALBUM" -> if (album == null) album = value
                                    "TRACKNUMBER" -> if (track == null) track = parseSlashInt(value)
                                    "DISCNUMBER" -> if (discNumber == null) discNumber = parseSlashInt(value)
                                    "DATE", "YEAR" -> if (year == null) year = parseYear(value)
                                    "GENRE" -> if (genre == null) genre = value
                                }
                            }
                        }
                    }
                }
            }
            pos += length
            if (isLast) break
        }

        return AudioMetadata(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            track = track,
            discNumber = discNumber,
            year = year,
            genre = genre,
            durationSec = durationSec,
            samplingRate = samplingRate,
            bitDepth = bitDepth,
            bitRate = bitRate,
        )
    }

    private fun parseId3v2(bytes: ByteArray, fileSizeBytes: Long?): AudioMetadata {
        if (bytes.size < 10) return AudioMetadata()
        val major = bytes[3].toInt() and 0xFF
        if (major !in 3..4) return AudioMetadata()
        val flags = bytes[5].toInt() and 0xFF
        val tagSize = readSynchsafe(bytes, 6)
        val audioOffset = 10 + tagSize
        val tagEnd = minOf(bytes.size, audioOffset)
        var pos = 10

        // Skip optional extended header.
        if ((flags and 0x40) != 0 && pos + 4 <= tagEnd) {
            val extSize = if (major == 4) readSynchsafe(bytes, pos) else readIntBE(bytes, pos) + 4
            if (extSize > 0) pos += extSize
        }

        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var track: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var durationSec = 0

        while (pos + 10 <= tagEnd) {
            if (bytes[pos] == 0.toByte()) break
            val frameId = bytes.decodeToString(pos, pos + 4)
            val frameSize = if (major == 4) readSynchsafe(bytes, pos + 4) else readIntBE(bytes, pos + 4)
            pos += 10
            if (frameSize <= 0 || pos + frameSize > tagEnd) break

            if (frameId.startsWith("T") && frameId != "TXXX") {
                val text = decodeId3Text(bytes, pos, frameSize)
                if (!text.isNullOrBlank()) {
                    when (frameId) {
                        "TIT2" -> if (title == null) title = text
                        "TPE1" -> if (artist == null) artist = text
                        "TPE2" -> if (albumArtist == null) albumArtist = text
                        "TALB" -> if (album == null) album = text
                        "TRCK" -> if (track == null) track = parseSlashInt(text)
                        "TPOS" -> if (discNumber == null) discNumber = parseSlashInt(text)
                        "TDRC", "TYER" -> if (year == null) year = parseYear(text)
                        "TCON" -> if (genre == null) genre = cleanId3Genre(text)
                        "TLEN" -> if (durationSec == 0) {
                            text.toLongOrNull()?.takeIf { it > 0 }?.let { durationSec = (it / 1000L).toInt() }
                        }
                    }
                }
            }
            pos += frameSize
        }

        val mpeg = parseMpegFrameInfo(bytes, audioOffset, fileSizeBytes)
        return AudioMetadata(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            track = track,
            discNumber = discNumber,
            year = year,
            genre = genre,
            durationSec = if (durationSec > 0) durationSec else mpeg.durationSec,
            samplingRate = mpeg.samplingRate,
            bitDepth = mpeg.bitDepth,
            bitRate = mpeg.bitRate,
        )
    }

    private fun parseMpegFrameInfo(bytes: ByteArray, startOffset: Int, fileSizeBytes: Long?): AudioMetadata {
        if (startOffset < 0 || startOffset + 4 > bytes.size) return AudioMetadata()
        val scanLimit = minOf(bytes.size - 4, startOffset + 4096)
        var i = startOffset
        while (i <= scanLimit) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                val versionBits = (b1 ushr 3) and 0x03
                val layerBits = (b1 ushr 1) and 0x03
                val b2 = bytes[i + 2].toInt() and 0xFF
                val bitrateIdx = (b2 ushr 4) and 0x0F
                val sampleIdx = (b2 ushr 2) and 0x03
                if (versionBits != 1 && layerBits == 1 && bitrateIdx in 1..14 && sampleIdx in 0..2) {
                    val isMpeg1 = versionBits == 3
                    val bitRate = if (isMpeg1) MPEG1_L3_BITRATES[bitrateIdx] else MPEG2_L3_BITRATES[bitrateIdx]
                    val sampleRate = when (versionBits) {
                        3 -> MPEG1_SAMPLERATES[sampleIdx]
                        2 -> MPEG2_SAMPLERATES[sampleIdx]
                        else -> MPEG25_SAMPLERATES[sampleIdx]
                    }
                    val durationSec = if (fileSizeBytes != null && fileSizeBytes > i && bitRate > 0) {
                        (((fileSizeBytes - i) * 8L) / (bitRate * 1000L)).toInt()
                    } else 0
                    return AudioMetadata(durationSec = durationSec, samplingRate = sampleRate, bitRate = bitRate)
                }
            }
            i++
        }
        return AudioMetadata()
    }

    private fun decodeId3Text(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length <= 1) return null
        val encoding = bytes[offset].toInt() and 0xFF
        val start = offset + 1
        val end = offset + length
        val raw = when (encoding) {
            0 -> buildString(end - start) {
                for (i in start until end) {
                    val c = bytes[i].toInt() and 0xFF
                    if (c == 0) break
                    append(c.toChar())
                }
            }
            1 -> decodeUtf16WithBom(bytes, start, end)
            2 -> decodeUtf16(bytes, start, end, bigEndian = true)
            3 -> bytes.decodeToString(start, end).substringBefore('\u0000')
            else -> return null
        }
        return raw.trim().ifEmpty { null }
    }

    private fun decodeUtf16WithBom(bytes: ByteArray, start: Int, end: Int): String {
        if (end - start < 2) return ""
        val b0 = bytes[start].toInt() and 0xFF
        val b1 = bytes[start + 1].toInt() and 0xFF
        return when {
            b0 == 0xFE && b1 == 0xFF -> decodeUtf16(bytes, start + 2, end, bigEndian = true)
            b0 == 0xFF && b1 == 0xFE -> decodeUtf16(bytes, start + 2, end, bigEndian = false)
            else -> decodeUtf16(bytes, start, end, bigEndian = true)
        }
    }

    private fun decodeUtf16(bytes: ByteArray, start: Int, end: Int, bigEndian: Boolean): String {
        val sb = StringBuilder((end - start) / 2)
        var i = start
        while (i + 1 < end) {
            val codeUnit = if (bigEndian) {
                ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            } else {
                (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            }
            if (codeUnit == 0) break
            sb.append(codeUnit.toChar())
            i += 2
        }
        return sb.toString()
    }

    private fun cleanId3Genre(raw: String): String? {
        val stripped = raw.replace(ID3_GENRE_PREFIX_RE, "").trim()
        return stripped.ifEmpty { raw.trim().ifEmpty { null } }
    }

    private fun parseSlashInt(raw: String): Int? =
        raw.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }

    private fun parseYear(raw: String): Int? =
        YEAR_RE.find(raw)?.value?.toIntOrNull()?.takeIf { it in 1000..2999 }

    private fun extractAlbumAndYear(folderName: String): Pair<String, Int?> {
        val trimmed = folderName.trim()
        ALBUM_YEAR_PREFIX_RE.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toIntOrNull()
            val name = m.groupValues[2].trim()
            if (name.isNotEmpty()) return name to y
        }
        ALBUM_YEAR_SUFFIX_RE.matchEntire(trimmed)?.let { m ->
            val name = m.groupValues[1].trim()
            val y = m.groupValues[2].toIntOrNull()
            if (name.isNotEmpty()) return name to y
        }
        return trimmed to null
    }

    private fun parseFileName(stem: String): AudioMetadata {
        val trimmed = stem.trim()
        DISC_TRACK_RE.matchEntire(trimmed)?.let { m ->
            return AudioMetadata(
                discNumber = m.groupValues[1].toIntOrNull(),
                track = m.groupValues[2].toIntOrNull(),
                title = m.groupValues[3].trim().ifEmpty { trimmed },
            )
        }
        TRACK_ARTIST_TITLE_RE.matchEntire(trimmed)?.let { m ->
            return AudioMetadata(
                track = m.groupValues[1].toIntOrNull(),
                artist = m.groupValues[2].trim().ifEmpty { null },
                title = m.groupValues[3].trim().ifEmpty { trimmed },
            )
        }
        TRACK_TITLE_RE.matchEntire(trimmed)?.let { m ->
            return AudioMetadata(
                track = m.groupValues[1].toIntOrNull(),
                title = m.groupValues[2].trim().ifEmpty { trimmed },
            )
        }
        return AudioMetadata(title = trimmed)
    }

    private fun readIntLE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readIntBE(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun readSynchsafe(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)

    private val MPEG1_L3_BITRATES = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val MPEG2_L3_BITRATES = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    private val MPEG1_SAMPLERATES = intArrayOf(44100, 48000, 32000)
    private val MPEG2_SAMPLERATES = intArrayOf(22050, 24000, 16000)
    private val MPEG25_SAMPLERATES = intArrayOf(11025, 12000, 8000)

    private val YEAR_RE = Regex("""\b(1\d{3}|2\d{3})\b""")
    private val ID3_GENRE_PREFIX_RE = Regex("""^\(\d+\)\s*""")
    private val DISC_FOLDER_RE = Regex("""^(?:disc|cd|disk)\s*(\d+)$""", RegexOption.IGNORE_CASE)
    private val ALBUM_YEAR_PREFIX_RE = Regex("""^[\[(]?(\d{4})[\])]?\s*[-–—.\s]+\s*(.+)$""")
    private val ALBUM_YEAR_SUFFIX_RE = Regex("""^(.+?)\s*[\[(](\d{4})[\])]$""")
    private val DISC_TRACK_RE = Regex("""^(\d+)[-._](\d{1,3})\s*(?:[-–—.]\s*|\s+)(.+)$""")
    private val TRACK_ARTIST_TITLE_RE = Regex("""^(\d{1,3})\s*[-–—.]\s*(.+?)\s+[-–—]\s+(.+)$""")
    private val TRACK_TITLE_RE = Regex("""^(\d{1,3})\s*(?:[-–—.]\s*|\s+)(.+)$""")
}

/** Builds a deterministic [LibrarySnapshot] from file-based audio tracks and M3U playlists. */
internal fun buildLibrarySnapshotFromFiles(
    files: List<DiscoveredAudioFile>,
    playlists: List<DiscoveredPlaylistFile> = emptyList(),
): LibrarySnapshot {
    if (files.isEmpty()) return LibrarySnapshot()

    data class ArtistAcc(
        val id: String,
        val name: String,
        val albumIds: MutableSet<String> = linkedSetOf(),
        var coverArt: String? = null,
    )

    data class AlbumAcc(
        val id: String,
        val name: String,
        val artist: String,
        val artistId: String,
        var coverArt: String? = null,
        var year: Int? = null,
        var genre: String? = null,
        val songs: MutableList<Song> = mutableListOf(),
    )

    val artists = linkedMapOf<String, ArtistAcc>()
    val albums = linkedMapOf<String, AlbumAcc>()
    val songs = mutableListOf<Song>()
    val songIdByRelPath = linkedMapOf<String, String>()
    val songIdByLowerPath = linkedMapOf<String, String>()

    fun artistKey(name: String): String = "artist:${Names.normalize(name).ifEmpty { "unknown" }}"
    fun albumKey(albumArtist: String, albumName: String): String =
        "album:${Names.normalize(albumArtist).ifEmpty { "unknown" }}/${Names.normalize(albumName).ifEmpty { "unknown" }}"

    for (file in files.sortedBy { it.relativePath.lowercase() }) {
        val meta = file.metadata
        val trackArtistName = meta.artist?.takeIf { it.isNotBlank() } ?: meta.albumArtist?.takeIf { it.isNotBlank() } ?: "Unknown Artist"
        val albumArtistName = meta.albumArtist?.takeIf { it.isNotBlank() } ?: trackArtistName
        val albumName = meta.album?.takeIf { it.isNotBlank() } ?: "Unknown Album"
        val title = meta.title?.takeIf { it.isNotBlank() } ?: file.relativePath.substringAfterLast('/').substringBeforeLast('.')

        val albumArtistId = artistKey(albumArtistName)
        val trackArtistId = artistKey(trackArtistName)
        val albumId = albumKey(albumArtistName, albumName)

        val albumArtistAcc = artists.getOrPut(albumArtistId) { ArtistAcc(albumArtistId, albumArtistName) }
        albumArtistAcc.albumIds += albumId
        if (albumArtistAcc.coverArt == null && !file.coverRelativePath.isNullOrBlank()) {
            albumArtistAcc.coverArt = file.coverRelativePath
        }
        if (trackArtistId != albumArtistId) {
            artists.getOrPut(trackArtistId) { ArtistAcc(trackArtistId, trackArtistName) }
        }

        val albumAcc = albums.getOrPut(albumId) {
            AlbumAcc(albumId, albumName, albumArtistName, albumArtistId)
        }
        if (albumAcc.coverArt == null && !file.coverRelativePath.isNullOrBlank()) {
            albumAcc.coverArt = file.coverRelativePath
        }
        if (albumAcc.year == null && meta.year != null) albumAcc.year = meta.year
        if (albumAcc.genre == null && !meta.genre.isNullOrBlank()) albumAcc.genre = meta.genre

        val song = Song(
            id = file.relativePath,
            title = title,
            artist = trackArtistName,
            album = albumName,
            albumId = albumId,
            coverArt = file.coverRelativePath ?: albumAcc.coverArt,
            duration = meta.durationSec,
            track = meta.track,
            discNumber = meta.discNumber,
            suffix = file.suffix,
            bitRate = meta.bitRate,
            artistId = trackArtistId,
            year = meta.year,
            genre = meta.genre,
            samplingRate = meta.samplingRate,
            bitDepth = meta.bitDepth,
            size = file.sizeBytes.takeIf { it > 0L },
            artists = listOf(ArtistRef(trackArtistId, trackArtistName)),
            displayAlbumArtist = albumArtistName.takeIf { it != trackArtistName },
        )
        songs += song
        albumAcc.songs += song
        songIdByRelPath[file.relativePath] = song.id
        songIdByLowerPath[file.relativePath.lowercase()] = song.id
    }

    val artistList = artists.values.map { acc ->
        Artist(
            id = acc.id,
            name = acc.name,
            albumCount = acc.albumIds.size,
            coverArt = acc.coverArt,
        )
    }.sortedBy { it.name.lowercase() }

    val albumList = albums.values.map { acc ->
        Album(
            id = acc.id,
            name = acc.name,
            artist = acc.artist,
            artistId = acc.artistId,
            coverArt = acc.coverArt,
            songCount = acc.songs.size,
            year = acc.year,
            duration = acc.songs.sumOf { it.duration }.takeIf { it > 0 },
            genre = acc.genre,
        )
    }.sortedBy { it.name.lowercase() }

    val playlistSnapshots = playlists.sortedBy { it.relativePath.lowercase() }.mapNotNull { pl ->
        val plDir = pl.relativePath.substringBeforeLast('/', "")
        val refs = AudioTagReader.parseM3uEntries(pl.content, plDir)
        val matchedIds = refs.mapNotNull { ref ->
            songIdByRelPath[ref]
                ?: songIdByLowerPath[ref.lowercase()]
                ?: songIdByLowerPath.entries.firstOrNull { (k, _) -> k.endsWith("/${ref.lowercase()}") }?.value
        }
        if (matchedIds.isEmpty()) return@mapNotNull null
        val firstCover = songs.firstOrNull { it.id == matchedIds.first() }?.coverArt
        PlaylistSnapshot(
            playlist = Playlist(
                id = "playlist:${pl.relativePath}",
                name = pl.name,
                songCount = matchedIds.size,
                coverArt = firstCover,
            ),
            songRemoteIds = matchedIds,
        )
    }

    return LibrarySnapshot(
        artists = artistList,
        albums = albumList,
        songs = songs,
        playlists = playlistSnapshots,
        nextCursor = null,
    )
}
