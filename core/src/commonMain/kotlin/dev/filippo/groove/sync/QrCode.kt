package dev.filippo.groove.sync

import kotlin.math.abs

/** Square boolean matrix of QR modules (true = dark, false = light), without quiet zone. */
data class QrMatrix(val size: Int, val modules: BooleanArray) {
    fun module(x: Int, y: Int): Boolean = modules[y * size + x]

    override fun equals(other: Any?): Boolean =
        this === other || (other is QrMatrix && size == other.size && modules.contentEquals(other.modules))

    override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

/** Pure-Kotlin ISO/IEC 18004 Byte-mode QR encoder (Versions 1-6, Error Correction Level M). */
object QrCode {
    private data class VersionSpec(
        val version: Int,
        val dataCodewords: Int,
        val ecPerBlock: Int,
        val blocks: Int,
        val alignPos: Int?,
    ) {
        val size: Int get() = 4 * version + 17
        val maxBytes: Int get() = (dataCodewords * 8 - 12) / 8
    }

    private val VERSIONS = listOf(
        VersionSpec(version = 1, dataCodewords = 16, ecPerBlock = 10, blocks = 1, alignPos = null),
        VersionSpec(version = 2, dataCodewords = 28, ecPerBlock = 16, blocks = 1, alignPos = 18),
        VersionSpec(version = 3, dataCodewords = 44, ecPerBlock = 26, blocks = 1, alignPos = 22),
        VersionSpec(version = 4, dataCodewords = 64, ecPerBlock = 18, blocks = 2, alignPos = 26),
        VersionSpec(version = 5, dataCodewords = 86, ecPerBlock = 24, blocks = 2, alignPos = 30),
        VersionSpec(version = 6, dataCodewords = 108, ecPerBlock = 16, blocks = 4, alignPos = 34),
    )

    fun encode(text: String): QrMatrix {
        val bytes = text.encodeToByteArray()
        val spec = VERSIONS.firstOrNull { bytes.size <= it.maxBytes }
            ?: throw IllegalArgumentException("QR payload too long (${bytes.size} bytes, max ${VERSIONS.last().maxBytes})")

        val codewords = buildCodewords(bytes, spec)
        val size = spec.size
        val base = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        drawFunctionPatterns(base, isFunction, size, spec.alignPos)
        placeData(base, isFunction, size, codewords)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules: BooleanArray? = null

        for (mask in 0..7) {
            val candidate = base.copyOf()
            applyMask(candidate, isFunction, size, mask)
            drawFormatBits(candidate, size, mask)
            val score = penalty(candidate, size)
            if (score < bestPenalty) {
                bestPenalty = score
                bestMask = mask
                bestModules = candidate
            }
        }

        return QrMatrix(size, bestModules ?: base.also { drawFormatBits(it, size, bestMask) })
    }

    private fun buildCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val totalDataBits = spec.dataCodewords * 8
        val bits = ArrayList<Boolean>(totalDataBits)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += ((value ushr i) and 1) != 0
        }

        // Byte mode indicator (0100) + 8-bit character count (Versions 1-9).
        pushBits(0b0100, 4)
        pushBits(payload.size, 8)
        for (b in payload) pushBits(b.toInt() and 0xFF, 8)

        val terminator = minOf(4, totalDataBits - bits.size)
        pushBits(0, terminator)
        while (bits.size % 8 != 0) bits += false

        val data = ByteArray(spec.dataCodewords)
        val byteCount = bits.size / 8
        for (i in 0 until byteCount) {
            var v = 0
            for (bit in 0 until 8) {
                v = (v shl 1) or if (bits[i * 8 + bit]) 1 else 0
            }
            data[i] = v.toByte()
        }
        var pad = 0xEC
        for (i in byteCount until spec.dataCodewords) {
            data[i] = pad.toByte()
            pad = if (pad == 0xEC) 0x11 else 0xEC
        }

        val dataPerBlock = spec.dataCodewords / spec.blocks
        val gen = rsGenerator(spec.ecPerBlock)
        val dataBlocks = Array(spec.blocks) { b ->
            data.copyOfRange(b * dataPerBlock, (b + 1) * dataPerBlock)
        }
        val ecBlocks = Array(spec.blocks) { b -> rsRemainder(dataBlocks[b], gen, spec.ecPerBlock) }

        val out = ByteArray(spec.dataCodewords + spec.blocks * spec.ecPerBlock)
        var pos = 0
        for (i in 0 until dataPerBlock) {
            for (b in 0 until spec.blocks) out[pos++] = dataBlocks[b][i]
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until spec.blocks) out[pos++] = ecBlocks[b][i]
        }
        return out
    }

    private fun drawFunctionPatterns(modules: BooleanArray, isFunction: BooleanArray, size: Int, alignPos: Int?) {
        fun setFn(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                val idx = y * size + x
                modules[idx] = dark
                isFunction[idx] = true
            }
        }

        fun drawFinder(ox: Int, oy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val dist = maxOf(abs(dx - 3), abs(dy - 3))
                    val dark = dx in 0..6 && dy in 0..6 && (dist == 0 || dist == 1 || dist == 3)
                    setFn(ox + dx, oy + dy, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(size - 7, 0)
        drawFinder(0, size - 7)

        // Timing patterns along row 6 and column 6.
        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            setFn(i, 6, dark)
            setFn(6, i, dark)
        }

        // Single alignment pattern for Versions 2-6.
        if (alignPos != null) {
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val dist = maxOf(abs(dx), abs(dy))
                    setFn(alignPos + dx, alignPos + dy, dist != 1)
                }
            }
        }

        // Reserve format info strips and set the mandatory dark module.
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in 0..7) setFn(size - 1 - i, 8, false)
        for (i in 0..6) setFn(8, size - 1 - i, false)
        setFn(8, size - 8, true)
    }

    private fun placeData(modules: BooleanArray, isFunction: BooleanArray, size: Int, codewords: ByteArray) {
        var bitIndex = 0
        val totalBits = codewords.size * 8
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = right - dx
                    val idx = y * size + x
                    if (!isFunction[idx]) {
                        val dark = if (bitIndex < totalBits) {
                            ((codewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[idx] = dark
                        bitIndex++
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(modules: BooleanArray, isFunction: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunction[idx]) continue
                val invert = when (mask) {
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
                if (invert) modules[idx] = !modules[idx]
            }
        }
    }

    private fun drawFormatBits(modules: BooleanArray, size: Int, mask: Int) {
        // Error correction level M indicator is 0b00; BCH(15, 5) with generator 0x537, masked by 0x5412.
        val data = mask and 0x7
        var rem = data shl 10
        for (i in 4 downTo 0) {
            if ((rem ushr (i + 10)) != 0) rem = rem xor (0x537 shl i)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0

        for (i in 0..5) modules[i * size + 8] = bit(i)
        modules[7 * size + 8] = bit(6)
        modules[8 * size + 8] = bit(7)
        modules[8 * size + 7] = bit(8)
        for (i in 9..14) modules[8 * size + (14 - i)] = bit(i)

        for (i in 0..7) modules[8 * size + (size - 1 - i)] = bit(i)
        for (i in 8..14) modules[(size - 15 + i) * size + 8] = bit(i)
        modules[(size - 8) * size + 8] = true
    }

    private fun penalty(modules: BooleanArray, size: Int): Int {
        var score = 0

        // Rule 1: adjacent modules in row/column with same color.
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }

        // Rule 2: 2x2 blocks of the same color.
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    score += 3
                }
            }
        }

        // Rule 3: finder-like 1:1:3:1:1 patterns with 4-module light border.
        fun isFinderLike(get: (Int) -> Boolean, start: Int): Boolean {
            val a = get(start) && !get(start + 1) && get(start + 2) && get(start + 3) && get(start + 4) &&
                !get(start + 5) && get(start + 6) && !get(start + 7) && !get(start + 8) && !get(start + 9) && !get(start + 10)
            val b = !get(start) && !get(start + 1) && !get(start + 2) && !get(start + 3) && get(start + 4) &&
                !get(start + 5) && get(start + 6) && get(start + 7) && get(start + 8) && !get(start + 9) && get(start + 10)
            return a || b
        }
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                if (isFinderLike({ modules[y * size + it] }, x)) score += 40
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                if (isFinderLike({ modules[it * size + x] }, y)) score += 40
            }
        }

        // Rule 4: dark/light balance.
        var dark = 0
        for (m in modules) if (m) dark++
        val total = size * size
        val k = abs(dark * 20 - total * 10) / total
        score += k * 10

        return score
    }

    private fun gfMul(a: Int, b: Int): Int {
        var x = a and 0xFF
        var y = b and 0xFF
        var r = 0
        repeat(8) {
            if ((y and 1) != 0) r = r xor x
            val hi = (x and 0x80) != 0
            x = (x shl 1) and 0xFF
            if (hi) x = x xor 0x1D
            y = y ushr 1
        }
        return r
    }

    private fun rsGenerator(degree: Int): IntArray {
        var gen = intArrayOf(1)
        var root = 1
        repeat(degree) {
            val next = IntArray(gen.size + 1)
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
            root = gfMul(root, 2)
        }
        return gen
    }

    private fun rsRemainder(data: ByteArray, gen: IntArray, degree: Int): ByteArray {
        val rem = IntArray(degree)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            for (j in 0 until degree - 1) rem[j] = rem[j + 1]
            rem[degree - 1] = 0
            for (j in 0 until degree) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(degree) { rem[it].toByte() }
    }
}
