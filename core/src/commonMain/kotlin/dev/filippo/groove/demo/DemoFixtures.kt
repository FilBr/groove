package dev.filippo.groove.demo

import dev.filippo.groove.downloads.Downloads
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.LibrarySnapshot
import dev.filippo.groove.provider.PlaylistSnapshot
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.LyricLine
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import kotlin.math.abs
import kotlin.math.sqrt

/** Deterministic offline multi-server fixture library for `--demo` mode and automated UI tests. */
object DemoFixtures {
    const val NAVIDROME_ID = "demo-navidrome"
    const val JELLYFIN_ID = "demo-jellyfin"

    private const val MBID_CHOIR = "00000000-0000-4000-8000-000000000001"

    val navidromeConfig = ServerConfig(
        id = NAVIDROME_ID,
        name = "Home Navidrome",
        type = ProviderType.OPENSUBSONIC,
        url = "http://127.0.0.1:1",
        username = "demo",
    )

    val jellyfinConfig = ServerConfig(
        id = JELLYFIN_ID,
        name = "Studio Jellyfin",
        type = ProviderType.JELLYFIN,
        url = "http://127.0.0.1:2",
        username = "demo",
    )

    val navidromeAuth: ServerAuth = ServerAuth.SubsonicToken("demo-token", "demo-salt")
    val jellyfinAuth: ServerAuth = ServerAuth.ApiKey("demo-jellyfin-key")

    fun navidromeSnapshot(): LibrarySnapshot {
        val artists = listOf(
            Artist(id = "ar-choir", name = "Choir of Young Believers", coverArt = "ar-choir", albumCount = 1, musicBrainzId = MBID_CHOIR),
            Artist(id = "ar-sade", name = "Sade", coverArt = "ar-sade", albumCount = 1),
            Artist(id = "ar-muse", name = "Muse", coverArt = "ar-muse", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "al-white",
                name = "This Is for the White in Your Eyes",
                artist = "Choir of Young Believers",
                artistId = "ar-choir",
                coverArt = "al-white",
                songCount = 2,
                duration = 560,
                year = 2008,
                genre = "Indie Folk",
                playCount = 14,
            ),
            Album(
                id = "al-sade",
                name = "The Ultimate Collection",
                artist = "Sade",
                artistId = "ar-sade",
                coverArt = "al-sade",
                songCount = 2,
                duration = 510,
                year = 2011,
                genre = "Soul",
                playCount = 22,
            ),
            Album(
                id = "al-resistance",
                name = "The Resistance",
                artist = "Muse",
                artistId = "ar-muse",
                coverArt = "al-resistance",
                songCount = 2,
                duration = 620,
                year = 2009,
                genre = "Alternative Rock",
                playCount = 9,
            ),
        )
        val songs = listOf(
            Song(
                id = "s-hollow",
                title = "Hollow Talk",
                artist = "Choir of Young Believers",
                album = "This Is for the White in Your Eyes",
                albumId = "al-white",
                artistId = "ar-choir",
                coverArt = "al-white",
                duration = 318,
                track = 1,
                year = 2008,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "s-action",
                title = "Action/Reaction",
                artist = "Choir of Young Believers",
                album = "This Is for the White in Your Eyes",
                albumId = "al-white",
                artistId = "ar-choir",
                coverArt = "al-white",
                duration = 242,
                track = 2,
                year = 2008,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "s-smooth",
                title = "Smooth Operator",
                artist = "Sade",
                album = "The Ultimate Collection",
                albumId = "al-sade",
                artistId = "ar-sade",
                coverArt = "al-sade",
                duration = 258,
                track = 1,
                year = 2011,
                genre = "Soul",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 48000,
                artists = listOf(ArtistRef("ar-sade", "Sade")),
            ),
            Song(
                id = "s-ordinary",
                title = "No Ordinary Love",
                artist = "Sade",
                album = "The Ultimate Collection",
                albumId = "al-sade",
                artistId = "ar-sade",
                coverArt = "al-sade",
                duration = 252,
                track = 2,
                year = 2011,
                genre = "Soul",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-sade", "Sade")),
            ),
            Song(
                id = "s-uprising",
                title = "Uprising",
                artist = "Muse",
                album = "The Resistance",
                albumId = "al-resistance",
                artistId = "ar-muse",
                coverArt = "al-resistance",
                duration = 304,
                track = 1,
                year = 2009,
                genre = "Alternative Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("ar-muse", "Muse")),
            ),
            Song(
                id = "s-ibelong",
                title = "I Belong to You",
                artist = "Muse",
                album = "The Resistance",
                albumId = "al-resistance",
                artistId = "ar-muse",
                coverArt = "al-resistance",
                duration = 316,
                track = 2,
                year = 2009,
                genre = "Alternative Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("ar-muse", "Muse")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "pl-focus", name = "Late Night Focus", coverArt = "pl-focus", songCount = 3),
                songRemoteIds = listOf("s-hollow", "s-smooth", "s-action"),
            ),
        )
        return LibrarySnapshot(artists = artists, albums = albums, songs = songs, playlists = playlists)
    }

    fun jellyfinSnapshot(): LibrarySnapshot {
        val artists = listOf(
            // Same MusicBrainz ID as Navidrome to verify cross-server artist merging in demo & tests.
            Artist(id = "jf-ar-choir", name = "Choir of Young Believers", coverArt = "jf-ar-choir", albumCount = 1, musicBrainzId = MBID_CHOIR),
            Artist(id = "jf-ar-greenday", name = "Green Day", coverArt = "jf-ar-greenday", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "jf-al-rhine",
                name = "Rhine Gold",
                artist = "Choir of Young Believers",
                artistId = "jf-ar-choir",
                coverArt = "jf-al-rhine",
                songCount = 2,
                duration = 490,
                year = 2012,
                genre = "Indie Folk",
                playCount = 7,
            ),
            Album(
                id = "jf-al-idiot",
                name = "American Idiot",
                artist = "Green Day",
                artistId = "jf-ar-greenday",
                coverArt = "jf-al-idiot",
                songCount = 2,
                duration = 435,
                year = 2004,
                genre = "Punk Rock",
                playCount = 18,
            ),
        )
        val songs = listOf(
            Song(
                id = "jf-s-sedated",
                title = "Sedated",
                artist = "Choir of Young Believers",
                album = "Rhine Gold",
                albumId = "jf-al-rhine",
                artistId = "jf-ar-choir",
                coverArt = "jf-al-rhine",
                duration = 240,
                track = 1,
                year = 2012,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("jf-ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "jf-s-patricia",
                title = "Patricia's Thirst",
                artist = "Choir of Young Believers",
                album = "Rhine Gold",
                albumId = "jf-al-rhine",
                artistId = "jf-ar-choir",
                coverArt = "jf-al-rhine",
                duration = 250,
                track = 2,
                year = 2012,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("jf-ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "jf-s-toomuch",
                title = "Too Much Too Soon",
                artist = "Green Day",
                album = "American Idiot",
                albumId = "jf-al-idiot",
                artistId = "jf-ar-greenday",
                coverArt = "jf-al-idiot",
                duration = 212,
                track = 1,
                year = 2004,
                genre = "Punk Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("jf-ar-greenday", "Green Day")),
            ),
            Song(
                id = "jf-s-holiday",
                title = "Holiday",
                artist = "Green Day",
                album = "American Idiot",
                albumId = "jf-al-idiot",
                artistId = "jf-ar-greenday",
                coverArt = "jf-al-idiot",
                duration = 223,
                track = 2,
                year = 2004,
                genre = "Punk Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("jf-ar-greenday", "Green Day")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "jf-pl-road", name = "Road Trip", coverArt = "jf-pl-road", songCount = 2),
                songRemoteIds = listOf("jf-s-toomuch", "jf-s-holiday"),
            ),
        )
        return LibrarySnapshot(artists = artists, albums = albums, songs = songs, playlists = playlists)
    }

    fun defaultQueueSongs(): List<Song> {
        val nav = navidromeSnapshot().songs.map { canonicalize(NAVIDROME_ID, it) }
        val jf = jellyfinSnapshot().songs.map { canonicalize(JELLYFIN_ID, it) }
        return listOf(nav[0], jf[2], nav[2], nav[4], jf[0], jf[3])
    }

    fun lyricsFor(song: Song): Lyrics = Lyrics(
        synced = true,
        lines = listOf(
            LyricLine(0, "Echoes start as a cross in you"),
            LyricLine(6_000, "Trembling noises that would come too soon"),
            LyricLine(12_000, "Spatial movement which seems to you"),
            LyricLine(18_000, "Resonating your mask or your feud"),
            LyricLine(24_000, "Goes back to the beginning"),
            LyricLine(30_000, "Never said it was good, never said it was right"),
        ),
    )

    private fun canonicalize(serverId: String, song: Song): Song = song.copy(
        id = CanonicalId(serverId, song.id).encode(),
        albumId = song.albumId?.let { CanonicalId(serverId, it).encode() },
        artistId = song.artistId?.let { CanonicalId(serverId, it).encode() },
        coverArt = song.coverArt?.let { CanonicalId(serverId, it).encode() },
        artists = song.artists.map { ArtistRef(CanonicalId(serverId, it.id).encode(), it.name) },
    )

    private data class CoverSpec(
        val serverId: String,
        val coverId: String,
        val topLeft: Int,
        val bottomRight: Int,
        val accent: Int,
        val ringCenterX: Float = 0.68f,
        val ringCenterY: Float = 0.34f,
    )

    private val demoCoverSpecs = listOf(
        CoverSpec(NAVIDROME_ID, "al-white", 0x1A2147, 0xC96C50, 0xF5C97B, 0.70f, 0.30f),
        CoverSpec(NAVIDROME_ID, "al-sade", 0x3A0E26, 0xA82947, 0xF0BE73, 0.34f, 0.38f),
        CoverSpec(NAVIDROME_ID, "al-resistance", 0x0D1B44, 0x199FB8, 0xE6489A, 0.62f, 0.62f),
        CoverSpec(JELLYFIN_ID, "jf-al-rhine", 0x0F332E, 0xD26D3B, 0xF4D688, 0.36f, 0.32f),
        CoverSpec(JELLYFIN_ID, "jf-al-idiot", 0x18171E, 0xD9233D, 0xF7ECEE, 0.66f, 0.36f),
        CoverSpec(NAVIDROME_ID, "ar-choir", 0x221F4B, 0x8F536E, 0xF1C27D, 0.50f, 0.45f),
        CoverSpec(JELLYFIN_ID, "jf-ar-choir", 0x221F4B, 0x8F536E, 0xF1C27D, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "ar-sade", 0x4A1230, 0xB84A39, 0xF5D28E, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "ar-muse", 0x10214E, 0x3D49B0, 0x4FE0E8, 0.50f, 0.45f),
        CoverSpec(JELLYFIN_ID, "jf-ar-greenday", 0x1B1D1B, 0x2F8F46, 0xE63946, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "pl-focus", 0x131936, 0x48327A, 0x67C6E3, 0.40f, 0.60f),
        CoverSpec(JELLYFIN_ID, "jf-pl-road", 0x2B1E19, 0xD66F2C, 0xF8D477, 0.65f, 0.35f),
    )

    /** Generates stylized offline PNG covers into [downloads] so demo mode renders artwork on all platforms. */
    fun seedCovers(downloads: Downloads) {
        for (spec in demoCoverSpecs) {
            val png = renderDemoCoverPng(spec.topLeft, spec.bottomRight, spec.accent, spec.ringCenterX, spec.ringCenterY)
            downloads.seedCover(spec.coverId, spec.serverId, png)
            downloads.seedCover(CanonicalId(spec.serverId, spec.coverId).encode(), null, png)
        }
    }

    /** Renders a valid uncompressed 128x128 RGB PNG with a gradient, soft glow orb, and vinyl ring accent. */
    fun renderDemoCoverPng(
        topLeftRgb: Int,
        bottomRightRgb: Int,
        accentRgb: Int,
        orbX: Float = 0.68f,
        orbY: Float = 0.34f,
        size: Int = 128,
    ): ByteArray {
        val r0 = (topLeftRgb shr 16) and 0xFF
        val g0 = (topLeftRgb shr 8) and 0xFF
        val b0 = topLeftRgb and 0xFF
        val r1 = (bottomRightRgb shr 16) and 0xFF
        val g1 = (bottomRightRgb shr 8) and 0xFF
        val b1 = bottomRightRgb and 0xFF
        val ar = (accentRgb shr 16) and 0xFF
        val ag = (accentRgb shr 8) and 0xFF
        val ab = accentRgb and 0xFF

        val rowBytes = 1 + size * 3
        val raw = ByteArray(size * rowBytes)
        val inv = 1f / (size - 1).coerceAtLeast(1)
        for (y in 0 until size) {
            val rowStart = y * rowBytes
            raw[rowStart] = 0 // PNG filter type 0 (None)
            val ny = y * inv
            for (x in 0 until size) {
                val nx = x * inv
                val t = (nx * 0.55f + ny * 0.45f).coerceIn(0f, 1f)
                var r = r0 + (r1 - r0) * t
                var g = g0 + (g1 - g0) * t
                var b = b0 + (b1 - b0) * t

                val dx = nx - orbX
                val dy = ny - orbY
                val dist = sqrt(dx * dx + dy * dy)
                val glow = (1f - dist / 0.55f).coerceIn(0f, 1f).let { it * it * 0.85f }
                val ring = if (abs(dist - 0.30f) < 0.018f || abs(dist - 0.42f) < 0.012f) 0.28f else 0f
                val mix = (glow + ring).coerceIn(0f, 1f)

                r += (ar - r) * mix
                g += (ag - g) * mix
                b += (ab - b) * mix

                val idx = rowStart + 1 + x * 3
                raw[idx] = r.toInt().coerceIn(0, 255).toByte()
                raw[idx + 1] = g.toInt().coerceIn(0, 255).toByte()
                raw[idx + 2] = b.toInt().coerceIn(0, 255).toByte()
            }
        }
        return encodeStoredRgbPng(size, size, raw)
    }

    private fun encodeStoredRgbPng(width: Int, height: Int, rawScanlines: ByteArray): ByteArray {
        val zlib = deflateStored(rawScanlines)
        val ihdr = ByteArray(13).apply {
            writeIntBE(this, 0, width)
            writeIntBE(this, 4, height)
            this[8] = 8 // 8-bit depth
            this[9] = 2 // RGB color type
            this[10] = 0
            this[11] = 0
            this[12] = 0
        }
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val chunks = listOf(pngChunk("IHDR", ihdr), pngChunk("IDAT", zlib), pngChunk("IEND", ByteArray(0)))
        val out = ByteArray(sig.size + chunks.sumOf { it.size })
        sig.copyInto(out, 0)
        var pos = sig.size
        for (chunk in chunks) {
            chunk.copyInto(out, pos)
            pos += chunk.size
        }
        return out
    }

    private fun deflateStored(data: ByteArray): ByteArray {
        val maxBlock = 65_535
        val blockCount = ((data.size + maxBlock - 1) / maxBlock).coerceAtLeast(1)
        val out = ByteArray(2 + data.size + blockCount * 5 + 4)
        out[0] = 0x78
        out[1] = 0x01
        var src = 0
        var dst = 2
        while (src < data.size || (src == 0 && data.isEmpty())) {
            val len = minOf(maxBlock, data.size - src)
            val last = src + len >= data.size
            out[dst++] = if (last) 1 else 0
            out[dst++] = (len and 0xFF).toByte()
            out[dst++] = ((len ushr 8) and 0xFF).toByte()
            val nlen = len.inv() and 0xFFFF
            out[dst++] = (nlen and 0xFF).toByte()
            out[dst++] = ((nlen ushr 8) and 0xFF).toByte()
            data.copyInto(out, dst, src, src + len)
            dst += len
            src += len
            if (last) break
        }
        var s1 = 1L
        var s2 = 0L
        for (b in data) {
            s1 = (s1 + (b.toInt() and 0xFF)) % 65521L
            s2 = (s2 + s1) % 65521L
        }
        writeIntBE(out, dst, ((s2 shl 16) or s1).toInt())
        return out
    }

    private fun pngChunk(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(12 + payload.size)
        writeIntBE(out, 0, payload.size)
        for (i in 0 until 4) out[4 + i] = type[i].code.toByte()
        payload.copyInto(out, 8)
        writeIntBE(out, 8 + payload.size, crc32(out, 4, 4 + payload.size))
        return out
    }

    private fun writeIntBE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 24).toByte()
        buf[offset + 1] = (value ushr 16).toByte()
        buf[offset + 2] = (value ushr 8).toByte()
        buf[offset + 3] = value.toByte()
    }

    private fun crc32(data: ByteArray, offset: Int, length: Int): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (i in offset until offset + length) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1
            }
        }
        return crc xor 0xFFFFFFFF.toInt()
    }
}
