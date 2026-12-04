package dev.filippo.groove.desktop

import com.sun.jna.platform.win32.Crypt32Util
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.platform.SecretKeys
import java.io.File
import java.util.Base64
import java.util.Properties

/** Settings in a properties file; on Windows, credentials are sealed with DPAPI so only this Windows account can read them. */
class PropertiesStore(private val file: File = File(System.getProperty("user.home"), ".groove/settings.properties")) : KeyValueStore {
    private val props = Properties().apply { if (file.exists()) file.inputStream().use(::load) }
    private val sealing = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Synchronized
    override fun read(key: String): String? {
        val raw = props.getProperty(key) ?: return null
        if (!sealing || !SecretKeys.isSecret(key)) return raw
        if (!raw.startsWith(SEALED)) return raw.also { write(key, it) }
        return runCatching {
            Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(raw.removePrefix(SEALED))).decodeToString()
        }.getOrNull()
    }

    @Synchronized
    override fun write(key: String, value: String?) {
        val stored = if (value != null && sealing && SecretKeys.isSecret(key)) {
            SEALED + Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(value.encodeToByteArray()))
        } else {
            value
        }
        if (stored == null) props.remove(key) else props.setProperty(key, stored)
        file.parentFile.mkdirs()
        file.outputStream().use { props.store(it, null) }
    }

    private companion object {
        const val SEALED = "sealed1:"
    }
}
