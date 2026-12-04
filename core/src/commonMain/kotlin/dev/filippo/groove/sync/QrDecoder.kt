package dev.filippo.groove.sync

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure-Kotlin ISO/IEC 18004 QR decoder (Versions 1-6) for matrices and grayscale camera frames. */
object QrDecoder {
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            GF_EXP[i] = v
            GF_LOG[v] = i
            v = v shl 1
            if (v >= 256) v = v xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]
    private fun gfInv(a: Int): Int = GF_EXP[255 - GF_LOG[a]]

    private val FORMAT_TABLE = IntArray(32) { idx ->
        var rem = idx shl 10
        for (i in 4 downTo 0) {
            if ((rem ushr (i + 10)) != 0) rem = rem xor (0x537 shl i)
        }
        ((idx shl 10) or rem) xor 0x5412
    }

    // (ecPerBlock, group1Blocks, group1Data, group2Blocks, group2Data) indexed by [version - 1][ecBits]
    // ecBits: 0 = M, 1 = L, 2 = H, 3 = Q.
    private data class EcBlocks(val ecPerBlock: Int, val g1Count: Int, val g1Data: Int, val g2Count: Int = 0, val g2Data: Int = 0) {
        val totalBlocks get() = g1Count + g2Count
        val totalData get() = g1Count * g1Data + g2Count * g2Data
        val totalCodewords get() = totalData + totalBlocks * ecPerBlock
    }

    private val VERSION_BLOCKS: Array<Array<EcBlocks>> = arrayOf(
        // V1 (26 total)
        arrayOf(EcBlocks(10, 1, 16), EcBlocks(7, 1, 19), EcBlocks(17, 1, 9), EcBlocks(13, 1, 13)),
        // V2 (44 total)
        arrayOf(EcBlocks(16, 1, 28), EcBlocks(10, 1, 34), EcBlocks(28, 1, 16), EcBlocks(22, 1, 22)),
        // V3 (70 total)
        arrayOf(EcBlocks(26, 1, 44), EcBlocks(15, 1, 55), EcBlocks(22, 2, 13), EcBlocks(18, 2, 17)),
        // V4 (100 total)
        arrayOf(EcBlocks(18, 2, 32), EcBlocks(20, 1, 80), EcBlocks(16, 4, 9), EcBlocks(26, 2, 24)),
        // V5 (134 total)
        arrayOf(EcBlocks(24, 2, 43), EcBlocks(26, 1, 108), EcBlocks(22, 2, 11, 2, 12), EcBlocks(18, 2, 15, 2, 16)),
        // V6 (172 total)
        arrayOf(EcBlocks(16, 4, 27), EcBlocks(18, 2, 68), EcBlocks(28, 4, 15), EcBlocks(24, 4, 19)),
    )

    private val ALIGN_POS = intArrayOf(0, 18, 22, 26, 30, 34)
    private const val ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    /** Decodes a QR matrix directly, returning the UTF-8 payload or null if invalid. */
    fun decode(matrix: QrMatrix): String? {
        val size = matrix.size
        val version = (size - 17) / 4
        if (version !in 1..6 || 4 * version + 17 != size) return null

        val fmt = readFormat(matrix) ?: return null
        val ecBits = (fmt ushr 3) and 3
        val mask = fmt and 7
        val spec = VERSION_BLOCKS[version - 1][ecBits]

        val isFunction = buildFunctionMask(size, ALIGN_POS[version - 1].takeIf { it > 0 })
        val raw = readCodewords(matrix, isFunction, mask, spec.totalCodewords)
        val dataBytes = deinterleaveAndCorrect(raw, spec) ?: return null
        return parsePayload(dataBytes)
    }

    /** Locates and decodes a QR code from an 8-bit grayscale image (e.g. Camera2 Y plane). */
    fun decodeGrayscale(luminance: ByteArray, width: Int, height: Int): String? {
        if (width < 21 || height < 21 || luminance.size < width * height) return null
        val binary = binarize(luminance, width, height)
        val finders = findFinderPatterns(binary, width, height)
        if (finders.size < 3) return null

        // Try top finder triples ordered by module-size consistency.
        val top = finders.take(6)
        val triples = mutableListOf<Triple<Finder, Finder, Finder>>()
        for (i in top.indices) {
            for (j in i + 1 until top.size) {
                for (k in j + 1 until top.size) {
                    triples += Triple(top[i], top[j], top[k])
                }
            }
        }
        triples.sortBy { (a, b, c) ->
            val avg = (a.moduleSize + b.moduleSize + c.moduleSize) / 3.0
            abs(a.moduleSize - avg) + abs(b.moduleSize - avg) + abs(c.moduleSize - avg)
        }

        for ((f0, f1, f2) in triples.take(10)) {
            val ordered = orderFinders(f0, f1, f2) ?: continue
            val (tl, tr, bl) = ordered
            val moduleSize = (tl.moduleSize + tr.moduleSize + bl.moduleSize) / 3.0
            if (moduleSize < 1.0) continue

            val topDist = hypot(tr.x - tl.x, tr.y - tl.y)
            val leftDist = hypot(bl.x - tl.x, bl.y - tl.y)
            val avgDist = (topDist + leftDist) / 2.0
            val estDim = ((avgDist / moduleSize).roundToInt() + 7)
            val estVersion = ((estDim - 17 + 2) / 4).coerceIn(1, 6)

            val candidateVersions = listOf(estVersion, estVersion - 1, estVersion + 1).distinct().filter { it in 1..6 }
            for (version in candidateVersions) {
                val size = 4 * version + 17
                val alignCoord = ALIGN_POS[version - 1]
                if (alignCoord > 0) {
                    val estAx = tl.x + (tr.x - tl.x) * (alignCoord - 3.5) / (size - 7.0) + (bl.x - tl.x) * (alignCoord - 3.5) / (size - 7.0)
                    val estAy = tl.y + (tr.y - tl.y) * (alignCoord - 3.5) / (size - 7.0) + (bl.y - tl.y) * (alignCoord - 3.5) / (size - 7.0)
                    val align = findAlignment(binary, width, height, estAx, estAy, moduleSize)
                    if (align != null) {
                        val homography = solveHomography(
                            3.5, 3.5, tl.x, tl.y,
                            size - 3.5, 3.5, tr.x, tr.y,
                            alignCoord + 0.5, alignCoord + 0.5, align.first, align.second,
                            3.5, size - 3.5, bl.x, bl.y,
                        )
                        if (homography != null) {
                            val sampled = sampleGrid(binary, width, height, size, homography)
                            decode(sampled)?.let { return it }
                        }
                    }
                }
                // Fallback affine sampling from the 3 finder centers.
                val affine = affineTransform(size, tl, tr, bl)
                val sampled = sampleGrid(binary, width, height, size, affine)
                decode(sampled)?.let { return it }
            }
        }
        return null
    }

    private fun readFormat(matrix: QrMatrix): Int? {
        val size = matrix.size
        var strip1 = 0
        for (i in 0..5) strip1 = strip1 or (if (matrix.module(8, i)) 1 shl i else 0)
        if (matrix.module(8, 7)) strip1 = strip1 or (1 shl 6)
        if (matrix.module(8, 8)) strip1 = strip1 or (1 shl 7)
        if (matrix.module(7, 8)) strip1 = strip1 or (1 shl 8)
        for (i in 9..14) if (matrix.module(14 - i, 8)) strip1 = strip1 or (1 shl i)

        var strip2 = 0
        for (i in 0..7) if (matrix.module(size - 1 - i, 8)) strip2 = strip2 or (1 shl i)
        for (i in 8..14) if (matrix.module(8, size - 15 + i)) strip2 = strip2 or (1 shl i)

        var bestIdx = -1
        var bestDist = Int.MAX_VALUE
        for (i in FORMAT_TABLE.indices) {
            val target = FORMAT_TABLE[i]
            val d1 = (strip1 xor target).countOneBits()
            val d2 = (strip2 xor target).countOneBits()
            val d = min(d1, d2)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return if (bestDist <= 3) bestIdx else null
    }

    private fun buildFunctionMask(size: Int, alignPos: Int?): BooleanArray {
        val fn = BooleanArray(size * size)
        fun mark(x: Int, y: Int) {
            if (x in 0 until size && y in 0 until size) fn[y * size + x] = true
        }
        for (y in 0..8) for (x in 0..8) mark(x, y)
        for (y in 0..8) for (x in size - 8 until size) mark(x, y)
        for (y in size - 8 until size) for (x in 0..8) mark(x, y)
        for (i in 8 until size - 8) {
            mark(i, 6)
            mark(6, i)
        }
        if (alignPos != null) {
            for (dy in -2..2) for (dx in -2..2) mark(alignPos + dx, alignPos + dy)
        }
        return fn
    }

    private fun readCodewords(matrix: QrMatrix, isFunction: BooleanArray, mask: Int, totalCodewords: Int): ByteArray {
        val size = matrix.size
        val out = ByteArray(totalCodewords)
        var bytePos = 0
        var curByte = 0
        var bitCount = 0
        var upward = true
        var right = size - 1
        while (right >= 1 && bytePos < totalCodewords) {
            if (right == 6) right = 5
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = right - dx
                    if (isFunction[y * size + x]) continue
                    var bit = matrix.module(x, y)
                    if (maskBit(mask, x, y)) bit = !bit
                    curByte = (curByte shl 1) or (if (bit) 1 else 0)
                    bitCount++
                    if (bitCount == 8) {
                        out[bytePos++] = curByte.toByte()
                        curByte = 0
                        bitCount = 0
                        if (bytePos == totalCodewords) break
                    }
                }
                if (bytePos == totalCodewords) break
            }
            upward = !upward
            right -= 2
        }
        return out
    }

    private fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
        else -> false
    }

    private fun deinterleaveAndCorrect(raw: ByteArray, spec: EcBlocks): ByteArray? {
        val blockDataLens = IntArray(spec.totalBlocks) { b ->
            if (b < spec.g1Count) spec.g1Data else spec.g2Data
        }
        val blocks = Array(spec.totalBlocks) { b -> IntArray(blockDataLens[b] + spec.ecPerBlock) }
        val maxDataLen = max(spec.g1Data, spec.g2Data)
        var pos = 0
        for (i in 0 until maxDataLen) {
            for (b in 0 until spec.totalBlocks) {
                if (i < blockDataLens[b]) blocks[b][i] = raw[pos++].toInt() and 0xFF
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until spec.totalBlocks) {
                blocks[b][blockDataLens[b] + i] = raw[pos++].toInt() and 0xFF
            }
        }

        val out = ByteArray(spec.totalData)
        var outPos = 0
        for (b in 0 until spec.totalBlocks) {
            if (!rsCorrect(blocks[b], spec.ecPerBlock)) return null
            for (i in 0 until blockDataLens[b]) out[outPos++] = blocks[b][i].toByte()
        }
        return out
    }

    private fun rsCorrect(codewords: IntArray, ecCount: Int): Boolean {
        val n = codewords.size
        val syndromes = IntArray(ecCount)
        var hasError = false
        for (j in 0 until ecCount) {
            var s = 0
            val alpha = GF_EXP[j]
            for (i in 0 until n) s = gfMul(s, alpha) xor codewords[i]
            syndromes[j] = s
            if (s != 0) hasError = true
        }
        if (!hasError) return true

        // Berlekamp-Massey for error locator polynomial Lambda(x).
        var c = intArrayOf(1)
        var b = intArrayOf(1)
        var l = 0
        var m = 1
        var bb = 1
        for (step in 0 until ecCount) {
            var d = syndromes[step]
            for (i in 1..l) {
                if (i < c.size) d = d xor gfMul(c[i], syndromes[step - i])
            }
            if (d == 0) {
                m++
            } else {
                val t = c.copyOf()
                val coef = gfMul(d, gfInv(bb))
                if (c.size < b.size + m) c = c.copyOf(b.size + m)
                for (i in b.indices) c[i + m] = c[i + m] xor gfMul(coef, b[i])
                if (2 * l <= step) {
                    l = step + 1 - l
                    b = t
                    bb = d
                    m = 1
                } else {
                    m++
                }
            }
        }
        if (l > ecCount / 2) return false

        // Chien search for roots X_k^-1 = alpha^i.
        val errLocInv = IntArray(l)
        val errPos = IntArray(l)
        var found = 0
        for (i in 0 until 255) {
            val x = GF_EXP[i]
            var eval = 0
            var xPow = 1
            for (j in 0..l) {
                if (j < c.size) eval = eval xor gfMul(c[j], xPow)
                xPow = gfMul(xPow, x)
            }
            if (eval == 0) {
                val power = (255 - i) % 255
                val pos = n - 1 - power
                if (pos !in 0 until n || found >= l) return false
                errLocInv[found] = x
                errPos[found] = pos
                found++
            }
        }
        if (found != l) return false

        // Error evaluator Omega(x) = S(x) * Lambda(x) mod x^ecCount.
        val omega = IntArray(ecCount)
        for (i in 0 until ecCount) {
            var sum = 0
            for (j in 0..min(i, l)) {
                if (j < c.size) sum = sum xor gfMul(c[j], syndromes[i - j])
            }
            omega[i] = sum
        }

        // Forney magnitudes (first consecutive root b = 0).
        for (k in 0 until l) {
            val xInv = errLocInv[k]
            val x = gfInv(xInv)
            var num = 0
            var xPow = 1
            for (j in 0 until ecCount) {
                num = num xor gfMul(omega[j], xPow)
                xPow = gfMul(xPow, xInv)
            }
            var den = 0
            xPow = 1
            var j = 1
            while (j <= l && j < c.size) {
                den = den xor gfMul(c[j], xPow)
                xPow = gfMul(xPow, gfMul(xInv, xInv))
                j += 2
            }
            if (den == 0) return false
            val mag = gfMul(x, gfMul(num, gfInv(den)))
            codewords[errPos[k]] = codewords[errPos[k]] xor mag
        }

        // Verify corrected syndromes are all zero.
        for (j in 0 until ecCount) {
            var s = 0
            val alpha = GF_EXP[j]
            for (i in 0 until n) s = gfMul(s, alpha) xor codewords[i]
            if (s != 0) return false
        }
        return true
    }

    private fun parsePayload(data: ByteArray): String? {
        var bitPos = 0
        val totalBits = data.size * 8
        fun readBits(count: Int): Int? {
            if (bitPos + count > totalBits) return null
            var v = 0
            repeat(count) {
                val b = (data[bitPos ushr 3].toInt() ushr (7 - (bitPos and 7))) and 1
                v = (v shl 1) or b
                bitPos++
            }
            return v
        }

        val bytes = ArrayList<Byte>()
        while (bitPos + 4 <= totalBits) {
            val mode = readBits(4) ?: break
            when (mode) {
                0 -> break
                0b0100 -> {
                    val count = readBits(8) ?: return null
                    repeat(count) {
                        val b = readBits(8) ?: return null
                        bytes += b.toByte()
                    }
                }
                0b0010 -> {
                    var count = readBits(9) ?: return null
                    while (count >= 2) {
                        val v = readBits(11) ?: return null
                        if (v >= 45 * 45) return null
                        bytes += ALPHANUMERIC[v / 45].code.toByte()
                        bytes += ALPHANUMERIC[v % 45].code.toByte()
                        count -= 2
                    }
                    if (count == 1) {
                        val v = readBits(6) ?: return null
                        if (v >= 45) return null
                        bytes += ALPHANUMERIC[v].code.toByte()
                    }
                }
                0b0001 -> {
                    var count = readBits(10) ?: return null
                    while (count >= 3) {
                        val v = readBits(10) ?: return null
                        if (v >= 1000) return null
                        for (c in v.toString().padStart(3, '0')) bytes += c.code.toByte()
                        count -= 3
                    }
                    if (count == 2) {
                        val v = readBits(7) ?: return null
                        if (v >= 100) return null
                        for (c in v.toString().padStart(2, '0')) bytes += c.code.toByte()
                    } else if (count == 1) {
                        val v = readBits(4) ?: return null
                        if (v >= 10) return null
                        bytes += ('0'.code + v).toByte()
                    }
                }
                0b0111 -> {
                    // ECI mode header: skip assignment number.
                    val first = readBits(8) ?: return null
                    if ((first and 0x80) != 0) {
                        if ((first and 0x40) == 0) readBits(8) ?: return null
                        else readBits(16) ?: return null
                    }
                }
                else -> return null
            }
        }
        return ByteArray(bytes.size) { bytes[it] }.decodeToString()
    }

    private fun binarize(luminance: ByteArray, width: Int, height: Int): BooleanArray {
        val blockSize = 8
        val bw = (width + blockSize - 1) / blockSize
        val bh = (height + blockSize - 1) / blockSize
        val blockMeans = IntArray(bw * bh)

        for (by in 0 until bh) {
            val y0 = by * blockSize
            val y1 = min(y0 + blockSize, height)
            for (bx in 0 until bw) {
                val x0 = bx * blockSize
                val x1 = min(x0 + blockSize, width)
                var sum = 0
                var minL = 255
                var maxL = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        val v = luminance[row + x].toInt() and 0xFF
                        sum += v
                        if (v < minL) minL = v
                        if (v > maxL) maxL = v
                    }
                }
                val count = (y1 - y0) * (x1 - x0)
                var avg = sum / count
                if (maxL - minL <= 24) {
                    avg = minL / 2
                    if (by > 0 && bx > 0) {
                        val neighborAvg = (blockMeans[(by - 1) * bw + bx] + 2 * blockMeans[by * bw + bx - 1] + blockMeans[(by - 1) * bw + bx - 1]) / 4
                        if (minL < neighborAvg) avg = neighborAvg
                    }
                }
                blockMeans[by * bw + bx] = avg
            }
        }

        val binary = BooleanArray(width * height)
        for (by in 0 until bh) {
            val y0 = by * blockSize
            val y1 = min(y0 + blockSize, height)
            val cy = by.coerceIn(2, max(2, bh - 3))
            for (bx in 0 until bw) {
                val x0 = bx * blockSize
                val x1 = min(x0 + blockSize, width)
                val cx = bx.coerceIn(2, max(2, bw - 3))
                var sum = 0
                var cnt = 0
                for (ny in max(0, cy - 2)..min(bh - 1, cy + 2)) {
                    for (nx in max(0, cx - 2)..min(bw - 1, cx + 2)) {
                        sum += blockMeans[ny * bw + nx]
                        cnt++
                    }
                }
                val threshold = sum / cnt
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        binary[row + x] = (luminance[row + x].toInt() and 0xFF) <= threshold
                    }
                }
            }
        }
        return binary
    }

    private class Finder(var x: Double, var y: Double, var moduleSize: Double, var count: Int = 1)

    private fun matchesRatio(counts: IntArray): Boolean {
        var total = 0
        for (c in counts) {
            if (c == 0) return false
            total += c
        }
        if (total < 7) return false
        val mod = total / 7.0
        val tol = mod * 0.55
        return abs(mod - counts[0]) < tol &&
            abs(mod - counts[1]) < tol &&
            abs(3.0 * mod - counts[2]) < 3.0 * tol &&
            abs(mod - counts[3]) < tol &&
            abs(mod - counts[4]) < tol
    }

    private fun findFinderPatterns(binary: BooleanArray, width: Int, height: Int): List<Finder> {
        val clusters = mutableListOf<Finder>()
        val step = max(1, height / 160)
        val counts = IntArray(5)

        fun tryAdd(cx: Double, cy: Double, mod: Double) {
            for (f in clusters) {
                if (abs(cy - f.y) <= mod && abs(cx - f.x) <= mod && abs(mod - f.moduleSize) <= max(1.0, f.moduleSize)) {
                    val n = f.count + 1
                    f.x = (f.count * f.x + cx) / n
                    f.y = (f.count * f.y + cy) / n
                    f.moduleSize = (f.count * f.moduleSize + mod) / n
                    f.count = n
                    return
                }
            }
            clusters += Finder(cx, cy, mod)
        }

        var y = step / 2
        while (y < height) {
            counts.fill(0)
            var state = 0
            val row = y * width
            for (x in 0 until width) {
                if (binary[row + x]) {
                    if ((state and 1) == 1) state++
                    counts[state]++
                } else {
                    if ((state and 1) == 0) {
                        if (state == 4) {
                            if (matchesRatio(counts)) {
                                val total = counts.sum()
                                val cx = x - counts[4] - counts[3] - counts[2] / 2.0
                                verifyFinder(binary, width, height, cx.toInt(), y, counts[2], total)?.let { (vx, vy, vmod) ->
                                    tryAdd(vx, vy, vmod)
                                }
                            }
                            counts[0] = counts[2]; counts[1] = counts[3]; counts[2] = counts[4]; counts[3] = 1; counts[4] = 0
                            state = 3
                        } else {
                            state++
                            counts[state]++
                        }
                    } else {
                        counts[state]++
                    }
                }
            }
            if (state == 4 && matchesRatio(counts)) {
                val total = counts.sum()
                val cx = width - counts[4] - counts[3] - counts[2] / 2.0
                verifyFinder(binary, width, height, cx.toInt(), y, counts[2], total)?.let { (vx, vy, vmod) ->
                    tryAdd(vx, vy, vmod)
                }
            }
            y += step
        }

        return clusters.sortedByDescending { it.count }
    }

    private fun verifyFinder(
        binary: BooleanArray,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        maxCount: Int,
        originalTotal: Int,
    ): Triple<Double, Double, Double>? {
        val cy = crossCheckVertical(binary, width, height, startX, startY, maxCount, originalTotal) ?: return null
        val cx = crossCheckHorizontal(binary, width, height, startX, cy.toInt(), maxCount, originalTotal) ?: return null
        val cy2 = crossCheckVertical(binary, width, height, cx.toInt(), cy.toInt(), maxCount, originalTotal) ?: return null
        return Triple(cx, cy2, originalTotal / 7.0)
    }

    private fun crossCheckVertical(
        binary: BooleanArray,
        width: Int,
        height: Int,
        cx: Int,
        startY: Int,
        maxCount: Int,
        originalTotal: Int,
    ): Double? {
        if (cx !in 0 until width || startY !in 0 until height) return null
        val counts = IntArray(5)
        var y = startY
        while (y >= 0 && binary[y * width + cx]) { counts[2]++; y-- }
        if (y < 0) return null
        while (y >= 0 && !binary[y * width + cx] && counts[1] <= maxCount) { counts[1]++; y-- }
        if (y < 0 || counts[1] > maxCount) return null
        while (y >= 0 && binary[y * width + cx] && counts[0] <= maxCount) { counts[0]++; y-- }
        if (counts[0] > maxCount) return null

        y = startY + 1
        while (y < height && binary[y * width + cx]) { counts[2]++; y++ }
        if (y >= height) return null
        while (y < height && !binary[y * width + cx] && counts[3] < maxCount) { counts[3]++; y++ }
        if (y >= height || counts[3] >= maxCount) return null
        while (y < height && binary[y * width + cx] && counts[4] < maxCount) { counts[4]++; y++ }
        if (counts[4] >= maxCount) return null

        val total = counts.sum()
        if (5 * abs(total - originalTotal) >= 2 * originalTotal) return null
        if (!matchesRatio(counts)) return null
        return y - counts[4] - counts[3] - counts[2] / 2.0
    }

    private fun crossCheckHorizontal(
        binary: BooleanArray,
        width: Int,
        height: Int,
        startX: Int,
        cy: Int,
        maxCount: Int,
        originalTotal: Int,
    ): Double? {
        if (startX !in 0 until width || cy !in 0 until height) return null
        val counts = IntArray(5)
        val row = cy * width
        var x = startX
        while (x >= 0 && binary[row + x]) { counts[2]++; x-- }
        if (x < 0) return null
        while (x >= 0 && !binary[row + x] && counts[1] <= maxCount) { counts[1]++; x-- }
        if (x < 0 || counts[1] > maxCount) return null
        while (x >= 0 && binary[row + x] && counts[0] <= maxCount) { counts[0]++; x-- }
        if (counts[0] > maxCount) return null

        x = startX + 1
        while (x < width && binary[row + x]) { counts[2]++; x++ }
        if (x >= width) return null
        while (x < width && !binary[row + x] && counts[3] < maxCount) { counts[3]++; x++ }
        if (x >= width || counts[3] >= maxCount) return null
        while (x < width && binary[row + x] && counts[4] < maxCount) { counts[4]++; x++ }
        if (counts[4] >= maxCount) return null

        val total = counts.sum()
        if (5 * abs(total - originalTotal) >= 2 * originalTotal) return null
        if (!matchesRatio(counts)) return null
        return x - counts[4] - counts[3] - counts[2] / 2.0
    }

    private fun orderFinders(a: Finder, b: Finder, c: Finder): Triple<Finder, Finder, Finder>? {
        val dab = hypot(a.x - b.x, a.y - b.y)
        val dbc = hypot(b.x - c.x, b.y - c.y)
        val dca = hypot(c.x - a.x, c.y - a.y)
        val tl: Finder
        var p1: Finder
        var p2: Finder
        if (dbc >= dab && dbc >= dca) {
            tl = a; p1 = b; p2 = c
        } else if (dca >= dab && dca >= dbc) {
            tl = b; p1 = a; p2 = c
        } else {
            tl = c; p1 = a; p2 = b
        }
        // Cross product (p1 - tl) x (p2 - tl): in image coords (+x right, +y down), TR x BL > 0.
        val cross = (p1.x - tl.x) * (p2.y - tl.y) - (p1.y - tl.y) * (p2.x - tl.x)
        if (abs(cross) < 1e-3) return null
        if (cross < 0) {
            val tmp = p1; p1 = p2; p2 = tmp
        }
        return Triple(tl, p1, p2)
    }

    private fun findAlignment(
        binary: BooleanArray,
        width: Int,
        height: Int,
        estX: Double,
        estY: Double,
        moduleSize: Double,
    ): Pair<Double, Double>? {
        val radius = (moduleSize * 4.5).roundToInt().coerceAtLeast(4)
        val minX = (estX.roundToInt() - radius).coerceAtLeast(0)
        val maxX = (estX.roundToInt() + radius).coerceAtMost(width - 1)
        val minY = (estY.roundToInt() - radius).coerceAtLeast(0)
        val maxY = (estY.roundToInt() + radius).coerceAtMost(height - 1)
        val counts = IntArray(3)
        val tol = moduleSize * 0.6

        for (dy in 0..(maxY - minY)) {
            val y = estY.roundToInt() + if (dy % 2 == 0) dy / 2 else -(dy + 1) / 2
            if (y !in minY..maxY) continue
            val row = y * width
            counts.fill(0)
            var state = 0
            for (x in minX..maxX) {
                val dark = binary[row + x]
                if (dark) {
                    if (state == 0) { counts[0]++ }
                    else if (state == 1) { state = 2; counts[2]++ }
                    else { counts[2]++ }
                } else {
                    if (state == 0 && counts[0] > 0) { state = 1; counts[1]++ }
                    else if (state == 1) { counts[1]++ }
                    else if (state == 2) {
                        if (abs(counts[0] - moduleSize) < tol && abs(counts[1] - moduleSize) < tol && abs(counts[2] - moduleSize) < tol) {
                            val cx = x - counts[2] - counts[1] / 2.0
                            val cy = verifyAlignmentY(binary, width, height, cx.roundToInt(), y, moduleSize)
                            if (cy != null) return cx to cy
                        }
                        counts[0] = counts[2]; counts[1] = 1; counts[2] = 0; state = 1
                    }
                }
            }
        }
        return null
    }

    private fun verifyAlignmentY(binary: BooleanArray, width: Int, height: Int, cx: Int, startY: Int, moduleSize: Double): Double? {
        if (cx !in 0 until width || startY !in 0 until height) return null
        val maxC = (moduleSize * 2.0).roundToInt().coerceAtLeast(3)
        val counts = IntArray(3)
        var y = startY
        while (y >= 0 && binary[y * width + cx] && counts[1] <= maxC) { counts[1]++; y-- }
        while (y >= 0 && !binary[y * width + cx] && counts[0] <= maxC) { counts[0]++; y-- }
        y = startY + 1
        while (y < height && binary[y * width + cx] && counts[1] <= maxC) { counts[1]++; y++ }
        while (y < height && !binary[y * width + cx] && counts[2] <= maxC) { counts[2]++; y++ }
        val tol = moduleSize * 0.7
        if (abs(counts[0] - moduleSize) < tol && abs(counts[1] - moduleSize) < tol && abs(counts[2] - moduleSize) < tol) {
            return y - counts[2] - counts[1] / 2.0
        }
        return null
    }

    private fun affineTransform(size: Int, tl: Finder, tr: Finder, bl: Finder): DoubleArray {
        val span = size - 7.0
        val a11 = (tr.x - tl.x) / span
        val a12 = (bl.x - tl.x) / span
        val a13 = tl.x - 3.5 * a11 - 3.5 * a12
        val a21 = (tr.y - tl.y) / span
        val a22 = (bl.y - tl.y) / span
        val a23 = tl.y - 3.5 * a21 - 3.5 * a22
        return doubleArrayOf(a11, a12, a13, a21, a22, a23, 0.0, 0.0, 1.0)
    }

    private fun solveHomography(
        x0: Double, y0: Double, u0: Double, v0: Double,
        x1: Double, y1: Double, u1: Double, v1: Double,
        x2: Double, y2: Double, u2: Double, v2: Double,
        x3: Double, y3: Double, u3: Double, v3: Double,
    ): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        val pts = arrayOf(
            doubleArrayOf(x0, y0, u0, v0),
            doubleArrayOf(x1, y1, u1, v1),
            doubleArrayOf(x2, y2, u2, v2),
            doubleArrayOf(x3, y3, u3, v3),
        )
        for (i in 0..3) {
            val x = pts[i][0]; val y = pts[i][1]; val u = pts[i][2]; val v = pts[i][3]
            val r1 = 2 * i
            a[r1][0] = x; a[r1][1] = y; a[r1][2] = 1.0; a[r1][6] = -u * x; a[r1][7] = -u * y; a[r1][8] = u
            val r2 = 2 * i + 1
            a[r2][3] = x; a[r2][4] = y; a[r2][5] = 1.0; a[r2][6] = -v * x; a[r2][7] = -v * y; a[r2][8] = v
        }
        // Gaussian elimination with partial pivoting.
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-9) return null
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            val div = a[col][col]
            for (j in col..8) a[col][j] /= div
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col]
                for (j in col..8) a[r][j] -= f * a[col][j]
            }
        }
        return doubleArrayOf(a[0][8], a[1][8], a[2][8], a[3][8], a[4][8], a[5][8], a[6][8], a[7][8], 1.0)
    }

    private fun sampleGrid(binary: BooleanArray, width: Int, height: Int, size: Int, h: DoubleArray): QrMatrix {
        val modules = BooleanArray(size * size)
        for (y in 0 until size) {
            val my = y + 0.5
            for (x in 0 until size) {
                val mx = x + 0.5
                val denom = h[6] * mx + h[7] * my + h[8]
                val u = ((h[0] * mx + h[1] * my + h[2]) / denom).toInt()
                val v = ((h[3] * mx + h[4] * my + h[5]) / denom).toInt()
                if (u in 0 until width && v in 0 until height) {
                    modules[y * size + x] = binary[v * width + u]
                }
            }
        }
        return QrMatrix(size, modules)
    }
}
