import AVFoundation
import GrooveCore
import os

/// Plays the queue with AVPlayer; reports state back to the Kotlin core.
public final class AVEngine: NSObject, AudioEngine {
    private static let log = Logger(subsystem: "dev.filippo.groove", category: "AVEngine")
    private let player = AVPlayer()
    public var avPlayer: AVPlayer { player }
    private var items: [EngineItem] = []
    private var index: Int32 = -1
    private var repeatMode: Int32 = 0
    private var listener: EngineListener?
    /// Reported as the position until AVPlayer finishes seeking, so a pending seek never reads as 0.
    private var pendingSeekMs: Int64?
    /// URL string currently loaded into `player.currentItem`, so `play()` reloads if network switching refreshed URLs while paused.
    private var loadedUrl: String?
    private let headers: () -> [String: String]
    private var timeObserver: Any?
    private var statusObservation: NSKeyValueObservation?
    private var readyObservation: NSKeyValueObservation?
    private var itemErrorObservation: NSKeyValueObservation?
    /// Play was requested while a start position waits for the item to load.
    private var playAfterSeek = false
    private var endObservers: [NSObjectProtocol] = []
    #if os(iOS)
    private var resumeAfterInterruption = false
    #endif

    public init(headers: @escaping () -> [String: String]) {
        self.headers = headers
        super.init()
        #if os(iOS)
        configureAudioSession()
        #endif
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 2), queue: .main) { [weak self] time in
            guard let self else { return }
            // Safety net in case an item still never posts didPlayToEnd and the clock runs on in silence.
            if self.pendingSeekMs == nil, self.player.rate > 0, let end = self.knownDurationMs, time.isNumeric,
               Int64(time.seconds * 1000) > end + 1500 {
                print("GrooveEngine end watchdog fired at \(Int(time.seconds * 1000))ms of \(end)ms")
                self.advance()
                return
            }
            self.report()
        }
        statusObservation = player.observe(\.timeControlStatus) { [weak self] _, _ in
            DispatchQueue.main.async { self?.report() }
        }
        let center = NotificationCenter.default
        for name in [AVPlayerItem.didPlayToEndTimeNotification, AVPlayerItem.failedToPlayToEndTimeNotification] {
            endObservers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
                guard let self, (note.object as? AVPlayerItem) === self.player.currentItem else { return }
                self.advance()
            })
        }
    }

    #if os(iOS)
    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        let center = NotificationCenter.default
        endObservers.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: session, queue: .main) { [weak self] note in
            guard let self,
                  let typeRaw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else { return }
            switch type {
            case .began:
                self.resumeAfterInterruption = self.player.timeControlStatus != .paused || self.playAfterSeek
                self.pause()
            case .ended:
                let optionsRaw = note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
                let options = AVAudioSession.InterruptionOptions(rawValue: optionsRaw)
                if self.resumeAfterInterruption && options.contains(.shouldResume) {
                    self.resumeAfterInterruption = false
                    self.play()
                }
            @unknown default:
                break
            }
        })
        endObservers.append(center.addObserver(forName: AVAudioSession.routeChangeNotification, object: session, queue: .main) { [weak self] note in
            guard let self,
                  let reasonRaw = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
                  let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw),
                  reason == .oldDeviceUnavailable else { return }
            self.pause()
        })
    }

    private func activateAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        try? session.setActive(true)
    }
    #endif

    public var volume: Float {
        get { player.volume }
        set { player.volume = newValue }
    }

    public func setListener(listener: EngineListener) {
        self.listener = listener
        report()
    }

    public func setQueue(items: [EngineItem], startIndex: Int32, startPositionMs: Int64, playWhenReady: Bool) {
        self.items = items
        start(startIndex, positionMs: startPositionMs, play: playWhenReady)
    }

    public func play() {
        let itemFailed = player.currentItem?.status == .failed
        let staleUrl = items.indices.contains(Int(index)) && loadedUrl != items[Int(index)].url
        guard index >= 0, items.indices.contains(Int(index)) else { return }
        #if os(iOS)
        activateAudioSession()
        #endif
        if readyObservation != nil && !itemFailed && !staleUrl {
            playAfterSeek = true
        } else if player.currentItem == nil || itemFailed || staleUrl || atEnd {
            let resumeMs: Int64 = atEnd ? 0 : currentPositionMs
            start(index, positionMs: resumeMs, play: true)
        } else {
            player.play()
        }
        report()
    }

    public func pause() {
        playAfterSeek = false
        player.pause()
        report()
    }

    public func seekTo(positionMs: Int64) {
        if readyObservation != nil { pendingSeekMs = positionMs } else { seek(positionMs) }
        report()
    }

    public func addItems(items new: [EngineItem]) {
        let stoppedAtEnd = Int(index) == items.count - 1 && player.timeControlStatus == .paused && atEnd
        items += new
        if stoppedAtEnd { start(index + 1, positionMs: 0, play: true) }
    }

    private func seek(_ ms: Int64) {
        pendingSeekMs = ms
        player.seek(to: CMTime(value: ms, timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, self.pendingSeekMs == ms else { return }
                self.pendingSeekMs = nil
                if self.playAfterSeek {
                    self.playAfterSeek = false
                    #if os(iOS)
                    self.activateAudioSession()
                    #endif
                    self.player.play()
                }
                self.report()
            }
        }
    }

    public func replaceQueue(items new: [EngineItem], index newIndex: Int32) {
        items = new
        index = newIndex
        report()
    }

    public func setRepeat(mode: Int32) {
        repeatMode = mode
    }

    public func skipTo(index: Int32) {
        start(index, positionMs: 0, play: true)
    }

    /// The longer of the item's own duration and the server's, so the end is still known if one is missing.
    private var knownDurationMs: Int64? {
        let server = items.indices.contains(Int(index)) ? items[Int(index)].durationMs : 0
        let own = player.currentItem.map { $0.duration.isNumeric ? Int64($0.duration.seconds * 1000) : 0 } ?? 0
        let end = max(server, own)
        return end > 0 ? end : nil
    }

    private var atEnd: Bool {
        guard let item = player.currentItem, item.duration.isNumeric else { return false }
        return item.currentTime() >= item.duration
    }

    private var currentPositionMs: Int64 {
        if let pending = pendingSeekMs { return max(0, pending) }
        let t = player.currentTime()
        return t.isNumeric ? max(0, Int64(t.seconds * 1000)) : 0
    }

    private func start(_ newIndex: Int32, positionMs: Int64, play: Bool) {
        guard items.indices.contains(Int(newIndex)) else { return }
        let engineItem = items[Int(newIndex)]
        let url: URL? = engineItem.url.hasPrefix("/")
            ? URL(fileURLWithPath: engineItem.url)
            : URL(string: engineItem.url)
        guard let url else {
            Self.log.error("AVEngine skipped item with unparseable URL")
            return
        }
        index = newIndex
        loadedUrl = engineItem.url
        let itemHeaders = engineItem.headers.isEmpty ? headers() : engineItem.headers
        // Without precise timing, seeks in FLAC land seconds off, so songs end early or never post their end.
        var options: [String: Any] = [AVURLAssetPreferPreciseDurationAndTimingKey: true]
        if !url.isFileURL && !itemHeaders.isEmpty {
            options["AVURLAssetHTTPHeaderFieldsKey"] = itemHeaders
        }
        let asset = AVURLAsset(url: url, options: options)
        let item = AVPlayerItem(asset: asset)
        player.replaceCurrentItem(with: item)
        readyObservation = nil
        itemErrorObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            guard item.status == .failed else { return }
            DispatchQueue.main.async {
                if let err = item.error as NSError? {
                    Self.log.error("AVPlayerItem failed: \(err.domain, privacy: .public) (\(err.code))")
                }
                guard let self, self.player.currentItem === item else { return }
                self.readyObservation = nil
                self.playAfterSeek = false
                self.pendingSeekMs = nil
                self.report()
            }
        }
        pendingSeekMs = nil
        playAfterSeek = false
        guard positionMs > 0 else {
            if play {
                #if os(iOS)
                activateAudioSession()
                #endif
                player.play()
            } else {
                player.pause()
            }
            report()
            return
        }
        // Seeking before the stream is ready can land early, so start only once it has loaded.
        player.pause()
        pendingSeekMs = positionMs
        playAfterSeek = play
        readyObservation = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
            guard item.status != .unknown else { return }
            DispatchQueue.main.async {
                guard let self, self.player.currentItem === item, self.readyObservation != nil else { return }
                self.readyObservation = nil
                if item.status == .failed {
                    self.playAfterSeek = false
                    self.pendingSeekMs = nil
                    self.report()
                    return
                }
                self.seek(self.pendingSeekMs ?? positionMs)
            }
        }
        report()
    }

    private func advance() {
        if repeatMode == RepeatMode.shared.ONE {
            start(index, positionMs: 0, play: true)
        } else if Int(index) + 1 < items.count {
            start(index + 1, positionMs: 0, play: true)
        } else if repeatMode == RepeatMode.shared.ALL, !items.isEmpty {
            start(0, positionMs: 0, play: true)
        } else {
            player.pause()
            report()
        }
    }

    private func report() {
        guard let listener else { return }
        let time = player.currentTime()
        let duration = player.currentItem?.duration
        let durationMs: Int64 = if let duration, duration.isNumeric {
            Int64(duration.seconds * 1000)
        } else {
            items.indices.contains(Int(index)) ? items[Int(index)].durationMs : 0
        }
        let status = player.timeControlStatus
        listener.onStateChanged(state: EngineState(
            index: index,
            positionMs: min(pendingSeekMs ?? (time.isNumeric ? Int64(time.seconds * 1000) : 0), durationMs > 0 ? durationMs : .max),
            durationMs: durationMs,
            playing: status != .paused || playAfterSeek,
            buffering: status == .waitingToPlayAtSpecifiedRate || playAfterSeek
        ))
    }
}
