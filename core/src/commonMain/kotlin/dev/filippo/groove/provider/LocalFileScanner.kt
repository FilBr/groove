package dev.filippo.groove.provider

data class ScannedAudioFile(
    val relativePath: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val suffix: String,
    val headerBytes: ByteArray,
    val coverRelativePath: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScannedAudioFile) return false
        return relativePath == other.relativePath &&
            absolutePath == other.absolutePath &&
            sizeBytes == other.sizeBytes &&
            suffix == other.suffix &&
            headerBytes.contentEquals(other.headerBytes) &&
            coverRelativePath == other.coverRelativePath
    }

    override fun hashCode(): Int {
        var result = relativePath.hashCode()
        result = 31 * result + absolutePath.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + suffix.hashCode()
        result = 31 * result + headerBytes.contentHashCode()
        result = 31 * result + (coverRelativePath?.hashCode() ?: 0)
        return result
    }
}

expect fun scanLocalAudioFolder(rootPath: String): List<ScannedAudioFile>

internal expect fun checkLocalAudioFolder(rootPath: String): String?

internal expect fun scanLocalPlaylists(rootPath: String): List<DiscoveredPlaylistFile>
