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
    val loader = SingletonImageLoader.get(context)
    val request = ImageRequest.Builder(context)
        .data(src)
        .withHeaders(headers)
        .memoryCacheKey(key)
        .diskCacheKey(key)
        .allowHardware(false)
        .build()
    var result = loader.execute(request) as? SuccessResult ?: return null
    val backoffs = listOf(1200L, 3000L)
    var attempt = 0
    while (size in 1..960 && isNavidromePlaceholder(result.image) && attempt < backoffs.size) {
        val fromNetwork = result.dataSource == coil3.decode.DataSource.NETWORK
        loader.memoryCache?.remove(coil3.memory.MemoryCache.Key(key))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { loader.diskCache?.remove(key) } }
        if (fromNetwork) kotlinx.coroutines.delay(backoffs[attempt])
        attempt++
        val fresh = request.newBuilder()
            .memoryCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
            .diskCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
            .build()
        (loader.execute(fresh) as? SuccessResult)?.let { result = it } ?: break
    }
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
