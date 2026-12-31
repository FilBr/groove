package dev.filippo.groove.library

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import dev.filippo.groove.discover.Names
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.LibrarySnapshot
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.ArtistRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.time.Clock

class LibraryDatabase(
    val path: String,
    driver: SQLiteDriver = createLibrarySqliteDriver(),
) : AutoCloseable {
    private val lock = createLibraryLock()
    private val connection: SQLiteConnection = driver.open(path)
    private var closed = false
    internal val json = Json { ignoreUnknownKeys = true }

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    init {
        lock.withLock {
            if (path != IN_MEMORY_PATH) {
                connection.execSQL("PRAGMA journal_mode=WAL")
            }
            connection.execSQL("PRAGMA busy_timeout=5000")
            connection.execSQL("PRAGMA foreign_keys=ON")
            createSchema(connection)
        }
    }

    internal fun <T> read(block: (SQLiteConnection) -> T): T = lock.withLock {
        check(!closed) { "LibraryDatabase is closed" }
        block(connection)
    }

    internal fun <T> transaction(bumpRevision: Boolean = true, block: (SQLiteConnection) -> T): T = lock.withLock {
        check(!closed) { "LibraryDatabase is closed" }
        connection.execSQL("BEGIN IMMEDIATE")
        try {
            val result = block(connection)
            connection.execSQL("COMMIT")
            if (bumpRevision) _revision.value += 1L
            result
        } catch (t: Throwable) {
            runCatching { connection.execSQL("ROLLBACK") }
            throw t
        }
    }

    fun upsertServer(config: ServerConfig) = transaction { conn ->
        conn.prepare(
            """
            INSERT INTO servers (id, name, type, url, local_url, enabled, sync_cursor, last_synced_ms)
            VALUES (?, ?, ?, ?, ?, ?, NULL, 0)
            ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                type = excluded.type,
                url = excluded.url,
                local_url = excluded.local_url,
                enabled = excluded.enabled
            """.trimIndent(),
        ).use { stmt ->
            stmt.bindText(1, config.id)
            stmt.bindText(2, config.name)
            stmt.bindText(3, config.type.name)
            stmt.bindText(4, config.url)
            stmt.bindText(5, config.localUrl)
            stmt.bindInt(6, if (config.enabled) 1 else 0)
            stmt.step()
        }
    }

    fun serverSyncCursor(serverId: String): String? = read { conn ->
        conn.prepare("SELECT sync_cursor FROM servers WHERE id = ?").use { stmt ->
            stmt.bindText(1, serverId)
            if (stmt.step()) stmt.getTextOrNull(0) else null
        }
    }

    fun serverLastSyncedMs(serverId: String): Long = read { conn ->
        conn.prepare("SELECT last_synced_ms FROM servers WHERE id = ?").use { stmt ->
            stmt.bindText(1, serverId)
            if (stmt.step()) stmt.getLong(0) else 0L
        }
    }

    /** Atomically replaces all indexed entities and FTS entries for [serverId]. */
    fun replaceServerLibrary(
        serverId: String,
        snapshot: LibrarySnapshot,
        syncedAtMs: Long = Clock.System.now().toEpochMilliseconds(),
    ) = transaction { conn ->
        require(serverId.isNotEmpty()) { "serverId must not be empty" }
        deleteServerEntities(conn, serverId)

        val ftsStmt = conn.prepare(
            "INSERT INTO library_fts (entity_type, canonical_id, server_id, title, subtitle) VALUES (?, ?, ?, ?, ?)",
        )
        try {
            val artistStmt = conn.prepare(
                """
                INSERT OR REPLACE INTO artists (
                    canonical_id, server_id, remote_id, name, normalized_name,
                    musicbrainz_id, cover_art, album_count
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            )
            artistStmt.use { stmt ->
                val seenArtists = hashSetOf<String>()
                for (artist in snapshot.artists) {
                    val cid = CanonicalId(serverId, artist.id).encode()
                    if (!seenArtists.add(cid)) continue
                    stmt.reset()
                    stmt.clearBindings()
                    stmt.bindText(1, cid)
                    stmt.bindText(2, serverId)
                    stmt.bindText(3, artist.id)
                    stmt.bindText(4, artist.name)
                    stmt.bindText(5, Names.normalize(artist.name))
                    stmt.bindTextOrNull(6, artist.musicBrainzId?.takeIf { it.isNotBlank() })
                    stmt.bindTextOrNull(7, artist.coverArt?.takeIf { it.isNotBlank() })
                    stmt.bindInt(8, artist.albumCount)
                    stmt.step()

                    insertFts(ftsStmt, "artist", cid, serverId, artist.name, "")
                }
            }

            val albumStmt = conn.prepare(
                """
                INSERT OR REPLACE INTO albums (
                    canonical_id, server_id, remote_id, name, artist_name, artist_canonical_id,
                    cover_art, year, genre, song_count, duration, play_count, user_rating,
                    played_at, added_order, release_types, is_compilation, musicbrainz_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            )
            albumStmt.use { stmt ->
                val seenAlbums = hashSetOf<String>()
                for ((index, album) in snapshot.albums.withIndex()) {
                    val cid = CanonicalId(serverId, album.id).encode()
                    if (!seenAlbums.add(cid)) continue
                    val artistCid = album.artistId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() }
                    stmt.reset()
                    stmt.clearBindings()
                    stmt.bindText(1, cid)
                    stmt.bindText(2, serverId)
                    stmt.bindText(3, album.id)
                    stmt.bindText(4, album.name)
                    stmt.bindTextOrNull(5, album.artist)
                    stmt.bindTextOrNull(6, artistCid)
                    stmt.bindTextOrNull(7, album.coverArt?.takeIf { it.isNotBlank() })
                    stmt.bindIntOrNull(8, album.year)
                    stmt.bindTextOrNull(9, album.genre)
                    stmt.bindInt(10, album.songCount)
                    stmt.bindIntOrNull(11, album.duration)
                    stmt.bindLongOrNull(12, album.playCount)
                    stmt.bindIntOrNull(13, album.userRating)
                    stmt.bindTextOrNull(14, album.played)
                    stmt.bindInt(15, index)
                    stmt.bindText(16, json.encodeToString(album.releaseTypes))
                    stmt.bindIntOrNull(17, album.isCompilation?.let { if (it) 1 else 0 })
                    stmt.bindTextOrNull(18, album.musicBrainzId?.takeIf { it.isNotBlank() })
                    stmt.step()

                    insertFts(ftsStmt, "album", cid, serverId, album.name, album.artist.orEmpty())
                }
            }

            val songStmt = conn.prepare(
                """
                INSERT OR REPLACE INTO songs (
                    canonical_id, server_id, remote_id, title, artist_name, artist_canonical_id,
                    album_name, album_canonical_id, cover_art, duration, track, disc_number,
                    suffix, bit_rate, year, genre, play_count, user_rating, starred_at, played_at,
                    sampling_rate, bit_depth, size_bytes, bpm, artists_json, display_album_artist,
                    musicbrainz_id, isrc_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            )
            songStmt.use { stmt ->
                val seenSongs = hashSetOf<String>()
                for (song in snapshot.songs) {
                    val cid = CanonicalId(serverId, song.id).encode()
                    if (!seenSongs.add(cid)) continue
                    val artistCid = song.artistId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() }
                    val albumCid = song.albumId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() }
                    val canonicalArtists = song.artists.map { ref ->
                        if (ref.id.isNotBlank()) ArtistRef(CanonicalId(serverId, ref.id).encode(), ref.name) else ref
                    }
                    stmt.reset()
                    stmt.clearBindings()
                    stmt.bindText(1, cid)
                    stmt.bindText(2, serverId)
                    stmt.bindText(3, song.id)
                    stmt.bindText(4, song.title)
                    stmt.bindTextOrNull(5, song.artist)
                    stmt.bindTextOrNull(6, artistCid)
                    stmt.bindTextOrNull(7, song.album)
                    stmt.bindTextOrNull(8, albumCid)
                    stmt.bindTextOrNull(9, song.coverArt?.takeIf { it.isNotBlank() })
                    stmt.bindInt(10, song.duration)
                    stmt.bindIntOrNull(11, song.track)
                    stmt.bindIntOrNull(12, song.discNumber)
                    stmt.bindTextOrNull(13, song.suffix)
                    stmt.bindIntOrNull(14, song.bitRate)
                    stmt.bindIntOrNull(15, song.year)
                    stmt.bindTextOrNull(16, song.genre)
                    stmt.bindIntOrNull(17, song.playCount)
                    stmt.bindIntOrNull(18, song.userRating)
                    stmt.bindTextOrNull(19, song.starred)
                    stmt.bindTextOrNull(20, song.played)
                    stmt.bindIntOrNull(21, song.samplingRate)
                    stmt.bindIntOrNull(22, song.bitDepth)
                    stmt.bindLongOrNull(23, song.size)
                    stmt.bindIntOrNull(24, song.bpm)
                    stmt.bindText(25, json.encodeToString(canonicalArtists))
                    stmt.bindTextOrNull(26, song.displayAlbumArtist)
                    stmt.bindTextOrNull(27, song.musicBrainzId?.takeIf { it.isNotBlank() })
                    stmt.bindText(28, json.encodeToString(song.isrc))
                    stmt.step()

                    val subtitle = listOfNotNull(song.artist, song.album).joinToString(" ")
                    insertFts(ftsStmt, "song", cid, serverId, song.title, subtitle)
                }
            }

            val playlistStmt = conn.prepare(
                """
                INSERT OR REPLACE INTO playlists (
                    canonical_id, server_id, remote_id, name, cover_art, song_count, owner
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            )
            val entryStmt = conn.prepare(
                "INSERT OR REPLACE INTO playlist_entries (playlist_canonical_id, position, song_canonical_id) VALUES (?, ?, ?)",
            )
            playlistStmt.use { pStmt ->
                entryStmt.use { eStmt ->
                    val seenPlaylists = hashSetOf<String>()
                    for (item in snapshot.playlists) {
                        val pl = item.playlist
                        val cid = CanonicalId(serverId, pl.id).encode()
                        if (!seenPlaylists.add(cid)) continue
                        pStmt.reset()
                        pStmt.clearBindings()
                        pStmt.bindText(1, cid)
                        pStmt.bindText(2, serverId)
                        pStmt.bindText(3, pl.id)
                        pStmt.bindText(4, pl.name)
                        pStmt.bindTextOrNull(5, pl.coverArt?.takeIf { it.isNotBlank() })
                        pStmt.bindInt(6, if (item.songRemoteIds.isNotEmpty()) item.songRemoteIds.size else pl.songCount)
                        pStmt.bindTextOrNull(7, pl.owner)
                        pStmt.step()

                        for ((pos, songRemoteId) in item.songRemoteIds.withIndex()) {
                            eStmt.reset()
                            eStmt.clearBindings()
                            eStmt.bindText(1, cid)
                            eStmt.bindInt(2, pos)
                            eStmt.bindText(3, CanonicalId(serverId, songRemoteId).encode())
                            eStmt.step()
                        }

                        insertFts(ftsStmt, "playlist", cid, serverId, pl.name, pl.owner.orEmpty())
                    }
                }
            }

            conn.prepare("UPDATE servers SET sync_cursor = ?, last_synced_ms = ? WHERE id = ?").use { stmt ->
                stmt.bindTextOrNull(1, snapshot.nextCursor)
                stmt.bindLong(2, syncedAtMs)
                stmt.bindText(3, serverId)
                stmt.step()
            }
        } finally {
            ftsStmt.close()
        }
    }

    /** Atomically removes all indexed data and server metadata for [serverId]. */
    fun deleteServerLibrary(serverId: String) = transaction { conn ->
        deleteServerEntities(conn, serverId)
        conn.prepare("DELETE FROM servers WHERE id = ?").use { stmt ->
            stmt.bindText(1, serverId)
            stmt.step()
        }
    }

    /** Updates a song's starred state locally so Favourites reflects toggles immediately. */
    fun updateSongStarred(canonicalId: String, starredAt: String?) = transaction { conn ->
        conn.prepare("UPDATE songs SET starred_at = ? WHERE canonical_id = ?").use { stmt ->
            stmt.bindTextOrNull(1, starredAt)
            stmt.bindText(2, canonicalId)
            stmt.step()
        }
    }

    /** Updates a song's rating locally so Top Rated reflects changes immediately. */
    fun updateSongRating(canonicalId: String, rating: Int) = transaction { conn ->
        conn.prepare("UPDATE songs SET user_rating = ? WHERE canonical_id = ?").use { stmt ->
            if (rating > 0) stmt.bindInt(1, rating) else stmt.bindNull(1)
            stmt.bindText(2, canonicalId)
            stmt.step()
        }
    }

    /** Records a local play timestamp and increments play_count so Listening History stays live. */
    fun recordSongPlayed(canonicalId: String, playedAtIso: String) = transaction { conn ->
        conn.prepare("UPDATE songs SET played_at = ?, play_count = COALESCE(play_count, 0) + 1 WHERE canonical_id = ?").use { stmt ->
            stmt.bindText(1, playedAtIso)
            stmt.bindText(2, canonicalId)
            stmt.step()
        }
        conn.prepare(
            "UPDATE albums SET played_at = ? WHERE canonical_id = (SELECT album_canonical_id FROM songs WHERE canonical_id = ?)",
        ).use { stmt ->
            stmt.bindText(1, playedAtIso)
            stmt.bindText(2, canonicalId)
            stmt.step()
        }
    }

    private fun deleteServerEntities(conn: SQLiteConnection, serverId: String) {
        conn.prepare(
            "DELETE FROM playlist_entries WHERE playlist_canonical_id IN (SELECT canonical_id FROM playlists WHERE server_id = ?)",
        ).use { stmt ->
            stmt.bindText(1, serverId)
            stmt.step()
        }
        for (table in listOf("playlists", "songs", "albums", "artists", "library_fts")) {
            conn.prepare("DELETE FROM $table WHERE server_id = ?").use { stmt ->
                stmt.bindText(1, serverId)
                stmt.step()
            }
        }
    }

    private fun insertFts(
        stmt: SQLiteStatement,
        entityType: String,
        canonicalId: String,
        serverId: String,
        title: String,
        subtitle: String,
    ) {
        stmt.reset()
        stmt.clearBindings()
        stmt.bindText(1, entityType)
        stmt.bindText(2, canonicalId)
        stmt.bindText(3, serverId)
        stmt.bindText(4, title)
        stmt.bindText(5, subtitle)
        stmt.step()
    }

    override fun close() = lock.withLock {
        if (!closed) {
            closed = true
            connection.close()
        }
    }

    private fun createSchema(conn: SQLiteConnection) {
        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS servers (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                type TEXT NOT NULL,
                url TEXT NOT NULL,
                local_url TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                sync_cursor TEXT,
                last_synced_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS artists (
                canonical_id TEXT PRIMARY KEY,
                server_id TEXT NOT NULL,
                remote_id TEXT NOT NULL,
                name TEXT NOT NULL,
                normalized_name TEXT NOT NULL,
                musicbrainz_id TEXT,
                cover_art TEXT,
                album_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_artists_server ON artists(server_id)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_artists_norm ON artists(normalized_name)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_artists_mbid ON artists(musicbrainz_id)")

        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS albums (
                canonical_id TEXT PRIMARY KEY,
                server_id TEXT NOT NULL,
                remote_id TEXT NOT NULL,
                name TEXT NOT NULL,
                artist_name TEXT,
                artist_canonical_id TEXT,
                cover_art TEXT,
                year INTEGER,
                genre TEXT,
                song_count INTEGER NOT NULL DEFAULT 0,
                duration INTEGER,
                play_count INTEGER,
                user_rating INTEGER,
                played_at TEXT,
                added_order INTEGER NOT NULL DEFAULT 0,
                release_types TEXT NOT NULL DEFAULT '[]',
                is_compilation INTEGER,
                musicbrainz_id TEXT
            )
            """.trimIndent(),
        )
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_albums_server ON albums(server_id)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_albums_artist ON albums(artist_canonical_id)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_albums_name ON albums(name COLLATE NOCASE)")

        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS songs (
                canonical_id TEXT PRIMARY KEY,
                server_id TEXT NOT NULL,
                remote_id TEXT NOT NULL,
                title TEXT NOT NULL,
                artist_name TEXT,
                artist_canonical_id TEXT,
                album_name TEXT,
                album_canonical_id TEXT,
                cover_art TEXT,
                duration INTEGER NOT NULL DEFAULT 0,
                track INTEGER,
                disc_number INTEGER,
                suffix TEXT,
                bit_rate INTEGER,
                year INTEGER,
                genre TEXT,
                play_count INTEGER,
                user_rating INTEGER,
                starred_at TEXT,
                played_at TEXT,
                sampling_rate INTEGER,
                bit_depth INTEGER,
                size_bytes INTEGER,
                bpm INTEGER,
                artists_json TEXT NOT NULL DEFAULT '[]',
                display_album_artist TEXT,
                musicbrainz_id TEXT,
                isrc_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent(),
        )
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_server ON songs(server_id)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_album ON songs(album_canonical_id)")
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_artist ON songs(artist_canonical_id)")

        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                canonical_id TEXT PRIMARY KEY,
                server_id TEXT NOT NULL,
                remote_id TEXT NOT NULL,
                name TEXT NOT NULL,
                cover_art TEXT,
                song_count INTEGER NOT NULL DEFAULT 0,
                owner TEXT
            )
            """.trimIndent(),
        )
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_playlists_server ON playlists(server_id)")

        conn.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_entries (
                playlist_canonical_id TEXT NOT NULL,
                position INTEGER NOT NULL,
                song_canonical_id TEXT NOT NULL,
                PRIMARY KEY (playlist_canonical_id, position)
            )
            """.trimIndent(),
        )
        conn.execSQL("CREATE INDEX IF NOT EXISTS idx_playlist_entries_song ON playlist_entries(song_canonical_id)")

        conn.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS library_fts USING fts5(
                entity_type UNINDEXED,
                canonical_id UNINDEXED,
                server_id UNINDEXED,
                title,
                subtitle,
                tokenize='unicode61 remove_diacritics 2'
            )
            """.trimIndent(),
        )
    }

    companion object {
        const val IN_MEMORY_PATH = ":memory:"

        fun inMemory(driver: SQLiteDriver = createLibrarySqliteDriver()): LibraryDatabase =
            LibraryDatabase(IN_MEMORY_PATH, driver)
    }
}

internal fun SQLiteStatement.bindTextOrNull(index: Int, value: String?) {
    if (value == null) bindNull(index) else bindText(index, value)
}

internal fun SQLiteStatement.bindIntOrNull(index: Int, value: Int?) {
    if (value == null) bindNull(index) else bindInt(index, value)
}

internal fun SQLiteStatement.bindLongOrNull(index: Int, value: Long?) {
    if (value == null) bindNull(index) else bindLong(index, value)
}

internal fun SQLiteStatement.getTextOrNull(index: Int): String? = if (isNull(index)) null else getText(index)

internal fun SQLiteStatement.getIntOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)

internal fun SQLiteStatement.getLongOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

internal inline fun <T> LibraryLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
