package dev.filippo.groove.provider

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.platform.SecretKeys
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ServerManagerTest {
    private class MemoryStore(initial: Map<String, String> = emptyMap()) : KeyValueStore {
        val data = initial.toMutableMap()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    @Test
    fun secretKeysClassifiesServerAuthAndHeadersKeys() {
        assertTrue(SecretKeys.isSecret("server.primary.auth"))
        assertTrue(SecretKeys.isSecret("server.primary.headers"))
        assertTrue(SecretKeys.isSecret("server.nas-01.auth"))
        assertTrue(SecretKeys.isSecret("server.nas-01.headers"))
        assertTrue(SecretKeys.isSecret("token"))
        assertTrue(SecretKeys.isSecret("apiKey"))

        assertFalse(SecretKeys.isSecret("servers.v1"))
        assertFalse(SecretKeys.isSecret("servers.migrated.v1"))
        assertFalse(SecretKeys.isSecret("server.primary.name"))
        assertFalse(SecretKeys.isSecret("server..auth"))
        assertFalse(SecretKeys.isSecret("server..headers"))
        assertFalse(SecretKeys.isSecret("server.auth"))
    }

    @Test
    fun crudAndEncryptedSecretStorage() {
        val store = MemoryStore()
        val manager = ServerManager(store)

        val headers = mapOf("CF-Access-Client-Id" to "id-1", "CF-Access-Client-Secret" to "top-secret")
        val cfg = ServerConfig(
            id = "home",
            name = "Home Navidrome",
            type = ProviderType.OPENSUBSONIC,
            url = "https://music.example.com/",
            localUrl = "http://192.168.1.10:4533/",
            username = "alice",
            headers = headers,
        )
        val auth = ServerAuth.ApiKey("nds_secret_key")

        manager.upsert(cfg, auth)

        val saved = manager.get("home")
        assertNotNull(saved)
        assertEquals("https://music.example.com", saved.url)
        assertEquals("http://192.168.1.10:4533", saved.localUrl)
        assertEquals(headers, saved.headers)
        assertEquals(auth, manager.auth("home"))
        assertEquals(1, manager.servers.value.size)

        // Secret headers and auth must not appear in non-secret servers.v1 JSON.
        val rawConfigJson = store.read(ServerManager.SERVERS_KEY)!!
        assertFalse(rawConfigJson.contains("top-secret"))
        assertFalse(rawConfigJson.contains("nds_secret_key"))
        assertNotNull(store.read(ServerManager.authKey("home")))
        assertNotNull(store.read(ServerManager.headersKey("home")))

        // Reload from store preserves headers and auth.
        val reloaded = ServerManager(store)
        assertEquals(headers, reloaded.get("home")?.headers)
        assertEquals(auth, reloaded.auth("home"))

        // Toggle enabled and remove cleans secret keys.
        reloaded.setEnabled("home", false)
        assertFalse(reloaded.get("home")!!.enabled)

        reloaded.remove("home")
        assertNull(reloaded.get("home"))
        assertEquals(ServerAuth.None, reloaded.auth("home"))
        assertNull(store.read(ServerManager.authKey("home")))
        assertNull(store.read(ServerManager.headersKey("home")))
    }

    @Test
    fun legacySingleServerMigrationIsOneTimeAndPreservesLegacyKeys() {
        val store = MemoryStore(
            mapOf(
                "server" to "https://navi.example.com:4533/",
                "username" to "filippo",
                "token" to "deadbeef",
                "salt" to "salty123",
                "headers" to "X-Custom: val1\nAuthorization: Bearer abc",
                "localServer" to "http://10.0.0.5:4533/",
            ),
        )

        val manager = ServerManager(store)
        assertEquals(1, manager.list().size)
        val primary = manager.get(ServerManager.PRIMARY_SERVER_ID)
        assertNotNull(primary)
        assertEquals("navi.example.com", primary.name)
        assertEquals(ProviderType.OPENSUBSONIC, primary.type)
        assertEquals("https://navi.example.com:4533", primary.url)
        assertEquals("http://10.0.0.5:4533", primary.localUrl)
        assertEquals("filippo", primary.username)
        assertEquals(mapOf("X-Custom" to "val1", "Authorization" to "Bearer abc"), primary.headers)
        assertEquals(ServerAuth.SubsonicToken("deadbeef", "salty123"), manager.auth(ServerManager.PRIMARY_SERVER_ID))

        // Legacy keys must remain intact for backwards compatibility until Step 2.
        assertEquals("https://navi.example.com:4533/", store.read("server"))
        assertEquals("deadbeef", store.read("token"))
        assertEquals("salty123", store.read("salt"))

        // Calling migration again is a no-op.
        assertFalse(manager.migrateLegacyIfNeeded())
        assertEquals(1, manager.list().size)

        // Even after deleting primary, a fresh ServerManager does not re-migrate it.
        manager.remove(ServerManager.PRIMARY_SERVER_ID)
        val second = ServerManager(store)
        assertTrue(second.list().isEmpty())
    }

    @Test
    fun legacyMigrationSupportsApiKey() {
        val store = MemoryStore(
            mapOf(
                "server" to "https://music.home.arpa",
                "username" to "me",
                "apiKey" to "nds_live_key",
            ),
        )
        val manager = ServerManager(store)
        assertEquals(ServerAuth.ApiKey("nds_live_key"), manager.auth(ServerManager.PRIMARY_SERVER_ID))
    }

    @Test
    fun providerFactoryRegistryCachesAndInvalidatesOnConfigChange() {
        val store = MemoryStore()
        val http = HttpClient(MockEngine { respondOk("{}") })
        val manager = ServerManager(
            store,
            mapOf(ProviderType.OPENSUBSONIC to OpenSubsonicProvider.factory(http)),
        )

        val a = ServerConfig("a", "A", ProviderType.OPENSUBSONIC, "https://a.test", username = "u")
        val b = ServerConfig("b", "B", ProviderType.OPENSUBSONIC, "https://b.test", enabled = false, username = "u")
        val jf = ServerConfig("j", "Jellyfin", ProviderType.JELLYFIN, "https://j.test")

        manager.upsert(a, ServerAuth.ApiKey("nds_a"))
        manager.upsert(b, ServerAuth.ApiKey("nds_b"))
        manager.upsert(jf, ServerAuth.AccessToken("tok", "uid", "cid"))

        val p1 = manager.provider("a")
        val p2 = manager.provider("a")
        assertNotNull(p1)
        assertSame(p1, p2)
        assertNull(manager.provider("j")) // no factory registered for JELLYFIN yet

        // enabledProviders excludes disabled server B and unregistered Jellyfin.
        assertEquals(setOf("a"), manager.enabledProviders().keys)

        // Updating config invalidates cached provider.
        manager.upsert(a.copy(url = "https://a2.test"))
        val p3 = manager.provider("a")
        assertNotNull(p3)
        assertNotSame(p1, p3)
        assertEquals("https://a2.test", p3.baseUrl)
    }
}
