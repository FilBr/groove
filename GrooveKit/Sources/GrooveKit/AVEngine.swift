import AVFoundation
import GrooveCore
import os

/// Plays the queue with AVPlayer; reports state back to the Kotlin core.
public final class AVEngine: NSObject, AudioEngine {
    private static let log = Logger(subsystem: "dev.filippo.groove", category: "AVEngine")
    private var player = AVPlayer()
    private var outgoingPlayer: AVPlayer?
    public var avPlayer: AVPlayer { player }
    private var items: [EngineItem] = []
    private var index: Int32 = -1
    private var repeatMode: Int32 = 0
    private var baseVolume: Float = 1.0
    private var crossfadeMs: Int64 = 0
    private var fadeTimer: Timer?
    private var fadeTriggeredAt: Date?
    private var fadeStartedAt: Date?
    private var fadeDurationSec: Double = 0
    private var listener: EngineListener?
    /// Reported as the position until AVPlayer finishes seeking, so a pending seek never reads as 0.
    private var pendingSeekMs: Int64?
    /// URL string currently loaded into `player.currentItem`, so `play()` reloads if network switching refreshed URLs while paused.
    private var loadedUrl: String?
    private let headers: () -> [String: String]
    private var timeObserver: Any?
    private var observedPlayer: AVPlayer?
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
        attachPlayerObservers()
        let center = NotificationCenter.default
        for name in [AVPlayerItem.didPlayToEndTimeNotification, AVPlayerItem.failedToPlayToEndTimeNotification] {
            endObservers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
                guard let self, (note.object as? AVPlayerItem) === self.player.currentItem else { return }
                self.advance()
            })
        }
    }

    private func attachPlayerObservers() {
        if let obs = timeObserver, let prev = observedPlayer {
            prev.removeTimeObserver(obs)
        }
        statusObservation = nil
        observedPlayer = player
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 5), queue: .main) { [weak self] time in
            guard let self else { return }
            if self.pendingSeekMs == nil, self.player.rate > 0, let end = self.knownDurationMs, time.isNumeric {
                let posMs = Int64(time.seconds * 1000)
                if self.fadeTimer == nil,
                   Crossfade.shared.shouldTrigger(
                       positionMs: posMs,
                       durationMs: end,
                       requestedMs: self.crossfadeMs,
                       currentIndex: self.index,
                       itemCount: Int32(self.items.count),
                       repeatMode: self.repeatMode
                   ) {
                    let nextIdx = Crossfade.shared.nextIndex(currentIndex: self.index, itemCount: Int32(self.items.count), repeatMode: self.repeatMode)
                    let effective = Crossfade.shared.effectiveMs(requestedMs: self.crossfadeMs, durationMs: end)
                    if nextIdx >= 0 && effective > 0 {
                        self.startCrossfade(to: nextIdx, durationMs: min(effective, max(500, end - posMs)))
                        return
                    }
                }
                // Safety net in case an item still never posts didPlayToEnd and the clock runs on in silence.
                if posMs > end + 1500 {
                    print("GrooveEngine end watchdog fired at \(posMs)ms of \(end)ms")
                    self.advance()
                    return
                }
            }
            self.report()
        }
        statusObservation = player.observe(\.timeControlStatus) { [weak self] _, _ in
            DispatchQueue.main.async { self?.report() }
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
        get { baseVolume }
        set {
            baseVolume = max(0, min(1, newValue))
            if fadeTimer == nil { player.volume = baseVolume }
        }
    }

    public func setCrossfadeMs(durationMs: Int64) {
        crossfadeMs = max(0, durationMs)
        if crossfadeMs == 0 { cancelCrossfade() }
    }

    private func startCrossfade(to nextIndex: Int32, durationMs: Int64) {
        cancelCrossfade()
        outgoingPlayer = player
        let next = AVPlayer()
        next.volume = 0
        player = next
        attachPlayerObservers()
        fadeDurationSec = max(0.5, Double(durationMs) / 1000.0)
        fadeTriggeredAt = Date()
        fadeStartedAt = nil
        start(nextIndex, positionMs: 0, play: true, keepFade: true)
        fadeTimer = Timer.scheduledTimer(withTimeInterval: 1.0 / 30.0, repeats: true) { [weak self] _ in
            guard let self else { return }
            if self.fadeStartedAt == nil {
                let waited = self.fadeTriggeredAt.map { Date().timeIntervalSince($0) } ?? 0
                if self.player.timeControlStatus == .playing || waited >= 1.2 {
                    self.fadeStartedAt = Date()
                } else {
                    return
                }
            }
            guard let started = self.fadeStartedAt else { return }
            let t = Float(Date().timeIntervalSince(started) / self.fadeDurationSec)
            if t >= 1.0 {
                self.cancelCrossfade()
                return
            }
            self.outgoingPlayer?.volume = self.baseVolume * Crossfade.shared.outgoingGain(progress: t)
            self.player.volume = self.baseVolume * Crossfade.shared.incomingGain(progress: t)
        }
    }

    private func cancelCrossfade() {
        fadeTimer?.invalidate()
        fadeTimer = nil
        fadeTriggeredAt = nil
        fadeStartedAt = nil
        if let out = outgoingPlayer {
            out.pause()
            out.replaceCurrentItem(with: nil)
            outgoingPlayer = nil
        }
        player.volume = baseVolume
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
        cancelCrossfade()
        playAfterSeek = false
        player.pause()
        report()
    }

    public func seekTo(positionMs: Int64) {
        cancelCrossfade()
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

    private func start(_ newIndex: Int32, positionMs: Int64, play: Bool, keepFade: Bool = false) {
        if !keepFade { cancelCrossfade() }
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
