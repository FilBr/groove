import Foundation
import GrooveCore
import GrooveKit
import XCTest

final class GrooveKitTests: XCTestCase {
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
}
