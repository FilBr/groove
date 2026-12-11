package dev.filippo.groove.provider

import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.value
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.stringWithContentsOfFile

@OptIn(ExperimentalForeignApi::class)
actual fun scanLocalAudioFolder(rootPath: String): List<ScannedAudioFile> {
    val root = normalizeLocalPath(rootPath)
    if (checkLocalAudioFolder(root) != null) return emptyList()
    val fm = NSFileManager.defaultManager
    val enumerator = fm.enumeratorAtPath(root) ?: return emptyList()

    val coverByDir = mutableMapOf<String, Pair<Int, String>>()
    val pendingAudio = mutableListOf<Triple<String, String, String>>()

    while (true) {
        val rawRel = enumerator.nextObject() as? String ?: break
        val relPath = rawRel.replace('\\', '/').trimStart('/')
        val segments = relPath.split('/')
        if (segments.size > LOCAL_SCAN_MAX_DEPTH + 1 || segments.any { it.startsWith(".") }) {
            enumerator.skipDescendants()
            continue
        }
        val absPath = joinLocalPath(root, relPath)
        val isDir = memScoped {
            val dirFlag = alloc<BooleanVar>()
            val exists = fm.fileExistsAtPath(absPath, isDirectory = dirFlag.ptr)
            exists && dirFlag.value
        }
        if (isDir) continue
        if (!fm.isReadableFileAtPath(absPath)) continue

        val fileName = segments.last()
        val parentDir = relPath.substringBeforeLast('/', "")
        val prio = AudioTagReader.coverPriority(fileName)
        if (prio >= 0) {
            val existing = coverByDir[parentDir]
            if (existing == null || prio < existing.first) {
                coverByDir[parentDir] = prio to relPath
            }
            continue
        }
        if (AudioTagReader.isAudioFile(fileName)) {
            pendingAudio += Triple(relPath, absPath, parentDir)
        }
    }

    return pendingAudio.sortedBy { it.first.lowercase() }.map { (relPath, absPath, parentDir) ->
        val size = fileSize(fm, absPath)
        val header = readHeaderBytes(absPath)
        ScannedAudioFile(
            relativePath = relPath,
            absolutePath = absPath,
            sizeBytes = size,
            suffix = AudioTagReader.extensionOf(relPath.substringAfterLast('/')),
            headerBytes = header,
            coverRelativePath = coverByDir[parentDir]?.second,
        )
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun checkLocalAudioFolder(rootPath: String): String? {
    val normalized = normalizeLocalPath(rootPath)
    if (normalized.isEmpty()) return "Folder path is empty"
    val fm = NSFileManager.defaultManager
    return memScoped {
        val isDir = alloc<BooleanVar>()
        val exists = fm.fileExistsAtPath(normalized, isDirectory = isDir.ptr)
        when {
            !exists -> "Folder does not exist: $normalized"
            !isDir.value -> "Path is not a folder: $normalized"
            !fm.isReadableFileAtPath(normalized) -> "Folder is not readable: $normalized"
            else -> null
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun scanLocalPlaylists(rootPath: String): List<DiscoveredPlaylistFile> {
    val root = normalizeLocalPath(rootPath)
    if (checkLocalAudioFolder(root) != null) return emptyList()
    val fm = NSFileManager.defaultManager
    val enumerator = fm.enumeratorAtPath(root) ?: return emptyList()

    val playlists = mutableListOf<DiscoveredPlaylistFile>()
    while (true) {
        val rawRel = enumerator.nextObject() as? String ?: break
        val relPath = rawRel.replace('\\', '/').trimStart('/')
        val segments = relPath.split('/')
        if (segments.size > LOCAL_SCAN_MAX_DEPTH + 1 || segments.any { it.startsWith(".") }) {
            enumerator.skipDescendants()
            continue
        }
        val fileName = segments.last()
        if (!AudioTagReader.isPlaylistFile(fileName)) continue
        val absPath = joinLocalPath(root, relPath)
        if (!fm.isReadableFileAtPath(absPath) || fileSize(fm, absPath) > LOCAL_MAX_PLAYLIST_BYTES) continue
        val content = NSString.stringWithContentsOfFile(absPath, encoding = NSUTF8StringEncoding, error = null) ?: continue
        playlists += DiscoveredPlaylistFile(
            relativePath = relPath,
            name = fileName.substringBeforeLast('.'),
            content = content,
        )
    }
    return playlists.sortedBy { it.relativePath.lowercase() }
}

@OptIn(ExperimentalForeignApi::class)
private fun fileSize(fm: NSFileManager, absPath: String): Long {
    val attrs = fm.attributesOfItemAtPath(absPath, error = null) ?: return 0L
    return (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
}

@OptIn(ExperimentalForeignApi::class)
private fun readHeaderBytes(absPath: String): ByteArray {
    val handle = NSFileHandle.fileHandleForReadingAtPath(absPath) ?: return ByteArray(0)
    return try {
        val data = handle.readDataUpToLength(AudioTagReader.HEADER_READ_BYTES.toULong(), error = null) ?: return ByteArray(0)
        val len = data.length.toInt()
        if (len <= 0) ByteArray(0) else data.bytes?.readBytes(len) ?: ByteArray(0)
    } finally {
        handle.closeAndReturnError(null)
    }
}
