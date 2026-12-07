package dev.filippo.groove.demo

import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.LibrarySnapshot
import dev.filippo.groove.provider.PlaylistSnapshot
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.LyricLine
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song

/** Deterministic offline multi-server fixture library for `--demo` mode and automated UI tests. */
object DemoFixtures {
    const val NAVIDROME_ID = "demo-navidrome"
    const val JELLYFIN_ID = "demo-jellyfin"

    private const val MBID_CHOIR = "00000000-0000-4000-8000-000000000001"

    val navidromeConfig = ServerConfig(
        id = NAVIDROME_ID,
        name = "Home Navidrome",
        type = ProviderType.OPENSUBSONIC,
        url = "http://127.0.0.1:1",
        username = "demo",
    )

    val jellyfinConfig = ServerConfig(
        id = JELLYFIN_ID,
        name = "Studio Jellyfin",
        type = ProviderType.JELLYFIN,
        url = "http://127.0.0.1:2",
        username = "demo",
    )

    val navidromeAuth: ServerAuth = ServerAuth.SubsonicToken("demo-token", "demo-salt")
    val jellyfinAuth: ServerAuth = ServerAuth.ApiKey("demo-jellyfin-key")

    fun navidromeSnapshot(): LibrarySnapshot {
        val artists = listOf(
            Artist(id = "ar-choir", name = "Choir of Young Believers", albumCount = 1, musicBrainzId = MBID_CHOIR),
            Artist(id = "ar-sade", name = "Sade", albumCount = 1),
            Artist(id = "ar-muse", name = "Muse", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "al-white",
                name = "This Is for the White in Your Eyes",
                artist = "Choir of Young Believers",
                artistId = "ar-choir",
                songCount = 2,
                duration = 560,
                year = 2008,
                genre = "Indie Folk",
                playCount = 14,
            ),
            Album(
                id = "al-sade",
                name = "The Ultimate Collection",
                artist = "Sade",
                artistId = "ar-sade",
                songCount = 2,
                duration = 510,
                year = 2011,
                genre = "Soul",
                playCount = 22,
            ),
            Album(
                id = "al-resistance",
                name = "The Resistance",
                artist = "Muse",
                artistId = "ar-muse",
                songCount = 2,
                duration = 620,
                year = 2009,
                genre = "Alternative Rock",
                playCount = 9,
            ),
        )
        val songs = listOf(
            Song(
                id = "s-hollow",
                title = "Hollow Talk",
                artist = "Choir of Young Believers",
                album = "This Is for the White in Your Eyes",
                albumId = "al-white",
                artistId = "ar-choir",
                duration = 318,
                track = 1,
                year = 2008,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "s-action",
                title = "Action/Reaction",
                artist = "Choir of Young Believers",
                album = "This Is for the White in Your Eyes",
                albumId = "al-white",
                artistId = "ar-choir",
                duration = 242,
                track = 2,
                year = 2008,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "s-smooth",
                title = "Smooth Operator",
                artist = "Sade",
                album = "The Ultimate Collection",
                albumId = "al-sade",
                artistId = "ar-sade",
                duration = 258,
                track = 1,
                year = 2011,
                genre = "Soul",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 48000,
                artists = listOf(ArtistRef("ar-sade", "Sade")),
            ),
            Song(
                id = "s-ordinary",
                title = "No Ordinary Love",
                artist = "Sade",
                album = "The Ultimate Collection",
                albumId = "al-sade",
                artistId = "ar-sade",
                duration = 252,
                track = 2,
                year = 2011,
                genre = "Soul",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("ar-sade", "Sade")),
            ),
            Song(
                id = "s-uprising",
                title = "Uprising",
                artist = "Muse",
                album = "The Resistance",
                albumId = "al-resistance",
                artistId = "ar-muse",
                duration = 304,
                track = 1,
                year = 2009,
                genre = "Alternative Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("ar-muse", "Muse")),
            ),
            Song(
                id = "s-ibelong",
                title = "I Belong to You",
                artist = "Muse",
                album = "The Resistance",
                albumId = "al-resistance",
                artistId = "ar-muse",
                duration = 316,
                track = 2,
                year = 2009,
                genre = "Alternative Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("ar-muse", "Muse")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "pl-focus", name = "Late Night Focus", songCount = 3),
                songRemoteIds = listOf("s-hollow", "s-smooth", "s-action"),
            ),
        )
        return LibrarySnapshot(artists = artists, albums = albums, songs = songs, playlists = playlists)
    }

    fun jellyfinSnapshot(): LibrarySnapshot {
        val artists = listOf(
            // Same MusicBrainz ID as Navidrome to verify cross-server artist merging in demo & tests.
            Artist(id = "jf-ar-choir", name = "Choir of Young Believers", albumCount = 1, musicBrainzId = MBID_CHOIR),
            Artist(id = "jf-ar-greenday", name = "Green Day", albumCount = 1),
        )
        val albums = listOf(
            Album(
                id = "jf-al-rhine",
                name = "Rhine Gold",
                artist = "Choir of Young Believers",
                artistId = "jf-ar-choir",
                songCount = 2,
                duration = 490,
                year = 2012,
                genre = "Indie Folk",
                playCount = 7,
            ),
            Album(
                id = "jf-al-idiot",
                name = "American Idiot",
                artist = "Green Day",
                artistId = "jf-ar-greenday",
                songCount = 2,
                duration = 435,
                year = 2004,
                genre = "Punk Rock",
                playCount = 18,
            ),
        )
        val songs = listOf(
            Song(
                id = "jf-s-sedated",
                title = "Sedated",
                artist = "Choir of Young Believers",
                album = "Rhine Gold",
                albumId = "jf-al-rhine",
                artistId = "jf-ar-choir",
                duration = 240,
                track = 1,
                year = 2012,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
                artists = listOf(ArtistRef("jf-ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "jf-s-patricia",
                title = "Patricia's Thirst",
                artist = "Choir of Young Believers",
                album = "Rhine Gold",
                albumId = "jf-al-rhine",
                artistId = "jf-ar-choir",
                duration = 250,
                track = 2,
                year = 2012,
                genre = "Indie Folk",
                suffix = "flac",
                bitDepth = 16,
                samplingRate = 44100,
                artists = listOf(ArtistRef("jf-ar-choir", "Choir of Young Believers")),
            ),
            Song(
                id = "jf-s-toomuch",
                title = "Too Much Too Soon",
                artist = "Green Day",
                album = "American Idiot",
                albumId = "jf-al-idiot",
                artistId = "jf-ar-greenday",
                duration = 212,
                track = 1,
                year = 2004,
                genre = "Punk Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("jf-ar-greenday", "Green Day")),
            ),
            Song(
                id = "jf-s-holiday",
                title = "Holiday",
                artist = "Green Day",
                album = "American Idiot",
                albumId = "jf-al-idiot",
                artistId = "jf-ar-greenday",
                duration = 223,
                track = 2,
                year = 2004,
                genre = "Punk Rock",
                suffix = "mp3",
                bitRate = 320,
                artists = listOf(ArtistRef("jf-ar-greenday", "Green Day")),
            ),
        )
        val playlists = listOf(
            PlaylistSnapshot(
                playlist = Playlist(id = "jf-pl-road", name = "Road Trip", songCount = 2),
                songRemoteIds = listOf("jf-s-toomuch", "jf-s-holiday"),
            ),
        )
        return LibrarySnapshot(artists = artists, albums = albums, songs = songs, playlists = playlists)
    }

    fun defaultQueueSongs(): List<Song> {
        val nav = navidromeSnapshot().songs.map { canonicalize(NAVIDROME_ID, it) }
        val jf = jellyfinSnapshot().songs.map { canonicalize(JELLYFIN_ID, it) }
        return listOf(nav[0], jf[2], nav[2], nav[4], jf[0], jf[3])
    }

    fun lyricsFor(song: Song): Lyrics = Lyrics(
        synced = true,
        lines = listOf(
            LyricLine(0, "Echoes start as a cross in you"),
            LyricLine(6_000, "Trembling noises that would come too soon"),
            LyricLine(12_000, "Spatial movement which seems to you"),
            LyricLine(18_000, "Resonating your mask or your feud"),
            LyricLine(24_000, "Goes back to the beginning"),
            LyricLine(30_000, "Never said it was good, never said it was right"),
        ),
    )

    private fun canonicalize(serverId: String, song: Song): Song = song.copy(
        id = CanonicalId(serverId, song.id).encode(),
        albumId = song.albumId?.let { CanonicalId(serverId, it).encode() },
        artistId = song.artistId?.let { CanonicalId(serverId, it).encode() },
        artists = song.artists.map { ArtistRef(CanonicalId(serverId, it.id).encode(), it.name) },
    )
}
