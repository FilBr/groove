package dev.filippo.groove.library

import dev.filippo.groove.provider.MusicProvider
import dev.filippo.groove.provider.ServerManager
import dev.filippo.groove.subsonic.redact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data class Syncing(val fetched: Int = 0, val total: Int = 0) : SyncStatus
    data class Synced(val atMs: Long) : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

/** Coordinates concurrent library syncs across servers while serializing syncs per server. */
class LibrarySync(
    private val database: LibraryDatabase,
    private val providers: () -> Map<String, MusicProvider>,
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    constructor(
        database: LibraryDatabase,
        serverManager: ServerManager,
        clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ) : this(database, serverManager::enabledProviders, clockMs)

    private val lock = createLibraryLock()
    private val serverLocks = mutableMapOf<String, Mutex>()

    private val _status = MutableStateFlow<Map<String, SyncStatus>>(emptyMap())
    val status: StateFlow<Map<String, SyncStatus>> = _status.asStateFlow()

    suspend fun syncAll() = coroutineScope {
        val enabled = providers().filterValues { it.config.enabled }.keys
        enabled.map { id -> async { syncServer(id) } }.awaitAll()
        Unit
    }

    suspend fun syncServer(serverId: String) {
        val mutex = lock.withLock { serverLocks.getOrPut(serverId) { Mutex() } }
        mutex.withLock {
            val provider = providers()[serverId]?.takeIf { it.config.enabled } ?: return
            setStatus(serverId, SyncStatus.Syncing(0, 0))
            try {
                val cursor = database.serverSyncCursor(serverId)
                val snapshot = provider.syncSnapshot(cursor) { progress ->
                    setStatus(serverId, SyncStatus.Syncing(progress.fetched, progress.total))
                }
                val now = clockMs()
                database.upsertServer(provider.config)
                database.replaceServerLibrary(serverId, snapshot, now)
                setStatus(serverId, SyncStatus.Synced(now))
            } catch (e: CancellationException) {
                setStatus(serverId, SyncStatus.Idle)
                throw e
            } catch (e: Exception) {
                val msg = redact(e.message)?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Sync failed"
                setStatus(serverId, SyncStatus.Failed(msg))
            }
        }
    }

    fun clearStatus(serverId: String) {
        _status.update { it - serverId }
    }

    private fun setStatus(serverId: String, value: SyncStatus) {
        _status.update { it + (serverId to value) }
    }
}
