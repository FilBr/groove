package dev.filippo.groove.desktop

import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PropertiesStoreTest {
    private lateinit var dir: File
    private lateinit var file: File

    private class FakeSecretBackend(
        override var available: Boolean = true,
        var failWrites: Boolean = false,
    ) : SecretBackend {
        val stored = mutableMapOf<String, String>()

        override fun read(key: String): String? = stored[key]

        override fun write(key: String, value: String?) {
            if (failWrites) throw IllegalStateException("keyring locked")
            if (value == null) stored.remove(key) else stored[key] = value
        }
    }

    @BeforeTest
    fun setUp() {
        dir = Files.createTempDirectory("groove-store-test").toFile()
        file = File(dir, "settings.properties")
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun readDiskProperties(): Properties = Properties().apply {
        if (file.exists()) file.inputStream().use(::load)
    }

    @Test
    fun routesSecretKeysToBackendAndNonSecretsToFile() {
        val backend = FakeSecretBackend(available = true)
        val store = PropertiesStore(file, backend)

        store.write("username", "filippo")
        store.write("token", "secret-token")

        assertEquals("filippo", store.read("username"))
        assertEquals("secret-token", store.read("token"))
        assertEquals("secret-token", backend.stored["token"])
        assertFalse("username" in backend.stored)

        val onDisk = readDiskProperties()
        assertEquals("filippo", onDisk.getProperty("username"))
        assertNull(onDisk.getProperty("token"))

        store.write("token", null)
        assertNull(store.read("token"))
        assertFalse("token" in backend.stored)
    }

    @Test
    fun migratesLegacyPlaintextSecretIntoBackendOnRead() {
        file.writeText("username=filippo\napiKey=legacy-key-123\n")
        val backend = FakeSecretBackend(available = true)
        val store = PropertiesStore(file, backend)

        assertEquals("legacy-key-123", store.read("apiKey"))
        assertEquals("legacy-key-123", backend.stored["apiKey"])
        assertNull(readDiskProperties().getProperty("apiKey"))
        assertEquals("filippo", readDiskProperties().getProperty("username"))
    }

    @Test
    fun fallsBackToPlainFileWhenBackendUnavailable() {
        val backend = FakeSecretBackend(available = false)
        val store = PropertiesStore(file, backend)

        store.write("token", "plain-fallback")

        assertEquals("plain-fallback", store.read("token"))
        assertTrue(backend.stored.isEmpty())
        assertEquals("plain-fallback", readDiskProperties().getProperty("token"))
    }

    @Test
    fun fallsBackToPlainFileWhenBackendThrowsAtRuntime() {
        val backend = FakeSecretBackend(available = true, failWrites = true)
        val store = PropertiesStore(file, backend)

        store.write("token", "runtime-fallback")

        assertEquals("runtime-fallback", store.read("token"))
        assertTrue(backend.stored.isEmpty())
        assertEquals("runtime-fallback", readDiskProperties().getProperty("token"))
    }
}
