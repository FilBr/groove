package dev.filippo.groove.desktop

import com.sun.jna.platform.win32.Crypt32Util
import dev.filippo.groove.desktop.linux.LinuxKeyringBackend
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.platform.SecretKeys
import java.io.File
import java.util.Base64
import java.util.Properties

/** Pluggable credential storage behind [PropertiesStore]. */
interface SecretBackend {
    val available: Boolean
    fun read(key: String): String?
    fun write(key: String, value: String?)
}

/** Fallback when no OS keyring or sealing backend is active; secrets stay in the properties file. */
object PlainSecretBackend : SecretBackend {
    override val available: Boolean = false
    override fun read(key: String): String? = null
    override fun write(key: String, value: String?) = Unit
}

/** Windows DPAPI secret storage, sealing values inline inside the properties file. */
class DpapiSecretBackend(
    private val readRaw: (String) -> String?,
    private val writeRaw: (String, String?) -> Unit,
    override val available: Boolean = DesktopOs.detect() == DesktopOs.WINDOWS,
) : SecretBackend {
    override fun read(key: String): String? {
        val raw = readRaw(key) ?: return null
        if (!raw.startsWith(SEALED)) return null
        return runCatching {
            Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(raw.removePrefix(SEALED))).decodeToString()
        }.getOrNull()
    }

    override fun write(key: String, value: String?) {
        val stored = value?.let {
            SEALED + Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(it.encodeToByteArray()))
        }
        writeRaw(key, stored)
    }

    companion object {
        const val SEALED = "sealed1:"
    }
}

/** Settings in a properties file; credentials delegate to a platform [SecretBackend] when available. */
class PropertiesStore(
    private val file: File = DesktopPaths.current.settingsFile,
    secrets: SecretBackend? = null,
) : KeyValueStore {
    private val props = Properties().apply { if (file.exists()) file.inputStream().use(::load) }
    private val secrets: SecretBackend = secrets ?: defaultBackend()

    private fun defaultBackend(): SecretBackend = when (DesktopOs.detect()) {
        DesktopOs.WINDOWS -> DpapiSecretBackend(
            readRaw = { props.getProperty(it) },
            writeRaw = { k, v -> writeRaw(k, v) },
            available = true,
        )
        DesktopOs.LINUX -> LinuxKeyringBackend.create()
        DesktopOs.MACOS -> PlainSecretBackend
    }

    @Synchronized
    override fun read(key: String): String? {
        if (!SecretKeys.isSecret(key) || !secrets.available) return props.getProperty(key)
        val fromBackend = runCatching { secrets.read(key) }.getOrNull()
        if (fromBackend != null) return fromBackend
        val plain = props.getProperty(key) ?: return null
        if (plain.startsWith(DpapiSecretBackend.SEALED)) return null
        // Migrate existing plaintext credentials into the active secret backend.
        if (runCatching { secrets.write(key, plain) }.isSuccess) {
            if (secrets !is DpapiSecretBackend && props.remove(key) != null) persist()
        }
        return plain
    }

    @Synchronized
    override fun write(key: String, value: String?) {
        if (SecretKeys.isSecret(key) && secrets.available) {
            if (runCatching { secrets.write(key, value) }.isSuccess) {
                if (secrets !is DpapiSecretBackend && props.remove(key) != null) persist()
                return
            }
        }
        writeRaw(key, value)
    }

    private fun writeRaw(key: String, value: String?) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        persist()
    }

    private fun persist() {
        file.parentFile?.mkdirs()
        file.outputStream().use { props.store(it, null) }
    }
}
