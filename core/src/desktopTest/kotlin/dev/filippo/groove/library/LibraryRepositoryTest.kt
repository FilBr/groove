package dev.filippo.groove.library

import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.LibrarySnapshot
import dev.filippo.groove.provider.PlaylistSnapshot
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryRepositoryTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun seedTwoServers() {
        db.upsertServer(ServerConfig("srv-a", "Home", ProviderType.OPENSUBSONIC, "https://a.test"))
        db.upsertServer(ServerConfig("srv-b", "Cloud", ProviderType.OPENSUBSONIC, "https://b.test"))

        val snapshotA = LibrarySnapshot(
            artists = listOf(
                // Same MBID as Server B's "Beatles", different display spelling.
                Artist("art-beatles", "The Beatles", albumCount = 2, coverArt = "cov-beatles-a", musicBrainzId = "mbid-beatles"),
                // Same normalized name as Server B's "bjork", no MBID.
                Artist("art-bjork", "Björk", albumCount = 1, coverArt = "cov-bjork-a", musicBrainzId = null),
                // Same name as Server B's Nirvana, DIFFERENT MBID -> must stay separate.
                Artist("art-nirvana-us", "Nirvana", albumCount = 1, coverArt = null, musicBrainzId = "mbid-nirvana-us"),
                Artist("art-acdc", "AC/DC", albumCount = 1),
            ),
            albums = listOf(
                Album(
                    id = "alb-abbey",
                    name = "Abbey Road",
                    artist = "The Beatles",
                    artistId = "art-beatles",
                    coverArt = "cov-abbey",
                    songCount = 2,
                    year = 1969,
                    playCount = 40,
                    userRating = 5,
                    played = "2026-11-01T10:00:00Z",
                    releaseTypes = listOf("album"),
                ),
                Album(
                    id = "alb-homogenic",
                    name = "Homogenic",
                    artist = "Björk",
                    artistId = "art-bjork",
                    coverArt = "cov-homo",
                    songCount = 1,
                    year = 1997,
                    playCount = 10,
                    userRating = 4,
                    played = "2026-10-01T10:00:00Z",
                ),
                Album(
                    id = "alb-back",
                    name = "Back in Black",
                    artist = "AC/DC",
                    artistId = "art-acdc",
                    songCount = 1,
                    year = 1980,
                ),
            ),
            songs = listOf(
                Song(
                    id = "s-come",
                    title = "Come Together",
                    artist = "The Beatles",
                    artistId = "art-beatles",
                    album = "Abbey Road",
                    albumId = "alb-abbey",
                    duration = 259,
                    track = 1,
                    discNumber = 1,
                    suffix = "flac",
                    bitRate = 950,
                    artists = listOf(ArtistRef("art-beatles", "The Beatles")),
                    isrc = listOf("GBAYE0601690"),
                ),
                Song(
                    id = "s-something",
                    title = "Something",
                    artist = "The Beatles",
                    artistId = "art-beatles",
                    album = "Abbey Road",
                    albumId = "alb-abbey",
                    duration = 182,
                    track = 2,
                    discNumber = 1,
                ),
                Song(
                    id = "s-joga",
                    title = "Jóga",
                    artist = "Björk",
                    artistId = "art-bjork",
                    album = "Homogenic",
                    albumId = "alb-homogenic",
                    duration = 305,
                    track = 2,
                ),
                Song(
                    id = "s-thunder",
                    title = "Hells Bells",
                    artist = "AC/DC",
                    artistId = "art-acdc",
                    album = "Back in Black",
                    albumId = "alb-back",
                    duration = 312,
                    track = 1,
                ),
            ),
            playlists = listOf(
                PlaylistSnapshot(
                    playlist = Playlist("pl-classics", "Road Trip Classics", songCount = 2, owner = "alice"),
                    songRemoteIds = listOf("s-something", "s-come"),
                ),
            ),
            nextCursor = "cursor-a-1",
        )

        val snapshotB = LibrarySnapshot(
            artists = listOf(
                Artist("b-beatles", "Beatles", albumCount = 1, coverArt = null, musicBrainzId = "MBID-BEATLES"),
                Artist("b-bjork", "bjork", albumCount = 2, coverArt = "cov-bjork-b", musicBrainzId = ""),
                Artist("b-nirvana-uk", "Nirvana", albumCount = 1, coverArt = null, musicBrainzId = "mbid-nirvana-uk"),
                Artist("b-radiohead", "Radiohead", albumCount = 1, coverArt = "cov-rh"),
            ),
            albums = listOf(
                Album(
                    id = "b-revolver",
                    name = "Revolver",
                    artist = "Beatles",
                    artistId = "b-beatles",
                    songCount = 1,
                    year = 1966,
                    playCount = 25,
                    userRating = 5,
                    played = "2026-12-01T10:00:00Z",
                ),
                Album(
                    id = "b-okc",
                    name = "OK Computer",
                    artist = "Radiohead",
                    artistId = "b-radiohead",
                    songCount = 1,
                    year = 1997,
                    playCount = 100,
                    userRating = 5,
                ),
            ),
            songs = listOf(
                Song(
                    id = "bs-taxman",
                    title = "Taxman",
                    artist = "Beatles",
                    artistId = "b-beatles",
                    album = "Revolver",
                    albumId = "b-revolver",
                    duration = 158,
                    track = 1,
                ),
                Song(
                    id = "bs-paranoid",
                    title = "Paranoid Android",
                    artist = "Radiohead",
                    artistId = "b-radiohead",
                    album = "OK Computer",
                    albumId = "b-okc",
                    duration = 387,
                    track = 2,
                ),
            ),
            playlists = listOf(
                PlaylistSnapshot(
                    playlist = Playlist("pl-focus", "Deep Focus", songCount = 1, owner = "bob"),
                    songRemoteIds = listOf("bs-paranoid"),
                ),
            ),
            nextCursor = "cursor-b-1",
        )

        db.replaceServerLibrary("srv-a", snapshotA, syncedAtMs = 1_000L)
        db.replaceServerLibrary("srv-b", snapshotB, syncedAtMs = 2_000L)
    }

    @Test
    fun unifiedArtistsMergeByMusicBrainzIdAndNormalizedName() {
        seedTwoServers()

        val artists = repo.artists()

        // Beatles merged by MBID despite different names ("The Beatles" vs "Beatles").
        val beatles = artists.single { it.musicBrainzId.equals("mbid-beatles", ignoreCase = true) }
        assertEquals(3, beatles.albumCount)
        assertEquals(
            setOf(CanonicalId("srv-a", "art-beatles"), CanonicalId("srv-b", "b-beatles")),
            beatles.sourceIds.toSet(),
        )
        assertEquals("cov-beatles-a", beatles.coverArt)
        assertEquals("srv-a", beatles.coverArtServerId)

        // Unified artist detail aggregates albums across both servers.
        val beatlesDetail = repo.unifiedArtistDetail(beatles.key)
        assertNotNull(beatlesDetail)
        assertEquals(listOf("Abbey Road", "Revolver"), beatlesDetail.albums.map { it.name })

        // Bjork merged by normalized name ("Björk" vs "bjork") with no MBID.
        val bjork = artists.single { it.key == "name:bjork" }
        assertEquals(3, bjork.albumCount)
        assertEquals(
            setOf(CanonicalId("srv-a", "art-bjork"), CanonicalId("srv-b", "b-bjork")),
            bjork.sourceIds.toSet(),
        )
        // Server B has albumCount 2 > Server A's 1, so Server B's cover wins.
        assertEquals("cov-bjork-b", bjork.coverArt)
        assertEquals("srv-b", bjork.coverArtServerId)

        // Two Nirvanas with distinct MBIDs remain distinct unified artists.
        val nirvanas = artists.filter { it.name == "Nirvana" }
        assertEquals(2, nirvanas.size)
        assertEquals(setOf("mbid:mbid-nirvana-us", "mbid:mbid-nirvana-uk"), nirvanas.map { it.key }.toSet())
    }

    @Test
    fun sourceFilterScopesToServerAOrServerBOrAllEnabled() {
        seedTwoServers()

        val all = repo.albums(AlbumSort.ALPHABETICAL_BY_NAME)
        assertEquals(listOf("Abbey Road", "Back in Black", "Homogenic", "OK Computer", "Revolver"), all.map { it.name })

        val onlyA = repo.albums(AlbumSort.ALPHABETICAL_BY_NAME, SourceFilter(setOf("srv-a")))
        assertEquals(listOf("Abbey Road", "Back in Black", "Homogenic"), onlyA.map { it.name })

        val onlyB = repo.albums(AlbumSort.ALPHABETICAL_BY_NAME, SourceFilter(setOf("srv-b")))
        assertEquals(listOf("OK Computer", "Revolver"), onlyB.map { it.name })

        // Disabling Server B removes it from SourceFilter.ALL.
        db.upsertServer(ServerConfig("srv-b", "Cloud", ProviderType.OPENSUBSONIC, "https://b.test", enabled = false))
        val enabledOnly = repo.albums(AlbumSort.ALPHABETICAL_BY_NAME)
        assertEquals(listOf("Abbey Road", "Back in Black", "Homogenic"), enabledOnly.map { it.name })
    }

    @Test
    fun fts5SearchWorksAcrossServersWithDiacriticsPrefixAndSpecialChars() {
        seedTwoServers()

        // Cross-server query matches both Server A (Abbey Road) and Server B (Revolver) under one merged artist.
        val beatles = repo.search("beatl")
        assertEquals(1, beatles.artists.size)
        assertEquals(2, beatles.artists.single().sourceIds.size)
        assertEquals(setOf("Abbey Road", "Revolver"), beatles.albums.map { it.name }.toSet())

        // Filtered search scopes cleanly to Server B.
        val beatlesB = repo.search("beatl", SourceFilter(setOf("srv-b")))
        assertEquals(1, beatlesB.artists.size)
        assertEquals(listOf(CanonicalId("srv-b", "b-beatles")), beatlesB.artists.single().sourceIds)
        assertEquals(listOf("Revolver"), beatlesB.albums.map { it.name })

        // Diacritics folding: "joga" finds "Jóga" and "bjork" finds "Björk".
        val joga = repo.search("joga")
        assertEquals(listOf("Jóga"), joga.songs.map { it.title })
        val bjork = repo.search("bjork")
        assertEquals(1, bjork.artists.size)

        // Playlists are indexed in FTS5 too.
        val focus = repo.search("focus")
        assertEquals(listOf("Deep Focus"), focus.playlists.map { it.name })

        // Special characters and FTS operators never throw syntax errors.
        val acdc = repo.search("AC/DC")
        assertEquals(listOf("AC/DC"), acdc.artists.map { it.name })
        assertTrue(repo.search("""--- *** ::: "OR" NOT""").songs.isEmpty())
        assertTrue(repo.search("   ").albums.isEmpty())
    }

    @Test
    fun detailsOrderingPlaylistsAndRandomSongs() {
        seedTwoServers()

        val abbeyCid = CanonicalId("srv-a", "alb-abbey").encode()
        val detail = repo.albumDetail(abbeyCid)
        assertNotNull(detail)
        assertEquals(listOf("Come Together", "Something"), detail.song.map { it.title })
        assertEquals(listOf("GBAYE0601690"), detail.song.first().isrc)
        assertEquals(CanonicalId("srv-a", "art-beatles").encode(), detail.song.first().artists.single().id)

        // Playlist preserves explicit entry order ("Something" before "Come Together").
        val plCid = CanonicalId("srv-a", "pl-classics").encode()
        val plDetail = repo.playlistDetail(plCid)
        assertNotNull(plDetail)
        assertEquals(listOf("Something", "Come Together"), plDetail.entry.map { it.title })

        // Single song lookup and randomSongs with filter.
        assertEquals("Paranoid Android", repo.song(CanonicalId("srv-b", "bs-paranoid").encode())?.title)
        val randomB = repo.randomSongs(SourceFilter(setOf("srv-b")), limit = 10)
        assertEquals(setOf("Taxman", "Paranoid Android"), randomB.map { it.title }.toSet())

        // Sorting checks.
        assertEquals("OK Computer", repo.albums(AlbumSort.FREQUENT, limit = 1).single().name)
        assertEquals("Revolver", repo.albums(AlbumSort.RECENT, limit = 1).single().name)
    }

    @Test
    fun atomicResyncRemovesDeletedTracksAndBumpsRevision() {
        seedTwoServers()
        val revBefore = repo.revision.value

        // Re-sync Server A with "Something" deleted and a new song added.
        val updatedA = LibrarySnapshot(
            artists = listOf(Artist("art-beatles", "The Beatles", albumCount = 1, musicBrainzId = "mbid-beatles")),
            albums = listOf(Album("alb-abbey", "Abbey Road", artist = "The Beatles", artistId = "art-beatles", songCount = 2)),
            songs = listOf(
                Song("s-come", "Come Together", artist = "The Beatles", artistId = "art-beatles", album = "Abbey Road", albumId = "alb-abbey", track = 1),
                Song("s-here", "Here Comes the Sun", artist = "The Beatles", artistId = "art-beatles", album = "Abbey Road", albumId = "alb-abbey", track = 7),
            ),
            playlists = emptyList(),
            nextCursor = "cursor-a-2",
        )
        db.replaceServerLibrary("srv-a", updatedA, syncedAtMs = 3_000L)

        assertEquals(revBefore + 1, repo.revision.value)
        assertEquals("cursor-a-2", db.serverSyncCursor("srv-a"))
        assertNull(repo.song(CanonicalId("srv-a", "s-something").encode()))
        assertTrue(repo.search("Something", SourceFilter(setOf("srv-a"))).songs.isEmpty())
        assertEquals(listOf("Here Comes the Sun"), repo.search("Sun").songs.map { it.title })

        // Server B remains completely untouched.
        assertEquals(listOf("OK Computer", "Revolver"), repo.albums(AlbumSort.ALPHABETICAL_BY_NAME, SourceFilter(setOf("srv-b"))).map { it.name })
    }

    @Test
    fun deleteServerLibraryLeavesOtherServerUntouched() {
        seedTwoServers()
        val revBefore = repo.revision.value

        db.deleteServerLibrary("srv-a")

        assertEquals(revBefore + 1, repo.revision.value)
        assertTrue(repo.albums(filter = SourceFilter(setOf("srv-a"))).isEmpty())
        assertTrue(repo.artists(SourceFilter(setOf("srv-a"))).isEmpty())
        assertTrue(repo.playlists(SourceFilter(setOf("srv-a"))).isEmpty())
        assertTrue(repo.search("Abbey").albums.isEmpty())

        // Server B data and FTS index are intact.
        assertEquals(listOf("OK Computer", "Revolver"), repo.albums(AlbumSort.ALPHABETICAL_BY_NAME).map { it.name })
        assertEquals(listOf("Paranoid Android"), repo.search("Paranoid").songs.map { it.title })
        assertEquals(listOf("Deep Focus"), repo.playlists().map { it.name })
    }

    @Test
    fun queriesFavouritesTopRatedHistoryGenresAndDecades() {
        seedTwoServers()
        val comeTogether = CanonicalId("srv-a", "s-come").encode()
        val paranoid = CanonicalId("srv-b", "bs-paranoid").encode()

        db.updateSongStarred(comeTogether, "2026-12-31T01:00:00Z")
        db.updateSongStarred(paranoid, "2026-12-31T02:00:00Z")
        assertEquals(listOf("Paranoid Android", "Come Together"), repo.favouriteSongs().map { it.title })

        db.updateSongStarred(paranoid, null)
        assertEquals(listOf("Come Together"), repo.favouriteSongs().map { it.title })

        db.updateSongRating(comeTogether, 5)
        db.updateSongRating(paranoid, 4)
        assertEquals(listOf("Come Together", "Paranoid Android"), repo.topRatedSongs().map { it.title })
        assertEquals(listOf("Come Together"), repo.topRatedSongs(minRating = 5).map { it.title })

        db.recordSongPlayed(comeTogether, "2026-12-31T03:00:00Z")
        db.recordSongPlayed(paranoid, "2026-12-31T04:00:00Z")
        assertEquals(listOf("Paranoid Android", "Come Together"), repo.recentHistorySongs().map { it.title })

        // Decades fall back to album.year when song.year is null.
        val decades = repo.decades()
        assertTrue(decades.any { it.decade == 1960 && it.label == "1960s" })
        assertTrue(decades.any { it.decade == 1990 && it.label == "1990s" })
        assertTrue(repo.albumsByDecade(1990).any { it.name == "OK Computer" })
        assertTrue(repo.songsByDecade(1990).any { it.title == "Paranoid Android" })

        // Seed genre on a song and verify genres / songsByGenre / albumsByGenre.
        db.transaction { conn ->
            conn.prepare("UPDATE songs SET genre = 'Rock' WHERE canonical_id = ?").use {
                it.bindText(1, comeTogether)
                it.step()
            }
        }
        val genres = repo.genres()
        assertTrue(genres.any { it.name == "Rock" && it.songCount >= 1 })
        assertTrue(repo.songsByGenre("Rock").any { it.title == "Come Together" })
        assertTrue(repo.albumsByGenre("Rock").any { it.name == "Abbey Road" })
    }
}
