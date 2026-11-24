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

    /// Synchronous memory-cache lookup so already-seen covers appear without a placeholder flash.
    nonisolated func cached(_ url: URL) -> NSImage? { cache.object(forKey: url as NSURL) }
    private let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(memoryCapacity: 32 << 20, diskCapacity: 512 << 20)
        config.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: config)
    }()

    func image(_ url: URL, headers: [String: String]) async -> NSImage? {
        if let hit = cache.object(forKey: url as NSURL) { return hit }
        var request = URLRequest(url: url)
        headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        guard let (data, _) = try? await session.data(for: request), let image = Self.decode(data) else { return nil }
        cache.setObject(image, forKey: url as NSURL, cost: Int(image.size.width * image.size.height * 4))
        return image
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
    @State private var image: NSImage?
    @State private var missing = false

    var body: some View {
        ZStack {
            Rectangle().fill(.white.opacity(0.08))
            if let image {
                Image(nsImage: image).resizable().interpolation(.medium).scaledToFill().transition(.opacity)
            } else if missing {
                Image(systemName: "music.note").font(.title2).foregroundStyle(.tertiary)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: corner))
        .task(id: url?.absoluteString ?? coverArt) {
            let direct = self.url
            let headers = direct == nil ? model.imageHeaders : [:]
            guard let url = direct ?? model.coverURL(coverArt, size: size) else { image = nil; missing = true; return }
            if let hit = ImageLoader.shared.cached(url) { image = hit; missing = false; return }
            image = nil
            missing = false
            var loaded: NSImage?
            // Retries briefly so a temporary server error doesn't leave a permanent placeholder.
            for delay in [0, 2, 6] {
                if delay > 0 { try? await Task.sleep(for: .seconds(delay)) }
                if Task.isCancelled { return }
                loaded = await ImageLoader.shared.image(url, headers: headers)
                if loaded != nil { break }
            }
            withAnimation(.easeOut(duration: 0.25)) {
                image = loaded
                missing = loaded == nil
            }
        }
    }
}
