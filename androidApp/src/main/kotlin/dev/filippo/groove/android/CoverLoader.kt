package dev.filippo.groove.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.ui.loadSessionCover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/** Session artwork link that only Groove can resolve; it carries the cover id, never credentials. */
object SessionCover {
    const val SCHEME = "groove-cover"
    const val SIZE = 600

    fun uri(coverArt: String?): Uri? = coverArt?.let { Uri.Builder().scheme(SCHEME).opaquePart(it).build() }
}

@OptIn(UnstableApi::class)
class CoverLoader(private val context: Context, private val core: GrooveCore, private val scope: CoroutineScope) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Futures.immediateFuture(it) }
            ?: Futures.immediateFailedFuture(IOException("Unreadable image"))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val coverArt = uri.schemeSpecificPart.takeIf { uri.scheme == SessionCover.SCHEME && it.isNotEmpty() }
            ?: CarCoverUri.parseCoverId(uri, "${context.packageName}.covers")
            ?: return Futures.immediateFailedFuture(IOException("Unsupported artwork"))
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val bitmap = runCatching { loadSessionCover(context, core, coverArt, SessionCover.SIZE) }.getOrNull()
            if (bitmap != null) future.set(bitmap) else future.setException(IOException("Cover unavailable"))
        }
        return future
    }
}
