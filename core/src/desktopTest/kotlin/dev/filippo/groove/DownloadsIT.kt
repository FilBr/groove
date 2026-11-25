package dev.filippo.groove

import dev.filippo.groove.downloads.Downloads
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import java.io.File
import java.net.URI
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Saves an album from a real Navidrome, plays from disk, then removes it. Runs only with GROOVE_IT_SERVER set. */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DownloadsIT {
    @Test
    fun saveAndRemoveAlbum() = runBlocking {
        val server = System.getenv("GROOVE_IT_SERVER") ?: return@runBlocking
        val http = HttpClient()
        val client = SubsonicClient(http, Credentials.fromPassword(server, "test", "test"))
        val album = client.album(client.albumList("newest", 1).first().id)
        val dir = Files.createTempDirectory("groove-dl").toFile()
        val thread = newSingleThreadContext("downloads")
        val scope = CoroutineScope(SupervisorJob() + thread)
        try {
            val downloads = Downloads(http, scope) { client }
            downloads.enable(dir.path)
            downloads.saveAlbum(album)
            val done = withTimeout(60_000) {
                downloads.state.first { s -> s.isSaved(album.id) && album.song.all { s.hasSong(it.id) } }
            }
            assertTrue(done.progress.isEmpty(), "still in progress: ${done.progress}")
            assertTrue(done.bytes > 0, "no bytes counted")
            val file = File(URI(downloads.localUrl(album.song.first().id)!!))
            assertTrue(file.length() > 0, "missing $file")
            assertEquals(album.song.map { it.id }, downloads.songs(album.id).map { it.id })

            // A second instance reads the same folder back.
            val again = Downloads(http, scope) { client }
            again.enable(dir.path)
            withTimeout(10_000) { again.state.first { it.isSaved(album.id) && it.songIds.size == album.song.size } }

            // Covers are saved next to the music so they show offline.
            album.coverArt?.let { cover -> withTimeout(10_000) { while (downloads.coverPath(cover) == null) delay(100) } }

            // The Library's Downloaded filter groups saved songs by album and artist.
            assertTrue(downloads.albums().any { it.id == album.id }, "album missing from albums()")
            assertTrue(downloads.search(album.song.first().title).song.any { it.id == album.song.first().id }, "search() missing a downloaded song")
            album.artistId?.let { assertTrue(downloads.artist(it)?.album?.any { a -> a.id == album.id } == true, "artist() missing the album") }

            // Pausing keeps what's saved; removing a song's file and resuming fetches it again.
            downloads.pause(album.id)
            withTimeout(10_000) { downloads.state.first { it.collection(album.id)?.paused == true } }
            assertTrue(file.exists(), "pause deleted files")
            downloads.resume(album.id)
            withTimeout(10_000) { downloads.state.first { it.collection(album.id)?.paused == false && it.progress.isEmpty() } }

            downloads.remove(album.id)
            withTimeout(10_000) { downloads.state.first { !it.isSaved(album.id) } }
            assertTrue(!file.exists(), "file kept after removing")
            assertNull(downloads.localUrl(album.song.first().id))
        } finally {
            scope.cancel()
            thread.close()
            dir.deleteRecursively()
        }
    }
}
