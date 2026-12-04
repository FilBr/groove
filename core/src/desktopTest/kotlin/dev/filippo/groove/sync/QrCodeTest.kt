package dev.filippo.groove.sync

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class QrCodeTest {
    private fun renderGrayscale(matrix: QrMatrix, scale: Int = 6, quiet: Int = 4): Pair<ByteArray, Int> {
        val total = matrix.size + quiet * 2
        val dim = total * scale
        val lum = ByteArray(dim * dim) { 0xF5.toByte() }
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix.module(x, y)) {
                    val by = (y + quiet) * scale
                    val bx = (x + quiet) * scale
                    for (dy in 0 until scale) {
                        val row = (by + dy) * dim
                        for (dx in 0 until scale) lum[row + bx + dx] = 0x10.toByte()
                    }
                }
            }
        }
        return lum to dim
    }

    private fun rotate90(src: ByteArray, dim: Int): ByteArray {
        val dst = ByteArray(dim * dim)
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                dst[x * dim + (dim - 1 - y)] = src[y * dim + x]
            }
        }
        return dst
    }

    private fun writePng(matrix: QrMatrix, file: File, scale: Int = 8, quiet: Int = 4) {
        val total = matrix.size + quiet * 2
        val dim = total * scale
        val img = BufferedImage(dim, dim, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until dim) {
            for (x in 0 until dim) img.setRGB(x, y, 0xFFFFFF)
        }
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix.module(x, y)) {
                    val by = (y + quiet) * scale
                    val bx = (x + quiet) * scale
                    for (dy in 0 until scale) {
                        for (dx in 0 until scale) img.setRGB(bx + dx, by + dy, 0x000000)
                    }
                }
            }
        }
        ImageIO.write(img, "png", file)
    }

    /** Uses macOS CoreImage CIDetector as an independent industry-standard QR verifier when running on macOS. */
    private fun decodeAllWithCoreImage(files: List<File>): List<String>? {
        if (!System.getProperty("os.name").lowercase().contains("mac")) return null
        val script = """
            import Foundation
            import CoreImage
            let ctx = CIContext()
            let det = CIDetector(ofType: CIDetectorTypeQRCode, context: ctx, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])!
            for path in CommandLine.arguments.dropFirst() {
                guard let img = CIImage(contentsOf: URL(fileURLWithPath: path)) else {
                    print("ERR:LOAD")
                    continue
                }
                let msg = det.features(in: img).compactMap { ($0 as? CIQRCodeFeature)?.messageString }.first ?? "ERR:NONE"
                print(msg)
            }
        """.trimIndent()
        val proc = ProcessBuilder(listOf("swift", "-e", script) + files.map { it.absolutePath })
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText().trim()
        assertEquals(0, proc.waitFor(), "CoreImage QR verifier failed: $output")
        return output.lines()
    }

    @Test
    fun decodesPairingPayloadsIndependentlyAndViaGrayscale() {
        val samples = listOf(
            "123456",
            "groove-pair://v1?code=123456",
            "groove-pair://v1?code=123456&host=192.168.0.15&port=47823",
            "groove-pair://v1?code=009988&host=10.0.12.244&port=65535",
        )
        val tmpDir = createTempDirectory("groove-qr-test").toFile()
        try {
            val files = samples.mapIndexed { idx, sample ->
                val matrix = QrCode.encode(sample)
                assertEquals(sample, QrDecoder.decode(matrix), "Matrix decode failed for: $sample")

                // Verify grayscale camera pipeline upright and rotated 90/180/270 degrees.
                var (lum, dim) = renderGrayscale(matrix)
                repeat(4) { rot ->
                    assertEquals(sample, QrDecoder.decodeGrayscale(lum, dim, dim), "Grayscale decode failed (rot=${rot * 90}) for: $sample")
                    lum = rotate90(lum, dim)
                }

                File(tmpDir, "qr-$idx.png").also { writePng(matrix, it) }
            }

            val coreImageResults = decodeAllWithCoreImage(files)
            if (coreImageResults != null) {
                assertEquals(samples, coreImageResults, "CoreImage independent QR decode mismatch")
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun decodesAllVersionBoundaries1Through6() {
        val cases = listOf(
            1 to 21,
            14 to 21,
            15 to 25,
            26 to 25,
            27 to 29,
            42 to 29,
            43 to 33,
            62 to 33,
            63 to 37,
            84 to 37,
            85 to 41,
            106 to 41,
        )
        val tmpDir = createTempDirectory("groove-qr-bounds").toFile()
        try {
            val expected = mutableListOf<String>()
            val files = mutableListOf<File>()
            for ((idx, pair) in cases.withIndex()) {
                val (len, expectedSize) = pair
                val text = buildString(len) {
                    repeat(len) { i -> append("abcdefghijklmnopqrstuvwxyz0123456789"[i % 36]) }
                }
                val matrix = QrCode.encode(text)
                assertEquals(expectedSize, matrix.size, "Unexpected QR size for length $len")
                assertEquals(text, QrDecoder.decode(matrix), "Matrix decode failed for length $len")
                val (lum, dim) = renderGrayscale(matrix)
                assertEquals(text, QrDecoder.decodeGrayscale(lum, dim, dim), "Grayscale decode failed for length $len")
                expected += text
                files += File(tmpDir, "v-$idx.png").also { writePng(matrix, it) }
            }

            val coreImageResults = decodeAllWithCoreImage(files)
            if (coreImageResults != null) {
                assertEquals(expected, coreImageResults, "CoreImage boundary decode mismatch")
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun reedSolomonRecoversCorruptedModules() {
        val payload = "groove-pair://v1?code=123456&host=192.168.0.15&port=47823"
        val clean = QrCode.encode(payload)
        val corrupted = clean.modules.copyOf()
        // Flip 3 data modules well away from finder/format strips.
        val size = clean.size
        for ((x, y) in listOf(12 to 12, 15 to 18, 20 to 14)) {
            corrupted[y * size + x] = !corrupted[y * size + x]
        }
        assertEquals(payload, QrDecoder.decode(QrMatrix(size, corrupted)))
    }

    @Test
    fun rejectsOversizedPayload() {
        assertFailsWith<IllegalArgumentException> {
            QrCode.encode("a".repeat(107))
        }
    }
}
