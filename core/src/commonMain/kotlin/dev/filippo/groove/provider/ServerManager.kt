package dev.filippo.groove.provider

import dev.filippo.groove.platform.KeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

fun interface ProviderFactory {
    fun create(config: ServerConfig, auth: ServerAuth): MusicProvider
}

/** Manages configured music servers, secret auth storage, legacy migration, and provider factories. */
class ServerManager(
    private val store: KeyValueStore,
    initialFactories: Map<ProviderType, ProviderFactory> = emptyMap(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val factories = initialFactories.toMutableMap()
    private val providerCache = mutableMapOf<String, MusicProvider>()

    private val _servers = MutableStateFlow<List<ServerConfig>>(emptyList())
    val servers: StateFlow<List<ServerConfig>> = _servers.asStateFlow()

    init {
        migrateLegacyIfNeeded()
        _servers.value = loadConfigs()
    }

    fun registerFactory(type: ProviderType, factory: ProviderFactory) {
        factories[type] = factory
        val matchingIds = _servers.value.filter { it.type == type }.map { it.id }
        matchingIds.forEach { providerCache.remove(it) }
    }

    fun list(): List<ServerConfig> = _servers.value

    fun get(id: String): ServerConfig? = _servers.value.firstOrNull { it.id == id }

    fun auth(id: String): ServerAuth {
        val raw = store.read(authKey(id)) ?: return ServerAuth.None
        return runCatching { json.decodeFromString<ServerAuth>(raw) }.getOrDefault(ServerAuth.None)
    }

    fun upsert(config: ServerConfig, auth: ServerAuth? = null) {
        require(config.id.isNotBlank()) { "Server id must not be blank" }
        val normalized = config.copy(
            url = config.url.trim().trimEnd('/'),
            localUrl = config.localUrl.trim().trimEnd('/'),
        )
        val updated = _servers.value.toMutableList()
        val idx = updated.indexOfFirst { it.id == normalized.id }
        if (idx >= 0) updated[idx] = normalized else updated += normalized

        if (auth != null) saveAuth(normalized.id, auth)
        saveHeaders(normalized.id, normalized.headers)
        saveConfigs(updated)
        providerCache.remove(normalized.id)
        _servers.value = updated
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val current = get(id) ?: return
        if (current.enabled == enabled) return
        upsert(current.copy(enabled = enabled))
    }

    fun remove(id: String) {
        val updated = _servers.value.filterNot { it.id == id }
        if (updated.size == _servers.value.size) return
        store.write(authKey(id), null)
        store.write(headersKey(id), null)
        saveConfigs(updated)
        providerCache.remove(id)
        _servers.value = updated
    }

    fun provider(id: String): MusicProvider? {
        val config = get(id) ?: return null
        providerCache[id]?.let { return it }
        return createProvider(config, auth(id))?.also { providerCache[id] = it }
    }

    fun createProvider(config: ServerConfig, auth: ServerAuth): MusicProvider? {
        val factory = factories[config.type] ?: return null
        val normalized = config.copy(
            url = config.url.trim().trimEnd('/'),
            localUrl = config.localUrl.trim().trimEnd('/'),
        )
        return factory.create(normalized, auth)
    }

    fun invalidateProviders(serverId: String? = null) {
        if (serverId == null) providerCache.clear() else providerCache.remove(serverId)
    }

    fun reload() {
        providerCache.clear()
        _servers.value = loadConfigs()
    }

    fun enabledProviders(): Map<String, MusicProvider> = buildMap {
        for (config in _servers.value) {
            if (!config.enabled) continue
            provider(config.id)?.let { put(config.id, it) }
        }
    }

    /** Copies legacy single-server credentials into a primary ServerConfig once, keeping legacy keys intact. */
    fun migrateLegacyIfNeeded(): Boolean {
        if (store.read(MIGRATED_KEY) == "1") return false
        if (store.read(SERVERS_KEY) != null) {
            store.write(MIGRATED_KEY, "1")
            return false
        }
        val legacyUrl = store.read("server")?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val username = store.read("username")?.trim() ?: return false
        val apiKey = store.read("apiKey")?.trim().orEmpty()
        val auth: ServerAuth = if (apiKey.isNotEmpty()) {
            ServerAuth.ApiKey(apiKey)
        } else {
            val token = store.read("token")?.takeIf { it.isNotEmpty() } ?: return false
            val salt = store.read("salt")?.takeIf { it.isNotEmpty() } ?: return false
            ServerAuth.SubsonicToken(token, salt)
        }
        val headers = parseLegacyHeaders(store.read("headers"))
        val localUrl = store.read("localServer")?.trim()?.trimEnd('/').orEmpty()
        val cleanUrl = legacyUrl.trimEnd('/')
        val config = ServerConfig(
            id = PRIMARY_SERVER_ID,
            name = deriveServerName(cleanUrl),
            type = ProviderType.OPENSUBSONIC,
            url = cleanUrl,
            localUrl = localUrl,
            enabled = true,
            username = username,
            headers = headers,
        )
        saveAuth(config.id, auth)
        saveHeaders(config.id, headers)
        saveConfigs(listOf(config))
        store.write(MIGRATED_KEY, "1")
        _servers.value = listOf(config)
        return true
    }

    private fun loadConfigs(): List<ServerConfig> {
        val raw = store.read(SERVERS_KEY) ?: return emptyList()
        val stored = runCatching { json.decodeFromString<List<ServerConfig>>(raw) }.getOrDefault(emptyList())
        return stored.map { cfg ->
            val secretHeaders = loadHeaders(cfg.id)
            if (secretHeaders != null) cfg.copy(headers = secretHeaders) else cfg
        }
    }

    private fun saveConfigs(configs: List<ServerConfig>) {
        // Strip headers from non-secret config JSON; they live encrypted under server.<id>.headers.
        val stripped = configs.map { it.copy(headers = emptyMap()) }
        store.write(SERVERS_KEY, json.encodeToString(stripped))
    }

    private fun saveAuth(id: String, auth: ServerAuth) {
        if (auth == ServerAuth.None) {
            store.write(authKey(id), null)
        } else {
            store.write(authKey(id), json.encodeToString(auth))
        }
    }

    private fun saveHeaders(id: String, headers: Map<String, String>) {
        if (headers.isEmpty()) {
            store.write(headersKey(id), null)
        } else {
            store.write(headersKey(id), json.encodeToString(headers))
        }
    }

    private fun loadHeaders(id: String): Map<String, String>? {
        val raw = store.read(headersKey(id)) ?: return null
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
    }

    companion object {
        const val SERVERS_KEY = "servers.v1"
        const val MIGRATED_KEY = "servers.migrated.v1"
        const val PRIMARY_SERVER_ID = "primary"

        fun authKey(serverId: String): String = "server.$serverId.auth"
        fun headersKey(serverId: String): String = "server.$serverId.headers"

        internal fun parseLegacyHeaders(raw: String?): Map<String, String> =
            raw.orEmpty().lines().mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }.toMap()

        internal fun deriveServerName(url: String): String {
            val withoutScheme = url.substringAfter("://", url)
            val host = withoutScheme.substringBefore('/').substringBefore(':').trim()
            return host.ifEmpty { "Primary" }
        }
    }
}
