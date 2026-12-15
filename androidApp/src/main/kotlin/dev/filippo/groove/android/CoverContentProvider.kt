package dev.filippo.groove.android

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.ui.loadSessionCover
import dev.filippo.groove.ui.loadSessionUrlBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest

/** Builds and validates content:// cover URIs for Android Auto without exposing credentials. */
object CarCoverUri {
    const val AUTHORITY = "dev.filippo.groove.covers"
    const val SIZE = 600
    private const val MAX_ID_LENGTH = 512

    fun isValidCoverId(id: String?): Boolean =
        id != null && id.isNotBlank() && id.length <= MAX_ID_LENGTH && '\u0000' !in id && id != "." && id != ".."

    fun uri(coverArt: String?, authority: String = AUTHORITY): Uri? {
        val id = coverArt?.takeIf(::isValidCoverId) ?: return null
        return Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority)
            .appendPath(id)
            .build()
    }

    fun parseCoverId(uri: Uri, expectedAuthority: String = AUTHORITY): String? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != expectedAuthority) return null
        val segments = uri.pathSegments
        if (segments.size != 1) return null
        val id = segments[0]
        if (!isValidCoverId(id)) return null
        return id
    }
}

/** Read-only provider serving cached or fetched cover art bytes to Android Auto head units. */
class CoverContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("CoverContentProvider is read-only")
        val ctx = context?.applicationContext ?: throw FileNotFoundException("Application context unavailable")
        val authority = "${ctx.packageName}.covers"
        val coverId = CarCoverUri.parseCoverId(uri, authority) ?: throw FileNotFoundException("Invalid cover URI")
        val core = (ctx as? GrooveApplication)?.coreOrNull()

        core?.downloads?.coverPath(coverId)?.let { path ->
            val downloaded = File(path)
            if (downloaded.isFile && downloaded.length() > 0) {
                return ParcelFileDescriptor.open(downloaded, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }

        val dir = File(ctx.cacheDir, CACHE_DIR).apply { mkdirs() }
        val cached = File(dir, "${sha256Hex(coverId)}.jpg")
        if (cached.isFile && cached.length() > 0) {
            cached.setLastModified(System.currentTimeMillis())
            return ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        val bitmap = when {
            coverId == "car-icon:flow" -> BitmapFactory.decodeResource(ctx.resources, R.drawable.car_flow)
            coverId == "car-icon:shuffle" -> renderShuffleArtwork(ctx)
            coverId.startsWith("car-mix:") -> {
                val activeCore = core ?: throw FileNotFoundException("Groove not initialized")
                runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(FETCH_TIMEOUT_MS) { loadMixArtwork(ctx, activeCore, coverId.removePrefix("car-mix:")) }
                }
            }
            else -> {
                val activeCore = core ?: throw FileNotFoundException("Groove not initialized")
                runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(FETCH_TIMEOUT_MS) { loadSessionCover(ctx, activeCore, coverId, CarCoverUri.SIZE) }
                }
            }
        } ?: throw FileNotFoundException("Cover unavailable")

        val tmp = File(dir, "${cached.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    throw FileNotFoundException("Failed to encode cover")
                }
            }
            if (!tmp.renameTo(cached)) {
                tmp.copyTo(cached, overwrite = true)
                tmp.delete()
            }
            trimCache(dir)
        } catch (e: Throwable) {
            tmp.delete()
            if (e is FileNotFoundException) throw e
            throw FileNotFoundException("Failed to cache cover")
        }

        return ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun renderShuffleArtwork(ctx: Context): Bitmap {
        val size = CarCoverUri.SIZE
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                intArrayOf(Color.rgb(34, 28, 72), Color.rgb(112, 46, 118), Color.rgb(206, 98, 66)),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
        ContextCompat.getDrawable(ctx, R.drawable.ic_car_shuffle)?.let { d ->
            val inset = (size * 0.24f).toInt()
            d.setBounds(inset, inset, size - inset, size - inset)
            d.draw(canvas)
        }
        return bmp
    }

    private suspend fun loadMixArtwork(ctx: Context, core: GrooveCore, mixKey: String): Bitmap? {
        val discovery = core.soulSync.value?.discovery ?: return null
        val page = discovery.cachedPage ?: runCatching { discovery.page(false) }.getOrNull() ?: return null
        val mix = (page.made + page.fresh + page.picks + page.listenBrainz).firstOrNull { it.key == mixKey } ?: return null
        val urls = mix.covers.filter { it.isNotBlank() }.take(4)
        if (urls.isEmpty()) return BitmapFactory.decodeResource(ctx.resources, R.drawable.car_flow)
        val bitmaps = urls.mapNotNull { rawUrl ->
            val navCover = discovery.coverArtOf(rawUrl)
            if (navCover != null) {
                loadSessionCover(ctx, core, navCover, 300)
            } else {
                loadSessionUrlBitmap(ctx, rawUrl, discovery.imageHeaders(rawUrl), 300)
            }
        }
        if (bitmaps.isEmpty()) return BitmapFactory.decodeResource(ctx.resources, R.drawable.car_flow)
        if (bitmaps.size < 4) return bitmaps.first()
        val size = CarCoverUri.SIZE
        val half = size / 2
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmaps[0], null, Rect(0, 0, half, half), paint)
        canvas.drawBitmap(bitmaps[1], null, Rect(half, 0, size, half), paint)
        canvas.drawBitmap(bitmaps[2], null, Rect(0, half, half, size), paint)
        canvas.drawBitmap(bitmaps[3], null, Rect(half, half, size, size), paint)
        return out
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("CoverContentProvider is read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("CoverContentProvider is read-only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("CoverContentProvider is read-only")

    internal companion object {
        const val CACHE_DIR = "car-covers"
        const val FETCH_TIMEOUT_MS = 10_000L
        const val JPEG_QUALITY = 90
        const val MAX_CACHED_FILES = 200

        fun clearCache(context: Context) {
            runCatching { File(context.cacheDir, CACHE_DIR).listFiles()?.forEach { it.delete() } }
        }

        internal fun trimCache(dir: File, maxFiles: Int = MAX_CACHED_FILES) {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
            if (files.size <= maxFiles) return
            files.sortedBy { it.lastModified() }.take(files.size - maxFiles).forEach { it.delete() }
        }

        internal fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
