package dev.filippo.groove.provider

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.ServerStatus
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

class OpenSubsonicProvider(
    override val config: ServerConfig,
    val client: SubsonicClient,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
) : MusicProvider {

    constructor(
        http: HttpClient,
        config: ServerConfig,
        auth: ServerAuth,
        cache: ResponseCache? = null,
        baseUrl: String = config.url.trimEnd('/'),
        status: ServerStatus? = null,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        concurrency: Int = DEFAULT_CONCURRENCY,
    ) : this(
        config = config,
        client = SubsonicClient(http, toCredentials(config, auth), cache, baseUrl, status),
        pageSize = pageSize,
        concurrency = concurrency,
    )

    override val capabilities: ProviderCapabilities = CAPABILITIES

    override val baseUrl: String get() = client.baseUrl

    override fun authHeaders(): Map<String, String> = config.headers

    override suspend fun ping() = client.ping()

    override suspend fun serverVersion(): String? = client.serverVersion()

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot = coroutineScope {
        val artists = client.artists()

        val albumsById = linkedMapOf<String, Album>()
        var offset = 0
        while (true) {
            val page = client.albumList("alphabeticalByName", size = pageSize, offset = offset)
            if (page.isEmpty()) break
            for (album in page) if (album.id !in albumsById) albumsById[album.id] = album
            if (page.size < pageSize) break
            offset += page.size
        }
        val albumList = albumsById.values.toList()
        val playlists = client.playlists()

        val total = albumList.size + playlists.size
        onProgress(SyncProgress(0, total))

        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val progressLock = Mutex()
        var fetched = 0

        suspend fun tickProgress() {
            val done = progressLock.withLock { ++fetched }
            onProgress(SyncProgress(done, total))
        }

        val albumDetails = albumList.map { album ->
            async {
                gate.withPermit {
                    val detail = client.album(album.id)
                    tickProgress()
                    album to detail
                }
            }
        }.awaitAll()

        val playlistDetails = playlists.map { playlist ->
            async {
                gate.withPermit {
                    val detail = client.playlist(playlist.id)
                    tickProgress()
                    playlist to detail
                }
            }
        }.awaitAll()

        val songsById = linkedMapOf<String, Song>()
        val enrichedAlbums = albumDetails.map { (album, detail) ->
            for (song in detail.song) if (song.id !in songsById) songsById[song.id] = song
            album.copy(
                artist = album.artist ?: detail.artist,
                artistId = album.artistId ?: detail.artistId,
                coverArt = album.coverArt ?: detail.coverArt,
                year = album.year ?: detail.year,
                songCount = if (detail.song.isNotEmpty()) detail.song.size else album.songCount,
                musicBrainzId = album.musicBrainzId ?: detail.musicBrainzId,
                userRating = album.userRating ?: detail.userRating,
            )
        }

        val playlistSnapshots = playlistDetails.map { (playlist, detail) ->
            for (song in detail.entry) if (song.id !in songsById) songsById[song.id] = song
            PlaylistSnapshot(
                playlist = playlist.copy(
                    coverArt = playlist.coverArt ?: detail.coverArt,
                    songCount = detail.entry.size,
                ),
                songRemoteIds = detail.entry.map { it.id },
            )
        }

        LibrarySnapshot(
            artists = artists,
            albums = enrichedAlbums,
            songs = songsById.values.toList(),
            playlists = playlistSnapshots,
            nextCursor = null,
        )
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String =
        client.streamUrl(remoteSongId, maxBitRate, format)

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String =
        client.streamUrlFrom(remoteSongId, offsetSeconds, format, maxBitRate)

    override fun downloadUrl(remoteSongId: String): String = client.downloadUrl(remoteSongId)

    override fun coverUrl(remoteCoverId: String?, size: Int): String? = client.coverUrl(remoteCoverId, size)

    override suspend fun lyrics(song: Song): Lyrics? {
        val parsed = CanonicalId.parse(song.id)
        val remoteSong = if (parsed != null && parsed.serverId == config.id) song.copy(id = parsed.remoteId) else song
        return client.lyrics(remoteSong)
    }

    override suspend fun setStarred(remoteId: String, starred: Boolean) = client.setStarred(remoteId, starred)

    override suspend fun setRating(remoteId: String, rating: Int) = client.setRating(remoteId, rating)

    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) =
        client.scrobble(remoteSongId, submission, timeMs)

    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> =
        client.similarSongs(remoteSongId, count)

    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo = client.artistInfo(remoteArtistId)

    override suspend fun topSongs(artistName: String, count: Int): List<Song> = client.topSongs(artistName, count)

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String =
        client.makePlaylist(name, songRemoteIds)

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) =
        client.addToPlaylist(remotePlaylistId, songRemoteIds)

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) =
        client.removeFromPlaylist(remotePlaylistId, indices)

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) =
        client.setPlaylistSongs(remotePlaylistId, songRemoteIds)

    override suspend fun deletePlaylist(remotePlaylistId: String) = client.deletePlaylist(remotePlaylistId)

    companion object {
        const val DEFAULT_PAGE_SIZE = 500
        const val DEFAULT_CONCURRENCY = 6

        val CAPABILITIES = ProviderCapabilities(
            ratings = true,
            favourites = true,
            playlistWrite = true,
            lyrics = true,
            similarSongs = true,
            serverPlayQueue = true,
            transcodeOffset = true,
            scrobble = true,
            apiKeyAuth = true,
            localUrl = true,
            sidecar = true,
        )

        fun toCredentials(config: ServerConfig, auth: ServerAuth): Credentials = when (auth) {
            is ServerAuth.SubsonicToken -> Credentials(
                serverUrl = config.url.trimEnd('/'),
                username = config.username,
                token = auth.token,
                salt = auth.salt,
                headers = config.headers,
            )
            is ServerAuth.ApiKey -> Credentials.fromApiKey(
                serverUrl = config.url,
                username = config.username,
                apiKey = auth.key,
                headers = config.headers,
            )
            is ServerAuth.Basic -> Credentials.fromPassword(
                serverUrl = config.url,
                username = auth.username.ifEmpty { config.username },
                password = auth.password,
                headers = config.headers,
            )
            is ServerAuth.AccessToken, ServerAuth.None ->
                throw IllegalArgumentException("Unsupported auth ${auth::class.simpleName} for OpenSubsonic")
        }

        fun factory(http: HttpClient, cache: ResponseCache? = null): ProviderFactory =
            ProviderFactory { config, auth -> OpenSubsonicProvider(http, config, auth, cache) }
    }
}
