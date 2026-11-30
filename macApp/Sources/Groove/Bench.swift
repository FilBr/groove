import AppKit
import SwiftUI

extension Notification.Name {
    static let grooveBenchPage = Notification.Name("grooveBenchPage")
    static let grooveBenchQueue = Notification.Name("grooveBenchQueue")
}

/// Scroll benchmark, run with GROOVE_BENCH=home|albums|artists|album: scrolls the page and logs frame timings.
@MainActor enum ScrollBench {
    private static var runner: BenchRunner?

    static func startIfRequested() {
        guard let page = ProcessInfo.processInfo.environment["GROOVE_BENCH"] else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) {
            NotificationCenter.default.post(name: .grooveBenchPage, object: page)
            DispatchQueue.main.asyncAfter(deadline: .now() + 6) {
                runner = BenchRunner(page: page)
                runner?.start()
            }
        }
    }
}

@MainActor final class BenchRunner: NSObject {
    private let page: String
    private var scroll: NSScrollView?
    private var link: CADisplayLink?
    private var stamps: [CFTimeInterval] = []
    private var frameDuration: CFTimeInterval = 1 / 60
    private var started: CFTimeInterval = 0
    private var cpuStart = 0.0
    private var toggles: Int?
    private let seconds = 8.0
    private let speed: CGFloat = 2400

    init(page: String) { self.page = page }

    func start() {
        guard let window = NSApp.windows.first(where: { $0.isVisible && $0.frame.width > 600 }), let root = window.contentView else {
            return print("GrooveBench no window")
        }
        scroll = Self.scrollViews(in: root)
            .filter { ($0.documentView?.frame.height ?? 0) > $0.contentView.bounds.height + 200 }
            .max { $0.contentView.bounds.width * $0.contentView.bounds.height < $1.contentView.bounds.width * $1.contentView.bounds.height }
        guard scroll != nil else { return print("GrooveBench no scroll view") }
        if page == "queue" { toggles = 0 }
        let size = scroll!.contentView.bounds.size
        print("GrooveBench window \(Int(window.frame.width))x\(Int(window.frame.height)), page \(Int(size.width))x\(Int(size.height)) at \(window.backingScaleFactor)x")
        cpuStart = Self.cpuSeconds()
        let link = root.displayLink(target: self, selector: #selector(tick))
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    @objc private func tick(_ link: CADisplayLink) {
        guard let scroll, let doc = scroll.documentView else { return }
        if stamps.isEmpty { started = link.timestamp }
        stamps.append(link.timestamp)
        frameDuration = link.targetTimestamp - link.timestamp
        let t = link.timestamp - started
        if let done = toggles {
            // Queue bench: toggle the queue every 0.6 s instead of scrolling.
            if Int(t / 0.6) >= done { toggles = done + 1; NotificationCenter.default.post(name: .grooveBenchQueue, object: nil) }
            if t >= seconds { finish() }
            return
        }
        let clip = scroll.contentView
        let maxY = max(0, doc.frame.height - clip.bounds.height)
        let distance = min(maxY, speed * seconds / 2)
        let y = t < seconds / 2 ? speed * t : max(0, distance - speed * (t - seconds / 2))
        clip.scroll(to: NSPoint(x: 0, y: min(y, distance)))
        scroll.reflectScrolledClipView(clip)
        if t >= seconds { finish() }
    }

    private func finish() {
        link?.invalidate()
        link = nil
        let cpu = Self.cpuSeconds() - cpuStart
        let gaps = zip(stamps.dropFirst(), stamps).map { $0 - $1 }.sorted()
        guard !gaps.isEmpty else { return }
        let ms = { (v: Double) in String(format: "%.1f", v * 1000) }
        let hitches = gaps.filter { $0 > frameDuration * 1.5 }
        let mid = stamps.first! + seconds / 2
        let downHitches = zip(stamps.dropFirst(), stamps).filter { $0.1 < mid && $0.0 - $0.1 > frameDuration * 1.5 }.count
        let expected = Int((stamps.last! - stamps.first!) / frameDuration)
        print("GrooveBench \(page): frames \(gaps.count)/\(expected) at \(Int((1 / frameDuration).rounded())) Hz, p50 \(ms(gaps[gaps.count / 2])) p95 \(ms(gaps[gaps.count * 95 / 100])) max \(ms(gaps.last!)) ms, hitches \(hitches.count) [down \(downHitches)] (\(ms(hitches.reduce(0, +))) ms), app CPU \(Int(cpu / seconds * 100))%")
    }

    private static func scrollViews(in view: NSView) -> [NSScrollView] {
        (view as? NSScrollView).map { [$0] } ?? [] + view.subviews.flatMap { scrollViews(in: $0) }
    }

    private static func cpuSeconds() -> Double {
        var usage = rusage()
        getrusage(RUSAGE_SELF, &usage)
        return Double(usage.ru_utime.tv_sec + usage.ru_stime.tv_sec) + Double(usage.ru_utime.tv_usec + usage.ru_stime.tv_usec) / 1_000_000
    }
}
