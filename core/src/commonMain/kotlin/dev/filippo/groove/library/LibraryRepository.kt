package dev.filippo.groove.library

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.PlaylistDetail
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.flow.StateFlow

/** Restricts library queries to specific server IDs; empty means all enabled servers. */
data class SourceFilter(val serverIds: Set<String> = emptySet()) {
    companion object {
        val ALL = SourceFilter()
    }
}

enum class AlbumSort {
    ALPHABETICAL_BY_NAME,
    ALPHABETICAL_BY_ARTIST,
    NEWEST,
    RECENT,
    FREQUENT,
    HIGHEST,
    BY_YEAR,
    RANDOM,
}

data class UnifiedArtist(
    val key: String,
    val name: String,
    val musicBrainzId: String? = null,
    val sourceIds: List<CanonicalId>,
    val albumCount: Int,
    val coverArt: String? = null,
    val coverArtServerId: String? = null,
)

data class UnifiedArtistDetail(
    val artist: UnifiedArtist,
    val albums: List<Album>,
)

data class UnifiedSearchResult(
    val artists: List<UnifiedArtist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val songs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
)

data class GenreSummary(
    val name: String,
    val songCount: Int,
    val albumCount: Int,
    val coverArt: String? = null,
    val coverArtServerId: String? = null,
)

data class YearBucket(
    val decade: Int,
    val label: String,
    val albumCount: Int,
    val songCount: Int,
    val coverArt: String? = null,
    val coverArtServerId: String? = null,
)

class LibraryRepository(private val database: LibraryDatabase) {
    val revision: StateFlow<Long> = database.revision

    fun albums(
        sort: AlbumSort = AlbumSort.ALPHABETICAL_BY_NAME,
        filter: SourceFilter = SourceFilter.ALL,
        limit: Int = 50,
        offset: Int = 0,
    ): List<Album> = database.read { conn ->
        val where = filterSql(filter)
        val orderBy = when (sort) {
            AlbumSort.ALPHABETICAL_BY_NAME -> "name COLLATE NOCASE ASC, canonical_id ASC"
            AlbumSort.ALPHABETICAL_BY_ARTIST -> "COALESCE(artist_name, '') COLLATE NOCASE ASC, name COLLATE NOCASE ASC"
            AlbumSort.NEWEST -> "added_order ASC, canonical_id ASC"
            AlbumSort.RECENT -> "COALESCE(played_at, '') DESC, name COLLATE NOCASE ASC"
            AlbumSort.FREQUENT -> "COALESCE(play_count, 0) DESC, name COLLATE NOCASE ASC"
            AlbumSort.HIGHEST -> "COALESCE(user_rating, 0) DESC, name COLLATE NOCASE ASC"
            AlbumSort.BY_YEAR -> "COALESCE(year, 0) DESC, name COLLATE NOCASE ASC"
            AlbumSort.RANDOM -> "RANDOM()"
        }
        val sql = "SELECT $ALBUM_COLUMNS FROM albums WHERE ${where.clause} ORDER BY $orderBy LIMIT ? OFFSET ?"
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx++, limit.coerceAtLeast(0))
            stmt.bindInt(idx, offset.coerceAtLeast(0))
            readList(stmt, ::readAlbum)
        }
    }

    fun albumDetail(canonicalId: String): AlbumDetail? = database.read { conn ->
        val album = conn.prepare("SELECT $ALBUM_COLUMNS FROM albums WHERE canonical_id = ?").use { stmt ->
            stmt.bindText(1, canonicalId)
            if (stmt.step()) readAlbum(stmt) else null
        } ?: return@read null

        val songs = conn.prepare(
            "SELECT $SONG_COLUMNS FROM songs WHERE album_canonical_id = ? ORDER BY COALESCE(disc_number, 1) ASC, COALESCE(track, 0) ASC, title COLLATE NOCASE ASC",
        ).use { stmt ->
            stmt.bindText(1, canonicalId)
            readList(stmt, ::readSong)
        }

        AlbumDetail(
            id = album.id,
            name = album.name,
            artist = album.artist,
            artistId = album.artistId,
            coverArt = album.coverArt,
            year = album.year,
            song = songs,
            musicBrainzId = album.musicBrainzId,
            userRating = album.userRating,
        )
    }

    fun hasSyncedData(filter: SourceFilter = SourceFilter.ALL): Boolean = database.read { conn ->
        val where = filterSql(filter)
        val sql = """
            SELECT 1 FROM (
                SELECT 1 FROM albums WHERE ${where.clause} LIMIT 1
            ) UNION ALL SELECT 1 FROM (
                SELECT 1 FROM artists WHERE ${where.clause} LIMIT 1
            ) UNION ALL SELECT 1 FROM (
                SELECT 1 FROM playlists WHERE ${where.clause} LIMIT 1
            ) LIMIT 1
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            idx = bindStrings(stmt, idx, where.args)
            bindStrings(stmt, idx, where.args)
            stmt.step()
        }
    }

    fun artists(filter: SourceFilter = SourceFilter.ALL): List<UnifiedArtist> = database.read { conn ->
        mergeArtists(loadArtistRows(conn, filter))
    }

    fun unifiedArtistDetail(
        artistKey: String,
        filter: SourceFilter = SourceFilter.ALL,
    ): UnifiedArtistDetail? = database.read { conn ->
        val allRows = loadArtistRows(conn, filter)
        val grouped = groupArtistRows(allRows)
        val resolvedKey = grouped.entries.firstOrNull { (key, rows) ->
            key == artistKey || rows.any { it.canonicalId == artistKey || it.mergeKey() == artistKey }
        }?.key ?: return@read null
        val matching = grouped[resolvedKey].orEmpty()
        if (matching.isEmpty()) return@read null
        val unified = buildUnifiedArtist(resolvedKey, matching)
        val sourceCanonicalIds = matching.map { it.canonicalId }
        val placeholders = sourceCanonicalIds.joinToString(",") { "?" }
        val where = filterSql(filter)
        val sql = """
            SELECT $ALBUM_COLUMNS FROM albums
            WHERE ${where.clause} AND artist_canonical_id IN ($placeholders)
            ORDER BY COALESCE(year, 0) DESC, name COLLATE NOCASE ASC
        """.trimIndent()
        val albums = conn.prepare(sql).use { stmt ->
            val next = bindStrings(stmt, 1, where.args)
            bindStrings(stmt, next, sourceCanonicalIds)
            readList(stmt, ::readAlbum)
        }
        UnifiedArtistDetail(artist = unified, albums = albums)
    }

    fun playlists(filter: SourceFilter = SourceFilter.ALL): List<Playlist> = database.read { conn ->
        val where = filterSql(filter)
        val sql = "SELECT $PLAYLIST_COLUMNS FROM playlists WHERE ${where.clause} ORDER BY name COLLATE NOCASE ASC, canonical_id ASC"
        conn.prepare(sql).use { stmt ->
            bindStrings(stmt, 1, where.args)
            readList(stmt, ::readPlaylist)
        }
    }

    fun playlistDetail(canonicalId: String): PlaylistDetail? = database.read { conn ->
        val playlist = conn.prepare("SELECT $PLAYLIST_COLUMNS FROM playlists WHERE canonical_id = ?").use { stmt ->
            stmt.bindText(1, canonicalId)
            if (stmt.step()) readPlaylist(stmt) else null
        } ?: return@read null

        val songs = conn.prepare(
            """
            SELECT $QUALIFIED_SONG_COLUMNS
            FROM playlist_entries pe
            INNER JOIN songs s ON s.canonical_id = pe.song_canonical_id
            WHERE pe.playlist_canonical_id = ?
            ORDER BY pe.position ASC
            """.trimIndent(),
        ).use { stmt ->
            stmt.bindText(1, canonicalId)
            readList(stmt, ::readSong)
        }

        PlaylistDetail(
            id = playlist.id,
            name = playlist.name,
            coverArt = playlist.coverArt,
            entry = songs,
        )
    }

    fun search(
        query: String,
        filter: SourceFilter = SourceFilter.ALL,
        limit: Int = 50,
    ): UnifiedSearchResult {
        val ftsQuery = buildFtsQuery(query) ?: return UnifiedSearchResult()
        val max = limit.coerceAtLeast(0)
        if (max == 0) return UnifiedSearchResult()

        return database.read { conn ->
            val artistIds = ftsMatchIds(conn, ftsQuery, "artist", filter, max)
            val albumIds = ftsMatchIds(conn, ftsQuery, "album", filter, max)
            val songIds = ftsMatchIds(conn, ftsQuery, "song", filter, max)
            val playlistIds = ftsMatchIds(conn, ftsQuery, "playlist", filter, max)

            val artists = if (artistIds.isEmpty()) {
                emptyList()
            } else {
                val allRows = loadArtistRows(conn, filter)
                val grouped = groupArtistRows(allRows)
                val keyByRowId = buildMap {
                    grouped.forEach { (key, rows) -> rows.forEach { put(it.canonicalId, key) } }
                }
                val orderedKeys = artistIds.mapNotNull { keyByRowId[it] }.distinct()
                orderedKeys.mapNotNull { key -> grouped[key]?.let { buildUnifiedArtist(key, it) } }
            }

            UnifiedSearchResult(
                artists = artists,
                albums = loadByIdsOrdered(conn, "albums", ALBUM_COLUMNS, albumIds, ::readAlbum),
                songs = loadByIdsOrdered(conn, "songs", SONG_COLUMNS, songIds, ::readSong),
                playlists = loadByIdsOrdered(conn, "playlists", PLAYLIST_COLUMNS, playlistIds, ::readPlaylist),
            )
        }
    }

    fun song(canonicalId: String): Song? = database.read { conn ->
        conn.prepare("SELECT $SONG_COLUMNS FROM songs WHERE canonical_id = ?").use { stmt ->
            stmt.bindText(1, canonicalId)
            if (stmt.step()) readSong(stmt) else null
        }
    }

    fun randomSongs(
        filter: SourceFilter = SourceFilter.ALL,
        limit: Int = 50,
    ): List<Song> = database.read { conn ->
        val where = filterSql(filter)
        val sql = "SELECT $SONG_COLUMNS FROM songs WHERE ${where.clause} ORDER BY RANDOM() LIMIT ?"
        conn.prepare(sql).use { stmt ->
            val next = bindStrings(stmt, 1, where.args)
            stmt.bindInt(next, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    private fun ftsMatchIds(
        conn: SQLiteConnection,
        ftsQuery: String,
        entityType: String,
        filter: SourceFilter,
        limit: Int,
    ): List<String> {
        val where = filterSql(filter)
        val sql = """
            SELECT canonical_id FROM library_fts
            WHERE library_fts MATCH ? AND entity_type = ? AND ${where.clause}
            ORDER BY bm25(library_fts)
            LIMIT ?
        """.trimIndent()
        return conn.prepare(sql).use { stmt ->
            stmt.bindText(1, ftsQuery)
            stmt.bindText(2, entityType)
            val next = bindStrings(stmt, 3, where.args)
            stmt.bindInt(next, limit)
            readList(stmt) { it.getText(0) }
        }
    }

    private fun <T> loadByIdsOrdered(
        conn: SQLiteConnection,
        table: String,
        columns: String,
        ids: List<String>,
        mapper: (SQLiteStatement) -> T,
    ): List<T> {
        if (ids.isEmpty()) return emptyList()
        val placeholders = ids.joinToString(",") { "?" }
        val sql = "SELECT $columns FROM $table WHERE canonical_id IN ($placeholders)"
        val byId = conn.prepare(sql).use { stmt ->
            bindStrings(stmt, 1, ids)
            buildMap {
                while (stmt.step()) {
                    put(stmt.getText(0), mapper(stmt))
                }
            }
        }
        return ids.mapNotNull { byId[it] }
    }

    private fun loadArtistRows(conn: SQLiteConnection, filter: SourceFilter): List<ArtistRow> {
        val where = filterSql(filter)
        val sql = """
            SELECT canonical_id, server_id, remote_id, name, normalized_name, musicbrainz_id, cover_art, album_count
            FROM artists
            WHERE ${where.clause}
        """.trimIndent()
        return conn.prepare(sql).use { stmt ->
            bindStrings(stmt, 1, where.args)
            readList(stmt) { s ->
                ArtistRow(
                    canonicalId = s.getText(0),
                    serverId = s.getText(1),
                    remoteId = s.getText(2),
                    name = s.getText(3),
                    normalizedName = s.getText(4),
                    musicBrainzId = s.getTextOrNull(5),
                    coverArt = s.getTextOrNull(6),
                    albumCount = s.getInt(7),
                )
            }
        }
    }

    private fun groupArtistRows(rows: List<ArtistRow>): Map<String, List<ArtistRow>> {
        val mbidByNormName = mutableMapOf<String, MutableSet<String>>()
        for (row in rows) {
            val mbid = row.musicBrainzId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: continue
            val norm = row.normalizedName.takeIf { it.isNotEmpty() } ?: row.name.trim().lowercase()
            if (norm.isNotEmpty()) mbidByNormName.getOrPut(norm) { linkedSetOf() }.add("mbid:$mbid")
        }
        val grouped = linkedMapOf<String, MutableList<ArtistRow>>()
        for (row in rows) {
            val mbid = row.musicBrainzId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val key = if (mbid != null) {
                "mbid:$mbid"
            } else {
                val norm = row.normalizedName.takeIf { it.isNotEmpty() } ?: row.name.trim().lowercase()
                val uniqueMbidKey = mbidByNormName[norm]?.singleOrNull()
                uniqueMbidKey ?: row.mergeKey()
            }
            grouped.getOrPut(key) { mutableListOf() }.add(row)
        }
        return grouped
    }

    private fun mergeArtists(rows: List<ArtistRow>): List<UnifiedArtist> =
        groupArtistRows(rows)
            .map { (key, group) -> buildUnifiedArtist(key, group) }
            .sortedWith(compareBy<UnifiedArtist> { it.name.lowercase() }.thenBy { it.key })

    private fun buildUnifiedArtist(key: String, rows: List<ArtistRow>): UnifiedArtist {
        val ranked = rows.sortedWith(compareByDescending<ArtistRow> { it.albumCount }.thenBy { it.canonicalId })
        val primary = ranked.first()
        val coverSource = ranked.firstOrNull { !it.coverArt.isNullOrBlank() }
        return UnifiedArtist(
            key = key,
            name = primary.name,
            musicBrainzId = ranked.firstNotNullOfOrNull { it.musicBrainzId?.takeIf { id -> id.isNotBlank() } },
            sourceIds = ranked.map { CanonicalId(it.serverId, it.remoteId) },
            albumCount = ranked.sumOf { it.albumCount },
            coverArt = coverSource?.coverArt,
            coverArtServerId = coverSource?.serverId,
        )
    }

    fun favouriteSongs(filter: SourceFilter = SourceFilter.ALL, limit: Int = 500): List<Song> = database.read { conn ->
        val where = filterSql(filter)
        val sql = """
            SELECT $SONG_COLUMNS FROM songs
            WHERE ${where.clause} AND starred_at IS NOT NULL AND starred_at != ''
            ORDER BY starred_at DESC, title COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            val idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    fun topRatedSongs(filter: SourceFilter = SourceFilter.ALL, minRating: Int = 4, limit: Int = 500): List<Song> = database.read { conn ->
        val where = filterSql(filter)
        val sql = """
            SELECT $SONG_COLUMNS FROM songs
            WHERE ${where.clause} AND COALESCE(user_rating, 0) >= ?
            ORDER BY user_rating DESC, COALESCE(play_count, 0) DESC, title COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx++, minRating.coerceIn(1, 5))
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    fun recentHistorySongs(filter: SourceFilter = SourceFilter.ALL, limit: Int = 200): List<Song> = database.read { conn ->
        val where = filterSql(filter)
        val sql = """
            SELECT $SONG_COLUMNS FROM songs
            WHERE ${where.clause} AND played_at IS NOT NULL AND played_at != ''
            ORDER BY played_at DESC, COALESCE(play_count, 0) DESC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            val idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    fun genres(filter: SourceFilter = SourceFilter.ALL): List<GenreSummary> = database.read { conn ->
        val where = filterSql(filter, "s.server_id")
        val sql = """
            SELECT
                TRIM(COALESCE(NULLIF(TRIM(s.genre), ''), a.genre)) AS g,
                COUNT(*) AS song_cnt,
                COUNT(DISTINCT s.album_canonical_id) AS album_cnt,
                MAX(CASE WHEN COALESCE(s.cover_art, a.cover_art) IS NOT NULL AND COALESCE(s.cover_art, a.cover_art) != '' THEN s.server_id || '|' || COALESCE(s.cover_art, a.cover_art) END) AS cov
            FROM songs s
            LEFT JOIN albums a ON a.canonical_id = s.album_canonical_id
            WHERE ${where.clause} AND TRIM(COALESCE(NULLIF(TRIM(s.genre), ''), a.genre, '')) != ''
            GROUP BY LOWER(TRIM(COALESCE(NULLIF(TRIM(s.genre), ''), a.genre)))
            ORDER BY song_cnt DESC, g COLLATE NOCASE ASC
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            bindStrings(stmt, 1, where.args)
            readList(stmt) { s ->
                val cov = s.getTextOrNull(3)
                val sep = cov?.indexOf('|') ?: -1
                val serverId = if (sep > 0) cov!!.substring(0, sep) else null
                val coverArt = if (sep > 0 && sep + 1 < cov!!.length) cov.substring(sep + 1) else null
                GenreSummary(
                    name = s.getText(0),
                    songCount = s.getInt(1),
                    albumCount = s.getInt(2),
                    coverArt = coverArt,
                    coverArtServerId = serverId,
                )
            }
        }
    }

    fun songsByGenre(genre: String, filter: SourceFilter = SourceFilter.ALL, limit: Int = 500): List<Song> = database.read { conn ->
        val where = filterSql(filter, "s.server_id")
        val sql = """
            SELECT $QUALIFIED_SONG_COLUMNS FROM songs s
            LEFT JOIN albums a ON a.canonical_id = s.album_canonical_id
            WHERE ${where.clause}
              AND LOWER(TRIM(COALESCE(NULLIF(TRIM(s.genre), ''), a.genre, ''))) = LOWER(TRIM(?))
            ORDER BY COALESCE(s.play_count, 0) DESC, s.artist_name COLLATE NOCASE ASC, s.title COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindText(idx++, genre)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    fun albumsByGenre(genre: String, filter: SourceFilter = SourceFilter.ALL, limit: Int = 200): List<Album> = database.read { conn ->
        val where = filterSql(filter, "a.server_id")
        val sql = """
            SELECT DISTINCT
                a.canonical_id, a.name, a.artist_name, a.artist_canonical_id, a.cover_art, a.year, a.genre,
                a.song_count, a.duration, a.play_count, a.user_rating, a.played_at, a.release_types, a.is_compilation, a.musicbrainz_id
            FROM albums a
            LEFT JOIN songs s ON s.album_canonical_id = a.canonical_id
            WHERE ${where.clause}
              AND (LOWER(TRIM(COALESCE(a.genre, ''))) = LOWER(TRIM(?)) OR LOWER(TRIM(COALESCE(s.genre, ''))) = LOWER(TRIM(?)))
            ORDER BY COALESCE(a.year, 0) DESC, a.name COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindText(idx++, genre)
            stmt.bindText(idx++, genre)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readAlbum)
        }
    }

    fun decades(filter: SourceFilter = SourceFilter.ALL): List<YearBucket> = database.read { conn ->
        val where = filterSql(filter, "s.server_id")
        val sql = """
            SELECT
                (COALESCE(s.year, a.year) / 10) * 10 AS decade,
                COUNT(DISTINCT s.album_canonical_id) AS album_cnt,
                COUNT(*) AS song_cnt,
                MAX(CASE WHEN COALESCE(s.cover_art, a.cover_art) IS NOT NULL AND COALESCE(s.cover_art, a.cover_art) != '' THEN s.server_id || '|' || COALESCE(s.cover_art, a.cover_art) END) AS cov
            FROM songs s
            LEFT JOIN albums a ON a.canonical_id = s.album_canonical_id
            WHERE ${where.clause} AND COALESCE(s.year, a.year) IS NOT NULL AND COALESCE(s.year, a.year) >= 1900 AND COALESCE(s.year, a.year) <= 2100
            GROUP BY decade
            ORDER BY decade DESC
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            bindStrings(stmt, 1, where.args)
            readList(stmt) { s ->
                val dec = s.getInt(0)
                val cov = s.getTextOrNull(3)
                val sep = cov?.indexOf('|') ?: -1
                val serverId = if (sep > 0) cov!!.substring(0, sep) else null
                val coverArt = if (sep > 0 && sep + 1 < cov!!.length) cov.substring(sep + 1) else null
                YearBucket(
                    decade = dec,
                    label = "${dec}s",
                    albumCount = s.getInt(1),
                    songCount = s.getInt(2),
                    coverArt = coverArt,
                    coverArtServerId = serverId,
                )
            }
        }
    }

    fun albumsByDecade(decade: Int, filter: SourceFilter = SourceFilter.ALL, limit: Int = 200): List<Album> = database.read { conn ->
        val where = filterSql(filter)
        val sql = """
            SELECT $ALBUM_COLUMNS FROM albums
            WHERE ${where.clause} AND year >= ? AND year < ?
            ORDER BY year DESC, name COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx++, decade)
            stmt.bindInt(idx++, decade + 10)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readAlbum)
        }
    }

    fun songsByDecade(decade: Int, filter: SourceFilter = SourceFilter.ALL, limit: Int = 500): List<Song> = database.read { conn ->
        val where = filterSql(filter, "s.server_id")
        val sql = """
            SELECT $QUALIFIED_SONG_COLUMNS FROM songs s
            LEFT JOIN albums a ON a.canonical_id = s.album_canonical_id
            WHERE ${where.clause} AND COALESCE(s.year, a.year) >= ? AND COALESCE(s.year, a.year) < ?
            ORDER BY COALESCE(s.year, a.year) DESC, COALESCE(s.play_count, 0) DESC, s.title COLLATE NOCASE ASC
            LIMIT ?
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            var idx = bindStrings(stmt, 1, where.args)
            stmt.bindInt(idx++, decade)
            stmt.bindInt(idx++, decade + 10)
            stmt.bindInt(idx, limit.coerceAtLeast(0))
            readList(stmt, ::readSong)
        }
    }

    private fun readAlbum(s: SQLiteStatement): Album = Album(
        id = s.getText(0),
        name = s.getText(1),
        artist = s.getTextOrNull(2),
        artistId = s.getTextOrNull(3),
        coverArt = s.getTextOrNull(4),
        year = s.getIntOrNull(5),
        genre = s.getTextOrNull(6),
        songCount = s.getInt(7),
        duration = s.getIntOrNull(8),
        playCount = s.getLongOrNull(9),
        userRating = s.getIntOrNull(10),
        played = s.getTextOrNull(11),
        releaseTypes = decodeStringList(s.getText(12)),
        isCompilation = s.getIntOrNull(13)?.let { it != 0 },
        musicBrainzId = s.getTextOrNull(14),
    )

    private fun readSong(s: SQLiteStatement): Song = Song(
        id = s.getText(0),
        title = s.getText(1),
        artist = s.getTextOrNull(2),
        artistId = s.getTextOrNull(3),
        album = s.getTextOrNull(4),
        albumId = s.getTextOrNull(5),
        coverArt = s.getTextOrNull(6),
        duration = s.getInt(7),
        track = s.getIntOrNull(8),
        discNumber = s.getIntOrNull(9),
        suffix = s.getTextOrNull(10),
        bitRate = s.getIntOrNull(11),
        year = s.getIntOrNull(12),
        genre = s.getTextOrNull(13),
        playCount = s.getIntOrNull(14),
        userRating = s.getIntOrNull(15),
        starred = s.getTextOrNull(16),
        played = s.getTextOrNull(17),
        samplingRate = s.getIntOrNull(18),
        bitDepth = s.getIntOrNull(19),
        size = s.getLongOrNull(20),
        bpm = s.getIntOrNull(21),
        artists = decodeArtistRefs(s.getText(22)),
        displayAlbumArtist = s.getTextOrNull(23),
        musicBrainzId = s.getTextOrNull(24),
        isrc = decodeStringList(s.getText(25)),
    )

    private fun readPlaylist(s: SQLiteStatement): Playlist = Playlist(
        id = s.getText(0),
        name = s.getText(1),
        coverArt = s.getTextOrNull(2),
        songCount = s.getInt(3),
        owner = s.getTextOrNull(4),
    )

    private fun decodeStringList(raw: String): List<String> =
        if (raw == "[]" || raw.isBlank()) emptyList()
        else runCatching { database.json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

    private fun decodeArtistRefs(raw: String): List<ArtistRef> =
        if (raw == "[]" || raw.isBlank()) emptyList()
        else runCatching { database.json.decodeFromString<List<ArtistRef>>(raw) }.getOrDefault(emptyList())

    private fun <T> readList(stmt: SQLiteStatement, mapper: (SQLiteStatement) -> T): List<T> = buildList {
        while (stmt.step()) add(mapper(stmt))
    }

    private fun bindStrings(stmt: SQLiteStatement, startIndex: Int, values: List<String>): Int {
        var idx = startIndex
        for (value in values) stmt.bindText(idx++, value)
        return idx
    }

    private data class FilterSql(val clause: String, val args: List<String>)

    private fun filterSql(filter: SourceFilter, column: String = "server_id"): FilterSql {
        if (filter.serverIds.isEmpty()) {
            return FilterSql("$column NOT IN (SELECT id FROM servers WHERE enabled = 0)", emptyList())
        }
        val sorted = filter.serverIds.sorted()
        val placeholders = sorted.joinToString(",") { "?" }
        return FilterSql("$column IN ($placeholders)", sorted)
    }

    private data class ArtistRow(
        val canonicalId: String,
        val serverId: String,
        val remoteId: String,
        val name: String,
        val normalizedName: String,
        val musicBrainzId: String?,
        val coverArt: String?,
        val albumCount: Int,
    ) {
        fun mergeKey(): String = artistMergeKey(musicBrainzId, normalizedName, name, canonicalId)
    }

    companion object {
        private const val ALBUM_COLUMNS =
            "canonical_id, name, artist_name, artist_canonical_id, cover_art, year, genre, " +
                "song_count, duration, play_count, user_rating, played_at, release_types, is_compilation, musicbrainz_id"

        private const val SONG_COLUMNS =
            "canonical_id, title, artist_name, artist_canonical_id, album_name, album_canonical_id, " +
                "cover_art, duration, track, disc_number, suffix, bit_rate, year, genre, play_count, " +
                "user_rating, starred_at, played_at, sampling_rate, bit_depth, size_bytes, bpm, " +
                "artists_json, display_album_artist, musicbrainz_id, isrc_json"

        private const val QUALIFIED_SONG_COLUMNS =
            "s.canonical_id, s.title, s.artist_name, s.artist_canonical_id, s.album_name, s.album_canonical_id, " +
                "s.cover_art, s.duration, s.track, s.disc_number, s.suffix, s.bit_rate, s.year, s.genre, s.play_count, " +
                "s.user_rating, s.starred_at, s.played_at, s.sampling_rate, s.bit_depth, s.size_bytes, s.bpm, " +
                "s.artists_json, s.display_album_artist, s.musicbrainz_id, s.isrc_json"

        private const val PLAYLIST_COLUMNS = "canonical_id, name, cover_art, song_count, owner"

        fun artistMergeKey(
            musicBrainzId: String?,
            normalizedName: String,
            fallbackName: String = "",
            fallbackId: String = "",
        ): String {
            val mbid = musicBrainzId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (mbid != null) return "mbid:$mbid"
            val norm = normalizedName.takeIf { it.isNotEmpty() } ?: fallbackName.trim().lowercase()
            if (norm.isNotEmpty()) return "name:$norm"
            return "id:$fallbackId"
        }

        internal fun buildFtsQuery(raw: String): String? {
            val tokens = buildList {
                val current = StringBuilder()
                for (ch in raw) {
                    if (ch.isLetterOrDigit()) {
                        current.append(ch)
                    } else if (current.isNotEmpty()) {
                        add(current.toString())
                        current.clear()
                    }
                }
                if (current.isNotEmpty()) add(current.toString())
            }
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "\"$it\"*" }
        }
    }
}
