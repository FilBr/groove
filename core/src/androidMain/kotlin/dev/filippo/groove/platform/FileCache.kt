package dev.filippo.groove.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** [ResponseCache] in a folder, one file per key. */
class FileCache(private val dir: File) : ResponseCache {
    init { dir.mkdirs() }

    override fun read(key: String): String? = runCatching { File(dir, key).takeIf { it.isFile }?.readText() }.getOrNull()

    override fun write(key: String, body: String) {
        runCatching {
            val tmp = File(dir, "$key.tmp")
            tmp.writeText(body)
            Files.move(tmp.toPath(), File(dir, key).toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun clear() {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }
}
