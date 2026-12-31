package dev.filippo.groove.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.discover.AlbumAcquire
import dev.filippo.groove.discover.DiscoverTrack
import dev.filippo.groove.discover.RemoteAlbum
import dev.filippo.groove.discover.RemoteTrack
import dev.filippo.groove.discover.SoulSyncState
import dev.filippo.groove.discover.TrackAcquire
import kotlin.time.Clock
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Home("Home"), Discover("Discover"), Search("Search"), Library("Library"), Settings("Settings") }

enum class LibrarySection(val label: String, val hasLayout: Boolean = true) {
    Albums("Albums"),
    Artists("Artists"),
    Playlists("Playlists"),
    Favourites("Favourites", hasLayout = false),
    Genres("Genres", hasLayout = false),
    Years("Years", hasLayout = false),
    History("History", hasLayout = false),
    ;
    companion object {
        val layoutSections: List<LibrarySection> = entries.filter { it.hasLayout }
    }
}

sealed interface Screen {
    data class Root(val tab: Tab) : Screen
    data class Album(val id: String) : Screen
    data class Artist(val id: String) : Screen
    data class Playlist(val id: String) : Screen
    data class Genre(val name: String) : Screen
    data class Decade(val decade: Int) : Screen
    data class Shelf(val type: String, val title: String) : Screen
    data class SettingsPage(val section: SettingsSection) : Screen
    data class RemoteAlbum(val album: dev.filippo.groove.discover.RemoteAlbum) : Screen
    data class RemoteArtist(val artist: dev.filippo.groove.discover.RemoteArtist) : Screen
    data class DiscoverMix(val key: String) : Screen
    data class DiscoverPlaylist(val playlist: dev.filippo.groove.discover.DiscoverPlaylist) : Screen
}

/** Compose-side navigation and UI state around the shared core. */
class AppState(val core: GrooveCore, /** App version (and build), shown under About. */ val version: String) {
    /** Active section in the desktop two-pane Settings screen. */
    var settingsSection by mutableStateOf(SettingsSection.Account)

    /** Mirrors core.setupDone as Compose state. */
    var setupDone by mutableStateOf(core.setupDone.value)
        private set
    /** Where the setup flow is; back to the first step whenever setup starts again. */
    var setupPage by mutableStateOf(SetupPage.first)

    /** Asks for the permission needed to read the Wi-Fi name (Android); null where it isn't available. */
    var requestWifiName: (() -> Unit)? = null
    /** Launches a QR scanner (Android) and delivers the scanned payload; null where unavailable. */
    var onScanQr: ((onResult: (String) -> Unit) -> Unit)? = null
    /** Loudness of a song in evenly spaced slices, 0..1, for the waveform seek bar; null where it isn't available. */
    var waveform: (suspend (Song) -> FloatArray?)? = null
    /** Disabled on Google Play builds; controls the in-app updater banner and Settings row. */
    var updatesEnabled = true
    var preferAppImage = false
    var updateDownloadDir: String? = null
    var onInstallUpdate: ((String) -> Unit)? = null
    var updateState by mutableStateOf(core.updater.state.value)
        private set
    var includePreReleases by mutableStateOf(core.updater.includePreReleases.value)
        private set

    fun setPreReleasesEnabled(on: Boolean) {
        if (!updatesEnabled) return
        core.updater.setIncludePreReleases(on)
        includePreReleases = on
    }

    val showUpdateHeader: Boolean
        get() {
            if (!updatesEnabled) return false
            return when (val s = updateState) {
                is dev.filippo.groove.update.UpdateState.Available -> !s.dismissed
                is dev.filippo.groove.update.UpdateState.Downloading -> true
                is dev.filippo.groove.update.UpdateState.Ready -> true
                else -> false
            }
        }

    fun checkForUpdates(manual: Boolean = true) {
        if (!updatesEnabled) return
        core.updater.check(version, preferAppImage, manual)
    }

    fun downloadUpdate(release: dev.filippo.groove.update.UpdateRelease) {
        val dir = updateDownloadDir ?: return
        core.updater.download(release, dir)
    }

    fun installUpdate(filePath: String) {
        onInstallUpdate?.invoke(filePath)
    }

    fun dismissUpdate(version: String) = core.updater.dismiss(version)
    fun cancelUpdateDownload() = core.updater.cancelDownload()
    val prefs = Prefs(core).also { activePrefs = it }
    private var waveformState by mutableStateOf(core.waveformSeekBar)
    var waveformSeekBar: Boolean
        get() = waveformState
        set(value) { core.waveformSeekBar = value; waveformState = value }

    /** Credited artists to pick from, shown when a song with several is tapped. */
    var artistChoice by mutableStateOf<List<ArtistRef>?>(null)
    private var artistChoiceInLibrary = false

    /** Opens the song's artist, or asks which one when several are credited. */
    fun openArtist(song: Song, inLibrary: Boolean = false) {
        val refs = song.artists.distinctBy { it.id }
        if (refs.size > 1) {
            artistChoiceInLibrary = inLibrary
            artistChoice = refs
            return
        }
        goToArtist(refs.firstOrNull()?.id ?: song.artistId ?: return, inLibrary)
    }

    fun goToArtist(id: String, inLibrary: Boolean = artistChoiceInLibrary) {
        artistChoice = null
        if (inLibrary) select(Tab.Library)
        navigate(Screen.Artist(id))
    }
    private val stacks: Map<Tab, SnapshotStateList<Screen>> = Tab.entries.associateWith { mutableStateListOf<Screen>(Screen.Root(it)) }

    var tab by mutableStateOf(Tab.Home)
        private set
    var librarySection by mutableStateOf(LibrarySection.Albums)
    var searchQuery by mutableStateOf("")

    /** Set to open the keyboard on the search field; the field clears it once focused. */
    var focusSearch by mutableStateOf(false)
    var searchFocusNonce by mutableStateOf(0)
        private set
    private val focusedInputs = mutableSetOf<Any>()
    var textInputFocused by mutableStateOf(false)
        private set

    fun setTextInputFocused(owner: Any, focused: Boolean) {
        if (focused) focusedInputs += owner else focusedInputs -= owner
        textInputFocused = focusedInputs.isNotEmpty()
    }

    fun triggerSearchFocus() {
        lyricsOpen = false
        playerOpen = false
        openSearch()
        focusSearch = true
        searchFocusNonce++
    }

    /** Closes the topmost overlay or pops one screen; returns true if anything was handled. */
    fun handleEscape(): Boolean = when {
        searchOpen -> { closeSearch(); true }
        lyricsOpen -> { lyricsOpen = false; true }
        playerOpen -> { playerOpen = false; true }
        selection.isNotEmpty() -> { selection.clear(); true }
        queueOpen -> { queueOpen = false; true }
        stack.size > 1 -> { goBack(); true }
        else -> false
    }

    /** Offline copies, as Compose state so rows can derive just their own song's status. */
    var downloads by mutableStateOf(core.downloads.state.value)
        private set

    /** Offline mode is on or the server can't be reached; only downloaded songs play. */
    var offline by mutableStateOf(core.offline.value)
        private set

    /** Present when a SoulSync instance is configured. */
    var soulSync by mutableStateOf(core.soulSync.value)
        private set

    /** Whether pages show SoulSync music that isn't in the library. */
    var showMissing by mutableStateOf(core.showMissing)
        private set

    fun updateShowMissing(on: Boolean) {
        core.showMissing = on
        showMissing = on
    }

    /** Offline mode hides SoulSync too: nothing it shows can be requested or played. */
    val discoverEnabled: Boolean get() = soulSync != null && showMissing && !offline

    /** Tabs shown in the navigation; Discover needs SoulSync. */
    var soulSyncUnavailable by mutableStateOf(core.soulSyncUnavailable.value)
        private set
    /** The Discover tab, hidden while SoulSync can't be reached and nothing is saved. */
    val discoverShown: Boolean get() = discoverEnabled && !soulSyncUnavailable
    val tabs: List<Tab> get() = Tab.entries.filter { it != Tab.Discover || discoverShown }

    /** SoulSync's wishlist and downloads, refreshed while a SoulSync page is on screen. */
    var acquire by mutableStateOf<SoulSyncState?>(null)
        private set
    private var acquireAt = 0L
    private var completedDownloads: Set<String>? = null
    private var arrivalJob: Job? = null

    /** Albums and tracks currently being added to the wishlist. */
    val requesting = mutableStateListOf<String>()

    init {
        core.scope.launch { core.soulSync.collect { soulSync = it; acquire = null; completedDownloads = null } }
        core.scope.launch { core.soulSyncUnavailable.collect { soulSyncUnavailable = it } }
        core.scope.launch { core.updater.state.collect { updateState = it } }
        core.scope.launch { core.updater.includePreReleases.collect { includePreReleases = it } }
        core.scope.launch {
            core.setupDone.collect { done ->
                if (!done) setupPage = SetupPage.first
                setupDone = done
            }
        }
        core.scope.launch { core.downloads.state.collect { downloads = it } }
        core.scope.launch { core.syncRevision.collect { showMissing = core.showMissing } }
        core.scope.launch {
            core.offline.collect { off ->
                // Back online: pages showing saved copies load fresh.
                if (offline && !off) libraryVersion++
                offline = off
            }
        }
    }

    /** Library shows only downloaded albums, artists and playlists; always on while offline. */
    var downloadedOnly by mutableStateOf(false)

    val showDownloaded: Boolean get() = downloadedOnly || offline

    fun openDownloads() {
        select(Tab.Library)
        downloadedOnly = true
    }

    /** False while the screen is off or the app is hidden; pauses UI tickers such as the ambient drift. */
    var visible by mutableStateOf(true)

    /** Full-screen now playing (phone) or the lyrics/queue panel (desktop). */
    var playerOpen by mutableStateOf(false)
    var playerPage by mutableStateOf(PlayerPage.Cover)

    /** Bumped to make visible pages reload from the server. */
    var libraryVersion by mutableIntStateOf(0)
        private set

    /** Bumped when the skipped versions or how pages show them change. */
    var variantRevision by mutableIntStateOf(0)

    /** Palette of the page being viewed (album, artist); tints the backdrop instead of the playing song. */
    var pagePalette by mutableStateOf<Palette?>(null)
        private set
    private var paletteOwner: Any? = null

    val stack: List<Screen> get() = stacks.getValue(tab)
    val screen: Screen get() = stack.last()
    val canGoBack: Boolean get() = if (!setupDone) setupPage != SetupPage.first else selection.isNotEmpty() || playerOpen || stack.size > 1 || tab != Tab.Home

    /** Tracks picked in a list; while non-empty, tapping a row toggles it instead of playing. */
    val selection = mutableStateListOf<Song>()

    /** Songs waiting for a playlist choice; non-null shows the picker. */
    var playlistTarget by mutableStateOf<List<Song>?>(null)

    var message by mutableStateOf<String?>(null)
        private set
    private var messageJob: Job? = null

    fun showMessage(text: String) {
        message = text
        messageJob?.cancel()
        messageJob = core.scope.launch { delay(3_500); message = null }
    }

    fun toggleSelected(song: Song) {
        val i = selection.indexOfFirst { it.id == song.id }
        if (i >= 0) selection.removeAt(i) else selection.add(song)
    }

    fun addToPlaylist(playlistId: String, name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.addToPlaylist(playlistId, songs) }
                .onSuccess { showMessage("Added ${tracks(songs.size)} to $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't add to $name") }
        }
    }

    fun makePlaylist(name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.makePlaylist(name, songs) }
                .onSuccess { showMessage("Created $name with ${tracks(songs.size)}"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't create $name") }
        }
    }

    fun removeFromPlaylist(playlistId: String, name: String, index: Int) {
        core.scope.launch {
            runCatching { core.removeFromPlaylist(playlistId, listOf(index)) }
                .onSuccess { showMessage("Removed from $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't remove from $name") }
        }
    }

    fun setPlaylistSongs(playlistId: String, name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.setPlaylistSongs(playlistId, songs) }
                .onSuccess { showMessage("Saved the order of $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't reorder $name") }
        }
    }

    private fun tracks(n: Int) = if (n == 1) "1 track" else "$n tracks"

    fun select(tab: Tab) {
        val before = here
        selection.clear()
        val stack = stacks.getValue(tab)
        if (tab == Tab.Search) {
            when {
                // Tapping Search on its own page starts a new search; from another tab, an empty search gets the keyboard.
                this.tab == tab && stack.size == 1 -> { searchQuery = ""; focusSearch = true }
                this.tab != tab && stack.size == 1 && searchQuery.isBlank() -> focusSearch = true
            }
        }
        if (this.tab == tab) stack.let { while (it.size > 1) it.removeAt(it.lastIndex) }
        this.tab = tab
        playerOpen = false
        record(before)
    }

    fun navigate(screen: Screen) {
        val before = here
        selection.clear()
        stacks.getValue(tab).add(screen)
        playerOpen = false
        lyricsOpen = false
        record(before)
    }

    /** Search shortcut shown in the wide search field, e.g. "Ctrl+F"; null where there's no keyboard shortcut. */
    var searchShortcut: String? = null

    /** Wide layout: the queue slide-over and the lyrics card. */
    var queueOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)

    /** Wide layout: the top search field's text, its dropdown and the row picked with the arrow keys. */
    var searchText by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var searchHighlight by mutableStateOf<Int?>(null)
    val onSearchResults: Boolean get() = tab == Tab.Search && stack.size == 1

    fun openSearch() {
        searchHighlight = null
        searchOpen = true
        lyricsOpen = false
    }

    /** Hides the dropdown and puts the field back to the results page's query. */
    fun closeSearch() {
        searchOpen = false
        searchHighlight = null
        searchText = if (tab == Tab.Search) searchQuery else ""
    }

    /** Wide layout: this device's playback volume, 0..1; null where the app can't set it. */
    var setVolume: ((Float) -> Unit)? = null
    /** Desktop libmpv ReplayGain hook; null on platforms whose audio engine doesn't support ReplayGain. */
    var setReplayGain: ((dev.filippo.groove.player.ReplayGainMode) -> Unit)? = null
    /** Desktop audio output device hooks; null on mobile platforms. */
    var listAudioDevices: (() -> List<dev.filippo.groove.player.AudioOutputDevice>)? = null
    var setAudioOutputDevice: ((String) -> Unit)? = null
    var setAudioExclusive: ((Boolean) -> Unit)? = null
    /** True when Continuity volume reports/controls OS system volume instead of in-app gain. */
    var systemVolumeControlled = false
    var volume by mutableStateOf(1f)
        private set

    var autoplay by mutableStateOf(core.autoplay)
        private set

    fun setAutoplayEnabled(on: Boolean) {
        core.autoplay = on
        autoplay = on
    }

    fun changeVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        setVolume?.invoke(volume)
        if (!systemVolumeControlled) core.reportLocalVolume((volume * 100f).toInt())
        core.saveSetting("volume", if (volume == 1f) null else volume.toString())
    }

    /** Applies the saved volume once the platform has set [setVolume]. */
    fun restoreVolume() {
        volume = core.setting("volume")?.toFloatOrNull() ?: 1f
        setVolume?.invoke(volume)
        if (!systemVolumeControlled) core.reportLocalVolume((volume * 100f).toInt())
    }

    /** Wide layout's place: tab, library section, page stack and search, for browser-style back and forward. */
    data class Place(val tab: Tab, val section: LibrarySection, val stack: List<Screen>, val query: String)

    private val history = mutableStateListOf<Place>()
    private val ahead = mutableStateListOf<Place>()
    val canGoBackWide: Boolean get() = history.isNotEmpty() || searchOpen
    val canGoForward: Boolean get() = ahead.isNotEmpty()
    private val here: Place get() = Place(tab, librarySection, stack.toList(), searchQuery)

    private fun record(before: Place) {
        if (searchOpen) closeSearch()
        if (here == before) return
        history.add(before)
        if (history.size > 200) history.removeAt(0)
        ahead.clear()
    }

    /** Wide sidebar: a section's root page, leaving whatever was open. */
    fun openRoot(tab: Tab, section: LibrarySection? = null, query: String = "") {
        val before = here
        selection.clear()
        stacks.getValue(tab).let { while (it.size > 1) it.removeAt(it.lastIndex) }
        this.tab = tab
        section?.let { librarySection = it }
        searchQuery = query
        lyricsOpen = false
        record(before)
    }

    /** Wide sidebar: a playlist as its own place, like the Mac's. */
    fun openPlaylistRoot(id: String) {
        val before = here
        selection.clear()
        val s = stacks.getValue(Tab.Library)
        while (s.size > 1) s.removeAt(s.lastIndex)
        s.add(Screen.Playlist(id))
        tab = Tab.Library
        searchQuery = ""
        lyricsOpen = false
        record(before)
    }

    /** Wide search field: the first keystroke opens the results page; later ones update it in place. */
    fun search(query: String) {
        if (tab != Tab.Search || stack.size > 1) {
            val before = here
            stacks.getValue(Tab.Search).let { while (it.size > 1) it.removeAt(it.lastIndex) }
            tab = Tab.Search
            lyricsOpen = false
            searchQuery = query
            record(before)
        }
        searchQuery = query
    }

    fun goBack() {
        if (searchOpen) { closeSearch(); return }
        if (lyricsOpen) { lyricsOpen = false; return }
        val previous = history.removeLastOrNull() ?: return
        ahead.add(here)
        restore(previous)
    }

    fun goForward() {
        val next = ahead.removeLastOrNull() ?: return
        history.add(here)
        restore(next)
    }

    private fun restore(place: Place) {
        selection.clear()
        lyricsOpen = false
        val s = stacks.getValue(place.tab)
        s.clear()
        s.addAll(place.stack)
        tab = place.tab
        librarySection = place.section
        searchQuery = place.query
        closeSearch()
    }

    fun back() {
        val s = stacks.getValue(tab)
        when {
            !setupDone -> setupPage.previous?.let { setupPage = it }
            selection.isNotEmpty() -> selection.clear()
            playerOpen && playerPage != PlayerPage.Cover -> playerPage = PlayerPage.Cover
            playerOpen -> playerOpen = false
            s.size > 1 -> s.removeAt(s.lastIndex)
            tab != Tab.Home -> tab = Tab.Home
        }
    }

    /** Internal hook registered by App() to clear Coil's memory & disk caches before libraryVersion increments. */
    internal var onClearCoilCache: (suspend () -> Unit)? = null
    /** Optional platform callback to wipe extra disk cover caches (e.g. Android car-covers) before reload. */
    var onClearImageCache: (suspend () -> Unit)? = null

    fun refresh() {
        core.clearMetadataCache()
        clearPaletteCache()
        core.scope.launch {
            runCatching { onClearCoilCache?.invoke() }
            runCatching { onClearImageCache?.invoke() }
            libraryVersion++
        }
    }

    // Local edits shown until the next reload brings the server's values.
    private val ratings = mutableStateMapOf<String, Int>()
    private val stars = mutableStateMapOf<String, Boolean>()

    fun rating(id: String, server: Int?): Int = ratings[id] ?: server ?: 0

    /** Setting the current rating again clears it. */
    fun setRating(id: String, server: Int?, value: Int) {
        val new = if (rating(id, server) == value) 0 else value
        ratings[id] = new
        core.scope.launch { runCatching { core.setRating(id, new) } }
    }

    fun isStarred(song: Song): Boolean = stars[song.id] ?: (song.starred != null)

    fun toggleStar(song: Song) {
        val new = !isStarred(song)
        stars[song.id] = new
        core.scope.launch { runCatching { core.setStarred(song.id, new) } }
    }

    /** Plays a song tapped in a list according to Settings → Playback → Tapping/Double-clicking a song. */
    fun activateSong(songs: List<Song>, index: Int) {
        val song = songs.getOrNull(index) ?: return
        when (prefs.tapPlaysOnlySong) {
            SongActivateAction.List -> core.playSongs(songs, index)
            SongActivateAction.Song -> core.playSongs(listOf(song), 0)
            SongActivateAction.Radio -> {
                core.startSongRadio(song)
                showMessage("Starting radio from ${song.title}")
            }
        }
    }

    /** Plays a single standalone song (e.g. from Search) respecting Song Radio mode. */
    fun activateSingleSong(song: Song) {
        if (prefs.tapPlaysOnlySong == SongActivateAction.Radio) {
            core.startSongRadio(song)
            showMessage("Starting radio from ${song.title}")
        } else {
            core.playSongs(listOf(song), 0)
        }
    }

    fun playAlbum(id: String) {
        core.scope.launch {
            runCatching { core.loadAlbum(id)?.song.orEmpty() }.onSuccess { if (it.isNotEmpty()) core.playSongs(it) }
        }
    }

    fun playAlbumNext(id: String, name: String? = null) {
        core.scope.launch {
            runCatching { core.loadAlbum(id)?.song.orEmpty() }.onSuccess {
                if (it.isNotEmpty()) {
                    core.playNext(it)
                    if (!name.isNullOrBlank()) showMessage("Playing $name next")
                }
            }
        }
    }

    fun addAlbumToQueue(id: String, name: String? = null) {
        core.scope.launch {
            runCatching { core.loadAlbum(id)?.song.orEmpty() }.onSuccess {
                if (it.isNotEmpty()) {
                    core.addToQueue(it)
                    if (!name.isNullOrBlank()) showMessage("Added $name to the queue")
                }
            }
        }
    }

    fun playPlaylist(id: String) {
        core.scope.launch {
            runCatching { core.loadPlaylist(id)?.entry.orEmpty() }.onSuccess { if (it.isNotEmpty()) core.playSongs(it) }
        }
    }

    fun playArtist(id: String) {
        core.scope.launch {
            runCatching {
                val detail = core.cachedUnifiedArtist(id) ?: core.client.value?.artist(id) ?: return@runCatching emptyList()
                detail.album.flatMap { core.loadAlbum(it.id)?.song.orEmpty() }
            }.onSuccess { if (it.isNotEmpty()) core.playSongs(it) }
        }
    }

    fun playArtistRadio(id: String, name: String? = null) {
        core.scope.launch {
            val songs = runCatching {
                val client = core.client.value ?: return@runCatching emptyList()
                val remoteId = dev.filippo.groove.provider.CanonicalId.parse(id)?.remoteId ?: id
                client.artistRadio(remoteId, count = 50)
            }.getOrDefault(emptyList())
            if (songs.isNotEmpty()) {
                core.playSongs(songs)
                if (!name.isNullOrBlank()) showMessage("Starting $name radio")
            } else {
                showMessage("Couldn't start artist radio")
            }
        }
    }

    fun setPagePalette(palette: Palette?, owner: Any) {
        paletteOwner = owner
        pagePalette = palette
    }

    fun clearPagePalette(owner: Any) {
        if (paletteOwner != owner) return
        paletteOwner = null
        pagePalette = null
    }

    /** Keeps wishlist and download status fresh while the calling page is on screen. */
    suspend fun followSoulSync() {
        while (soulSync != null) {
            refreshSoulSync()
            delay(if (acquire?.busy == true) 4_000 else 15_000)
        }
    }

    suspend fun refreshSoulSync(force: Boolean = false) {
        if (soulSync == null || offline) return
        val now = Clock.System.now().toEpochMilliseconds()
        if (!force && now - acquireAt < 3_000) return
        acquireAt = now
        val state = runCatching { core.soulSyncState() }.getOrNull() ?: return
        acquire = state
        val done = state.completedIds
        if (completedDownloads?.let { !it.containsAll(done) } == true) {
            core.scanForArrivals()
            libraryArrivals()
        }
        completedDownloads = done
    }

    /** Reloads now and a few more times, since Navidrome may take a while to scan new files. */
    private fun libraryArrivals() {
        arrivalJob?.cancel()
        arrivalJob = core.scope.launch {
            for (wait in listOf(0L, 15L, 45L, 120L)) {
                delay(wait * 1000)
                libraryVersion++
            }
        }
    }

    fun status(track: RemoteTrack): TrackAcquire? = acquire?.track(track)
    fun status(album: RemoteAlbum): AlbumAcquire? = acquire?.album(album)

    val discoverName: String get() = soulSync?.backend?.displayName ?: "Discovery"
    val discoverQueue: String get() = soulSync?.backend?.queueLabel ?: "wishlist"

    private fun run(keys: List<String>, block: suspend () -> String) {
        if (keys.any { it in requesting }) return
        requesting.addAll(keys)
        core.scope.launch {
            try {
                showMessage(block())
                refreshSoulSync(force = true)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                showMessage(e.message ?: "$discoverName request failed")
            } finally {
                requesting.removeAll(keys)
            }
        }
    }

    private fun added(n: Int, what: String) =
        if (n == 0) "Already in your library or $discoverQueue"
        else "Added $what to the $discoverName $discoverQueue"

    /** Requests an album's tracks (all of them when [trackIds] is empty). */
    fun request(album: RemoteAlbum, trackIds: List<String> = emptyList()) {
        val ss = soulSync ?: return
        run(listOf(if (trackIds.size == 1) trackIds[0] else album.id)) { ss.request(album, trackIds).let { added(it, tracks(it)) } }
    }

    /** Requests a single track. */
    fun request(track: RemoteTrack) {
        val ss = soulSync ?: return
        run(listOf(track.id)) {
            added(ss.requestTrack(track), "“${track.title}”")
        }
    }

    /** Requests recommendations; [key] marks the whole set as busy. */
    fun requestDiscover(list: List<DiscoverTrack>, key: String? = null) {
        val ss = soulSync ?: return
        if (list.isEmpty()) return
        run(listOfNotNull(key) + list.map { it.id }) {
            val n = ss.discovery.request(list)
            added(n, if (list.size == 1) "“${list[0].title}”" else tracks(n))
        }
    }

    fun requestAlbums(albums: List<RemoteAlbum>) {
        val ss = soulSync ?: return
        if (albums.isEmpty()) return
        run(albums.map { it.id }) {
            val n = ss.requestAlbums(albums)
            "Added ${tracks(n)} from ${if (albums.size == 1) albums[0].title else "${albums.size} albums"} to the $discoverName $discoverQueue"
        }
    }

    fun unwish(status: TrackAcquire, title: String) {
        val ss = soulSync ?: return
        val id = status.wishlistId ?: return
        run(listOf(id)) { ss.removeTrack(id); "Removed “$title” from the $discoverQueue" }
    }

    fun unwish(album: RemoteAlbum) {
        val ss = soulSync ?: return
        run(listOf(album.id)) { ss.removeAlbum(album); "Removed ${album.title} from the $discoverQueue" }
    }

    fun logout() {
        core.logout()
        stacks.values.forEach { s -> while (s.size > 1) s.removeAt(s.lastIndex) }
        tab = Tab.Home
        playerOpen = false
    }
}

enum class PlayerPage { Cover, Lyrics, Queue }

/** Tints the backdrop with this page's palette while it's on screen. */
@Composable
fun PagePalette(app: AppState, palette: Palette?) {
    val owner = remember { Any() }
    DisposableEffect(palette) {
        app.setPagePalette(palette, owner)
        onDispose { app.clearPagePalette(owner) }
    }
}
