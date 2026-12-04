package dev.filippo.groove.provider

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal fun buildTestFlacBytes(
    sampleRate: Int = 44100,
    bitsPerSample: Int = 16,
    channels: Int = 2,
    durationSec: Int = 215,
    comments: Map<String, String> = emptyMap(),
): ByteArray {
    val out = ByteArrayOutputStream()
    out.write("fLaC".encodeToByteArray())

    val totalSamples = sampleRate.toLong() * durationSec.toLong()
    val streamInfo = ByteArray(34)
    streamInfo[10] = ((sampleRate ushr 12) and 0xFF).toByte()
    streamInfo[11] = ((sampleRate ushr 4) and 0xFF).toByte()
    val bpsMinus1 = bitsPerSample - 1
    val chMinus1 = channels - 1
    streamInfo[12] = (((sampleRate and 0x0F) shl 4) or ((chMinus1 and 0x07) shl 1) or ((bpsMinus1 ushr 4) and 0x01)).toByte()
    streamInfo[13] = (((bpsMinus1 and 0x0F) shl 4) or ((totalSamples ushr 32).toInt() and 0x0F)).toByte()
    streamInfo[14] = ((totalSamples ushr 24) and 0xFF).toByte()
    streamInfo[15] = ((totalSamples ushr 16) and 0xFF).toByte()
    streamInfo[16] = ((totalSamples ushr 8) and 0xFF).toByte()
    streamInfo[17] = (totalSamples and 0xFF).toByte()

    val hasComments = comments.isNotEmpty()
    out.write(if (hasComments) 0x00 else 0x80)
    out.write(0)
    out.write(0)
    out.write(34)
    out.write(streamInfo)

    if (hasComments) {
        val vc = ByteArrayOutputStream()
        fun writeLE32(v: Int) {
            vc.write(v and 0xFF)
            vc.write((v ushr 8) and 0xFF)
            vc.write((v ushr 16) and 0xFF)
            vc.write((v ushr 24) and 0xFF)
        }
        val vendor = "groove-test".encodeToByteArray()
        writeLE32(vendor.size)
        vc.write(vendor)
        writeLE32(comments.size)
        for ((k, v) in comments) {
            val raw = "$k=$v".encodeToByteArray()
            writeLE32(raw.size)
            vc.write(raw)
        }
        val vcBytes = vc.toByteArray()
        out.write(0x84) // last block + VORBIS_COMMENT (4)
        out.write((vcBytes.size ushr 16) and 0xFF)
        out.write((vcBytes.size ushr 8) and 0xFF)
        out.write(vcBytes.size and 0xFF)
        out.write(vcBytes)
    }

    return out.toByteArray()
}

internal fun buildTestId3v2Bytes(
    version: Int = 4,
    frames: List<Pair<String, String>>,
    encoding: Int = if (version == 4) 3 else 0,
): ByteArray {
    val body = ByteArrayOutputStream()
    for ((id, text) in frames) {
        require(id.length == 4)
        val encodedText = when (encoding) {
            0 -> text.map { it.code.toByte() }.toByteArray()
            1 -> {
                val utf16 = ByteArrayOutputStream()
                utf16.write(0xFF)
                utf16.write(0xFE)
                for (ch in text) {
                    val code = ch.code
                    utf16.write(code and 0xFF)
                    utf16.write((code ushr 8) and 0xFF)
                }
                utf16.toByteArray()
            }
            else -> text.encodeToByteArray()
        }
        val payloadSize = 1 + encodedText.size
        body.write(id.encodeToByteArray())
        if (version == 4) {
            body.write((payloadSize ushr 21) and 0x7F)
            body.write((payloadSize ushr 14) and 0x7F)
            body.write((payloadSize ushr 7) and 0x7F)
            body.write(payloadSize and 0x7F)
        } else {
            body.write((payloadSize ushr 24) and 0xFF)
            body.write((payloadSize ushr 16) and 0xFF)
            body.write((payloadSize ushr 8) and 0xFF)
            body.write(payloadSize and 0xFF)
        }
        body.write(0)
        body.write(0)
        body.write(encoding)
        body.write(encodedText)
    }
    val bodyBytes = body.toByteArray()
    val size = bodyBytes.size
    val out = ByteArrayOutputStream()
    out.write("ID3".encodeToByteArray())
    out.write(version)
    out.write(0)
    out.write(0)
    out.write((size ushr 21) and 0x7F)
    out.write((size ushr 14) and 0x7F)
    out.write((size ushr 7) and 0x7F)
    out.write(size and 0x7F)
    out.write(bodyBytes)
    return out.toByteArray()
}

class AudioTagReaderTest {

    @Test
    fun parsesFlacStreamInfoAndVorbisCommentTags() {
        val bytes = buildTestFlacBytes(
            sampleRate = 96000,
            bitsPerSample = 24,
            durationSec = 245,
            comments = linkedMapOf(
                "TITLE" to "Everything In Its Right Place",
                "ARTIST" to "Radiohead",
                "ALBUMARTIST" to "Radiohead",
                "ALBUM" to "Kid A",
                "TRACKNUMBER" to "01/10",
                "DISCNUMBER" to "1/1",
                "DATE" to "2000-10-02",
                "GENRE" to "Electronic",
            ),
        )

        val meta = AudioTagReader.parseTags(bytes, fileSizeBytes = 30_625_000L)

        assertEquals("Everything In Its Right Place", meta.title)
        assertEquals("Radiohead", meta.artist)
        assertEquals("Radiohead", meta.albumArtist)
        assertEquals("Kid A", meta.album)
        assertEquals(1, meta.track)
        assertEquals(1, meta.discNumber)
        assertEquals(2000, meta.year)
        assertEquals("Electronic", meta.genre)
        assertEquals(245, meta.durationSec)
        assertEquals(96000, meta.samplingRate)
        assertEquals(24, meta.bitDepth)
        assertEquals(1000, meta.bitRate)
    }

    @Test
    fun parsesId3v23AndId3v24FramesIncludingUtf16AndUtf8() {
        val v23 = buildTestId3v2Bytes(
            version = 3,
            encoding = 1,
            frames = listOf(
                "TIT2" to "Teardrop",
                "TPE1" to "Massive Attack",
                "TPE2" to "Massive Attack",
                "TALB" to "Mezzanine",
                "TRCK" to "3/11",
                "TPOS" to "1/2",
                "TYER" to "1998",
                "TCON" to "(17)Trip-Hop",
                "TLEN" to "329000",
            ),
        )
        val meta23 = AudioTagReader.parseTags(v23)
        assertEquals("Teardrop", meta23.title)
        assertEquals("Massive Attack", meta23.artist)
        assertEquals("Mezzanine", meta23.album)
        assertEquals(3, meta23.track)
        assertEquals(1, meta23.discNumber)
        assertEquals(1998, meta23.year)
        assertEquals("Trip-Hop", meta23.genre)
        assertEquals(329, meta23.durationSec)

        val v24 = buildTestId3v2Bytes(
            version = 4,
            encoding = 3,
            frames = listOf(
                "TIT2" to "Café del Mar",
                "TPE1" to "Energy 52",
                "TALB" to "Ibiza Classics",
                "TRCK" to "07",
                "TDRC" to "1993-05-01",
            ),
        )
        val meta24 = AudioTagReader.parseTags(v24)
        assertEquals("Café del Mar", meta24.title)
        assertEquals("Energy 52", meta24.artist)
        assertEquals("Ibiza Classics", meta24.album)
        assertEquals(7, meta24.track)
        assertEquals(1993, meta24.year)
    }

    @Test
    fun parsesPathAndFilenameFallbackAndM3uEntries() {
        val simple = AudioTagReader.parsePathMetadata("Boards of Canada/Music Has the Right to Children/02 - Wildlife Analysis.flac")
        assertEquals("Boards of Canada", simple.artist)
        assertEquals("Music Has the Right to Children", simple.album)
        assertEquals(2, simple.track)
        assertEquals("Wildlife Analysis", simple.title)
        assertNull(simple.year)

        val yearAndDisc = AudioTagReader.parsePathMetadata("Daft Punk/2001 - Discovery/1-04 Harder Better Faster Stronger.mp3")
        assertEquals("Daft Punk", yearAndDisc.artist)
        assertEquals("Discovery", yearAndDisc.album)
        assertEquals(2001, yearAndDisc.year)
        assertEquals(1, yearAndDisc.discNumber)
        assertEquals(4, yearAndDisc.track)
        assertEquals("Harder Better Faster Stronger", yearAndDisc.title)

        val discFolder = AudioTagReader.parsePathMetadata("Pink Floyd/The Wall (1979)/Disc 2/01 - Hey You.flac")
        assertEquals("Pink Floyd", discFolder.artist)
        assertEquals("The Wall", discFolder.album)
        assertEquals(1979, discFolder.year)
        assertEquals(2, discFolder.discNumber)
        assertEquals(1, discFolder.track)
        assertEquals("Hey You", discFolder.title)

        val m3u = """
            #EXTM3U
            #EXTINF:210,Wildlife Analysis
            ../Boards of Canada/Music Has the Right to Children/02 - Wildlife Analysis.flac
            Daft Punk/2001 - Discovery/1-04 Harder Better Faster Stronger.mp3
        """.trimIndent()
        assertEquals(
            listOf(
                "Boards of Canada/Music Has the Right to Children/02 - Wildlife Analysis.flac",
                "Playlists/Daft Punk/2001 - Discovery/1-04 Harder Better Faster Stronger.mp3",
            ),
            AudioTagReader.parseM3uEntries(m3u, "Playlists"),
        )
    }
}
