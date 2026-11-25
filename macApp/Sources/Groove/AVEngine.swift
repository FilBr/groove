import AVFoundation
import GrooveCore

/// Plays the queue with AVPlayer; reports state back to the Kotlin core.
final class AVEngine: NSObject, AudioEngine {
    private let player = AVPlayer()
    private var items: [EngineItem] = []
    private var index: Int32 = -1
    private var repeatMode: Int32 = 0
    private var listener: EngineListener?
    private var buffering = false
    /// Reported as the position until AVPlayer finishes seeking, so a pending seek never reads as 0.
    private var pendingSeekMs: Int64?
    private let headers: () -> [String: String]
    private var timeObserver: Any?
    private var statusObservation: NSKeyValueObservation?
    private var readyObservation: NSKeyValueObservation?
    /** Play was requested while a start position waits for the item to load. */
    private var playAfterSeek = false
    private var endObservers: [NSObjectProtocol] = []

    init(headers: @escaping () -> [String: String]) {
        self.headers = headers
        super.init()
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

    var volume: Float {
        get { player.volume }
        set { player.volume = newValue }
    }

    func setListener(listener: EngineListener) {
        self.listener = listener
        report()
    }

    func setQueue(items: [EngineItem], startIndex: Int32, startPositionMs: Int64, playWhenReady: Bool) {
        self.items = items
        start(startIndex, positionMs: startPositionMs, play: playWhenReady)
    }

    func play() {
        guard index >= 0 else { return }
        if readyObservation != nil {
            playAfterSeek = true
        } else if player.currentItem == nil || atEnd {
            start(index, positionMs: 0, play: true)
        } else {
            player.play()
        }
        report()
    }

    func pause() {
        playAfterSeek = false
        player.pause()
        report()
    }

    func seekTo(positionMs: Int64) {
        if readyObservation != nil { pendingSeekMs = positionMs } else { seek(positionMs) }
        report()
    }

    func addItems(items new: [EngineItem]) {
        let stoppedAtEnd = Int(index) == items.count - 1 && player.timeControlStatus == .paused && atEnd
        items += new
        if stoppedAtEnd { start(index + 1, positionMs: 0, play: true) }
    }

    private func seek(_ ms: Int64) {
        pendingSeekMs = ms
        player.seek(to: CMTime(value: ms, timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] finished in
            DispatchQueue.main.async {
                print("GrooveEngine seek to \(ms)ms finished=\(finished) now=\(Int((self?.player.currentTime().seconds ?? -1) * 1000))ms current=\(self?.pendingSeekMs == ms)")
                guard let self, self.pendingSeekMs == ms else { return }
                self.pendingSeekMs = nil
                if self.playAfterSeek {
                    self.playAfterSeek = false
                    self.player.play()
                }
                self.report()
            }
        }
    }

    func replaceQueue(items new: [EngineItem], index newIndex: Int32) {
        items = new
        index = newIndex
        report()
    }

    func setRepeat(mode: Int32) {
        repeatMode = mode
    }

    func skipTo(index: Int32) {
        start(index, positionMs: 0, play: true)
    }

    /** The longer of the item's own duration and the server's, so the end is still known if one is missing. */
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

    private func start(_ newIndex: Int32, positionMs: Int64, play: Bool) {
        guard items.indices.contains(Int(newIndex)), let url = URL(string: items[Int(newIndex)].url) else { return }
        print("GrooveEngine start index=\(newIndex) at=\(positionMs)ms play=\(play)")
        index = newIndex
        // Without precise timing, seeks in FLAC land seconds off, so songs end early or never post their end.
        let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers(), AVURLAssetPreferPreciseDurationAndTimingKey: true])
        let item = AVPlayerItem(asset: asset)
        player.replaceCurrentItem(with: item)
        readyObservation = nil
        pendingSeekMs = nil
        playAfterSeek = false
        guard positionMs > 0 else {
            if play { player.play() } else { player.pause() }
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
                print("GrooveEngine item status=\(item.status.rawValue) error=\(item.error?.localizedDescription ?? "none")")
                guard let self, self.player.currentItem === item, self.readyObservation != nil else { return }
                self.readyObservation = nil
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
