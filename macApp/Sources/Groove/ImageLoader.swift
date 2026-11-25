import AppKit
import ImageIO
import SwiftUI

actor ImageLoader {
    static let shared = ImageLoader()

    private nonisolated(unsafe) let cache: NSCache<NSURL, NSImage> = {
        let cache = NSCache<NSURL, NSImage>()
        cache.totalCostLimit = 256 << 20
        return cache
    }()

    /// Decoded covers by CoverView key (cover id and size, or direct URL), so rows skip URL building.
    private nonisolated(unsafe) let covers: NSCache<NSString, CGImage> = {
        let cache = NSCache<NSString, CGImage>()
        cache.totalCostLimit = 192 << 20
        return cache
    }()

    /// Synchronous memory-cache lookup so already-seen covers appear without a placeholder flash.
    nonisolated func cached(key: String) -> CGImage? { covers.object(forKey: key as NSString) }
    private nonisolated let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(memoryCapacity: 32 << 20, diskCapacity: 512 << 20)
        config.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: config)
    }()

    nonisolated func image(_ url: URL, headers: [String: String], key: String? = nil) async -> NSImage? {
        if let hit = cache.object(forKey: url as NSURL) { remember(hit, key: key); return hit }
        var request = URLRequest(url: url)
        headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        guard let (data, _) = try? await session.data(for: request), let image = Self.decode(data) else { return nil }
        cache.setObject(image, forKey: url as NSURL, cost: Int(image.size.width * image.size.height * 4))
        remember(image, key: key)
        return image
    }

    /// Warms the cover cache ahead of scrolling, a few requests at a time.
    nonisolated func prefetch(_ covers: [(key: String, url: URL)], headers: [String: String]) async {
        await withTaskGroup(of: Void.self) { group in
            for (i, cover) in covers.enumerated() {
                if Task.isCancelled { break }
                if i >= 6 { await group.next() }
                group.addTask { _ = await self.image(cover.url, headers: headers, key: cover.key) }
            }
        }
    }

    private nonisolated func remember(_ image: NSImage, key: String?) {
        guard let key, let cg = image.cg else { return }
        covers.setObject(cg, forKey: key as NSString, cost: cg.width * cg.height * 4)
    }

    /// Decodes up front, off the main thread, so scrolling never waits on JPEG decoding.
    private static func decode(_ data: Data) -> NSImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 1200,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return NSImage(cgImage: cg, size: NSSize(width: cg.width, height: cg.height))
    }

    private var palettes: [URL: Palette] = [:]

    func palette(_ url: URL, headers: [String: String]) async -> Palette {
        if let hit = palettes[url] { return hit }
        guard let image = await image(url, headers: headers) else { return .fallback }
        let palette = Palette.extract(from: image)
        palettes[url] = palette
        return palette
    }
}

struct CoverView: View {
    @Environment(AppModel.self) private var model
    let coverArt: String?
    var size: Int32 = 300
    var corner: CGFloat = 6
    /** Direct image URL for artwork outside Navidrome. */
    var url: URL? = nil
    @State private var image: CGImage?
    @State private var missing = false

    private var key: String? { url?.absoluteString ?? coverArt.map { "\($0)@\(size)" } }

    var body: some View {
        // Memory-cached covers show on the first frame, with no second pass once the task runs.
        let shown = image ?? key.flatMap { ImageLoader.shared.cached(key: $0) }
        ZStack {
            Rectangle().fill(.white.opacity(0.08))
            if let shown {
                Image(decorative: shown, scale: 1).resizable().interpolation(.medium).scaledToFill().transition(.opacity)
            } else if missing {
                Image(systemName: "music.note").font(.title2).foregroundStyle(.tertiary)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: corner))
        .task(id: key) {
            guard let key else { image = nil; missing = true; return }
            if let hit = ImageLoader.shared.cached(key: key) {
                if image != nil { image = hit }
                missing = false
                return
            }
            let direct = self.url
            let headers = direct.map { model.soulSync?.discovery.imageHeaders(url: $0.absoluteString) ?? [:] } ?? model.imageHeaders
            // Downloads keep their covers on disk so they show offline.
            let saved = direct == nil ? model.core.downloads.coverPath(coverArt: coverArt).map { URL(fileURLWithPath: $0) } : nil
            guard let url = direct ?? saved ?? model.coverURL(coverArt, size: size) else { image = nil; missing = true; return }
            image = nil
            missing = false
            let started = Date()
            var loaded: NSImage?
            // Retries briefly so a temporary server error doesn't leave a permanent placeholder.
            for delay in [0, 2, 6] {
                if delay > 0 { try? await Task.sleep(for: .seconds(delay)) }
                if Task.isCancelled { return }
                loaded = await ImageLoader.shared.image(url, headers: headers, key: key)
                if loaded != nil { break }
            }
            // Fades only covers that came over the network; disk-cache hits appear at once.
            withAnimation(Date().timeIntervalSince(started) > 0.15 ? .easeOut(duration: 0.25) : nil) {
                image = loaded?.cg
                missing = loaded == nil
            }
        }
    }
}

extension NSImage {
    var cg: CGImage? { cgImage(forProposedRect: nil, context: nil, hints: nil) }
}
