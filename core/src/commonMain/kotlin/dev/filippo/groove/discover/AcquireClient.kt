package dev.filippo.groove.discover

/** Supported discovery & acquisition backends. */
enum class AcquireBackend(val id: String, val displayName: String, val queueLabel: String) {
    SOULSYNC("soulsync", "SoulSync", "wishlist"),
    AURRAL("aurral", "Aurral", "download queue");

    companion object {
        fun fromId(id: String?): AcquireBackend? = entries.firstOrNull { it.id == id?.lowercase() }
    }
}

/** [url] is the public address; [localUrl] is used instead on the home Wi-Fi when it answers. */
data class AurralSettings(val url: String, val apiKey: String, val localUrl: String = "") {
    val configured: Boolean get() = url.isNotBlank() && apiKey.isNotBlank()
}

class AurralException(message: String) : Exception(message)

/** Discovery shelves, mixes and playlists backed by SoulSync or Aurral. */
interface DiscoveryClient {
    /** The last loaded page, if any, without asking the server. */
    val cachedPage: DiscoverPage?

    /** All sections, kept for ten minutes unless [refresh]. */
    @Throws(Exception::class)
    suspend fun page(refresh: Boolean): DiscoverPage

    /** Loads the last saved page from disk, so the first visit shows it at once. */
    suspend fun loadSaved()

    /** A mix's songs; owned ones say so, missing ones can be requested. */
    @Throws(Exception::class)
    suspend fun mix(key: String): DiscoverMixDetail

    /** An editorial or browse playlist's songs. */
    @Throws(Exception::class)
    suspend fun playlist(playlist: DiscoverPlaylist): DiscoverPlaylistDetail

    /** Requests missing songs from discovery mixes, groups or playlists. */
    @Throws(Exception::class)
    suspend fun request(tracks: List<DiscoverTrack>): Int

    /** Absolute URL for server-relative images. */
    fun url(path: String): String

    /** Auth headers needed to load [url], or empty for third-party URLs. */
    fun imageHeaders(url: String): Map<String, String>

    /** Navidrome cover id for an image served from the library, if applicable. */
    fun coverArtOf(url: String): String?

    /** Address-independent cache key for images served by this backend. */
    fun imageKey(url: String): String
}

/** Shared client contract for music discovery and acquisition (SoulSync or Aurral). */
interface AcquireClient {
    val backend: AcquireBackend
    val baseUrl: String
    val discovery: DiscoveryClient

    /** Checks the URL and key; returns the server version when reported. */
    @Throws(Exception::class)
    suspend fun check(): String

    @Throws(Exception::class)
    suspend fun search(query: String): RemoteSearch

    /** The metadata-source artist for a library artist name, if found. */
    @Throws(Exception::class)
    suspend fun findArtist(name: String): RemoteArtist?

    /** Albums, EPs and singles, newest first. */
    @Throws(Exception::class)
    suspend fun discography(artistId: String, artistName: String): List<RemoteAlbum>

    /** Finds the remote album matching a library album, falling back from search to artist discography. */
    @Throws(Exception::class)
    suspend fun findAlbum(artist: String, title: String): RemoteAlbum? {
        fun pick(albums: List<RemoteAlbum>): RemoteAlbum? {
            val byArtist = albums.filter { Names.sameArtist(it.artist, artist) }
            return byArtist.firstOrNull { it.title.equals(title, ignoreCase = true) }
                ?: byArtist.firstOrNull { Names.same(it.title, title) }
        }
        runCatching { pick(search("$artist $title").albums) }.getOrNull()?.let { return it }
        runCatching { pick(search(title).albums) }.getOrNull()?.let { return it }
        val remoteArtist = runCatching { findArtist(artist) }.getOrNull() ?: return null
        val releases = runCatching { discography(remoteArtist.id, remoteArtist.name) }.getOrNull().orEmpty()
        return releases.firstOrNull { it.title.equals(title, ignoreCase = true) }
            ?: releases.firstOrNull { Names.same(it.title, title) }
    }

    @Throws(Exception::class)
    suspend fun album(album: RemoteAlbum): RemoteAlbumDetail

    @Throws(Exception::class)
    suspend fun albumById(id: String, title: String, artist: String): RemoteAlbumDetail

    /** Requests the given tracks of an album (or the full album when [trackIds] is empty). */
    @Throws(Exception::class)
    suspend fun request(album: RemoteAlbum, trackIds: List<String>): Int

    /** Requests a single track (e.g. from search results). */
    @Throws(Exception::class)
    suspend fun requestTrack(track: RemoteTrack): Int

    /** Requests multiple full albums. */
    @Throws(Exception::class)
    suspend fun requestAlbums(albums: List<RemoteAlbum>): Int

    @Throws(Exception::class)
    suspend fun wishlist(): List<WishlistEntry>

    @Throws(Exception::class)
    suspend fun downloads(): List<DownloadEntry>

    /** Fetches current wishlist/queue and downloads snapshot. */
    @Throws(Exception::class)
    suspend fun state(): SoulSyncState {
        val list = wishlist()
        val dl = runCatching { downloads() }.getOrDefault(emptyList())
        return SoulSyncState(list, dl)
    }

    @Throws(Exception::class)
    suspend fun removeTrack(wishlistId: String)

    @Throws(Exception::class)
    suspend fun removeAlbum(album: RemoteAlbum)
}
