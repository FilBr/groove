import CoreGraphics
import Foundation
import GrooveCore
import GrooveKit
import SwiftUI
import XCTest

final class GrooveKitTests: XCTestCase {
    private final class MemoryStore: NSObject, KeyValueStore {
        private var values: [String: String] = [:]
        func read(key: String) -> String? { values[key] }
        func write(key: String, value: String?) {
            if let value { values[key] = value } else { values.removeValue(forKey: key) }
        }
    }

    private final class FakeEngine: NSObject, AudioEngine {
        private var listener: EngineListener?
        var items: [EngineItem] = []
        var index: Int32 = -1
        var playing = false

        func setListener(listener: EngineListener) { self.listener = listener }
        func setQueue(items: [EngineItem], startIndex: Int32, startPositionMs: Int64, playWhenReady: Bool) {
            self.items = items
            self.index = startIndex
            self.playing = playWhenReady
            listener?.onStateChanged(state: EngineState(index: startIndex, positionMs: startPositionMs, durationMs: 180_000, playing: playWhenReady, buffering: false))
        }
        func play() { playing = true }
        func pause() { playing = false }
        func seekTo(positionMs: Int64) {}
        func skipTo(index: Int32) {
            self.index = index
            listener?.onStateChanged(state: EngineState(index: index, positionMs: 0, durationMs: 180_000, playing: true, buffering: false))
        }
        func addItems(items: [EngineItem]) { self.items.append(contentsOf: items) }
        func replaceQueue(items: [EngineItem], index: Int32) {
            self.items = items
            self.index = index
            listener?.onStateChanged(state: EngineState(index: index, positionMs: 0, durationMs: 180_000, playing: playing, buffering: false))
        }
        func setRepeat(mode: Int32) {}
        func setCrossfadeMs(durationMs: Int64) {}
    }

    private var suiteName: String!
    private var defaults: UserDefaults!

    override func setUp() {
        super.setUp()
        suiteName = "dev.filippo.groove.tests.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)!
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        defaults = nil
        suiteName = nil
        super.tearDown()
    }

    func testDefaultsStoreRoundTripsNonSecretKeys() {
        let store = DefaultsStore(defaults: defaults, service: suiteName)
        XCTAssertNil(store.read(key: "test.key"))
        store.write(key: "test.key", value: "hello")
        XCTAssertEqual(store.read(key: "test.key"), "hello")
        store.write(key: "test.key", value: nil)
        XCTAssertNil(store.read(key: "test.key"))
    }

    /// Regression test for the AB-BA deadlock between DefaultsStore.lock and UserDefaults change notifications.
    func testDefaultsStoreConcurrentWritesDoNotDeadlockWithNotifications() {
        let store = DefaultsStore(defaults: defaults, service: suiteName)
        let done = expectation(description: "concurrent writes finish without deadlocking")
        done.expectedFulfillmentCount = 2

        let token = NotificationCenter.default.addObserver(
            forName: UserDefaults.didChangeNotification,
            object: defaults,
            queue: nil
        ) { _ in
            // Re-enter DefaultsStore from the notification callback, mirroring Appearance/SwiftUI observers.
            _ = store.read(key: "ui.visualStyle")
        }
        defer { NotificationCenter.default.removeObserver(token) }

        DispatchQueue.global(qos: .userInitiated).async {
            for i in 0..<200 {
                store.write(key: "ui.visualStyle", value: i % 2 == 0 ? "editorial" : "modern")
                store.write(key: "sync.last", value: "\(i)")
            }
            done.fulfill()
        }

        DispatchQueue.global(qos: .utility).async {
            for i in 0..<200 {
                _ = store.read(key: "ui.visualStyle")
                store.write(key: "sync.other", value: "\(i)")
            }
            done.fulfill()
        }

        wait(for: [done], timeout: 5.0)
    }

    func testFormatTimeAndTotals() {
        XCTAssertEqual(formatTime(0), "0:00")
        XCTAssertEqual(formatTime(-5_000), "0:00")
        XCTAssertEqual(formatTime(65_000), "1:05")
        XCTAssertEqual(formatTime(3_661_000), "61:01")
        XCTAssertEqual(serverHost("https://music.example.com:4533/rest"), "music.example.com")
    }

    func testHomeSectionsDefaultsAndVisibility() {
        let all = HomeSection.visible(nil)
        XCTAssertFalse(all.isEmpty)
        XCTAssertTrue(all.contains(.newest))
        XCTAssertEqual(HomeSection.visible("recent,newest"), [.recent, .newest])
    }

    func testPairingQrRoundTripThroughGrooveCoreFramework() {
        let encoded = PairingQr(code: "123456", host: "192.168.1.42", port: KotlinInt(int: 49201)).encode()
        let parsed = PairingQr.companion.parse(raw: encoded)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.code, "123456")
        XCTAssertEqual(parsed?.host, "192.168.1.42")
        XCTAssertEqual(parsed?.port?.intValue, 49201)

        let qr = QrCode.shared.encode(text: encoded)
        XCTAssertGreaterThanOrEqual(qr.size, 21)
    }

    func testPaletteExtractsDistinctVividAccentsAndMeshColors() {
        func solidImage(r: UInt8, g: UInt8, b: UInt8) -> PlatformImage {
            let size = 32
            var bytes = [UInt8](repeating: 0, count: size * size * 4)
            for i in stride(from: 0, to: bytes.count, by: 4) {
                bytes[i] = r; bytes[i + 1] = g; bytes[i + 2] = b; bytes[i + 3] = 255
            }
            let ctx = CGContext(
                data: &bytes,
                width: size,
                height: size,
                bitsPerComponent: 8,
                bytesPerRow: size * 4,
                space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )!
            return PlatformImage.from(cgImage: ctx.makeImage()!)
        }

        let red = Palette.extract(from: solidImage(r: 220, g: 35, b: 45))
        let blue = Palette.extract(from: solidImage(r: 30, g: 95, b: 230))
        XCTAssertEqual(red.meshColors.count, 9)
        XCTAssertEqual(blue.meshColors.count, 9)
        XCTAssertNotEqual(red.artAccent.srgbComponents().r, blue.artAccent.srgbComponents().r, accuracy: 0.2)
    }

    func testAppearanceEnumsAndSectionDeduplication() {
        XCTAssertEqual(VisualStyle.allCases.count, 3)
        XCTAssertEqual(ShelfStyle.allCases.count, 5)
        XCTAssertEqual(FeaturedStyle.allCases.count, 3)
        XCTAssertEqual(SwipeAction.allCases.count, 4)
        XCTAssertEqual(HomeSection.visible("recent,recent,newest,invalid"), [.recent, .newest])
    }

    func testGrooveCoreQueueMoveHandoverAndRemoveFromSwift() {
        let engine = FakeEngine()
        let core = GrooveCore(store: MemoryStore(), engine: engine, platform: "macos", defaultDeviceName: "Test Mac", cache: nil)
        core.addServer(
            config: ServerConfig(id: "srv1", name: "Test", type: .opensubsonic, url: "https://srv.test", localUrl: "", enabled: true, username: "u", headers: [:]),
            auth: ServerAuthSubsonicToken(token: "t", salt: "s")
        )
        let songs = ["A", "B", "C", "D"].enumerated().map { idx, title in
            Song(
                id: CanonicalId(serverId: "srv1", remoteId: "s\(idx)").encode(),
                title: title,
                artist: "Artist",
                album: nil,
                albumId: nil,
                coverArt: nil,
                duration: 180,
                track: nil,
                discNumber: nil,
                suffix: "flac",
                bitRate: nil,
                artistId: nil,
                year: nil,
                genre: nil,
                playCount: nil,
                userRating: nil,
                starred: nil,
                played: nil,
                samplingRate: nil,
                bitDepth: nil,
                size: nil,
                bpm: nil,
                artists: [],
                displayAlbumArtist: nil,
                musicBrainzId: nil,
                isrc: []
            )
        }
        core.playSongs(songs: songs, startIndex: 0, shuffle: false)
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        XCTAssertEqual(engine.items.count, 4)
        XCTAssertEqual(engine.index, 0)

        // Moving C ahead of playing A hands playback over to C.
        core.moveInQueue(from: 2, to: 0)
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        XCTAssertEqual(engine.index, 0)
        XCTAssertEqual(engine.items.map(\.title), ["C", "A", "B", "D"])

        // Removing an upcoming song shrinks the engine queue without shifting the current song.
        core.removeFromQueue(index: 2)
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        XCTAssertEqual(engine.index, 0)
        XCTAssertEqual(engine.items.map(\.title), ["C", "A", "D"])
    }

    @MainActor
    func testNonSquareCoverViewStaysStrictlySquare() {
        let w = 200, h = 100
        var bytes = [UInt8](repeating: 200, count: w * h * 4)
        let ctx = CGContext(
            data: &bytes, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
            space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        let wideCover = ctx.makeImage()!
        let url = URL(string: "https://test.groove/wide-booklet.jpg")!
        ImageLoader.shared.storeCached(key: url.absoluteString, image: wideCover)

        let model = AppModel(platform: "macos", defaultDeviceName: "Test Mac", demo: true)
        let view = CoverView(coverArt: nil, size: 160, corner: 6, url: url)
            .frame(width: 52, height: 52)
            .environment(model)
        let renderer = ImageRenderer(content: view)
        renderer.scale = 1
        let rendered = renderer.cgImage
        XCTAssertNotNil(rendered)
        XCTAssertEqual(rendered?.width, 52)
        XCTAssertEqual(rendered?.height, 52)
    }
}
