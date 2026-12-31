import GrooveCore
import MediaPlayer
import Network
import Observation
import SwiftUI

#if os(iOS)
import AVFoundation
import UIKit
#endif

private final class Observer: NSObject, StateObserver {
    let block: (Any?) -> Void
    init(_ block: @escaping (Any?) -> Void) { self.block = block }
    func onChange(value: Any?) { block(value) }
}

/// Swift-side view of the Kotlin core, kept up to date through flow observers.
@MainActor @Observable
public final class AppModel {
    public let core: GrooveCore
    public let engine: AVEngine

    public func variantIds(_ songs: [Song]) -> Set<String> {
        _ = variantRevision
        return core.variantIds(songs: songs)
    }

    public func variantsChanged() { variantRevision += 1 }

    public private(set) var client: SubsonicClient?
    public private(set) var now: NowPlaying
    public private(set) var hub: HubSettings
    public private(set) var devices: [DeviceInfo] = []
    public private(set) var activeDeviceId: String?
    public private(set) var hubConnected = false
    public private(set) var hubError: String?
    public private(set) var hubEnabled = false
    public private(set) var castTargets: [CastTarget] = []
    public private(set) var allSpeakers: [CastTarget] = []
    public private(set) var hiddenSpeakers: Set<String> = []
    public private(set) var castTarget: CastTarget?
    public private(set) var elsewhere: Elsewhere?
    public private(set) var sidecarConnected = false
    public private(set) var castSearching = false
    public private(set) var castError: String?
    public private(set) var castVolume: Int?
    public private(set) var remoteVolume: Int?
    public private(set) var haUsingLocal = false
    public private(set) var soulSyncUsingLocal = false
    public private(set) var aurralUsingLocal = false
    public private(set) var soulSyncUnavailable = false
    public private(set) var updateState: UpdateState = UpdateState.Idle.shared
    public private(set) var includePreReleases = false
    @ObservationIgnored public var onInstallUpdate: ((String) -> Void)?

    public var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.0.0"
    }

    public static var updatesFolder: URL {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "updates")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    public var hasUpdateHeader: Bool {
        switch updateState {
        case let avail as UpdateState.Available: return !avail.dismissed
        case is UpdateState.Downloading, is UpdateState.Ready: return true
        default: return false
        }
    }

    public func checkForUpdates(manual: Bool = true) {
        core.updater.check(currentVersion: appVersion, preferAppImage: false, manual: manual)
    }

    public func setIncludePreReleases(_ on: Bool) {
        core.updater.setIncludePreReleases(on: on)
    }

    public func downloadUpdate(_ release: UpdateRelease) {
        core.updater.download(release: release, destDir: Self.updatesFolder.path)
    }

    public func installUpdate(filePath: String) {
        onInstallUpdate?(filePath)
    }

    public func dismissUpdate(_ version: String) {
        core.updater.dismiss(version: version)
    }

    public func cancelUpdateDownload() {
        core.updater.cancelDownload()
    }

    public func setLrclibFallback(_ on: Bool) {
        core.setLrclibFallback(on: on)
    }

    public func startSleepTimer(minutes: Int) {
        core.startSleepTimer(minutes: Int32(minutes), fadeOut: true)
        showToast("Sleep timer set for \(minutes) minutes")
    }

    public func startSleepTimerEndOfTrack() {
        core.startSleepTimerEndOfTrack()
        showToast("Playback will stop at the end of this track")
    }

    public func extendSleepTimer(minutes: Int) {
        core.extendSleepTimer(minutes: Int32(minutes))
    }

    public func cancelSleepTimer() {
        core.cancelSleepTimer()
        showToast("Sleep timer off")
    }

    public var outputVolume: Double {
        get {
            if isRemote { return Double(remoteVolume ?? 0) / 100 }
            if castTarget != nil { return Double(castVolume ?? 0) / 100 }
            return volume
        }
        set {
            let clamped = min(1, max(0, newValue))
            if isRemote {
                let target = Int((clamped * 100).rounded())
                remoteVolume = target
                core.setRemoteVolume(percent: Int32(target))
            } else if castTarget != nil {
                let target = Int((clamped * 100).rounded())
                let next = min(target, (castVolume ?? 0) + 15)
                castVolume = next
                core.cast.setVolume(percent: Int32(next))
            } else {
                volume = clamped
            }
        }
    }

    public var canControlOutputVolume: Bool {
        if isRemote { return remoteVolume != nil }
        if castTarget != nil { return castVolume != nil }
        return true
    }

    public var autoplay = false {
        didSet { core.autoplay = autoplay }
    }
    public private(set) var scrobbling = true
    public private(set) var crossfadeSeconds = 0
    public private(set) var lrclibFallback = true
    public private(set) var sleepTimer = SleepTimerState(mode: .off, remainingMs: 0, totalMs: 0, fadeOut: true)
    public private(set) var mobileQuality: StreamQuality = .original
    public private(set) var downloadsWifiOnly = false
    public private(set) var networkMetered: Bool? = nil
    public private(set) var carStarredOverrides: [String: Bool] = [:]

    #if os(macOS)
    @ObservationIgnored private let macSystemVolume = MacSystemVolume()
    public private(set) var macAudioOutputDevices: [MacAudioOutputDevice] = []
    public private(set) var macActiveAudioOutputUID: String?

    public func refreshAudioOutputs() {
        macAudioOutputDevices = macSystemVolume.listOutputDevices()
        macActiveAudioOutputUID = macSystemVolume.currentOutputDeviceUID()
    }

    public func selectAudioOutput(uid: String) {
        if macSystemVolume.setOutputDevice(uid: uid) {
            macActiveAudioOutputUID = uid
            core.setAudioOutputDevice(deviceId: uid)
        }
    }
    #endif
    @ObservationIgnored private var systemVolumeControlled = false

    public var volume: Double = UserDefaults.standard.object(forKey: "volume") as? Double ?? 1 {
        didSet {
            engine.volume = Float(volume)
            UserDefaults.standard.set(volume, forKey: "volume")
            if !systemVolumeControlled {
                core.reportLocalVolume(percent: KotlinInt(int: Int32((volume * 100).rounded())))
            }
        }
    }

    #if os(iOS)
    @ObservationIgnored private var systemVolumeObserver: NSKeyValueObservation?
    @ObservationIgnored private var lastSystemVolume: Float = -1
    #endif

    public private(set) var position: Int64 = 0
    public private(set) var palette: Palette = .fallback
    public private(set) var pagePalette: Palette?
    public private(set) var lyrics: Lyrics?
    public private(set) var lyricsLoading = false
    public private(set) var lyricLine = -1
    @ObservationIgnored private var lyricTimer: Timer?
    public private(set) var soulSync: (any AcquireClient)?
    public private(set) var acquire: SoulSyncState?
    public var discoverName: String { soulSync?.backend.displayName ?? "Discovery" }
    public var discoverQueue: String { soulSync?.backend.queueLabel ?? "wishlist" }
    public private(set) var libraryVersion = 0
    public private(set) var imageRevision = 0
    public private(set) var servers: [ServerConfig] = []
    public private(set) var syncStatus: [String: any SyncStatus] = [:]
    public private(set) var sourceFilter: SourceFilter = SourceFilter.companion.ALL
    public private(set) var libraryRevision: Int64 = 0

    public var enabledServers: [ServerConfig] { servers.filter(\.enabled) }
    public var useUnifiedLibrary: Bool {
        _ = (servers, sourceFilter, libraryRevision)
        return core.useUnifiedLibrary()
    }
    public var sourceFilterKey: String { sourceFilter.serverIds.sorted().joined(separator: ",") }
    public func setSourceFilter(_ serverIds: Set<String>) {
        core.setSourceFilter(filter: SourceFilter(serverIds: serverIds))
    }

    public private(set) var variantRevision = 0
    public private(set) var sync: SyncState?
    public private(set) var setupDone = true
    public private(set) var connectionRevision = 0
    public func connectionsChanged() { connectionRevision += 1 }
    public func connections<T>(_ read: (GrooveCore) -> T) -> T {
        _ = (connectionRevision, syncRevision)
        return read(core)
    }

    public private(set) var syncRevision = 0
    public var playlists: [Playlist] = []
    public private(set) var playlistsVersion = 0
    @ObservationIgnored private var completedDownloads: Set<String>?
    @ObservationIgnored private var arrivalRefresh: Task<Void, Never>?
    public private(set) var requesting: Set<String> = []
    public private(set) var toast: String?
    public var downloads: DownloadsState
    public private(set) var offline = false
    public private(set) var offlineOnly = false
    public var downloadedOnly = false
    public var showDownloaded: Bool { downloadedOnly || offline }
    public var downloadActive: [String: Int] = [:]

    public static let downloadsFolder: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        var dir = base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "Downloads")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        excludeFromBackup(&dir)
        return dir
    }()

    public static let libraryDbFile: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        var dir = base.appending(path: "Groove")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        excludeFromBackup(&dir)
        return dir.appending(path: "library.db")
    }()

    public var showMissing = true {
        didSet { core.showMissing = showMissing }
    }
    public var discoverEnabled: Bool { soulSync != nil && showMissing && !offline }
    public var discoverShown: Bool { discoverEnabled && !soulSyncUnavailable }
    @ObservationIgnored private var acquireStamp = Date.distantPast
    @ObservationIgnored private var toastTask: Task<Void, Never>?

    @ObservationIgnored private var watches: [Watch] = []
    @ObservationIgnored private let pathMonitor = NWPathMonitor()
    public private(set) var localServer = ""
    public private(set) var homeWifi: [String] = []
    public private(set) var wifiName: String?
    public private(set) var wifiDenied = false
    @ObservationIgnored public let wifiProvider: (any WifiProvider)?
    public private(set) var usingLocal = false
    @ObservationIgnored private var hubWatches: [Watch] = []
    @ObservationIgnored private var ticker: Timer?
    @ObservationIgnored private var artworkURL: String?
    @ObservationIgnored private var nowPlayingArtwork: (url: String, artwork: MPMediaItemArtwork)?
    @ObservationIgnored private var artworkTask: Task<Void, Never>?
    @ObservationIgnored private var songId: String?
    @ObservationIgnored private var pagePaletteOwner: UUID?
    @ObservationIgnored private var positionStamp = Date()

    public var deviceId: String { core.deviceId }
    public var current: Song? { now.current }
    public var isRemote: Bool { now.remoteDeviceName != nil }
    public var playingOn: String? { now.remoteDeviceName ?? castTarget?.name }
    public var ambientPalette: Palette { pagePalette ?? palette }

    public func setPagePalette(_ palette: Palette, owner: UUID) {
        pagePaletteOwner = owner
        pagePalette = palette
    }

    public func clearPagePalette(owner: UUID) {
        guard pagePaletteOwner == owner else { return }
        pagePaletteOwner = nil
        pagePalette = nil
    }

    @MainActor
    public static var defaultPlatform: String {
        #if os(macOS)
        return "macos"
        #elseif os(iOS)
        return UIDevice.current.userInterfaceIdiom == .pad ? "ipados" : "ios"
        #else
        return "apple"
        #endif
    }

    @MainActor
    public static var defaultHostDeviceName: String {
        #if os(macOS)
        return Host.current().localizedName ?? "Mac"
        #elseif os(iOS)
        return UIDevice.current.name
        #else
        return "Apple"
        #endif
    }

    public nonisolated static var isDemoLaunch: Bool {
        UserDefaults.standard.bool(forKey: "GrooveDemoMode")
            || ProcessInfo.processInfo.arguments.contains("--demo")
            || ProcessInfo.processInfo.environment["GROOVE_DEMO"] == "1"
    }

    public init(
        platform: String? = nil,
        defaultDeviceName: String? = nil,
        wifi: (any WifiProvider)? = nil,
        demo: Bool? = nil
    ) {
        let demo = demo ?? Self.isDemoLaunch
        let resolvedPlatform = platform ?? Self.defaultPlatform
        self.wifiProvider = wifi
        var headers: [String: String] = [:]
        let avEngine = AVEngine { headers }
        self.engine = avEngine
        let activeEngine: AudioEngine = demo ? DemoAudioEngine() : avEngine
        core = GrooveCore(
            store: demo ? InMemoryKeyValueStore() : DefaultsStore(),
            engine: activeEngine,
            platform: resolvedPlatform,
            defaultDeviceName: defaultDeviceName ?? Self.defaultHostDeviceName,
            cache: demo ? nil : DiskCache(),
            libraryDbPath: demo ? LibraryDatabase.companion.IN_MEMORY_PATH : Self.libraryDbFile.path
        )
        let initialClient = core.client.value as? SubsonicClient
        now = core.nowPlaying.value as! NowPlaying
        client = initialClient
        headers = initialClient?.credentials.headers ?? [:]
        setupDone = (core.setupDone.value as? KotlinBoolean)?.boolValue ?? true
        downloads = core.downloads.state.value as! DownloadsState
        autoplay = core.autoplay
        scrobbling = (core.scrobbling.value as? KotlinBoolean)?.boolValue ?? true
        mobileQuality = (core.mobileQuality.value as? StreamQuality) ?? .original
        downloadsWifiOnly = (core.downloadsWifiOnly.value as? KotlinBoolean)?.boolValue ?? false
        hub = core.hub.value as! HubSettings
        showMissing = core.showMissing

        var firstPath = true
        pathMonitor.pathUpdateHandler = { [weak self] path in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self else { return }
                    #if os(iOS)
                    self.core.meteredChanged(metered: path.isExpensive || path.isConstrained)
                    #endif
                    self.readWifi()
                    if firstPath { firstPath = false } else { self.core.networkChanged() }
                }
            }
        }
        wifi?.onAuthorizationChange = { [weak self] in self?.readWifi() }
        pathMonitor.start(queue: .main)
        soulSyncUnavailable = (core.soulSyncUnavailable.value as? KotlinBoolean)?.boolValue ?? false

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
                if !homeWifi.isEmpty { wifiProvider?.requestAccess() }
            },
            watch(core.usingLocal) { [unowned self] (b: KotlinBoolean?) in usingLocal = b?.boolValue ?? false },
            watch(core.offline) { [unowned self] (b: KotlinBoolean?) in
                let now = b?.boolValue ?? false
                if offline && !now { libraryVersion += 1 }
                if now != offline { offline = now }
            },
            watch(core.offlineOnly) { [unowned self] (b: KotlinBoolean?) in offlineOnly = b?.boolValue ?? false },
            watch(core.scrobbling) { [unowned self] (b: KotlinBoolean?) in scrobbling = b?.boolValue ?? true },
            watch(core.crossfadeSeconds) { [unowned self] (v: KotlinInt?) in crossfadeSeconds = v?.intValue ?? 0 },
            watch(core.lrclibFallback) { [unowned self] (b: KotlinBoolean?) in lrclibFallback = b?.boolValue ?? true },
            watch(core.sleepTimer) { [unowned self] (s: SleepTimerState?) in if let s { sleepTimer = s } },
            watch(core.mobileQuality) { [unowned self] (q: StreamQuality?) in if let q { mobileQuality = q } },
            watch(core.downloadsWifiOnly) { [unowned self] (b: KotlinBoolean?) in downloadsWifiOnly = b?.boolValue ?? false },
            watch(core.networkMetered) { [unowned self] (b: KotlinBoolean?) in networkMetered = b?.boolValue },
            watch(core.carLibrary.starredOverrides) { [unowned self] (m: [String: KotlinBoolean]?) in
                carStarredOverrides = (m ?? [:]).mapValues(\.boolValue)
            },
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
            watch(core.aurralUsingLocal) { [unowned self] (v: KotlinBoolean?) in aurralUsingLocal = v?.boolValue ?? false },
            watch(core.soulSyncUnavailable) { [unowned self] (v: KotlinBoolean?) in soulSyncUnavailable = v?.boolValue ?? false },
            watch(core.updater.state) { [unowned self] (s: UpdateState?) in if let s { updateState = s } },
            watch(core.updater.includePreReleases) { [unowned self] (b: KotlinBoolean?) in includePreReleases = b?.boolValue ?? false },
            watch(core.cast.volume) { [unowned self] (v: KotlinInt?) in castVolume = v?.intValue },
            watch(core.remoteVolume) { [unowned self] (v: KotlinInt?) in remoteVolume = v?.intValue },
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
            watch(core.soulSync) { [unowned self] (c: (any AcquireClient)?) in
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
        if let url = ProcessInfo.processInfo.environment["GROOVE_AURRAL"] { core.previewAurral(url: url, apiKey: "preview") }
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
        #if os(macOS)
        let initialSysVol = macSystemVolume.currentPercent()
        systemVolumeControlled = initialSysVol != nil
        let initialReported = initialSysVol ?? Int((volume * 100).rounded())
        core.bindLocalVolume(initial: KotlinInt(int: Int32(initialReported))) { [weak self] pct in
            let target = Int(pct.intValue)
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.macSystemVolume.setPercent(target) {
                    self.systemVolumeControlled = true
                    if self.volume < 0.99 { self.volume = 1.0 }
                    self.core.reportLocalVolume(percent: KotlinInt(int: Int32(target)))
                } else {
                    self.systemVolumeControlled = false
                    let next = Double(target) / 100.0
                    if abs(self.volume - next) > 0.005 { self.volume = next }
                }
            }
        }
        macSystemVolume.startObserving { [weak self] pct in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.refreshAudioOutputs()
                if let pct {
                    self.systemVolumeControlled = true
                    self.core.reportLocalVolume(percent: KotlinInt(int: Int32(pct)))
                } else {
                    self.systemVolumeControlled = false
                    self.core.reportLocalVolume(percent: KotlinInt(int: Int32((self.volume * 100).rounded())))
                }
            }
        }
        refreshAudioOutputs()
        #else
        core.bindLocalVolume(initial: KotlinInt(int: Int32((volume * 100).rounded()))) { [weak self] pct in
            let next = Double(pct.intValue) / 100.0
            Task { @MainActor [weak self] in
                guard let self, abs(self.volume - next) > 0.005 else { return }
                self.volume = next
            }
        }
        #endif
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        lastSystemVolume = session.outputVolume
        systemVolumeObserver = session.observe(\.outputVolume, options: [.new]) { [weak self] _, change in
            guard let v = change.newValue else { return }
            Task { @MainActor [weak self] in
                guard let self else { return }
                if v > self.lastSystemVolume && self.volume < 0.99 { self.volume = 1.0 }
                self.lastSystemVolume = v
            }
        }
        #endif
        setUpRemoteCommands()
        if demo {
            let demoDir = FileManager.default.temporaryDirectory.appendingPathComponent("groove-demo-downloads", isDirectory: true)
            try? FileManager.default.createDirectory(at: demoDir, withIntermediateDirectories: true)
            core.downloads.enable(directory: demoDir.path)
            core.enterDemoMode()
            client = core.client.value as? SubsonicClient
            headers = client?.credentials.headers ?? [:]
            setupDone = (core.setupDone.value as? KotlinBoolean)?.boolValue ?? true
        } else if ProcessInfo.processInfo.environment["GROOVE_DEBUG"] == nil {
            core.downloads.enable(directory: Self.downloadsFolder.path)
            core.resumeLastSession()
            core.startBackgroundSync()
            core.updater.checkOnLaunch(currentVersion: appVersion, preferAppImage: false)
        }
    }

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

    public func livePosition(at date: Date) -> Int64 {
        guard now.playing else { return position }
        return min(position + Int64(date.timeIntervalSince(positionStamp) * 1000), max(now.durationMs, position))
    }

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

    public func login(server: String, username: String, password: String, headers: [String: String]) async throws {
        try await core.login(serverUrl: server, username: username, password: password, headers: headers)
    }

    public func useApiKey(_ key: String) async throws {
        try await core.useApiKey(key: key)
    }

    public func setUpFromDevice(code: String) async throws {
        try await core.setUpFromDevice(code: code)
    }

    public func logout() { core.logout() }
    public func saveDeviceName(_ name: String) { core.saveHub(settings: HubSettings(url: hub.url, token: hub.token, deviceName: name)) }
    public func play(_ songs: [Song], at index: Int = 0, shuffle: Bool = false) {
        core.playSongs(songs: songs, startIndex: Int32(index), shuffle: shuffle)
    }
    public func playTrack(_ songs: [Song], at index: Int) {
        guard songs.indices.contains(index) else { return }
        switch UserDefaults.standard.string(forKey: UIKey.doubleClick) {
        case "song": play([songs[index]])
        case "radio": startSongRadio(songs[index])
        default: play(songs, at: index)
        }
    }
    public func playSingleSong(_ song: Song) {
        if UserDefaults.standard.string(forKey: UIKey.doubleClick) == "radio" {
            startSongRadio(song)
        } else {
            play([song])
        }
    }
    public func playAlbum(_ id: String, shuffle: Bool = false) {
        Task { if let album = try? await core.loadAlbum(id: id) { play(album.song, shuffle: shuffle) } }
    }
    public func playAlbumNext(_ id: String) {
        Task { if let album = try? await core.loadAlbum(id: id), !album.song.isEmpty { playNext(album.song) } }
    }
    public func addAlbumToQueue(_ id: String) {
        Task { if let album = try? await core.loadAlbum(id: id), !album.song.isEmpty { addToQueue(album.song) } }
    }
    public func playPlaylist(_ id: String, shuffle: Bool = false) {
        Task { if let p = try? await core.loadPlaylist(id: id), !p.entry.isEmpty { play(p.entry, shuffle: shuffle) } }
    }
    public func playArtist(_ id: String, shuffle: Bool = false) {
        Task {
            var detail = core.cachedUnifiedArtist(idOrKey: id)
            if detail == nil { detail = try? await client?.artist(id: id) }
            guard let detail else { return }
            var songs: [Song] = []
            for album in detail.album {
                if let loaded = try? await core.loadAlbum(id: album.id) { songs += loaded.song }
            }
            if !songs.isEmpty { play(songs, shuffle: shuffle) }
        }
    }
    public func playArtistRadio(_ id: String, name: String? = nil) {
        Task {
            guard let client else { return }
            let remoteId = CanonicalId.companion.parse(raw: id)?.remoteId ?? id
            if let songs = try? await client.artistRadio(artistId: remoteId, count: 50), !songs.isEmpty {
                play(songs)
                if let name, !name.isEmpty { showToast("Starting \(name) radio") }
            } else {
                showToast("Couldn't start artist radio")
            }
        }
    }
    public func toggle() { core.toggle() }
    public func next() { core.next() }
    public func previous() { core.previous() }
    public func toggleShuffle() { core.toggleShuffle() }
    public func cycleRepeat() { core.cycleRepeat() }
    public func seek(to ms: Int64) {
        position = ms
        positionStamp = Date()
        core.seekTo(ms: ms)
        updateLyricLine()
    }
    public func skip(to index: Int) { core.skipTo(index: Int32(index)) }
    public func addToQueue(_ songs: [Song]) {
        core.addToQueue(songs: songs)
        showToast(songs.count == 1 ? "Added \(songs[0].title) to the queue" : "Added \(Self.tracks(songs.count)) to the queue")
    }
    public func playNext(_ songs: [Song]) {
        core.playNext(songs: songs)
        showToast(songs.count == 1 ? "Playing \(songs[0].title) next" : "Playing \(Self.tracks(songs.count)) next")
    }
    public func moveInQueue(from: Int, to: Int) { core.moveInQueue(from: Int32(from), to: Int32(to)) }
    public func removeFromQueue(_ index: Int) { core.removeFromQueue(index: Int32(index)) }
    public func startSongRadio(_ song: Song) {
        core.startSongRadio(song: song)
        autoplay = core.autoplay
        showToast("Starting radio from \(song.title)")
    }

    public func readWifi() {
        guard let wifiProvider else { return }
        wifiDenied = wifiProvider.denied
        wifiProvider.refreshAsync { [weak self] name in
            guard let self else { return }
            self.wifiDenied = wifiProvider.denied
            self.wifiName = name
            self.core.wifiChanged(name: name)
        }
    }

    public func saveHomeWifi(_ names: [String]) {
        core.saveHomeWifi(names: names)
        if !names.isEmpty { wifiProvider?.requestAccess() }
        readWifi()
    }

    public func playOn(_ device: DeviceInfo) { core.playOn(targetDeviceId: device.id) }
    public func castTo(_ target: CastTarget) { core.cast.castTo(target: target) }
    public func stopCasting() { core.cast.stopCasting(resume: true, then: {}) }
    public func findSpeakers() {
        lastSpeakerSearch = .now
        core.cast.refresh()
    }

    @ObservationIgnored private var lastSpeakerSearch = Date.distantPast

    public func findSpeakersIfStale() {
        if !castSearching, Date.now.timeIntervalSince(lastSpeakerSearch) > 15 { findSpeakers() }
    }

    public var playingHere: Bool { castTarget == nil && (activeDeviceId == nil || activeDeviceId == deviceId) }
    public func playHere() { core.playOn(targetDeviceId: deviceId) }

    private var ratingOverrides: [String: Int] = [:]
    private var starOverrides: [String: Bool] = [:]

    public func rating(_ song: Song) -> Int { rating(id: song.id, fallback: Int(song.userRating?.int32Value ?? 0)) }
    public func rating(id: String, fallback: Int) -> Int { ratingOverrides[id] ?? fallback }
    public func isStarred(_ song: Song) -> Bool {
        starOverrides[song.id] ?? carStarredOverrides[song.id] ?? (song.starred != nil)
    }

    public func setRating(_ song: Song, _ value: Int) {
        setRating(id: song.id, current: rating(song), value)
    }

    public func setRating(id: String, current: Int, _ value: Int) {
        let new = current == value ? 0 : value
        ratingOverrides[id] = new
        Task { _ = try? await core.setRating(id: id, rating: Int32(new)) }
    }

    public func toggleStar(_ song: Song) {
        let new = !isStarred(song)
        starOverrides[song.id] = new
        Task { _ = try? await core.setStarred(id: song.id, starred: new) }
    }

    public func serverId(of entityId: String?) -> String? {
        core.serverIdOf(entityId: entityId)
    }

    public func coverURL(_ coverArt: String?, size: Int32 = 300, serverId: String? = nil) -> URL? {
        if let saved = core.downloads.coverPath(coverArt: coverArt, serverId: serverId) {
            return URL(fileURLWithPath: saved)
        }
        let resolved = core.coverUrl(coverArt: coverArt, size: size, serverId: serverId)
            ?? client?.coverUrl(coverArt: coverArt, size: size)
        return resolved.flatMap(URL.init(string:))
    }

    public func coverHeaders(coverArt: String?, serverId: String? = nil) -> [String: String] {
        let h = core.coverAuthHeaders(coverArt: coverArt, serverId: serverId)
        return h.isEmpty ? imageHeaders : h
    }

    public func coverCacheKey(_ coverArt: String, serverId: String? = nil) -> String {
        core.coverCacheKey(coverArt: coverArt, serverId: serverId)
    }

    public var imageHeaders: [String: String] { client?.credentials.headers ?? [:] }

    // MARK: Control Center / Lock Screen / CarPlay remote commands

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
        center.changeShuffleModeCommand.addTarget { [weak self] _ in
            self?.runCommand { $0.toggleShuffle() } ?? .commandFailed
        }
        center.changeRepeatModeCommand.addTarget { [weak self] _ in
            self?.runCommand { $0.cycleRepeat() } ?? .commandFailed
        }
    }

    private nonisolated func runCommand(_ action: @escaping @MainActor (AppModel) -> Void) -> MPRemoteCommandHandlerStatus {
        DispatchQueue.main.async { MainActor.assumeIsolated { action(self) } }
        return .success
    }

    private func updateNowPlayingInfo() {
        let info = MPNowPlayingInfoCenter.default()
        guard let song = now.current else {
            artworkTask?.cancel()
            artworkTask = nil
            artworkURL = nil
            nowPlayingArtwork = nil
            info.nowPlayingInfo = nil
            #if os(macOS)
            info.playbackState = .stopped
            #endif
            return
        }
        var dict: [String: Any] = [
            MPMediaItemPropertyTitle: song.title,
            MPMediaItemPropertyArtist: song.artist ?? "",
            MPMediaItemPropertyAlbumTitle: song.album ?? "",
            MPMediaItemPropertyPlaybackDuration: Double(now.durationMs) / 1000,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(now.positionMs) / 1000,
            MPNowPlayingInfoPropertyPlaybackRate: now.playing ? 1.0 : 0.0,
            MPNowPlayingInfoPropertyPlaybackQueueIndex: Int(now.index),
            MPNowPlayingInfoPropertyPlaybackQueueCount: now.queue.count,
        ]
        let sid = serverId(of: song.id)
        let art = coverURL(song.coverArt, size: 600, serverId: sid)
        if let art {
            let urlKey = art.absoluteString
            let cacheKey = "nowplaying:\(urlKey)"
            if let ready = nowPlayingArtwork, ready.url == urlKey {
                dict[MPMediaItemPropertyArtwork] = ready.artwork
            } else if let cg = ImageLoader.shared.cached(key: cacheKey) {
                let image = PlatformImage.from(cgImage: cg)
                let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                nowPlayingArtwork = (urlKey, artwork)
                artworkURL = urlKey
                dict[MPMediaItemPropertyArtwork] = artwork
            } else if artworkURL != urlKey || artworkTask == nil {
                artworkTask?.cancel()
                artworkURL = urlKey
                nowPlayingArtwork = nil
                let hdrs = coverHeaders(coverArt: song.coverArt, serverId: sid)
                artworkTask = Task { [weak self] in
                    let image = await ImageLoader.shared.image(art, headers: hdrs, key: cacheKey)
                    guard let self, !Task.isCancelled, self.artworkURL == urlKey else { return }
                    self.artworkTask = nil
                    guard let image else {
                        // Allow the next updateNowPlayingInfo() to retry instead of sticking on a placeholder.
                        self.artworkURL = nil
                        return
                    }
                    let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                    self.nowPlayingArtwork = (urlKey, artwork)
                    var updated = info.nowPlayingInfo ?? dict
                    updated[MPMediaItemPropertyArtwork] = artwork
                    info.nowPlayingInfo = updated
                }
            }
        } else {
            artworkTask?.cancel()
            artworkTask = nil
            artworkURL = nil
            nowPlayingArtwork = nil
        }
        info.nowPlayingInfo = dict
        #if os(macOS)
        info.playbackState = now.playing ? .playing : .paused
        #endif
    }

    // MARK: - SoulSync & Playlists

    public func followSoulSync() async {
        while !Task.isCancelled, soulSync != nil {
            await refreshSoulSync()
            try? await Task.sleep(for: .seconds(acquire?.busy == true ? 4 : 15))
        }
    }

    public func refreshSoulSync(force: Bool = false) async {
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

    public func refreshLibrary(clearImages: Bool = false) {
        if clearImages {
            core.clearMetadataCache()
            Task {
                await ImageLoader.shared.clearCache()
                imageRevision += 1
                libraryVersion += 1
                artworkTask?.cancel()
                artworkTask = nil
                artworkURL = nil
                nowPlayingArtwork = nil
                updateNowPlayingInfo()
                if let song = now.current {
                    let sid = serverId(of: song.id)
                    if let url = coverURL(song.coverArt, size: 300, serverId: sid) {
                        let p = await ImageLoader.shared.palette(url, headers: coverHeaders(coverArt: song.coverArt, serverId: sid))
                        if songId == song.id { palette = p }
                    }
                }
            }
        } else {
            libraryVersion += 1
        }
    }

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

    public func status(_ track: RemoteTrack) -> TrackAcquire? { acquire?.track(track: track) }
    public func status(_ album: RemoteAlbum) -> AlbumAcquire? { acquire?.album(album: album) }

    public func request(_ album: RemoteAlbum, tracks: [String] = []) {
        guard let soulSync else { return }
        let name = soulSync.backend.displayName
        let queue = soulSync.backend.queueLabel
        let key = tracks.count == 1 ? tracks[0] : album.id
        run(key) {
            let added = try await soulSync.request(album: album, trackIds: tracks).intValue
            return added == 0 ? "Already in your library or \(queue)" : "Added \(Self.tracks(added)) to the \(name) \(queue)"
        }
    }

    public func request(_ track: RemoteTrack) {
        guard let soulSync else { return }
        let name = soulSync.backend.displayName
        let queue = soulSync.backend.queueLabel
        run(track.id) {
            let added = try await soulSync.requestTrack(track: track).intValue
            return added == 0 ? "Already in your library or \(queue)" : "Added “\(track.title)” to the \(name) \(queue)"
        }
    }

    public func request(discover tracks: [DiscoverTrack], key: String? = nil) {
        guard let soulSync, !tracks.isEmpty else { return }
        let name = soulSync.backend.displayName
        let queue = soulSync.backend.queueLabel
        run((key.map { [$0] } ?? []) + tracks.map(\.id)) {
            let added = try await soulSync.discovery.request(tracks: tracks).intValue
            if added == 0 { return "Already in your library or \(queue)" }
            return tracks.count == 1 ? "Added “\(tracks[0].title)” to the \(name) \(queue)" : "Added \(Self.tracks(added)) to the \(name) \(queue)"
        }
    }

    public func request(albums: [RemoteAlbum]) {
        guard let soulSync, !albums.isEmpty else { return }
        let name = soulSync.backend.displayName
        let queue = soulSync.backend.queueLabel
        run(albums.map(\.id)) {
            let added = try await soulSync.requestAlbums(albums: albums).intValue
            let what = albums.count == 1 ? albums[0].title : "\(albums.count) albums"
            return "Added \(Self.tracks(added)) from \(what) to the \(name) \(queue)"
        }
    }

    public func unwish(_ status: TrackAcquire, title: String) {
        guard let soulSync, let id = status.wishlistId else { return }
        let queue = soulSync.backend.queueLabel
        run(id) {
            try await soulSync.removeTrack(wishlistId: id)
            return "Removed “\(title)” from the \(queue)"
        }
    }

    public func unwish(_ album: RemoteAlbum) {
        guard let soulSync else { return }
        let queue = soulSync.backend.queueLabel
        run(album.id) {
            try await soulSync.removeAlbum(album: album)
            return "Removed \(album.title) from the \(queue)"
        }
    }

    public func addToPlaylist(_ songs: [Song], playlist: Playlist) {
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

    public func removeFromPlaylist(_ playlist: PlaylistDetail, indices: [Int]) {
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

    public func setPlaylistSongs(_ playlist: PlaylistDetail, songs: [Song]) {
        Task {
            do {
                try await core.setPlaylistSongs(playlistId: playlist.id, songs: songs)
                playlistsVersion += 1
                libraryVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    public func createPlaylist(name: String, songs: [Song]) {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return }
        Task {
            do {
                try await core.makePlaylist(name: trimmed, songs: songs)
                showToast("Created \(trimmed) with \(Self.tracks(songs.count))")
                playlistsVersion += 1
                libraryVersion += 1
            } catch { showToast(error.localizedDescription) }
        }
    }

    public func showToast(_ text: String) {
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

    public static func tracks(_ n: Int) -> String { n == 1 ? "1 track" : "\(n) tracks" }
}
