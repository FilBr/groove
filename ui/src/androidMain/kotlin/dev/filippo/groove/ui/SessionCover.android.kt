package dev.filippo.groove.ui

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.filippo.groove.GrooveCore

/** Loads a cover inside the app, so the server's signed link never reaches the system. */
suspend fun loadSessionCover(context: Context, core: GrooveCore, coverArt: String, size: Int, serverId: String? = null): Bitmap? {
    val sid = serverId ?: core.serverIdOf(coverArt)
    val client = core.client.value
    val src = core.downloads.coverPath(coverArt, sid) ?: core.coverUrl(coverArt, size, sid) ?: client?.coverUrl(coverArt, size) ?: return null
    val key = "cover:${core.coverCacheKey(coverArt, sid)}:$size"
    val headers = core.coverAuthHeaders(coverArt, sid).ifEmpty { client?.credentials?.headers.orEmpty() }
    val request = ImageRequest.Builder(context)
        .data(src)
        .withHeaders(headers)
        .memoryCacheKey(key)
        .diskCacheKey(key)
        .allowHardware(false)
        .build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    return result.image.toBitmap()
}

/** Loads a direct image URL (e.g. SoulSync mix cover) inside the app with auth headers. */
suspend fun loadSessionUrlBitmap(context: Context, url: String, headers: Map<String, String>, size: Int): Bitmap? {
    val request = ImageRequest.Builder(context)
        .data(url)
        .withHeaders(headers)
        .size(size, size)
        .allowHardware(false)
        .build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    return result.image.toBitmap()
}
