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
import dev.filippo.groove.subsonic.ArtistInfo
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

    private const val MBID_TAME = "00000000-0000-4000-8000-000000000001"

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
            Artist(id = "ar-tame", name = "Tame Impala", coverArt = "ar-tame", albumCount = 1, musicBrainzId = MBID_TAME),
            Artist(id = "ar-daft", name = "Daft Punk", coverArt = "ar-daft", albumCount = 1),
            Artist(id = "ar-gorillaz", name = "Gorillaz", coverArt = "ar-gorillaz", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "al-currents",
                name = "Currents",
                artist = "Tame Impala",
                artistId = "ar-tame",
                coverArt = "al-currents",
                songCount = 2,
                duration = 683,
                year = 2015,
                genre = "Psychedelic Pop",
                playCount = 26,
            ),
            Album(
                id = "al-ram",
                name = "Random Access Memories",
                artist = "Daft Punk",
                artistId = "ar-daft",
                coverArt = "al-ram",
                songCount = 2,
                duration = 706,
                year = 2013,
                genre = "Electronic",
                playCount = 22,
            ),
            Album(
                id = "al-demon",
                name = "Demon Days",
                artist = "Gorillaz",
                artistId = "ar-gorillaz",
                coverArt = "al-demon",
                songCount = 2,
                duration = 467,
                year = 2005,
                genre = "Alternative",
                playCount = 15,
            ),
        )
        val songs = listOf(
            Song(
                id = "s-letit",
                title = "Let It Happen",
                artist = "Tame Impala",
                album = "Currents",
                albumId = "al-currents",
                artistId = "ar-tame",
                coverArt = "al-currents",
                duration = 467,
                track = 1,
                year = 2015,
                genre = "Psychedelic Pop",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("ar-tame", "Tame Impala")),
            ),
            Song(
                id = "s-less",
                title = "The Less I Know the Better",
                artist = "Tame Impala",
                album = "Currents",
                albumId = "al-currents",
                artistId = "ar-tame",
                coverArt = "al-currents",
                duration = 216,
                track = 2,
                year = 2015,
                genre = "Psychedelic Pop",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("ar-tame", "Tame Impala")),
            ),
            Song(
                id = "s-lucky",
                title = "Get Lucky",
                artist = "Daft Punk",
                album = "Random Access Memories",
                albumId = "al-ram",
                artistId = "ar-daft",
                coverArt = "al-ram",
                duration = 369,
                track = 1,
                year = 2013,
                genre = "Electronic",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 88200,
                artists = listOf(ArtistRef("ar-daft", "Daft Punk")),
            ),
            Song(
                id = "s-crush",
                title = "Instant Crush",
                artist = "Daft Punk",
                album = "Random Access Memories",
                albumId = "al-ram",
                artistId = "ar-daft",
                coverArt = "al-ram",
                duration = 337,
                track = 2,
                year = 2013,
                genre = "Electronic",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 88200,
                artists = listOf(ArtistRef("ar-daft", "Daft Punk")),
            ),
            Song(
                id = "s-feelgood",
                title = "Feel Good Inc.",
                artist = "Gorillaz",
                album = "Demon Days",
                albumId = "al-demon",
                artistId = "ar-gorillaz",
                coverArt = "al-demon",
                duration = 222,
                track = 1,
                year = 2005,
                genre = "Alternative",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-gorillaz", "Gorillaz")),
            ),
            Song(
                id = "s-dare",
                title = "DARE",
                artist = "Gorillaz",
                album = "Demon Days",
                albumId = "al-demon",
                artistId = "ar-gorillaz",
                coverArt = "al-demon",
                duration = 245,
                track = 2,
                year = 2005,
                genre = "Alternative",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-gorillaz", "Gorillaz")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "pl-focus", name = "Late Night Focus", coverArt = "pl-focus", songCount = 3),
                songRemoteIds = listOf("s-letit", "s-lucky", "s-feelgood"),
            ),
        )
        return LibrarySnapshot(artists = artists, albums = albums, songs = songs, playlists = playlists)
    }

    fun jellyfinSnapshot(): LibrarySnapshot {
        val artists = listOf(
            // Same MusicBrainz ID as Navidrome to verify cross-server artist merging in demo & tests.
            Artist(id = "jf-ar-tame", name = "Tame Impala", coverArt = "jf-ar-tame", albumCount = 1, musicBrainzId = MBID_TAME),
            Artist(id = "jf-ar-arctic", name = "Arctic Monkeys", coverArt = "jf-ar-arctic", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "jf-al-lonerism",
                name = "Lonerism",
                artist = "Tame Impala",
                artistId = "jf-ar-tame",
                coverArt = "jf-al-lonerism",
                songCount = 2,
                duration = 403,
                year = 2012,
                genre = "Psychedelic Rock",
                playCount = 19,
            ),
            Album(
                id = "jf-al-am",
                name = "AM",
                artist = "Arctic Monkeys",
                artistId = "jf-ar-arctic",
                coverArt = "jf-al-am",
                songCount = 2,
                duration = 473,
                year = 2013,
                genre = "Indie Rock",
                playCount = 24,
            ),
        )
        val songs = listOf(
            Song(
                id = "jf-s-backwards",
                title = "Feels Like We Only Go Backwards",
                artist = "Tame Impala",
                album = "Lonerism",
                albumId = "jf-al-lonerism",
                artistId = "jf-ar-tame",
                coverArt = "jf-al-lonerism",
                duration = 192,
                track = 1,
                year = 2012,
                genre = "Psychedelic Rock",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("jf-ar-tame", "Tame Impala")),
            ),
            Song(
                id = "jf-s-elephant",
                title = "Elephant",
                artist = "Tame Impala",
                album = "Lonerism",
                albumId = "jf-al-lonerism",
                artistId = "jf-ar-tame",
                coverArt = "jf-al-lonerism",
                duration = 211,
                track = 2,
                year = 2012,
                genre = "Psychedelic Rock",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("jf-ar-tame", "Tame Impala")),
            ),
            Song(
                id = "jf-s-know",
                title = "Do I Wanna Know?",
                artist = "Arctic Monkeys",
                album = "AM",
                albumId = "jf-al-am",
                artistId = "jf-ar-arctic",
                coverArt = "jf-al-am",
                duration = 272,
                track = 1,
                year = 2013,
                genre = "Indie Rock",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("jf-ar-arctic", "Arctic Monkeys")),
            ),
            Song(
                id = "jf-s-rumine",
                title = "R U Mine?",
                artist = "Arctic Monkeys",
                album = "AM",
                albumId = "jf-al-am",
                artistId = "jf-ar-arctic",
                coverArt = "jf-al-am",
                duration = 201,
                track = 2,
                year = 2013,
                genre = "Indie Rock",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("jf-ar-arctic", "Arctic Monkeys")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "jf-pl-road", name = "Road Trip", coverArt = "jf-pl-road", songCount = 2),
                songRemoteIds = listOf("jf-s-know", "jf-s-rumine"),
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
            LyricLine(0, "It's always around me, all this noise"),
            LyricLine(6_000, "But not nearly as loud as the voice saying"),
            LyricLine(12_000, "Let it happen, let it happen"),
            LyricLine(18_000, "It's gonna feel so good"),
            LyricLine(24_000, "Just let it happen, let it happen"),
            LyricLine(30_000, "All this running around, trying to cover my shadow"),
        ),
    )

    fun topSongs(artistName: String): List<Song> {
        val target = artistName.trim().lowercase()
        val nav = navidromeSnapshot().songs.map { canonicalize(NAVIDROME_ID, it) }
        val jf = jellyfinSnapshot().songs.map { canonicalize(JELLYFIN_ID, it) }
        return (nav + jf).filter { it.artist?.trim()?.lowercase() == target }
    }

    fun artistInfo(artistName: String): ArtistInfo? {
        val similar = listOf(
            Artist(id = "name:daft punk", name = "Daft Punk", coverArt = CanonicalId(NAVIDROME_ID, "ar-daft").encode(), albumCount = 1),
            Artist(id = "name:gorillaz", name = "Gorillaz", coverArt = CanonicalId(NAVIDROME_ID, "ar-gorillaz").encode(), albumCount = 1),
            Artist(id = "name:arctic monkeys", name = "Arctic Monkeys", coverArt = CanonicalId(JELLYFIN_ID, "jf-ar-arctic").encode(), albumCount = 1),
        ).filterNot { it.name.equals(artistName, ignoreCase = true) }
        val bio = when (artistName.trim().lowercase()) {
            "tame impala" ->
                "Tame Impala is the psychedelic music project of Australian multi-instrumentalist Kevin Parker, who writes, records, performs, and produces every album. Rising from Perth's indie scene with the swirling guitars of Lonerism (2012), Parker pivoted toward lush synth-driven disco and R&B on Currents (2015), cementing his status as one of modern music's defining studio auteurs."
            "daft punk" ->
                "Daft Punk were a French electronic music duo formed in Paris in 1993 by Guy-Manuel de Homem-Christo and Thomas Bangalter. Combining French house, funk, and live studio musicianship, their Grammy-winning album Random Access Memories (2013) became a landmark tribute to analog groove."
            "gorillaz" ->
                "Gorillaz are a British virtual band created in 1998 by musician Damon Albarn and artist Jamie Hewlett. Mixing hip-hop, dub, electronica, and Britpop across a rotating cast of collaborators, Demon Days (2005) remains one of the defining alternative records of the 2000s."
            "arctic monkeys" ->
                "Arctic Monkeys are an English rock band formed in Sheffield in 2002 by Alex Turner, Jamie Cook, Nick O'Malley, and Matt Helders. Their fifth album AM (2013) fused desert-rock riffs with nocturnal hip-hop beats into a modern indie-rock classic."
            else -> return null
        }
        return ArtistInfo(biography = bio, similarArtist = similar)
    }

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
        CoverSpec(NAVIDROME_ID, "al-currents", 0x1D0F38, 0x9B3C9B, 0xF08CAE, 0.70f, 0.30f),
        CoverSpec(NAVIDROME_ID, "al-ram", 0x121216, 0x3A2E1E, 0xE6B85C, 0.34f, 0.38f),
        CoverSpec(NAVIDROME_ID, "al-demon", 0x0E1B2A, 0x3D234A, 0xE85A4F, 0.62f, 0.62f),
        CoverSpec(JELLYFIN_ID, "jf-al-lonerism", 0x16382C, 0xC97D38, 0xF5D98B, 0.36f, 0.32f),
        CoverSpec(JELLYFIN_ID, "jf-al-am", 0x101014, 0x26262E, 0xF0F0F5, 0.66f, 0.36f),
        CoverSpec(NAVIDROME_ID, "ar-tame", 0x26124A, 0x8F3C88, 0xF5A3C7, 0.50f, 0.45f),
        CoverSpec(JELLYFIN_ID, "jf-ar-tame", 0x26124A, 0x8F3C88, 0xF5A3C7, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "ar-daft", 0x15151A, 0x523E20, 0xF2C864, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "ar-gorillaz", 0x142238, 0x612A4E, 0x58D1E8, 0.50f, 0.45f),
        CoverSpec(JELLYFIN_ID, "jf-ar-arctic", 0x141418, 0x2E3138, 0xE5E7EB, 0.50f, 0.45f),
        CoverSpec(NAVIDROME_ID, "pl-focus", 0x1B1038, 0x6B2D7A, 0xF284B6, 0.40f, 0.60f),
        CoverSpec(JELLYFIN_ID, "jf-pl-road", 0x14141A, 0x363640, 0xEAEAF0, 0.65f, 0.35f),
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
