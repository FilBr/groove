package dev.filippo.groove.subsonic

import dev.filippo.groove.platform.KeyValueStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Plays that couldn't reach the server, kept on disk and sent with their original time later. */
class ScrobbleQueue(private val store: KeyValueStore) {
    data class Play(val songId: String, val timeMs: Long, val serverId: String? = null)

    private val lock = Mutex()

    val pending: List<Play>
        get() = store.read(KEY).orEmpty().lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 2 && parts.size != 3) return@mapNotNull null
            val time = parts[1].toLongOrNull() ?: return@mapNotNull null
            val serverId = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
            Play(parts[0], time, serverId)
        }

    suspend fun add(play: Play) = lock.withLock { save((pending + play).takeLast(MAX)) }

    /** Sends queued plays oldest first; stops at the first failure and keeps the rest. */
    suspend fun flush(send: suspend (Play) -> Unit) = lock.withLock {
        val plays = pending
        var sent = 0
        for (play in plays) {
            if (runCatching { send(play) }.isFailure) break
            sent++
        }
        if (sent > 0) save(plays.drop(sent))
    }

    private fun save(plays: List<Play>) = store.write(
        KEY,
        plays.takeIf { it.isNotEmpty() }?.joinToString("\n") { play ->
            if (play.serverId.isNullOrEmpty()) "${play.songId}\t${play.timeMs}"
            else "${play.songId}\t${play.timeMs}\t${play.serverId}"
        },
    )

    private companion object {
        const val KEY = "pendingScrobbles"
        const val MAX = 5000
    }
}
