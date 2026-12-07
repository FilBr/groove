package dev.filippo.groove.android

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import dev.filippo.groove.ui.loadSessionCover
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
        val core = (ctx as? GrooveApplication)?.app?.core ?: throw FileNotFoundException("Groove not initialized")

        core.downloads.coverPath(coverId)?.let { path ->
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

        val bitmap = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) { loadSessionCover(ctx, core, coverId, CarCoverUri.SIZE) }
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
