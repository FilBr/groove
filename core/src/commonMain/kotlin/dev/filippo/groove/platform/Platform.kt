package dev.filippo.groove.platform

import kotlin.math.abs
import kotlin.math.sin

/** Persistent string settings, implemented by each app (SharedPreferences, UserDefaults, a file). */
interface KeyValueStore {
    fun read(key: String): String?
    fun write(key: String, value: String?)
}

/** Settings holding credentials; each app's store keeps these in the system's secure storage. */
object SecretKeys {
    val all: Set<String> = setOf(
        "token", "salt", "apiKey", "headers", "lastHeaders", "haToken", "hubToken",
        "soulsyncKey", "aurralKey", "spotifyClientSecret", "youtubeApiKey", "sync.group",
    )

    fun isSecret(key: String): Boolean = key in all || isServerSecretKey(key)

    private fun isServerSecretKey(key: String): Boolean {
        if (!key.startsWith("server.")) return false
        val rest = key.removePrefix("server.")
        val id = when {
            rest.endsWith(".auth") -> rest.removeSuffix(".auth")
            rest.endsWith(".headers") -> rest.removeSuffix(".headers")
            else -> return false
        }
        return id.isNotEmpty()
    }
}

/** Disk store for raw API responses, so library screens can show the last known data instantly. */
interface ResponseCache {
    fun read(key: String): String?
    fun write(key: String, body: String)
    fun clear() {}
}

private val md5Shifts = intArrayOf(
    7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
    5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
    6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
)

private val md5Table = IntArray(64) { (abs(sin((it + 1).toDouble())) * 4294967296.0).toLong().toInt() }

/** MD5 for Subsonic token auth; pure Kotlin so it runs on every target. */
fun md5Hex(input: String): String {
    val message = input.encodeToByteArray()
    val paddedLength = ((message.size + 8) / 64 + 1) * 64
    val data = ByteArray(paddedLength)
    message.copyInto(data)
    data[message.size] = 0x80.toByte()
    val bitLength = message.size.toLong() * 8
    for (i in 0 until 8) data[paddedLength - 8 + i] = (bitLength ushr (8 * i)).toByte()

    var a0 = 0x67452301
    var b0 = 0xefcdab89.toInt()
    var c0 = 0x98badcfe.toInt()
    var d0 = 0x10325476
    val m = IntArray(16)
    for (chunk in 0 until paddedLength step 64) {
        for (j in 0 until 16) {
            val o = chunk + j * 4
            m[j] = (data[o].toInt() and 0xff) or ((data[o + 1].toInt() and 0xff) shl 8) or
                ((data[o + 2].toInt() and 0xff) shl 16) or ((data[o + 3].toInt() and 0xff) shl 24)
        }
        var a = a0
        var b = b0
        var c = c0
        var d = d0
        for (i in 0 until 64) {
            val f: Int
            val g: Int
            when (i / 16) {
                0 -> { f = (b and c) or (b.inv() and d); g = i }
                1 -> { f = (d and b) or (d.inv() and c); g = (5 * i + 1) % 16 }
                2 -> { f = b xor c xor d; g = (3 * i + 5) % 16 }
                else -> { f = c xor (b or d.inv()); g = (7 * i) % 16 }
            }
            val sum = f + a + md5Table[i] + m[g]
            a = d
            d = c
            c = b
            b += sum.rotateLeft(md5Shifts[i])
        }
        a0 += a
        b0 += b
        c0 += c
        d0 += d
    }
    return intArrayOf(a0, b0, c0, d0).joinToString("") { v ->
        (0 until 4).joinToString("") { ((v ushr (8 * it)) and 0xff).toString(16).padStart(2, '0') }
    }
}
