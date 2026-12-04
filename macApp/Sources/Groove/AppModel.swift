import SwiftUI
import AppKit
import MediaPlayer
import Network
import GrooveCore
import Observation
import Security

private final class Observer: NSObject, StateObserver {
    let block: (Any?) -> Void
    init(_ block: @escaping (Any?) -> Void) { self.block = block }
    func onChange(value: Any?) { block(value) }
}

/// Swift-side view of the Kotlin core, kept up to date through flow observers.
@MainActor @Observable
final class AppModel {
    let core: GrooveCore

    /// Ids of the skipped versions album and artist pages dim or hide; observed through [variantRevision].
    func variantIds(_ songs: [Song]) -> Set<String> {
        _ = variantRevision
        return core.variantIds(songs: songs)
    }

    func variantsChanged() { variantRevision += 1 }
    let engine: AVEngine

    private(set) var client: SubsonicClient?
    private(set) var now: NowPlaying
    private(set) var hub: HubSettings
    private(set) var devices: [DeviceInfo] = []
    private(set) var activeDeviceId: String?
    private(set) var hubConnected = false
    private(set) var hubError: String?
    private(set) var hubEnabled = false
    /** Speakers found on the network, the one playing now, and the last casting problem. */
    private(set) var castTargets: [CastTarget] = []
    private(set) var allSpeakers: [CastTarget] = []
    private(set) var hiddenSpeakers: Set<String> = []
    private(set) var castTarget: CastTarget?
    private(set) var elsewhere: Elsewhere?
    private(set) var sidecarConnected = false
    private(set) var castSearching = false
    private(set) var castError: String?
    /** The speaker's volume (0–100) while casting, once it's known. */
    private(set) var castVolume: Int?
    private(set) var haUsingLocal = false
    private(set) var soulSyncUsingLocal = false
    private(set) var soulSyncUnavailable = false
    /** The volume the controls show and change: the speaker's while casting, this Mac's otherwise. */
    var outputVolume: Double {
        get { castTarget != nil ? Double(castVolume ?? 0) / 100 : volume }
        set {
            if castTarget != nil {
                // A stray click high on the slider shouldn't blast the speaker; dragging still gets there.
                let target = Int((newValue * 100).rounded())
                let next = min(target, (castVolume ?? 0) + 15)
                castVolume = next
                core.cast.setVolume(percent: Int32(next))
            } else {
                volume = newValue
            }
        }
    }
    var autoplay = false {
        didSet { core.autoplay = autoplay }
    }
    private(set) var scrobbling = true

    var volume: Double = UserDefaults.standard.object(forKey: "volume") as? Double ?? 1 {
        didSet {
            engine.volume = Float(volume)
            UserDefaults.standard.set(volume, forKey: "volume")
        }
    }
    /// Position that keeps ticking between remote updates.
    private(set) var position: Int64 = 0
    private(set) var palette: Palette = .fallback
    /// Palette of the page being viewed (album, artist), which tints the backdrop instead of the playing song.
    private(set) var pagePalette: Palette?
    private(set) var lyrics: Lyrics?
    private(set) var lyricsLoading = false
    /// Index of the synced lyric line being sung, or -1; changes only when the line does.
    private(set) var lyricLine = -1
    @ObservationIgnored private var lyricTimer: Timer?
    private(set) var soulSync: SoulSyncClient?
    /** Latest SoulSync wishlist and downloads, refreshed while discovery views are on screen. */
    private(set) var acquire: SoulSyncState?
    /// Bumped to make visible pages reload from the server (Cmd+R, or new downloads arriving).
    private(set) var libraryVersion = 0
    /// Multi-server configs, sync progress, source filter, and local SQLite library revision.
    private(set) var servers: [ServerConfig] = []
    private(set) var syncStatus: [String: any SyncStatus] = [:]
    private(set) var sourceFilter: SourceFilter = SourceFilter.companion.ALL
    private(set) var libraryRevision: Int64 = 0
    var enabledServers: [ServerConfig] { servers.filter(\.enabled) }
    var useUnifiedLibrary: Bool {
        _ = (servers, sourceFilter, libraryRevision)
        return core.useUnifiedLibrary()
    }
    var sourceFilterKey: String { sourceFilter.serverIds.sorted().joined(separator: ",") }
    func setSourceFilter(_ serverIds: Set<String>) {
        core.setSourceFilter(filter: SourceFilter(serverIds: serverIds))
    }
    /// Bumped when the skipped versions or how album pages show them change.
    private(set) var variantRevision = 0
    private(set) var sync: SyncState?
    /// This device finished or skipped the setup shown after signing in.
    private(set) var setupDone = true
    /// Bumped when a connection is saved or removed, so views reading core settings that aren't flows refresh.
    private(set) var connectionRevision = 0
    func connectionsChanged() { connectionRevision += 1 }
    /// Reads core settings that aren't flows, again whenever a connection or synced setting changes.
    func connections<T>(_ read: (GrooveCore) -> T) -> T {
        _ = (connectionRevision, syncRevision)
        return read(core)
    }
    /// Bumps when another device changed a synced setting, so settings pages reload.
    private(set) var syncRevision = 0
    var playlists: [Playlist] = []
    /// Bumped after editing playlists so the sidebar reloads them.
    private(set) var playlistsVersion = 0
    @ObservationIgnored private var completedDownloads: Set<String>?
    @ObservationIgnored private var arrivalRefresh: Task<Void, Never>?
    /** Albums and tracks currently being added to the wishlist. */
    private(set) var requesting: Set<String> = []
    private(set) var toast: String?
    /// Albums and playlists saved for offline listening.
    var downloads: DownloadsState
    /// Offline mode is on or the server can't be reached; only downloaded songs play.
    private(set) var offline = false
    private(set) var offlineOnly = false
    /// Library shows only downloaded albums, artists and playlists; always on while offline.
    var downloadedOnly = false
    var showDownloaded: Bool { downloadedOnly || offline }
    /// Percent received of songs downloading now, in 5% steps, kept apart so chunk updates only touch views that show progress.
    var downloadActive: [String: Int] = [:]

    static let downloadsFolder: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "Downloads")
    }()

    static let libraryDbFile: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let dir = base.appending(path: "Groove")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appending(path: "library.db")
    }()

    var showMissing = true {
        didSet { core.showMissing = showMissing }
    }
    /** Whether pages should look for music that isn't in the library. */
    /// Offline mode hides SoulSync too: nothing it shows can be requested or played.
    var discoverEnabled: Bool { soulSync != nil && showMissing && !offline }
    /// The Discover page, hidden while SoulSync can't be reached and nothing is saved.
    var discoverShown: Bool { discoverEnabled && !soulSyncUnavailable }
    @ObservationIgnored private var acquireStamp = Date.distantPast
    @ObservationIgnored private var toastTask: Task<Void, Never>?

    @ObservationIgnored private var watches: [Watch] = []
    @ObservationIgnored private let pathMonitor = NWPathMonitor()
    private(set) var localServer = ""
    private(set) var homeWifi: [String] = []
    /** Current Wi-Fi name: nil when unknown, "" when not on Wi-Fi. */
    private(set) var wifiName: String?
    private(set) var wifiDenied = false
    @ObservationIgnored let wifi = WifiName()
    private(set) var usingLocal = false
    @ObservationIgnored private var hubWatches: [Watch] = []
    @ObservationIgnored private var ticker: Timer?
    @ObservationIgnored private var artworkURL: String?
    @ObservationIgnored private var songId: String?
    @ObservationIgnored private var pagePaletteOwner: UUID?
    @ObservationIgnored private var positionStamp = Date()

    var deviceId: String { core.deviceId }
    var current: Song? { now.current }
    var isRemote: Bool { now.remoteDeviceName != nil }
    /** Another device or a speaker playing this session, for "Playing on …" labels. */
    var playingOn: String? { now.remoteDeviceName ?? castTarget?.name }
    var ambientPalette: Palette { pagePalette ?? palette }

    func setPagePalette(_ palette: Palette, owner: UUID) {
        pagePaletteOwner = owner
        pagePalette = palette
    }

    func clearPagePalette(owner: UUID) {
        guard pagePaletteOwner == owner else { return }
        pagePaletteOwner = nil
        pagePalette = nil
    }

    init() {
        var headers: [String: String] = [:]
        let engine = AVEngine { headers }
        self.engine = engine
        core = GrooveCore(
            store: DefaultsStore(),
            engine: engine,
            platform: "macos",
            defaultDeviceName: Host.current().localizedName ?? "Mac",
            cache: DiskCache(),
            libraryDbPath: Self.libraryDbFile.path
        )
        now = core.nowPlaying.value as! NowPlaying
        downloads = core.downloads.state.value as! DownloadsState
        autoplay = core.autoplay
        scrobbling = (core.scrobbling.value as? KotlinBoolean)?.boolValue ?? true
        hub = core.hub.value as! HubSettings
        showMissing = core.showMissing

        var firstPath = true
        pathMonitor.pathUpdateHandler = { [weak self] _ in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self else { return }
                    self.readWifi()
                    // The monitor reports the current path right away; startup already checks it.
                    if firstPath { firstPath = false } else { self.core.networkChanged() }
                }
            }
        }
        wifi.onAuthorizationChange = { [weak self] in self?.readWifi() }
        pathMonitor.start(queue: .main)

        for (name, active) in [(NSApplication.didBecomeActiveNotification, true), (NSApplication.didResignActiveNotification, false)] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak core] _ in
                core?.focused = active
            }
        }
        // Hidden, minimized or covered: Continuity slows down, and stops polling once paused for a while.
        NotificationCenter.default.addObserver(forName: NSApplication.didChangeOcclusionStateNotification, object: nil, queue: .main) { [weak core] _ in
            MainActor.assumeIsolated { core?.foreground = NSApp.occlusionState.contains(.visible) }
        }

        watches = [
            watch(core.client) { [unowned self] (c: SubsonicClient?) in
                client = c
                headers = c?.credentials.headers ?? [:]
            },
            watch(core.nowPlaying) { [unowned self] (n: NowPlaying?) in
                guard let n else { return }
                let changed = !Self.sameExceptPosition(n, now)
                let jumped = abs(n.positionMs - livePosition(at: Date())) > 1500
                if changed { now = n }
                if position != n.positionMs { position = n.positionMs }
                positionStamp = Date()
                if n.current?.id != songId { songChanged(n.current) }
                if changed || jumped {
                    updateLyricLine()
                    updateNowPlayingInfo()
                }
            },
            watch(core.hub) { [unowned self] (h: HubSettings?) in if let h { hub = h } },
            watch(core.localServer) { [unowned self] (s: String?) in localServer = s ?? "" },
            watch(core.homeWifi) { [unowned self] (w: [String]?) in
                homeWifi = w ?? []
                if !homeWifi.isEmpty { wifi.requestAccess() }
            },
            watch(core.usingLocal) { [unowned self] (b: KotlinBoolean?) in usingLocal = b?.boolValue ?? false },
            watch(core.offline) { [unowned self] (b: KotlinBoolean?) in
                let now = b?.boolValue ?? false
                // Back online: pages showing saved copies load fresh.
                if offline && !now { libraryVersion += 1 }
                if now != offline { offline = now }
            },
            watch(core.offlineOnly) { [unowned self] (b: KotlinBoolean?) in offlineOnly = b?.boolValue ?? false },
            watch(core.scrobbling) { [unowned self] (b: KotlinBoolean?) in scrobbling = b?.boolValue ?? true },
            watch(core.continuity) { [unowned self] (c: Continuity?) in bindHub(c) },
            watch(core.cast.targets) { [unowned self] (t: [CastTarget]?) in castTargets = t ?? [] },
            watch(core.cast.allTargets) { [unowned self] (t: [CastTarget]?) in allSpeakers = t ?? [] },
            watch(core.cast.hidden) { [unowned self] (h: Set<String>?) in hiddenSpeakers = h ?? [] },
            watch(core.cast.active) { [unowned self] (t: CastTarget?) in castTarget = t },
            watch(core.elsewhere) { [unowned self] (e: Elsewhere?) in elsewhere = e },
            watch(core.sidecarConnected) { [unowned self] (b: KotlinBoolean?) in sidecarConnected = b?.boolValue ?? false },
            watch(core.cast.haUsingLocal) { [unowned self] (v: KotlinBoolean?) in haUsingLocal = v?.boolValue ?? false },
            watch(core.sync.state) { [unowned self] (s: SyncState?) in sync = s },
            watch(core.setupDone) { [unowned self] (b: KotlinBoolean?) in setupDone = b?.boolValue ?? true },
            watch(core.syncRevision) { [unowned self] (r: KotlinInt?) in
                guard let r, r.intValue != syncRevision else { return }
                syncRevision = r.intValue
                showMissing = core.showMissing
                variantRevision += 1
            },
            watch(core.soulSyncUsingLocal) { [unowned self] (v: KotlinBoolean?) in soulSyncUsingLocal = v?.boolValue ?? false },
            watch(core.soulSyncUnavailable) { [unowned self] (v: KotlinBoolean?) in soulSyncUnavailable = v?.boolValue ?? false },
            watch(core.cast.volume) { [unowned self] (v: KotlinInt?) in castVolume = v?.intValue },
            watch(core.cast.searching) { [unowned self] (b: KotlinBoolean?) in castSearching = b?.boolValue ?? false },
            watch(core.cast.error) { [unowned self] (e: String?) in
                castError = e
                if let e { showToast(e) }
            },
            watch(core.downloads.state) { [unowned self] (d: DownloadsState?) in
                guard let d else { return }
                if d.collections != downloads.collections || d.progress != downloads.progress || d.songIds != downloads.songIds || d.bytes != downloads.bytes ||
                    d.cached != downloads.cached || d.cacheBytes != downloads.cacheBytes {
                    downloads = d
                }
                let active = d.active.mapValues { Int($0.floatValue * 20) * 5 }
                if active != downloadActive { downloadActive = active }
            },
            watch(core.soulSync) { [unowned self] (c: SoulSyncClient?) in
                soulSync = c
                acquire = nil
                acquireStamp = .distantPast
            },
            watch(core.servers) { [unowned self] (s: [ServerConfig]?) in servers = s ?? [] },
            watch(core.syncStatus) { [unowned self] (m: [String: any SyncStatus]?) in syncStatus = m ?? [:] },
            watch(core.sourceFilter) { [unowned self] (f: SourceFilter?) in if let f { sourceFilter = f } },
            watch(core.library.revision) { [unowned self] (r: KotlinLong?) in
                guard let r, r.int64Value != libraryRevision else { return }
                libraryRevision = r.int64Value
            },
        ]
        #if DEBUG
        if let url = ProcessInfo.processInfo.environment["GROOVE_SOULSYNC"] { core.previewSoulSync(url: url, apiKey: "preview") }
        #endif
        ticker = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, let remote = self.now.remote, remote.state.playing else { return }
                self.position = remote.positionNow()
                self.positionStamp = Date()
                self.updateLyricLine()
            }
        }
        engine.volume = Float(volume)
        setUpRemoteCommands()
        // Test copies share these defaults, so they must not overwrite the real session.
        if ProcessInfo.processInfo.environment["GROOVE_DEBUG"] == nil {
            core.downloads.enable(directory: Self.downloadsFolder.path)
            core.resumeLastSession()
            core.startBackgroundSync()
        }
    }

    /// Position ticks every half second; only other changes should re-render views that read `now`.
    private static func sameExceptPosition(_ a: NowPlaying, _ b: NowPlaying) -> Bool {
        a.index == b.index && a.playing == b.playing && a.durationMs == b.durationMs && a.shuffle == b.shuffle && a.repeat == b.repeat &&
            a.remoteDeviceName == b.remoteDeviceName && a.remote == b.remote &&
            (a.queue as NSArray === b.queue as NSArray || a.queue == b.queue)
    }

    private func watch<T>(_ flow: any Kotlinx_coroutines_coreStateFlow, _ block: @escaping (T?) -> Void) -> Watch {
        ObserveKt.observe(flow: flow, observer: Observer { value in
            MainActor.assumeIsolated { block(value as? T) }
        })
    }

    private func bindHub(_ c: Continuity?) {
        hubWatches.forEach { $0.cancel() }
        hubWatches = []
        hubEnabled = c != nil
        devices = []
        activeDeviceId = nil
        hubConnected = false
        guard let c else { return }
        hubWatches = [
            watch(c.devices) { [unowned self] (d: [DeviceInfo]?) in devices = d ?? [] },
            watch(c.activeDeviceId) { [unowned self] (id: String?) in activeDeviceId = id },
            watch(c.connected) { [unowned self] (v: KotlinBoolean?) in hubConnected = v?.boolValue ?? false },
            watch(c.lastError) { [unowned self] (e: String?) in hubError = e },
        ]
    }

    /// Playback position extrapolated to `date`, smooth enough for synced lyrics.
    func livePosition(at date: Date) -> Int64 {
        guard now.playing else { return position }
        return min(position + Int64(date.timeIntervalSince(positionStamp) * 1000), max(now.durationMs, position))
    }

    /// Sets `lyricLine` from the live position and wakes up again exactly when the next line starts.
    private func updateLyricLine() {
        lyricTimer?.invalidate()
        lyricTimer = nil
        guard let lines = lyrics?.lines, lyrics?.synced == true, !lines.isEmpty else {
            if lyricLine != -1 { lyricLine = -1 }
            return
        }
        let pos = livePosition(at: Date())
        let line = lines.lastIndex { $0.start <= pos } ?? -1
        if line != lyricLine { lyricLine = line }
        guard now.playing, line + 1 < lines.count else { return }
        let wait = max(Double(lines[line + 1].start - pos) / 1000, 0.02) + 0.01
        lyricTimer = Timer.scheduledTimer(withTimeInterval: wait, repeats: false) { [weak self] _ in
            MainActor.assumeIsolated { self?.updateLyricLine() }
        }
    }

    private func songChanged(_ song: Song?) {
        songId = song?.id
        lyrics = nil
        lyricsLoading = song != nil
        guard let song else {
            palette = .fallback
            return
        }
        let sid = serverId(of: song.id)
        Task {
            let result = try? await core.lyrics(song: song)
            guard songId == song.id else { return }
            lyrics = result
            lyricsLoading = false
            updateLyricLine()
        }
        Task {
            guard let url = coverURL(song.coverArt, size: 300, serverId: sid) else { palette = .fallback; return }
            let p = await ImageLoader.shared.palette(url, headers: coverHeaders(coverArt: song.coverArt, serverId: sid))
            guard songId == song.id else { return }
            palette = p
        }
    }

    // MARK: Actions

    func login(server: String, username: String, password: String, headers: [String: String]) async throws {
        try await core.login(serverUrl: server, username: username, password: password, headers: headers)
    }

    func setUpFromDevice(code: String) async throws {
        try await core.setUpFromDevice(code: code)
    }

    func logout() { core.logout() }
    func saveDeviceName(_ name: String) { core.saveHub(settings: HubSettings(url: hub.url, token: hub.token, deviceName: name)) }
    func play(_ songs: [Song], at index: Int = 0, shuffle: Bool = false) {
        core.playSongs(songs: songs, startIndex: Int32(index), shuffle: shuffle)
    }
    /// Playing a song from a track list: the list from there, or only that song (Settings → Playback).
    func playTrack(_ songs: [Song], at index: Int) {
        guard songs.indices.contains(index) else { return }
        if UserDefaults.standard.string(forKey: UIKey.doubleClick) == "song" { play([songs[index]]) } else { play(songs, at: index) }
    }
    func playAlbum(_ id: String, shuffle: Bool = false) {
        Task { if let album = try? await core.loadAlbum(id: id) { play(album.song, shuffle: shuffle) } }
    }
    func toggle() { core.toggle() }
    func next() { core.next() }
    func previous() { core.previous() }
    func toggleShuffle() { core.toggleShuffle() }
    func cycleRepeat() { core.cycleRepeat() }
    func seek(to ms: Int64) {
        position = ms
        positionStamp = Date()
        core.seekTo(ms: ms)
        updateLyricLine()
    }
    func skip(to index: Int) { core.skipTo(index: Int32(index)) }
    func addToQueue(_ songs: [Song]) {
        core.addToQueue(songs: songs)
        showToast(songs.count == 1 ? "Added \(songs[0].title) to the queue" : "Added \(Self.tracks(songs.count)) to the queue")
    }
    func playNext(_ songs: [Song]) {
        core.playNext(songs: songs)
        showToast(songs.count == 1 ? "Playing \(songs[0].title) next" : "Playing \(Self.tracks(songs.count)) next")
    }
    func moveInQueue(from: Int, to: Int) { core.moveInQueue(from: Int32(from), to: Int32(to)) }
    func removeFromQueue(_ index: Int) { core.removeFromQueue(index: Int32(index)) }
    func readWifi() {
        wifiDenied = wifi.denied
        wifiName = wifi.current()
        core.wifiChanged(name: wifiName)
    }

    func saveHomeWifi(_ names: [String]) {
        core.saveHomeWifi(names: names)
        wifi.requestAccess()
        readWifi()
    }

    func playOn(_ device: DeviceInfo) { core.playOn(targetDeviceId: device.id) }
    func castTo(_ target: CastTarget) { core.cast.castTo(target: target) }
    func stopCasting() { core.cast.stopCasting(resume: true, then: {}) }
    func findSpeakers() {
        lastSpeakerSearch = .now
        core.cast.refresh()
    }

    private var lastSpeakerSearch = Date.distantPast

    /// Refreshes speakers as the picker is about to open, at most every 15 s.
    func findSpeakersIfStale() {
        if !castSearching, Date.now.timeIntervalSince(lastSpeakerSearch) > 15 { findSpeakers() }
    }

    var playingHere: Bool { castTarget == nil && (activeDeviceId == nil || activeDeviceId == deviceId) }
    func playHere() { core.playOn(targetDeviceId: deviceId) }

    private var ratingOverrides: [String: Int] = [:]
    private var starOverrides: [String: Bool] = [:]

    func rating(_ song: Song) -> Int { rating(id: song.id, fallback: Int(song.userRating?.int32Value ?? 0)) }
    func rating(id: String, fallback: Int) -> Int { ratingOverrides[id] ?? fallback }
    func isStarred(_ song: Song) -> Bool { starOverrides[song.id] ?? (song.starred != nil) }

    /// Clicking the current rating again clears it.
    func setRating(_ song: Song, _ value: Int) {
        setRating(id: song.id, current: rating(song), value)
    }

    func setRating(id: String, current: Int, _ value: Int) {
        let new = current == value ? 0 : value
        ratingOverrides[id] = new
        Task { _ = try? await core.setRating(id: id, rating: Int32(new)) }
    }

    func toggleStar(_ song: Song) {
        let new = !isStarred(song)
        starOverrides[song.id] = new
        Task { _ = try? await core.setStarred(id: song.id, starred: new) }
    }

    func serverId(of entityId: String?) -> String? {
        core.serverIdOf(entityId: entityId)
    }

    func coverURL(_ coverArt: String?, size: Int32 = 300, serverId: String? = nil) -> URL? {
        let resolved = core.coverUrl(coverArt: coverArt, size: size, serverId: serverId)
            ?? client?.coverUrl(coverArt: coverArt, size: size)
        return resolved.flatMap(URL.init(string:))
    }

    func coverHeaders(coverArt: String?, serverId: String? = nil) -> [String: String] {
        let h = core.coverAuthHeaders(coverArt: coverArt, serverId: serverId)
        return h.isEmpty ? imageHeaders : h
    }

    func coverCacheKey(_ coverArt: String, serverId: String? = nil) -> String {
        core.coverCacheKey(coverArt: coverArt, serverId: serverId)
    }

    var imageHeaders: [String: String] { client?.credentials.headers ?? [:] }

    // MARK: Control Center / media keys

    private func setUpRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in self?.runCommand { if !$0.now.playing { $0.toggle() } } ?? .commandFailed }
        center.pauseCommand.addTarget { [weak self] _ in self?.runCommand { if $0.now.playing { $0.toggle() } } ?? .commandFailed }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in self?.runCommand { $0.toggle() } ?? .commandFailed }
        center.nextTrackCommand.addTarget { [weak self] _ in self?.runCommand { $0.next() } ?? .commandFailed }
        center.previousTrackCommand.addTarget { [weak self] _ in self?.runCommand { $0.previous() } ?? .commandFailed }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            return self?.runCommand { $0.seek(to: Int64(event.positionTime * 1000)) } ?? .commandFailed
        }
    }

    private nonisolated func runCommand(_ action: @escaping @MainActor (AppModel) -> Void) -> MPRemoteCommandHandlerStatus {
        DispatchQueue.main.async { MainActor.assumeIsolated { action(self) } }
        return .success
    }

    private func updateNowPlayingInfo() {
        let info = MPNowPlayingInfoCenter.default()
        guard let song = now.current else {
            info.nowPlayingInfo = nil
            info.playbackState = .stopped
            return
        }
        var dict: [String: Any] = [
            MPMediaItemPropertyTitle: song.title,
            MPMediaItemPropertyArtist: song.artist ?? "",
            MPMediaItemPropertyAlbumTitle: song.album ?? "",
            MPMediaItemPropertyPlaybackDuration: Double(now.durationMs) / 1000,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(now.positionMs) / 1000,
            MPNowPlayingInfoPropertyPlaybackRate: now.playing ? 1.0 : 0.0,
        ]
        let sid = serverId(of: song.id)
        let art = coverURL(song.coverArt, size: 600, serverId: sid)
        if let art, art.absoluteString == artworkURL, let existing = info.nowPlayingInfo?[MPMediaItemPropertyArtwork] {
            dict[MPMediaItemPropertyArtwork] = existing
        } else if let art {
            artworkURL = art.absoluteString
            let hdrs = coverHeaders(coverArt: song.coverArt, serverId: sid)
            Task {
                guard let image = await ImageLoader.shared.image(art, headers: hdrs),
                      artworkURL == art.absoluteString else { return }
                var updated = info.nowPlayingInfo ?? [:]
                updated[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                info.nowPlayingInfo = updated
            }
        }
        info.nowPlayingInfo = dict
        info.playbackState = now.playing ? .playing : .paused
    }
}

/// Settings in UserDefaults; credentials go to the Keychain instead.
final class DefaultsStore: NSObject, KeyValueStore {
    private let defaults = UserDefaults.standard
    private let keychain = Keychain(service: Bundle.main.bundleIdentifier ?? "dev.filippo.groove")
    private var secrets: [String: String?] = [:]
    private let lock = NSLock()

    func read(key: String) -> String? {
        guard SecretKeys.shared.isSecret(key: key) else { return defaults.string(forKey: key) }
        lock.lock(); defer { lock.unlock() }
        if let cached = secrets[key] { return cached }
        var value = keychain.read(key)
        if value == nil, let legacy = defaults.string(forKey: key) {
            value = legacy
            if keychain.write(key, legacy) { defaults.removeObject(forKey: key) }
        }
        secrets[key] = .some(value)
        return value
    }

    func write(key: String, value: String?) {
        guard SecretKeys.shared.isSecret(key: key) else {
            if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            return
        }
        lock.lock(); defer { lock.unlock() }
        if let value, !keychain.write(key, value) {
            defaults.set(value, forKey: key)
        } else {
            if value == nil { keychain.delete(key) }
            defaults.removeObject(forKey: key)
        }
        secrets[key] = .some(value)
    }
}

/// Generic-password items of one service in the login Keychain.
struct Keychain {
    let service: String

    private func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
    }

    func read(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    func write(_ account: String, _ value: String) -> Bool {
        let data = Data(value.utf8)
        let status = SecItemUpdate(query(account) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }
        var q = query(account)
        q[kSecValueData as String] = data
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }

    func delete(_ account: String) { SecItemDelete(query(account) as CFDictionary) }
}

/// Stores API responses as files under ~/Library/Caches/<bundle id>/api.
final class DiskCache: NSObject, ResponseCache {
    private let dir: URL = {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "api")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }()

    func read(key: String) -> String? { try? String(contentsOf: dir.appending(path: key), encoding: .utf8) }
    func write(key: String, body: String) { try? body.write(to: dir.appending(path: key), atomically: true, encoding: .utf8) }
}

// MARK: - SoulSync

extension AppModel {
    /// Keeps wishlist and download status fresh while the calling view is on screen.
    func followSoulSync() async {
        while !Task.isCancelled, soulSync != nil {
            await refreshSoulSync()
            try? await Task.sleep(for: .seconds(acquire?.busy == true ? 4 : 15))
        }
    }

    func refreshSoulSync(force: Bool = false) async {
        guard soulSync != nil, !offline else { return }
        if !force, Date().timeIntervalSince(acquireStamp) < 3 { return }
        acquireStamp = Date()
        guard let state = try? await core.soulSyncState() else { return }
        acquire = state
        let done = state.completedIds
        if let seen = completedDownloads, !done.isSubset(of: seen) {
            core.scanForArrivals()
            libraryArrivals()
        }
        completedDownloads = done
    }

    func refreshLibrary() { libraryVersion += 1 }

    /// Reloads now and a few more times, since Navidrome may take a while to scan new files.
    private func libraryArrivals() {
        arrivalRefresh?.cancel()
        arrivalRefresh = Task { [weak self] in
            for delay in [0, 15, 45, 120] {
                try? await Task.sleep(for: .seconds(delay))
                guard !Task.isCancelled else { return }
                self?.refreshLibrary()
            }
        }
    }

    func status(_ track: RemoteTrack) -> TrackAcquire? { acquire?.track(track: track) }
    func status(_ album: RemoteAlbum) -> AlbumAcquire? { acquire?.album(album: album) }

    /// Wishlists an album's tracks (all of them when `tracks` is empty).
    func request(_ album: RemoteAlbum, tracks: [String] = []) {
        guard let soulSync else { return }
        let key = tracks.count == 1 ? tracks[0] : album.id
        run(key) {
            let added = try await soulSync.request(album: album, trackIds: tracks).intValue
            return added == 0 ? "Already in your library or wishlist" : "Added \(Self.tracks(added)) to the SoulSync wishlist"
        }
    }

    /// Wishlists a search result track, looking up its album first.
    func request(_ track: RemoteTrack) {
        guard let soulSync else { return }
        run(track.id) {
            let detail = try await soulSync.albumById(id: track.albumId, title: track.albumTitle, artist: track.artist)
            let added = try await soulSync.request(album: detail.album, trackIds: [track.id]).intValue
            return added == 0 ? "Already in your library or wishlist" : "Added “\(track.title)” to the SoulSync wishlist"
        }
    }

    /// Wishlists SoulSync recommendations; `key` marks the whole set as busy.
    func request(discover tracks: [DiscoverTrack], key: String? = nil) {
        guard let soulSync, !tracks.isEmpty else { return }
        run((key.map { [$0] } ?? []) + tracks.map(\.id)) {
            let added = try await soulSync.discovery.request(tracks: tracks).intValue
            if added == 0 { return "Already in your library or wishlist" }
            return tracks.count == 1 ? "Added “\(tracks[0].title)” to the SoulSync wishlist" : "Added \(Self.tracks(added)) to the SoulSync wishlist"
        }
    }

    func request(albums: [RemoteAlbum]) {
        guard let soulSync, !albums.isEmpty else { return }
        run(albums.map(\.id)) {
            let added = try await soulSync.requestAlbums(albums: albums).intValue
            let what = albums.count == 1 ? albums[0].title : "\(albums.count) albums"
            return "Added \(Self.tracks(added)) from \(what) to the SoulSync wishlist"
        }
    }

    func unwish(_ status: TrackAcquire, title: String) {
        guard let soulSync, let id = status.wishlistId else { return }
        run(id) {
            try await soulSync.removeTrack(wishlistId: id)
            return "Removed “\(title)” from the wishlist"
        }
    }

    func unwish(_ album: RemoteAlbum) {
        guard let soulSync else { return }
        run(album.id) {
            try await soulSync.removeAlbum(album: album)
            return "Removed \(album.title) from the wishlist"
        }
    }

    func addToPlaylist(_ songs: [Song], playlist: Playlist) {
        guard !songs.isEmpty else { return }
        Task {
            do {
                try await core.addToPlaylist(playlistId: playlist.id, songs: songs)
                showToast("Added \(Self.tracks(songs.count)) to \(playlist.name)")
                playlistsVersion += 1
                libraryVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    func removeFromPlaylist(_ playlist: PlaylistDetail, indices: [Int]) {
        guard !indices.isEmpty else { return }
        Task {
            do {
                try await core.removeFromPlaylist(playlistId: playlist.id, indices: indices.map { KotlinInt(int: Int32($0)) })
                showToast("Removed \(Self.tracks(indices.count)) from \(playlist.name)")
                playlistsVersion += 1
                libraryVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    func setPlaylistSongs(_ playlist: PlaylistDetail, songs: [Song]) {
        Task {
            do {
                try await core.setPlaylistSongs(playlistId: playlist.id, songs: songs)
                playlistsVersion += 1
                libraryVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    func newPlaylist(_ songs: [Song]) {
        let alert = NSAlert()
        alert.messageText = "New Playlist"
        alert.informativeText = songs.count == 1 ? "With “\(songs[0].title)”." : "With \(Self.tracks(songs.count))."
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 260, height: 24))
        field.placeholderString = "Playlist name"
        alert.accessoryView = field
        alert.addButton(withTitle: "Create")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = field
        guard alert.runModal() == .alertFirstButtonReturn else { return }
        let name = field.stringValue.trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty else { return }
        Task {
            do {
                try await core.makePlaylist(name: name, songs: songs)
                showToast("Created \(name) with \(Self.tracks(songs.count))")
                playlistsVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    func showToast(_ text: String) {
        toastTask?.cancel()
        withAnimation(.snappy) { toast = text }
        toastTask = Task {
            try? await Task.sleep(for: .seconds(3.5))
            guard !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.3)) { toast = nil }
        }
    }

    private func run(_ key: String, _ work: @escaping () async throws -> String) { run([key], work) }

    private func run(_ keys: [String], _ work: @escaping () async throws -> String) {
        guard requesting.isDisjoint(with: keys) else { return }
        requesting.formUnion(keys)
        Task {
            do { showToast(try await work()) } catch { showToast(error.localizedDescription) }
            requesting.subtract(keys)
            await refreshSoulSync(force: true)
        }
    }

    private static func tracks(_ n: Int) -> String { n == 1 ? "1 track" : "\(n) tracks" }
}
