package dev.filippo.groove.car

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.discover.DiscoverMix
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CarDisplayStyle { LIST, GRID }

enum class CarMediaType { FOLDER, MUSIC, ALBUM, ARTIST, PLAYLIST }

enum class CarShelf { RECENTLY_PLAYED, RECENTLY_ADDED, MOST_PLAYED, DISCOVER_MIXES }

/** Lossless identifier for every node in the car browse tree (Android Auto and CarPlay). */
sealed interface CarNodeId {
    fun encode(): String

    data object Root : CarNodeId {
        override fun encode() = "root"
    }

    data object HomeTab : CarNodeId {
        override fun encode() = "tab:home"
    }

    data object LibraryTab : CarNodeId {
        override fun encode() = "tab:library"
    }

    data object DownloadsTab : CarNodeId {
        override fun encode() = "tab:downloads"
    }

    data class Shelf(val kind: CarShelf) : CarNodeId {
        override fun encode() = "shelf:${kind.name}"
    }

    data object Playlists : CarNodeId {
        override fun encode() = "lib:playlists"
    }

    data object Albums : CarNodeId {
        override fun encode() = "lib:albums"
    }

    data object Artists : CarNodeId {
        override fun encode() = "lib:artists"
    }

    data object DownloadedAlbums : CarNodeId {
        override fun encode() = "dl:albums"
    }

    data object DownloadedPlaylists : CarNodeId {
        override fun encode() = "dl:playlists"
    }

    data object CachedSongs : CarNodeId {
        override fun encode() = "dl:cached"
    }

    data class Album(val id: String) : CarNodeId {
        override fun encode() = "album:${encodePart(id)}"
    }

    data class Playlist(val id: String) : CarNodeId {
        override fun encode() = "playlist:${encodePart(id)}"
    }

    data class Artist(val id: String) : CarNodeId {
        override fun encode() = "artist:${encodePart(id)}"
    }

    data class DiscoverMix(val key: String) : CarNodeId {
        override fun encode() = "mix:${encodePart(key)}"
    }

    data class Song(val id: String, val parentId: String? = null) : CarNodeId {
        override fun encode() = if (parentId == null) {
            "song:${encodePart(id)}"
        } else {
            "song:${encodePart(id)}:${encodePart(parentId)}"
        }
    }

    data object ShuffleAll : CarNodeId {
        override fun encode() = "action:shuffle_all"
    }

    data class PlayCollection(val target: String, val shuffle: Boolean = false) : CarNodeId {
        override fun encode() = "play:${if (shuffle) "1" else "0"}:${encodePart(target)}"
    }

    companion object {
        fun parse(raw: String): CarNodeId? {
            if (raw.isEmpty()) return null
            val parts = raw.split(':')
            return when (parts[0]) {
                "root" -> if (parts.size == 1) Root else null
                "tab" -> if (parts.size != 2) null else when (parts[1]) {
                    "home" -> HomeTab
                    "library" -> LibraryTab
                    "downloads" -> DownloadsTab
                    else -> null
                }
                "shelf" -> if (parts.size != 2) null else CarShelf.entries.firstOrNull { it.name == parts[1] }?.let(::Shelf)
                "lib" -> if (parts.size != 2) null else when (parts[1]) {
                    "playlists" -> Playlists
                    "albums" -> Albums
                    "artists" -> Artists
                    else -> null
                }
                "dl" -> if (parts.size != 2) null else when (parts[1]) {
                    "albums" -> DownloadedAlbums
                    "playlists" -> DownloadedPlaylists
                    "cached" -> CachedSongs
                    else -> null
                }
                "action" -> if (parts.size == 2 && parts[1] == "shuffle_all") ShuffleAll else null
                "play" -> if (parts.size == 3 && (parts[1] == "0" || parts[1] == "1")) {
                    decodePart(parts[2])?.let { PlayCollection(it, shuffle = parts[1] == "1") }
                } else {
                    null
                }
                "album" -> if (parts.size == 2) decodePart(parts[1])?.let(::Album) else null
                "playlist" -> if (parts.size == 2) decodePart(parts[1])?.let(::Playlist) else null
                "artist" -> if (parts.size == 2) decodePart(parts[1])?.let(::Artist) else null
                "mix" -> if (parts.size == 2) decodePart(parts[1])?.let(::DiscoverMix) else null
                "song" -> when (parts.size) {
                    2 -> decodePart(parts[1])?.let { Song(it, null) }
                    3 -> {
                        val id = decodePart(parts[1]) ?: return null
                        val parent = decodePart(parts[2]) ?: return null
                        Song(id, parent)
                    }
                    else -> null
                }
                else -> null
            }
        }

        private fun encodePart(value: String): String {
            val bytes = value.encodeToByteArray()
            val out = StringBuilder(bytes.size)
            for (b in bytes) {
                val u = b.toInt() and 0xFF
                val c = u.toChar()
                if (u < 128 && (c.isLetterOrDigit() || c == '-' || c == '.' || c == '_' || c == '~')) {
                    out.append(c)
                } else {
                    out.append('%')
                    out.append(HEX[u ushr 4])
                    out.append(HEX[u and 0x0F])
                }
            }
            return out.toString()
        }

        private fun decodePart(encoded: String): String? {
            val out = ByteArray(encoded.length)
            var len = 0
            var i = 0
            while (i < encoded.length) {
                val c = encoded[i]
                if (c == '%') {
                    if (i + 2 >= encoded.length) return null
                    val hi = hexDigit(encoded[i + 1])
                    val lo = hexDigit(encoded[i + 2])
                    if (hi < 0 || lo < 0) return null
                    out[len++] = ((hi shl 4) or lo).toByte()
                    i += 3
                } else {
                    if (c.code >= 128) return null
                    out[len++] = c.code.toByte()
                    i++
                }
            }
            return out.decodeToString(0, len)
        }

        private fun hexDigit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'A'..'F' -> c - 'A' + 10
            in 'a'..'f' -> c - 'a' + 10
            else -> -1
        }

        private const val HEX = "0123456789ABCDEF"
    }
}

data class CarItem(
    val id: CarNodeId,
    val title: String,
    val subtitle: String? = null,
    val coverArt: String? = null,
    val browsable: Boolean,
    val playable: Boolean,
    val style: CarDisplayStyle = CarDisplayStyle.LIST,
    val mediaType: CarMediaType = CarMediaType.FOLDER,
    val song: Song? = null,
    val groupTitle: String? = null,
    val itemStyle: CarDisplayStyle? = null,
)

/** Shared offline-aware browse, search, and playback model for Android Auto and CarPlay. */
class CarLibrary(private val core: GrooveCore) {
    private val _starredOverrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val starredOverrides: StateFlow<Map<String, Boolean>> = _starredOverrides.asStateFlow()

    // Recently seen songs so tapping a search result avoids an extra getSong round trip.
    private val seenSongs = mutableMapOf<String, Song>()

    private val isOffline: Boolean get() = core.offline.value || core.client.value == null

    fun isStarred(song: Song): Boolean = _starredOverrides.value[song.id] ?: (song.starred != null)

    fun root(): CarItem = CarItem(
        id = CarNodeId.Root,
        title = "Groove",
        subtitle = null,
        coverArt = null,
        browsable = true,
        playable = false,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.FOLDER,
    )

    /** Playable recommendations for Android Auto's Coolwalk "For you" dashboard card. */
    suspend fun suggestedItems(limit: Int = 12): List<CarItem> {
        if (limit <= 0) return emptyList()
        if (isOffline) {
            return buildList {
                if (offlinePlayableSongs().isNotEmpty()) add(shuffleAllItem())
                core.downloads.albums().take(limit).forEach { album ->
                    add(
                        albumItem(album).copy(
                            id = CarNodeId.PlayCollection(CarNodeId.Album(album.id).encode(), shuffle = false),
                            browsable = false,
                            playable = true,
                        ),
                    )
                }
            }.take(limit)
        }
        return coroutineScope {
            val recentDef = async { shelfChildren(CarShelf.RECENTLY_PLAYED, 0, 6) }
            val mixesDef = async { discoverMixes().take(6) }
            val recent = recentDef.await()
            val mixes = mixesDef.await()
            buildList {
                recent.forEach { item ->
                    add(
                        item.copy(
                            id = CarNodeId.PlayCollection(item.id.encode(), shuffle = false),
                            browsable = false,
                            playable = true,
                        ),
                    )
                }
                mixes.forEach { mix ->
                    val item = discoverMixItem(mix)
                    add(
                        item.copy(
                            id = CarNodeId.PlayCollection(item.id.encode(), shuffle = false),
                            browsable = false,
                            playable = true,
                        ),
                    )
                }
                add(shuffleAllItem())
            }.take(limit)
        }
    }
    /** Most relevant item for head-unit auto-resume (current queue track or latest cached/downloaded track). */
    fun recentItem(): CarItem? {
        val song = core.nowPlaying.value.current
            ?: core.downloads.cachedSongs().firstOrNull()
            ?: core.downloads.allSongs().firstOrNull()
            ?: return null
        remember(song)
        return songItem(song, parentId = null)
    }

    suspend fun children(parent: CarNodeId, page: Int = 0, pageSize: Int = 50): List<CarItem> {
        if (page < 0 || pageSize <= 0) return emptyList()
        return when (parent) {
            CarNodeId.Root -> paginate(rootChildren(), page, pageSize)
            CarNodeId.HomeTab -> paginate(homeChildren(), page, pageSize)
            CarNodeId.LibraryTab -> paginate(libraryChildren(), page, pageSize)
            CarNodeId.DownloadsTab -> paginate(downloadsChildren(), page, pageSize)
            is CarNodeId.Shelf -> shelfChildren(parent.kind, page, pageSize)
            CarNodeId.Playlists -> playlistsChildren(page, pageSize)
            CarNodeId.Albums -> albumsChildren(page, pageSize)
            CarNodeId.Artists -> artistsChildren(page, pageSize)
            CarNodeId.DownloadedAlbums -> paginate(core.downloads.albums(), page, pageSize).map(::albumItem)
            CarNodeId.DownloadedPlaylists -> paginate(core.downloads.playlists(), page, pageSize).map(::playlistItem)
            CarNodeId.CachedSongs -> paginate(core.downloads.cachedSongs(), page, pageSize).map { song ->
                remember(song)
                songItem(song, CarNodeId.CachedSongs.encode())
            }
            is CarNodeId.Album -> {
                val parentEncoded = parent.encode()
                val songs = albumSongs(parent.id)
                val all = buildList {
                    if (songs.isNotEmpty()) {
                        add(playCollectionItem(parentEncoded, "Play album", shuffle = false, subtitle = countLabel(songs.size, "song")))
                        add(playCollectionItem(parentEncoded, "Shuffle album", shuffle = true))
                    }
                    songs.forEach { song ->
                        remember(song)
                        add(songItem(song, parentEncoded))
                    }
                }
                paginate(all, page, pageSize)
            }
            is CarNodeId.Playlist -> {
                val parentEncoded = parent.encode()
                val songs = playlistSongs(parent.id)
                val all = buildList {
                    if (songs.isNotEmpty()) {
                        add(playCollectionItem(parentEncoded, "Play playlist", shuffle = false, subtitle = countLabel(songs.size, "song")))
                        add(playCollectionItem(parentEncoded, "Shuffle playlist", shuffle = true))
                    }
                    songs.forEach { song ->
                        remember(song)
                        add(songItem(song, parentEncoded))
                    }
                }
                paginate(all, page, pageSize)
            }
            is CarNodeId.Artist -> {
                val parentEncoded = parent.encode()
                val albums = artistAlbums(parent.id)
                val all = buildList {
                    add(playCollectionItem(parentEncoded, "Play top songs", shuffle = false))
                    add(playCollectionItem(parentEncoded, "Shuffle artist", shuffle = true))
                    albums.forEach { album ->
                        add(
                            albumItem(album).copy(
                                subtitle = album.year?.takeIf { it > 0 }?.toString() ?: album.artist,
                            ),
                        )
                    }
                }
                paginate(all, page, pageSize)
            }
            is CarNodeId.DiscoverMix -> {
                val parentEncoded = parent.encode()
                val songs = discoverMixSongs(parent.key)
                val all = buildList {
                    if (songs.isNotEmpty()) {
                        add(playCollectionItem(parentEncoded, "Play mix", shuffle = false, subtitle = countLabel(songs.size, "song")))
                    }
                    songs.forEach { song ->
                        remember(song)
                        add(songItem(song, parentEncoded))
                    }
                }
                paginate(all, page, pageSize)
            }
            is CarNodeId.Song, CarNodeId.ShuffleAll, is CarNodeId.PlayCollection -> emptyList()
        }
    }

    suspend fun item(id: CarNodeId): CarItem? = when (id) {
        CarNodeId.Root -> root()
        CarNodeId.HomeTab -> tabItem(CarNodeId.HomeTab, "Home", style = CarDisplayStyle.GRID)
        CarNodeId.LibraryTab -> tabItem(CarNodeId.LibraryTab, "Library", style = CarDisplayStyle.LIST)
        CarNodeId.DownloadsTab -> tabItem(CarNodeId.DownloadsTab, "Downloads", style = CarDisplayStyle.GRID)
        is CarNodeId.Shelf -> shelfItem(id.kind)
        CarNodeId.Playlists -> folderItem(CarNodeId.Playlists, "Playlists", style = CarDisplayStyle.LIST)
        CarNodeId.Albums -> folderItem(CarNodeId.Albums, "Albums", style = CarDisplayStyle.GRID)
        CarNodeId.Artists -> folderItem(CarNodeId.Artists, "Artists", style = CarDisplayStyle.LIST)
        CarNodeId.DownloadedAlbums -> folderItem(
            CarNodeId.DownloadedAlbums,
            "Downloaded albums",
            countLabel(core.downloads.albums().size, "album"),
            CarDisplayStyle.GRID,
        )
        CarNodeId.DownloadedPlaylists -> folderItem(
            CarNodeId.DownloadedPlaylists,
            "Downloaded playlists",
            countLabel(core.downloads.playlists().size, "playlist"),
            CarDisplayStyle.LIST,
        )
        CarNodeId.CachedSongs -> folderItem(
            CarNodeId.CachedSongs,
            "Recently cached",
            countLabel(core.downloads.cachedSongs().size, "song"),
            CarDisplayStyle.LIST,
        )
        CarNodeId.ShuffleAll -> shuffleAllItem()
        is CarNodeId.PlayCollection -> playCollectionItem(
            id.target,
            if (id.shuffle) "Shuffle" else "Play all",
            shuffle = id.shuffle,
        )
        is CarNodeId.Album -> resolveAlbum(id.id)?.let(::albumItem)
        is CarNodeId.Playlist -> resolvePlaylist(id.id)?.let(::playlistItem)
        is CarNodeId.Artist -> resolveArtist(id.id)?.let(::artistItem)
        is CarNodeId.DiscoverMix -> resolveDiscoverMix(id.key)
        is CarNodeId.Song -> resolveSong(id.id)?.let { songItem(it, id.parentId) }
    }

    suspend fun search(query: String, limit: Int = 25): List<CarItem> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val client = onlineClient()
        if (client != null) {
            val remote = safeCall { client.search(q) }
            if (remote != null) {
                val playlists = (safeCall { client.playlists() } ?: client.cachedPlaylists().orEmpty())
                    .filter { matchesQuery(q, it.name) }
                remote.song.forEach(::remember)
                return rankResults(
                    query = q,
                    songs = remote.song.map { songItem(it, parentId = null) },
                    albums = remote.album.map(::albumItem),
                    playlists = playlists.map(::playlistItem),
                    artists = remote.artist.map(::artistItem),
                    limit = limit,
                )
            }
        }
        val local = core.downloads.search(q)
        val localPlaylists = core.downloads.playlists().filter { matchesQuery(q, it.name) }
        local.song.forEach(::remember)
        return rankResults(
            query = q,
            songs = local.song.map { songItem(it, parentId = null) },
            albums = local.album.map(::albumItem),
            playlists = localPlaylists.map(::playlistItem),
            artists = local.artist.map(::artistItem),
            limit = limit,
        )
    }

    suspend fun play(id: CarNodeId): Boolean = when (id) {
        CarNodeId.ShuffleAll -> playShuffleAll()
        is CarNodeId.PlayCollection -> playCollection(id.target, id.shuffle)
        is CarNodeId.Album -> playCollection(id.encode(), shuffle = false)
        is CarNodeId.Playlist -> playCollection(id.encode(), shuffle = false)
        is CarNodeId.Artist -> playCollection(id.encode(), shuffle = false)
        is CarNodeId.DiscoverMix -> playCollection(id.encode(), shuffle = false)
        CarNodeId.CachedSongs -> {
            val songs = core.downloads.cachedSongs()
            if (songs.isEmpty()) false else { core.playSongs(songs, 0, shuffle = false); true }
        }
        is CarNodeId.Song -> playSong(id)
        else -> false
    }

    private suspend fun playCollection(targetEncoded: String, shuffle: Boolean): Boolean {
        val songs = when (val target = CarNodeId.parse(targetEncoded)) {
            is CarNodeId.Album -> albumSongs(target.id)
            is CarNodeId.Playlist -> playlistSongs(target.id)
            is CarNodeId.Artist -> artistSongs(target.id)
            is CarNodeId.DiscoverMix -> discoverMixSongs(target.key)
            else -> emptyList()
        }
        if (songs.isEmpty()) return false
        core.playSongs(songs, 0, shuffle = shuffle)
        return true
    }

    suspend fun toggleStarCurrent(): Boolean {
        val song = core.nowPlaying.value.current ?: return false
        val client = onlineClient() ?: return false
        val target = !isStarred(song)
        val ok = safeCall { client.setStarred(song.id, target); true } == true
        if (ok) _starredOverrides.update { it + (song.id to target) }
        return ok
    }

    private fun rootChildren(): List<CarItem> = if (isOffline) {
        listOf(
            tabItem(CarNodeId.DownloadsTab, "Downloads", style = CarDisplayStyle.GRID),
            tabItem(CarNodeId.LibraryTab, "Library", style = CarDisplayStyle.LIST),
        )
    } else {
        listOf(
            tabItem(CarNodeId.HomeTab, "Home", style = CarDisplayStyle.GRID),
            tabItem(CarNodeId.Playlists, "Playlists", style = CarDisplayStyle.LIST),
            tabItem(CarNodeId.LibraryTab, "Library", style = CarDisplayStyle.LIST),
            tabItem(CarNodeId.DownloadsTab, "Downloads", style = CarDisplayStyle.GRID),
        )
    }

    private suspend fun homeChildren(): List<CarItem> {
        if (isOffline) {
            return buildList {
                if (offlinePlayableSongs().isNotEmpty()) {
                    add(shuffleAllItem().copy(groupTitle = "Quick play", itemStyle = CarDisplayStyle.LIST))
                }
                addAll(downloadsChildren())
            }
        }
        return coroutineScope {
            val recentDef = async { shelfChildren(CarShelf.RECENTLY_PLAYED, 0, HOME_SHELF_LIMIT) }
            val newestDef = async { shelfChildren(CarShelf.RECENTLY_ADDED, 0, HOME_SHELF_LIMIT) }
            val frequentDef = async { shelfChildren(CarShelf.MOST_PLAYED, 0, HOME_SHELF_LIMIT) }
            val mixesDef = async { discoverMixes().take(HOME_SHELF_LIMIT) }

            val recent = recentDef.await()
            val newest = newestDef.await()
            val frequent = frequentDef.await()
            val mixes = mixesDef.await()

            buildList {
                if (recent.isNotEmpty()) {
                    recent.forEach { add(it.copy(groupTitle = "Recently played", itemStyle = CarDisplayStyle.GRID)) }
                }
                if (newest.isNotEmpty()) {
                    newest.forEach { add(it.copy(groupTitle = "Recently added", itemStyle = CarDisplayStyle.GRID)) }
                }
                if (mixes.isNotEmpty()) {
                    mixes.forEach { add(discoverMixItem(it).copy(groupTitle = "Daily mixes", itemStyle = CarDisplayStyle.GRID)) }
                }
                if (frequent.isNotEmpty()) {
                    frequent.forEach { add(it.copy(groupTitle = "Most played", itemStyle = CarDisplayStyle.GRID)) }
                }
                add(shuffleAllItem().copy(groupTitle = "Quick play", itemStyle = CarDisplayStyle.LIST))
            }
        }
    }

    private fun libraryChildren(): List<CarItem> = listOf(
        folderItem(CarNodeId.Albums, "Albums", style = CarDisplayStyle.GRID),
        folderItem(CarNodeId.Artists, "Artists", style = CarDisplayStyle.LIST),
        folderItem(CarNodeId.Playlists, "Playlists", style = CarDisplayStyle.LIST),
        shuffleAllItem(),
    )

    private fun downloadsChildren(): List<CarItem> {
        val albums = core.downloads.albums()
        val playlists = core.downloads.playlists()
        val cached = core.downloads.cachedSongs()
        return buildList {
            if (albums.isNotEmpty()) {
                albums.forEach { add(albumItem(it).copy(groupTitle = "Downloaded albums", itemStyle = CarDisplayStyle.GRID)) }
            }
            if (playlists.isNotEmpty()) {
                playlists.forEach { add(playlistItem(it).copy(groupTitle = "Downloaded playlists", itemStyle = CarDisplayStyle.LIST)) }
            }
            if (cached.isNotEmpty()) {
                add(
                    folderItem(
                        CarNodeId.CachedSongs,
                        "Recently cached",
                        countLabel(cached.size, "song"),
                        CarDisplayStyle.LIST,
                    ).copy(groupTitle = "Cached", itemStyle = CarDisplayStyle.LIST),
                )
            }
            if (isEmpty()) {
                add(
                    folderItem(
                        CarNodeId.DownloadedAlbums,
                        "Downloaded albums",
                        "0 albums",
                        CarDisplayStyle.GRID,
                    ),
                )
            }
        }
    }

    private suspend fun shelfChildren(kind: CarShelf, page: Int, pageSize: Int): List<CarItem> {
        if (kind == CarShelf.DISCOVER_MIXES) {
            if (isOffline) return emptyList()
            return paginate(discoverMixes(), page, pageSize).map(::discoverMixItem)
        }
        val type = when (kind) {
            CarShelf.RECENTLY_PLAYED -> "recent"
            CarShelf.RECENTLY_ADDED -> "newest"
            CarShelf.MOST_PLAYED -> "frequent"
            CarShelf.DISCOVER_MIXES -> return emptyList()
        }
        if (!isOffline && core.useUnifiedLibrary()) {
            val unified = core.libraryAlbums(type, core.sourceFilter.value, limit = pageSize, offset = page * pageSize)
            if (unified.isNotEmpty()) return unified.map(::albumItem)
        }
        val client = onlineClient()
        if (client != null) {
            val remote = safeCall { client.albumList(type, size = pageSize, offset = page * pageSize) }
            if (remote != null) return remote.map(::albumItem)
        }
        return paginate(core.downloads.albums(), page, pageSize).map(::albumItem)
    }

    private suspend fun playlistsChildren(page: Int, pageSize: Int): List<CarItem> {
        if (!isOffline && core.useUnifiedLibrary()) {
            val unified = core.libraryPlaylists(core.sourceFilter.value)
            if (unified.isNotEmpty()) return paginate(unified, page, pageSize).map(::playlistItem)
        }
        val client = onlineClient()
        val list = if (client != null) {
            safeCall { client.playlists() } ?: core.downloads.playlists()
        } else {
            core.downloads.playlists()
        }
        return paginate(list, page, pageSize).map(::playlistItem)
    }

    private suspend fun albumsChildren(page: Int, pageSize: Int): List<CarItem> {
        if (!isOffline && core.useUnifiedLibrary()) {
            val unified = core.libraryAlbums("alphabeticalByName", core.sourceFilter.value, limit = pageSize, offset = page * pageSize)
            if (unified.isNotEmpty()) return unified.map(::albumItem)
        }
        val client = onlineClient()
        if (client != null) {
            // Subsonic caps albumList size at 500 per call; loop chunks so Android Auto's A-Z jump bar sees the whole library.
            val all = mutableListOf<Album>()
            var offset = page * pageSize
            while (all.size < pageSize) {
                val chunkSize = minOf(SUBSONIC_ALBUM_CHUNK, pageSize - all.size)
                val chunk = safeCall { client.albumList("alphabeticalByName", size = chunkSize, offset = offset) }
                    ?: if (all.isEmpty()) return paginate(core.downloads.albums(), page, pageSize).map(::albumItem) else break
                if (chunk.isEmpty()) break
                all += chunk
                if (chunk.size < chunkSize) break
                offset += chunk.size
            }
            return all.map(::albumItem)
        }
        return paginate(core.downloads.albums(), page, pageSize).map(::albumItem)
    }

    private suspend fun artistsChildren(page: Int, pageSize: Int): List<CarItem> {
        val list = if (!isOffline && core.useUnifiedLibrary()) {
            core.libraryArtists(core.sourceFilter.value)
                .map { Artist(id = it.id, name = it.name, albumCount = it.albumCount, coverArt = it.coverArt) }
                .ifEmpty { core.downloads.artists() }
        } else {
            val client = onlineClient()
            if (client != null) {
                safeCall { client.artists() } ?: core.downloads.artists()
            } else {
                core.downloads.artists()
            }
        }
        val sorted = list.sortedBy { it.name.trim().lowercase() }
        return paginate(sorted, page, pageSize).map(::artistItem)
    }

    private suspend fun albumSongs(id: String): List<Song> {
        val client = onlineClient()
        if (client != null) {
            val remote = safeCall { client.album(id).song }
            if (remote != null) return remote
        }
        val d = core.downloads.state.value
        return core.downloads.album(id)?.song.orEmpty().filter { d.playable(it.id) }
    }

    private suspend fun playlistSongs(id: String): List<Song> {
        val client = onlineClient()
        if (client != null) {
            val remote = safeCall { client.playlist(id).entry }
            if (remote != null) return remote
        }
        val d = core.downloads.state.value
        return core.downloads.playlist(id)?.entry.orEmpty().filter { d.playable(it.id) }
    }

    private suspend fun artistAlbums(id: String): List<Album> {
        val client = onlineClient()
        if (client != null) {
            val remote = safeCall { client.artist(id).album }
            if (remote != null) return remote
        }
        return core.downloads.artist(id)?.album.orEmpty()
    }

    private suspend fun artistSongs(id: String): List<Song> {
        val client = onlineClient()
        if (client != null) {
            val detail = safeCall { client.artist(id) }
            if (detail != null) {
                val top = safeCall { client.topSongs(detail.name, count = 20) }.orEmpty()
                if (top.isNotEmpty()) return top
                val fromAlbums = detail.album.take(5).flatMap { a -> safeCall { client.album(a.id).song }.orEmpty() }
                if (fromAlbums.isNotEmpty()) return fromAlbums.distinctBy { it.id }
            }
        }
        val d = core.downloads.state.value
        return core.downloads.artist(id)?.album.orEmpty()
            .flatMap { core.downloads.album(it.id)?.song.orEmpty() }
            .distinctBy { it.id }
            .filter { d.playable(it.id) }
    }

    private suspend fun discoverMixes(): List<DiscoverMix> {
        val ss = core.soulSync.value ?: return emptyList()
        if (isOffline || core.soulSyncUnavailable.value) return emptyList()
        val page = ss.discovery.cachedPage ?: safeCall { ss.discovery.page(false) } ?: return emptyList()
        return (page.made + page.fresh + page.picks + page.listenBrainz).distinctBy { it.key }
    }

    private suspend fun discoverMixSongs(key: String): List<Song> {
        val ss = core.soulSync.value ?: return emptyList()
        if (isOffline || core.soulSyncUnavailable.value) return emptyList()
        val detail = safeCall { ss.discovery.mix(key) } ?: return emptyList()
        val matches = safeCall { core.libraryMatches(detail.tracks) }.orEmpty()
        return detail.tracks.mapNotNull { matches[it.id] }.distinctBy { it.id }
    }

    private suspend fun resolveAlbum(id: String): Album? {
        val client = onlineClient()
        if (client != null) {
            safeCall { client.album(id) }?.let { d ->
                return Album(d.id, d.name, d.artist, d.artistId, d.coverArt, d.song.size, d.year)
            }
        }
        return core.downloads.album(id)?.let { d ->
            Album(d.id, d.name, d.artist, d.artistId, d.coverArt, d.song.size, d.year)
        }
    }

    private suspend fun resolvePlaylist(id: String): Playlist? {
        val client = onlineClient()
        if (client != null) {
            safeCall { client.playlist(id) }?.let { d ->
                return Playlist(d.id, d.name, d.entry.size, d.coverArt)
            }
        }
        return core.downloads.playlist(id)?.let { d ->
            Playlist(d.id, d.name, d.entry.size, d.coverArt)
        }
    }

    private suspend fun resolveArtist(id: String): Artist? {
        val client = onlineClient()
        if (client != null) {
            safeCall { client.artist(id) }?.let { d ->
                return Artist(d.id, d.name, d.albumCount, d.coverArt)
            }
        }
        return core.downloads.artist(id)?.let { d ->
            Artist(d.id, d.name, d.albumCount, d.coverArt)
        }
    }

    private suspend fun resolveDiscoverMix(key: String): CarItem? {
        discoverMixes().firstOrNull { it.key == key }?.let { return discoverMixItem(it) }
        val ss = core.soulSync.value ?: return null
        if (isOffline) return null
        return safeCall { ss.discovery.mix(key).mix }?.let(::discoverMixItem)
    }

    private suspend fun resolveSong(id: String): Song? {
        seenSongs[id]?.let { return it }
        core.nowPlaying.value.queue.firstOrNull { it.id == id }?.let { return it }
        core.downloads.allSongs().firstOrNull { it.id == id }?.let { return it }
        core.downloads.cachedSongs().firstOrNull { it.id == id }?.let { return it }
        val client = onlineClient() ?: return null
        return safeCall { client.song(id) }?.also(::remember)
    }

    private suspend fun playShuffleAll(): Boolean {
        val client = onlineClient()
        val songs = if (client != null) {
            safeCall { client.randomSongs(50) }?.takeIf { it.isNotEmpty() } ?: offlinePlayableSongs()
        } else {
            offlinePlayableSongs()
        }
        if (songs.isEmpty()) return false
        core.playSongs(songs, 0, shuffle = true)
        return true
    }

    private suspend fun playSong(node: CarNodeId.Song): Boolean {
        val parent = node.parentId?.let(CarNodeId::parse)
        val context = when (parent) {
            is CarNodeId.Album -> albumSongs(parent.id)
            is CarNodeId.Playlist -> playlistSongs(parent.id)
            is CarNodeId.DiscoverMix -> discoverMixSongs(parent.key)
            CarNodeId.CachedSongs -> core.downloads.cachedSongs()
            else -> emptyList()
        }
        val idx = context.indexOfFirst { it.id == node.id }
        if (idx >= 0) {
            core.playSongs(context, idx, shuffle = false)
            return true
        }
        val song = resolveSong(node.id) ?: return false
        if (isOffline && !core.downloads.state.value.playable(song.id)) return false
        core.playSongs(listOf(song), 0, shuffle = false)
        return true
    }

    private fun offlinePlayableSongs(): List<Song> {
        val d = core.downloads.state.value
        return (core.downloads.allSongs() + core.downloads.cachedSongs())
            .distinctBy { it.id }
            .filter { d.playable(it.id) }
    }

    private fun onlineClient(): SubsonicClient? = if (isOffline) null else core.client.value

    private suspend fun <T> safeCall(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private fun remember(song: Song) {
        if (seenSongs.size > 500) seenSongs.clear()
        seenSongs[song.id] = song
    }

    private fun tabItem(id: CarNodeId, title: String, style: CarDisplayStyle = CarDisplayStyle.LIST) = CarItem(
        id = id,
        title = title,
        subtitle = null,
        coverArt = null,
        browsable = true,
        playable = false,
        style = style,
        mediaType = CarMediaType.FOLDER,
    )

    private fun folderItem(
        id: CarNodeId,
        title: String,
        subtitle: String? = null,
        style: CarDisplayStyle = CarDisplayStyle.LIST,
    ) = CarItem(
        id = id,
        title = title,
        subtitle = subtitle,
        coverArt = null,
        browsable = true,
        playable = false,
        style = style,
        mediaType = CarMediaType.FOLDER,
    )

    private fun shelfItem(kind: CarShelf): CarItem {
        val title = when (kind) {
            CarShelf.RECENTLY_PLAYED -> "Recently played"
            CarShelf.RECENTLY_ADDED -> "Recently added"
            CarShelf.MOST_PLAYED -> "Most played"
            CarShelf.DISCOVER_MIXES -> "Daily mixes"
        }
        return folderItem(CarNodeId.Shelf(kind), title, style = CarDisplayStyle.GRID)
    }

    private fun shuffleAllItem() = CarItem(
        id = CarNodeId.ShuffleAll,
        title = if (isOffline) "Shuffle downloads" else "Shuffle all",
        subtitle = if (isOffline) "Offline songs" else "Random songs from your library",
        coverArt = null,
        browsable = false,
        playable = true,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.MUSIC,
    )

    private fun playCollectionItem(targetEncoded: String, title: String, shuffle: Boolean, subtitle: String? = null) = CarItem(
        id = CarNodeId.PlayCollection(targetEncoded, shuffle),
        title = title,
        subtitle = subtitle,
        coverArt = null,
        browsable = false,
        playable = true,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.MUSIC,
        itemStyle = CarDisplayStyle.LIST,
    )

    // Keep containers browse-only so tapping an artist/album/playlist in Android Auto opens it instead of auto-playing.
    private fun albumItem(album: Album) = CarItem(
        id = CarNodeId.Album(album.id),
        title = album.name,
        subtitle = album.artist,
        coverArt = album.coverArt,
        browsable = true,
        playable = false,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.ALBUM,
    )

    private fun playlistItem(playlist: Playlist) = CarItem(
        id = CarNodeId.Playlist(playlist.id),
        title = playlist.name,
        subtitle = if (playlist.songCount > 0) countLabel(playlist.songCount, "song") else null,
        coverArt = playlist.coverArt,
        browsable = true,
        playable = false,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.PLAYLIST,
    )

    private fun artistItem(artist: Artist) = CarItem(
        id = CarNodeId.Artist(artist.id),
        title = artist.name,
        subtitle = if (artist.albumCount > 0) countLabel(artist.albumCount, "album") else null,
        coverArt = artist.coverArt,
        browsable = true,
        playable = false,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.ARTIST,
    )

    private fun discoverMixItem(mix: DiscoverMix): CarItem {
        val coverArt = when {
            mix.generated -> "car-icon:flow"
            mix.covers.isNotEmpty() -> "car-mix:${mix.key}"
            else -> "car-icon:flow"
        }
        return CarItem(
            id = CarNodeId.DiscoverMix(mix.key),
            title = mix.name,
            subtitle = mix.blurb.ifBlank { null },
            coverArt = coverArt,
            browsable = true,
            playable = false,
            style = CarDisplayStyle.LIST,
            mediaType = CarMediaType.PLAYLIST,
        )
    }

    private fun songItem(song: Song, parentId: String?) = CarItem(
        id = CarNodeId.Song(song.id, parentId),
        title = song.title,
        subtitle = listOfNotNull(song.artist, song.album).joinToString(" · ").ifBlank { null },
        coverArt = song.coverArt,
        browsable = false,
        playable = true,
        style = CarDisplayStyle.LIST,
        mediaType = CarMediaType.MUSIC,
        song = song,
    )

    private fun <T> paginate(list: List<T>, page: Int, pageSize: Int): List<T> {
        val start = page.toLong() * pageSize.toLong()
        if (start >= list.size) return emptyList()
        return list.subList(start.toInt(), minOf(list.size, (start + pageSize).toInt()))
    }

    private fun countLabel(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

    private fun matchesQuery(query: String, vararg fields: String?): Boolean {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        val text = fields.filterNotNull().joinToString(" ").lowercase()
        return words.all { it in text }
    }

    private fun rankResults(
        query: String,
        songs: List<CarItem>,
        albums: List<CarItem>,
        playlists: List<CarItem>,
        artists: List<CarItem>,
        limit: Int,
    ): List<CarItem> {
        val q = query.lowercase()
        fun score(item: CarItem, kindTiebreak: Int): Int {
            val title = item.title.lowercase()
            val match = when {
                title == q -> 0
                title.startsWith(q) -> 1
                q in title -> 2
                else -> 3
            }
            return match * 10 + kindTiebreak
        }
        val combined = buildList {
            songs.forEach { add(it to score(it, 0)) }
            albums.forEach { add(it to score(it, 1)) }
            playlists.forEach { add(it to score(it, 2)) }
            artists.forEach { add(it to score(it, 3)) }
        }
        return combined.sortedBy { it.second }.map { it.first }.take(limit)
    }

    companion object {
        private const val HOME_SHELF_LIMIT = 8
        private const val SUBSONIC_ALBUM_CHUNK = 500
    }
}
