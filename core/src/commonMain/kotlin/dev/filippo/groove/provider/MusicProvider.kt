package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song

interface MusicProvider {
    val config: ServerConfig
    val capabilities: ProviderCapabilities
    val baseUrl: String
    fun authHeaders(): Map<String, String>

    suspend fun ping()
    suspend fun serverVersion(): String?
    suspend fun syncSnapshot(
        cursor: String? = null,
        onProgress: (SyncProgress) -> Unit = {},
    ): LibrarySnapshot

    fun streamUrl(remoteSongId: String, maxBitRate: Int = 0, format: String? = null): String
    fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String = "mp3", maxBitRate: Int = 320): String?
    fun downloadUrl(remoteSongId: String): String
    fun coverUrl(remoteCoverId: String?, size: Int = 300): String?

    suspend fun lyrics(song: Song): Lyrics?
    suspend fun setStarred(remoteId: String, starred: Boolean)
    suspend fun setRating(remoteId: String, rating: Int)
    suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long? = null)
    suspend fun similarSongs(remoteSongId: String, count: Int): List<Song>
    suspend fun artistInfo(remoteArtistId: String): ArtistInfo
    suspend fun topSongs(artistName: String, count: Int): List<Song>

    suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String
    suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>)
    suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>)
    suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>)
    suspend fun deletePlaylist(remotePlaylistId: String)
}
