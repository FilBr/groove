package dev.filippo.groove.android

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.car.CarDisplayStyle
import dev.filippo.groove.car.CarItem
import dev.filippo.groove.car.CarMediaType
import dev.filippo.groove.car.CarNodeId
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Media3 library session callback bridging Android Auto and Google Assistant to [GrooveCore.carLibrary]. */
@OptIn(UnstableApi::class)
class CarBrowser(
    private val core: GrooveCore,
    private val scope: CoroutineScope,
    private val buttons: (Boolean) -> List<CommandButton>,
    private val onStarToggled: () -> Unit,
    private val onToggleLyrics: () -> Unit,
    private val onAndroidAutoChanged: (Boolean) -> Unit = {},
    private val packageName: String = "dev.filippo.groove",
    private val coverAuthority: String = CarCoverUri.AUTHORITY,
) : MediaLibrarySession.Callback {

    private val searchCache = LinkedHashMap<String, List<CarItem>>()

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult {
        val isAuto = controller.packageName == ANDROID_AUTO_PACKAGE
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            .buildUpon()
            .add(SHUFFLE)
            .add(REPEAT)
            .add(STAR)
            .add(RADIO)
            .apply { if (BuildConfig.CAR_LYRICS_ENABLED && isAuto) add(LYRICS) }
            .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            .setAvailableSessionCommands(commands)
            .setMediaButtonPreferences(buttons(isAuto))
            .build()
    }

    override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
        updateAutoState(session)
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        updateAutoState(session)
    }

    private fun updateAutoState(session: MediaSession) {
        val connected = session.connectedControllers.any { it.packageName == ANDROID_AUTO_PACKAGE }
        onAndroidAutoChanged(connected)
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> = when (customCommand.customAction) {
        SHUFFLE.customAction -> {
            core.toggleShuffle()
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        REPEAT.customAction -> {
            core.cycleRepeat()
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        STAR.customAction -> future {
            val ok = core.carLibrary.toggleStarCurrent()
            onStarToggled()
            if (ok) SessionResult(SessionResult.RESULT_SUCCESS) else SessionResult(SessionError.ERROR_IO)
        }
        LYRICS.customAction -> {
            onToggleLyrics()
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        RADIO.customAction -> {
            val current = core.nowPlaying.value.current
            if (current != null) {
                core.startSongRadio(current)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            } else {
                Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
            }
        }
        else -> super.onCustomCommand(session, controller, customCommand, args)
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val extras = Bundle().apply {
            putBoolean(EXTRA_CONTENT_STYLE_SUPPORTED, true)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putBoolean(MediaConstants.EXTRA_KEY_ROOT_CHILDREN_BROWSABLE_ONLY, true)
        }
        if (params?.isRecent == true) {
            val recentParams = LibraryParams.Builder().setRecent(true).setExtras(extras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(recentRootItem(), recentParams))
        }
        if (params?.isSuggested == true) {
            val suggestedParams = LibraryParams.Builder().setSuggested(true).setExtras(extras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(suggestedRootItem(), suggestedParams))
        }
        val rootParams = LibraryParams.Builder()
            .setOffline(core.offline.value)
            .setExtras(extras)
            .build()
        return Futures.immediateFuture(LibraryResult.ofItem(core.carLibrary.root().toMediaItem(), rootParams))
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        if (parentId == RECENT_ROOT_ID) {
            val recent = listOfNotNull(core.carLibrary.recentItem()?.toMediaItem())
            return@future LibraryResult.ofItemList(ImmutableList.copyOf(recent), params)
        }
        if (parentId == SUGGESTED_ROOT_ID) {
            val items = core.carLibrary.suggestedItems(limit = pageSize.coerceIn(1, 24)).map { it.toMediaItem() }
            return@future LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }
        val node = CarNodeId.parse(parentId)
            ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        val safePage = page.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        val items = core.carLibrary.children(node, safePage, safeSize).map { it.toMediaItem() }
        LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = future {
        if (mediaId == RECENT_ROOT_ID) return@future LibraryResult.ofItem(recentRootItem(), null)
        if (mediaId == SUGGESTED_ROOT_ID) return@future LibraryResult.ofItem(suggestedRootItem(), null)
        val node = CarNodeId.parse(mediaId) ?: CarNodeId.Song(mediaId)
        val item = core.carLibrary.item(node)
            ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        LibraryResult.ofItem(item.toMediaItem(), null)
    }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = future {
        val key = query.trim()
        val results = core.carLibrary.search(key, limit = MAX_SEARCH_RESULTS)
        cacheSearch(key, results)
        session.notifySearchResultChanged(browser, query, results.size, params)
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val key = query.trim()
        val results = searchCache[key] ?: core.carLibrary.search(key, limit = MAX_SEARCH_RESULTS).also { cacheSearch(key, it) }
        val safePage = page.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        val start = safePage * safeSize
        val slice = if (start >= results.size) emptyList() else results.subList(start, minOf(results.size, start + safeSize))
        LibraryResult.ofItemList(ImmutableList.copyOf(slice.map { it.toMediaItem() }), params)
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = future {
        val out = mutableListOf<MediaItem>()
        for (item in mediaItems) {
            val query = item.requestMetadata.searchQuery?.takeIf { it.isNotBlank() }
            if (query != null) {
                val match = core.carLibrary.search(query, limit = 5).firstOrNull { it.playable }
                if (match != null) out += match.toMediaItem()
                continue
            }
            val node = CarNodeId.parse(item.mediaId)
            val resolved = if (node != null) core.carLibrary.item(node)?.toMediaItem() else null
            out += resolved ?: item
        }
        out
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val first = mediaItems.firstOrNull()
        val query = first?.requestMetadata?.searchQuery?.takeIf { it.isNotBlank() }
        when {
            query != null -> {
                val results = core.carLibrary.search(query, limit = 10)
                val best = results.firstOrNull { it.playable } ?: results.firstOrNull()
                if (best != null) core.carLibrary.play(best.id)
            }
            first != null && first.mediaId.isNotEmpty() -> {
                val node = CarNodeId.parse(first.mediaId) ?: CarNodeId.Song(first.mediaId)
                core.carLibrary.play(node)
            }
            core.nowPlaying.value.queue.isEmpty() -> {
                core.carLibrary.play(CarNodeId.ShuffleAll)
            }
        }
        currentQueueResult(mediaItems, startIndex, startPositionMs)
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val n = core.nowPlaying.value
        if (n.queue.isNotEmpty()) {
            return@future MediaSession.MediaItemsWithStartPosition(
                n.queue.map { it.toMediaItem() },
                n.index.coerceIn(n.queue.indices),
                n.positionMs,
            )
        }
        val recent = core.carLibrary.recentItem()
        if (recent != null && isForPlayback) core.carLibrary.play(recent.id)
        val fallback = listOfNotNull(recent?.toMediaItem())
        currentQueueResult(fallback, 0, C.TIME_UNSET)
    }

    private fun currentQueueResult(
        fallback: List<MediaItem>,
        fallbackIndex: Int,
        fallbackPositionMs: Long,
    ): MediaSession.MediaItemsWithStartPosition {
        val localQueue = core.player.queueFlow.value
        val n = core.nowPlaying.value
        val queue = if (n.remote != null) n.queue else localQueue.ifEmpty { n.queue }
        if (queue.isEmpty()) {
            return MediaSession.MediaItemsWithStartPosition(fallback, fallbackIndex.coerceAtLeast(0), fallbackPositionMs)
        }
        val idx = (if (n.remote != null) n.index else core.player.state.value.index).coerceIn(queue.indices)
        return MediaSession.MediaItemsWithStartPosition(queue.map { it.toMediaItem() }, idx, C.TIME_UNSET)
    }

    private fun recentRootItem(): MediaItem = MediaItem.Builder()
        .setMediaId(RECENT_ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("Recent")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    private fun suggestedRootItem(): MediaItem = MediaItem.Builder()
        .setMediaId(SUGGESTED_ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("For you")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    private fun CarItem.toMediaItem(): MediaItem {
        val styleValue = if (style == CarDisplayStyle.GRID) {
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        } else {
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        }
        val extras = Bundle().apply {
            if (browsable) {
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, styleValue)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            groupTitle?.let { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
        }
        val artworkUri = CarCoverUri.uri(coverArt, coverAuthority)
            ?: if (id == CarNodeId.ShuffleAll) CarCoverUri.uri("car-icon:shuffle", coverAuthority) else iconUriFor(id)
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIsBrowsable(browsable)
            .setIsPlayable(playable)
            .setMediaType(mediaTypeInt())
            .setExtras(extras)
            .apply {
                artworkUri?.let { setArtworkUri(it) }
                song?.let { s ->
                    setArtist(s.artist)
                    setAlbumTitle(s.album)
                    if (s.duration > 0) setDurationMs(s.duration * 1000L)
                }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(id.encode())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun iconUriFor(node: CarNodeId): Uri? {
        val name = when (node) {
            CarNodeId.HomeTab -> "ic_car_home"
            CarNodeId.Playlists, CarNodeId.DownloadedPlaylists -> "ic_car_playlists"
            CarNodeId.LibraryTab -> "ic_car_library"
            CarNodeId.DownloadsTab, CarNodeId.CachedSongs -> "ic_car_downloads"
            CarNodeId.Albums, CarNodeId.DownloadedAlbums -> "ic_car_albums"
            CarNodeId.Artists -> "ic_car_artists"
            CarNodeId.ShuffleAll -> "ic_car_shuffle"
            is CarNodeId.PlayCollection -> if (node.shuffle) "ic_car_shuffle" else "ic_car_play"
            else -> return null
        }
        return Uri.Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(packageName)
            .appendPath("drawable")
            .appendPath(name)
            .build()
    }

    private fun CarItem.mediaTypeInt(): Int = when (mediaType) {
        CarMediaType.MUSIC -> MediaMetadata.MEDIA_TYPE_MUSIC
        CarMediaType.ALBUM -> MediaMetadata.MEDIA_TYPE_ALBUM
        CarMediaType.ARTIST -> MediaMetadata.MEDIA_TYPE_ARTIST
        CarMediaType.PLAYLIST -> MediaMetadata.MEDIA_TYPE_PLAYLIST
        CarMediaType.FOLDER -> when (id) {
            CarNodeId.Albums, CarNodeId.DownloadedAlbums -> MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
            CarNodeId.Playlists, CarNodeId.DownloadedPlaylists -> MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
            CarNodeId.Artists -> MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS
            else -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
        }
    }

    private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(CarCoverUri.uri(coverArt, coverAuthority))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build(),
        )
        .build()

    private fun cacheSearch(key: String, results: List<CarItem>) {
        if (searchCache.size >= MAX_SEARCH_CACHE) {
            val oldest = searchCache.keys.firstOrNull()
            if (oldest != null) searchCache.remove(oldest)
        }
        searchCache[key] = results
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        scope.launch {
            try {
                result.set(block())
            } catch (e: Throwable) {
                result.setException(e)
            }
        }
        return result
    }

    companion object {
        val SHUFFLE = SessionCommand("groove.shuffle", Bundle.EMPTY)
        val REPEAT = SessionCommand("groove.repeat", Bundle.EMPTY)
        val STAR = SessionCommand("groove.star", Bundle.EMPTY)
        val LYRICS = SessionCommand("groove.lyrics", Bundle.EMPTY)
        val RADIO = SessionCommand("groove.radio", Bundle.EMPTY)
        const val RECENT_ROOT_ID = "recent"
        const val SUGGESTED_ROOT_ID = "suggested"
        const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
        private const val EXTRA_CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        // Allow Android Auto's A-Z jump bar to see the entire artist and album list in one page-0 call.
        private const val MAX_PAGE_SIZE = 5_000
        private const val MAX_SEARCH_RESULTS = 50
        private const val MAX_SEARCH_CACHE = 10
    }
}
