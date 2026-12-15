import CryptoKit
import ImageIO
import SwiftUI

public actor ImageLoader {
    public static let shared = ImageLoader()

    private nonisolated(unsafe) let cache: NSCache<NSURL, PlatformImage> = {
        let cache = NSCache<NSURL, PlatformImage>()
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
    public nonisolated func cached(key: String) -> CGImage? { covers.object(forKey: key as NSString) }

    public nonisolated func storeCached(key: String, image: CGImage) {
        covers.setObject(image, forKey: key as NSString, cost: image.bytesPerRow * image.height)
    }

    private nonisolated let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(memoryCapacity: 32 << 20, diskCapacity: 512 << 20)
        config.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: config)
    }()

    /// Images from outside Navidrome, kept on disk by a key that doesn't change with the server address.
    private nonisolated let saved: URL = {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        var dir = base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "images")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        excludeFromBackup(&dir)
        return dir
    }()

    /// [diskKey] keeps the image on disk, for sources that may be unreachable later (SoulSync).
    public nonisolated func image(_ url: URL, headers: [String: String], key: String? = nil, diskKey: String? = nil, maxPixelSize: Int = 1200) async -> PlatformImage? {
        if maxPixelSize == 1200, let hit = cache.object(forKey: url as NSURL) { remember(hit, key: key); return hit }
        let file = diskKey.map { saved.appending(path: SHA256.hash(data: Data($0.utf8)).map { String(format: "%02x", $0) }.joined()) }
        var data = file.flatMap { try? Data(contentsOf: $0) }
        if data == nil {
            var request = URLRequest(url: url)
            headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
            if let (fetched, response) = try? await session.data(for: request), (response as? HTTPURLResponse)?.statusCode ?? 200 < 300 {
                if Self.decode(fetched, maxPixelSize: maxPixelSize) != nil {
                    data = fetched
                    if let file { try? fetched.write(to: file, options: .atomic) }
                } else {
                    // Subsonic returns HTTP 200 JSON for missing artwork; evict so URLCache doesn't pin the error.
                    session.configuration.urlCache?.removeCachedResponse(for: request)
                }
            }
        }
        guard let data, let image = Self.decode(data, maxPixelSize: maxPixelSize) else { return nil }
        if maxPixelSize == 1200 {
            let cost = Int(image.size.width * image.size.height * 4)
            cache.setObject(image, forKey: url as NSURL, cost: cost)
            remember(image, key: key)
        }
        return image
    }

    /// Warms the cover cache ahead of scrolling, a few requests at a time.
    public nonisolated func prefetch(_ covers: [(key: String, url: URL, headers: [String: String])]) async {
        await withTaskGroup(of: Void.self) { group in
            for (i, cover) in covers.enumerated() {
                if Task.isCancelled { break }
                if i >= 6 { await group.next() }
                group.addTask { _ = await self.image(cover.url, headers: cover.headers, key: cover.key) }
            }
        }
    }

    private nonisolated func remember(_ image: PlatformImage, key: String?) {
        guard let key, let cg = image.cg else { return }
        covers.setObject(cg, forKey: key as NSString, cost: cg.width * cg.height * 4)
    }

    /// Decodes up front, off the main thread, so scrolling never waits on JPEG decoding.
    private static func decode(_ data: Data, maxPixelSize: Int = 1200) -> PlatformImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return PlatformImage.from(cgImage: cg)
    }

    private var palettes: [URL: Palette] = [:]

    public func palette(_ url: URL, headers: [String: String]) async -> Palette {
        if let hit = palettes[url] { return hit }
        guard let image = await image(url, headers: headers) else { return .fallback }
        let palette = Palette.extract(from: image)
        palettes[url] = palette
        return palette
    }

    /// Evicts memory, URLCache, and disk cover caches so updated server artwork reloads on manual refresh.
    public func clearCache() {
        cache.removeAllObjects()
        covers.removeAllObjects()
        palettes.removeAll()
        session.configuration.urlCache?.removeAllCachedResponses()
        if let items = try? FileManager.default.contentsOfDirectory(at: saved, includingPropertiesForKeys: nil) {
            for item in items { try? FileManager.default.removeItem(at: item) }
        }
    }
}

public struct CoverView: View {
    @Environment(AppModel.self) private var model
    public let coverArt: String?
    public var size: Int32
    public var corner: CGFloat
    public var url: URL?
    public var serverId: String?
    @State private var image: CGImage?
    @State private var missing = false

    public init(coverArt: String?, size: Int32 = 300, corner: CGFloat = 6, url: URL? = nil, serverId: String? = nil) {
        self.coverArt = coverArt
        self.size = size
        self.corner = corner
        self.url = url
        self.serverId = serverId
    }

    /// SoulSync's copy of a library cover, loaded from Navidrome instead so it shows without SoulSync.
    private var libraryCover: String? { url.flatMap { model.soulSync?.discovery.coverArtOf(url: $0.absoluteString) } }
    private var direct: URL? { libraryCover == nil ? url : nil }
    private var cover: String? { coverArt ?? libraryCover }
    private var resolvedServerId: String? { serverId ?? cover.flatMap { model.serverId(of: $0) } }
    private var key: String? {
        direct?.absoluteString ?? cover.map { "\(model.coverCacheKey($0, serverId: resolvedServerId))@\(size)" }
    }

    public var body: some View {
        let shown = image ?? key.flatMap { ImageLoader.shared.cached(key: $0) }
        Rectangle()
            .fill(.white.opacity(0.08))
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if let shown {
                    Image(decorative: shown, scale: 1)
                        .resizable()
                        .interpolation(.medium)
                        .scaledToFill()
                        .transition(.opacity)
                } else if missing {
                    Image(systemName: "music.note")
                        .font(.title2)
                        .foregroundStyle(.tertiary)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        .task(id: "\(key ?? "")#\(model.imageRevision)") {
            guard let key else { image = nil; missing = true; return }
            if let hit = ImageLoader.shared.cached(key: key) {
                if image !== hit { image = hit }
                missing = false
                return
            }
            let direct = self.direct
            let cover = self.cover
            let sid = self.resolvedServerId
            let headers = direct.map { model.soulSync?.discovery.imageHeaders(url: $0.absoluteString) ?? [:] }
                ?? model.coverHeaders(coverArt: cover, serverId: sid)
            let diskKey = direct.map { model.soulSync?.discovery.imageKey(url: $0.absoluteString) ?? $0.absoluteString }
                ?? cover.map { "cover:\(model.coverCacheKey($0, serverId: sid)):\(size)" }
            let saved = direct == nil ? model.core.downloads.coverPath(coverArt: cover, serverId: sid).map { URL(fileURLWithPath: $0) } : nil
            guard let url = direct ?? saved ?? model.coverURL(cover, size: size, serverId: sid) else { image = nil; missing = true; return }
            image = nil
            missing = false
            let started = Date()
            var loaded: PlatformImage?
            for delay in [0, 2, 6] {
                if delay > 0 { try? await Task.sleep(for: .seconds(delay)) }
                if Task.isCancelled { return }
                loaded = await ImageLoader.shared.image(url, headers: headers, key: key, diskKey: diskKey)
                if loaded != nil { break }
            }
            withAnimation(Date().timeIntervalSince(started) > 0.15 ? .easeOut(duration: 0.25) : nil) {
                image = loaded?.cg
                missing = loaded == nil
            }
        }
    }
}
