package dev.filippo.groove.provider

import java.io.File
import java.io.FileInputStream

actual fun scanLocalAudioFolder(rootPath: String): List<ScannedAudioFile> {
    val root = File(normalizeLocalPath(rootPath))
    if (!root.exists() || !root.isDirectory || !root.canRead()) return emptyList()

    val results = mutableListOf<ScannedAudioFile>()
    fun walk(dir: File, relDir: String, depth: Int) {
        if (depth > LOCAL_SCAN_MAX_DEPTH) return
        val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return

        var bestCoverPrio = Int.MAX_VALUE
        var bestCoverRel: String? = null
        val subDirs = mutableListOf<File>()
        val audioFiles = mutableListOf<File>()

        for (child in children) {
            if (child.name.startsWith(".")) continue
            if (child.isDirectory) {
                subDirs += child
                continue
            }
            if (!child.isFile || !child.canRead()) continue
            val prio = AudioTagReader.coverPriority(child.name)
            if (prio in 0 until bestCoverPrio) {
                bestCoverPrio = prio
                bestCoverRel = if (relDir.isEmpty()) child.name else "$relDir/${child.name}"
                continue
            }
            if (AudioTagReader.isAudioFile(child.name)) {
                audioFiles += child
            }
        }

        for (file in audioFiles) {
            val relPath = if (relDir.isEmpty()) file.name else "$relDir/${file.name}"
            val header = readHeaderBytes(file)
            results += ScannedAudioFile(
                relativePath = relPath,
                absolutePath = file.absolutePath,
                sizeBytes = file.length(),
                suffix = AudioTagReader.extensionOf(file.name),
                headerBytes = header,
                coverRelativePath = bestCoverRel,
            )
        }

        for (sub in subDirs) {
            val subRel = if (relDir.isEmpty()) sub.name else "$relDir/${sub.name}"
            walk(sub, subRel, depth + 1)
        }
    }

    walk(root, "", 0)
    return results
}

internal actual fun checkLocalAudioFolder(rootPath: String): String? {
    val normalized = normalizeLocalPath(rootPath)
    if (normalized.isEmpty()) return "Folder path is empty"
    val dir = File(normalized)
    if (!dir.exists()) return "Folder does not exist: $normalized"
    if (!dir.isDirectory) return "Path is not a folder: $normalized"
    if (!dir.canRead()) return "Folder is not readable: $normalized"
    return null
}

internal actual fun scanLocalPlaylists(rootPath: String): List<DiscoveredPlaylistFile> {
    val root = File(normalizeLocalPath(rootPath))
    if (!root.exists() || !root.isDirectory || !root.canRead()) return emptyList()

    val playlists = mutableListOf<DiscoveredPlaylistFile>()
    fun walk(dir: File, relDir: String, depth: Int) {
        if (depth > LOCAL_SCAN_MAX_DEPTH) return
        val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
        for (child in children) {
            if (child.name.startsWith(".")) continue
            val relPath = if (relDir.isEmpty()) child.name else "$relDir/${child.name}"
            if (child.isDirectory) {
                walk(child, relPath, depth + 1)
            } else if (child.isFile && child.canRead() && AudioTagReader.isPlaylistFile(child.name) && child.length() <= LOCAL_MAX_PLAYLIST_BYTES) {
                val content = runCatching { child.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                playlists += DiscoveredPlaylistFile(
                    relativePath = relPath,
                    name = child.nameWithoutExtension,
                    content = content,
                )
            }
        }
    }

    walk(root, "", 0)
    return playlists
}

private fun readHeaderBytes(file: File): ByteArray = runCatching {
    val maxBytes = minOf(file.length(), AudioTagReader.HEADER_READ_BYTES.toLong()).toInt()
    if (maxBytes <= 0) return@runCatching ByteArray(0)
    val buffer = ByteArray(maxBytes)
    var total = 0
    FileInputStream(file).use { input ->
        while (total < maxBytes) {
            val n = input.read(buffer, total, maxBytes - total)
            if (n <= 0) break
            total += n
        }
    }
    if (total == maxBytes) buffer else buffer.copyOf(total)
}.getOrDefault(ByteArray(0))
