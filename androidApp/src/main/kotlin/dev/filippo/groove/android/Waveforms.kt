package dev.filippo.groove.android

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import android.util.LruCache
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.redact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Works out a song's waveform by decoding a small transcoded copy (or the downloaded file), cached on disk. */
class Waveforms(context: Context, private val core: GrooveCore) {
    private val dir = File(context.cacheDir, "waveforms").apply { mkdirs() }
    private val memory = LruCache<String, FloatArray>(32)
    private val lock = Mutex()

    suspend fun get(song: Song): FloatArray? {
        memory.get(song.id)?.let { return it }
        return lock.withLock {
            memory.get(song.id) ?: withContext(Dispatchers.IO) {
                read(song.id) ?: runCatching { decode(song) }
                    .onFailure { Log.w("GrooveWave", "${song.id}: ${redact(it.message)}") }
                    .getOrNull()?.also { write(song.id, it) }
            }?.also { memory.put(song.id, it) }
        }
    }

    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_"))

    private fun read(id: String): FloatArray? = file(id).takeIf { it.length() == BARS.toLong() }?.readBytes()?.let { b ->
        FloatArray(BARS) { (b[it].toInt() and 0xFF) / 255f }
    }

    private fun write(id: String, wave: FloatArray) {
        file(id).writeBytes(ByteArray(BARS) { (wave[it] * 255).toInt().coerceIn(0, 255).toByte() })
        val files = dir.listFiles() ?: return
        if (files.size > MAX_FILES) files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    private suspend fun decode(song: Song): FloatArray? {
        val started = System.currentTimeMillis()
        val local = core.downloads.localUrl(song.id)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (local != null) {
                extractor.setDataSource(Uri.parse(local).path!!)
            } else {
                // Let getCoverArt & stream startup clear Navidrome before triggering an ffmpeg transcode.
                kotlinx.coroutines.delay(450L)
                val client = core.client.value ?: return null
                extractor.setDataSource(client.streamUrlFrom(song.id, 0, "mp3", 64), core.credentials.value?.headers.orEmpty())
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = song.duration.toLong().takeIf { it > 0 }?.times(1_000_000)
                ?: format.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION)?.takeIf { it > 0 }
                ?: return null
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()

            val sums = DoubleArray(BARS)
            val counts = LongArray(BARS)
            var float = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val out = decoder.outputFormat
                    float = out.containsKey(MediaFormat.KEY_PCM_ENCODING) && out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val bar = (info.presentationTimeUs.toDouble() / durationUs * BARS).toInt().coerceIn(0, BARS - 1)
                        val buf = decoder.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.LITTLE_ENDIAN)
                        var sum = 0.0
                        var n = 0
                        // Every 4th sample is plenty for loudness.
                        if (float) {
                            val f = buf.asFloatBuffer()
                            var k = 0
                            while (k < f.limit()) { val v = f.get(k).toDouble(); sum += v * v; n++; k += 4 }
                        } else {
                            val s = buf.asShortBuffer()
                            var k = 0
                            while (k < s.limit()) { val v = s.get(k) / 32768.0; sum += v * v; n++; k += 4 }
                        }
                        sums[bar] += sum
                        counts[bar] += n
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            val rms = FloatArray(BARS) { if (counts[it] > 0) sqrt(sums[it] / counts[it]).toFloat() else 0f }
            val peak = rms.max().takeIf { it > 0 } ?: return null
            Log.i("GrooveWave", "${song.id}: ${if (local != null) "local" else "stream"} in ${System.currentTimeMillis() - started} ms")
            return FloatArray(BARS) { Math.pow((rms[it] / peak).toDouble(), 1.4).toFloat() }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private companion object {
        const val BARS = 200
        const val MAX_FILES = 2000
    }
}
