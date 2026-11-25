package dev.filippo.groove.desktop

import dev.filippo.groove.platform.KeyValueStore
import java.io.File
import java.util.Properties

class PropertiesStore(private val file: File = File(System.getProperty("user.home"), ".groove/settings.properties")) : KeyValueStore {
    private val props = Properties().apply { if (file.exists()) file.inputStream().use(::load) }

    override fun read(key: String): String? = props.getProperty(key)

    @Synchronized
    override fun write(key: String, value: String?) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        file.parentFile.mkdirs()
        file.outputStream().use { props.store(it, null) }
    }
}
