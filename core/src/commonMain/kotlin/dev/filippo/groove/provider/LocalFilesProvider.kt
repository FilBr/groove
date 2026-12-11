package dev.filippo.groove.provider

import dev.filippo.groove.downloads.fileUri
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalFilesProvider(
    override val config: ServerConfig,
) : MusicProvider {
    val rootPath: String = normalizeLocalPath(config.url)

    override val capabilities: ProviderCapabilities = CAPABILITIES

    override val baseUrl: String = if (rootPath.isEmpty()) "" else fileUri(rootPath)

    override fun authHeaders(): Map<String, String> = emptyMap()

    override suspend fun ping() = withContext(Dispatchers.Default) {
        val err = checkLocalAudioFolder(rootPath)
        if (err != null) throw IllegalStateException(err)
    }

    override suspend fun serverVersion(): String {
        ping()
        return "Local folder"
    }

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot = withContext(Dispatchers.Default) {
        val err = checkLocalAudioFolder(rootPath)
        if (err != null) throw IllegalStateException(err)

        onProgress(SyncProgress(0, 0))
        val scanned = scanLocalAudioFolder(rootPath)
        val playlists = scanLocalPlaylists(rootPath)

        val total = scanned.size
        onProgress(SyncProgress(0, total))

        val discovered = scanned.mapIndexed { idx, file ->
            val fallback = AudioTagReader.parsePathMetadata(file.relativePath)
            val tags = AudioTagReader.parseTags(file.headerBytes, file.sizeBytes.takeIf { it > 0L })
            val merged = AudioTagReader.merge(tags, fallback)
            if ((idx + 1) % 25 == 0 || idx + 1 == total) {
                onProgress(SyncProgress(idx + 1, total))
            }
            DiscoveredAudioFile(
                relativePath = file.relativePath,
                metadata = merged,
                sizeBytes = file.sizeBytes,
                suffix = file.suffix,
                coverRelativePath = file.coverRelativePath,
            )
        }

        buildLibrarySnapshotFromFiles(discovered, playlists)
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String =
        fileUri(joinLocalPath(rootPath, remoteSongId))

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String? = null

    override fun downloadUrl(remoteSongId: String): String =
        fileUri(joinLocalPath(rootPath, remoteSongId))

    override fun coverUrl(remoteCoverId: String?, size: Int): String? =
        remoteCoverId?.takeIf { it.isNotBlank() }?.let { fileUri(joinLocalPath(rootPath, it)) }

    override suspend fun lyrics(song: Song): Lyrics? = null
    override suspend fun setStarred(remoteId: String, starred: Boolean) = Unit
    override suspend fun setRating(remoteId: String, rating: Int) = Unit
    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) = Unit
    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> = emptyList()
    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo = ArtistInfo()
    override suspend fun topSongs(artistName: String, count: Int): List<Song> = emptyList()

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String =
        throw UnsupportedOperationException("Local folder playlists are read-only")

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) =
        throw UnsupportedOperationException("Local folder playlists are read-only")

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) =
        throw UnsupportedOperationException("Local folder playlists are read-only")

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) =
        throw UnsupportedOperationException("Local folder playlists are read-only")

    override suspend fun deletePlaylist(remotePlaylistId: String) =
        throw UnsupportedOperationException("Local folder playlists are read-only")

    companion object {
        val CAPABILITIES = ProviderCapabilities()

        fun factory(): ProviderFactory =
            ProviderFactory { config, _ -> LocalFilesProvider(config) }
    }
}

internal const val LOCAL_SCAN_MAX_DEPTH = 16
internal const val LOCAL_MAX_PLAYLIST_BYTES = 512 * 1024L

internal fun normalizeLocalPath(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val decoded = if (trimmed.startsWith("file://", ignoreCase = true)) {
        val rest = trimmed.substring(7).removePrefix("localhost")
        val unescaped = WebDavProvider.percentDecode(rest)
        // Strip leading slash on Windows file URIs like file:///C:/Music.
        if (unescaped.length >= 3 && unescaped[0] == '/' && unescaped[1].isLetter() && unescaped[2] == ':') {
            unescaped.substring(1)
        } else {
            unescaped
        }
    } else {
        trimmed
    }
    if (decoded == "/" || decoded == "\\") return decoded
    val stripped = decoded.trimEnd('/', '\\')
    return if (stripped.length == 2 && stripped[0].isLetter() && stripped[1] == ':') "$stripped/" else stripped
}

internal fun joinLocalPath(rootPath: String, relativePath: String): String {
    val cleanRoot = normalizeLocalPath(rootPath).trimEnd('/', '\\')
    val cleanRel = relativePath.replace('\\', '/').trimStart('/')
    return if (cleanRoot.isEmpty()) "/$cleanRel" else "$cleanRoot/$cleanRel"
}
