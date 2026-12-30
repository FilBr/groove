@_exported import GrooveCore
import Foundation
import Security
import SwiftUI

#if os(macOS)
import AppKit
public typealias PlatformImage = NSImage
public typealias PlatformColor = NSColor
#elseif os(iOS)
import UIKit
public typealias PlatformImage = UIImage
public typealias PlatformColor = UIColor
#endif

public extension PlatformColor {
    static func srgb(red: CGFloat, green: CGFloat, blue: CGFloat, alpha: CGFloat = 1) -> PlatformColor {
        #if os(macOS)
        return NSColor(srgbRed: red, green: green, blue: blue, alpha: alpha)
        #elseif os(iOS)
        return UIColor(red: red, green: green, blue: blue, alpha: alpha)
        #endif
    }

    static func hsb(hue: CGFloat, saturation: CGFloat, brightness: CGFloat, alpha: CGFloat = 1) -> PlatformColor {
        #if os(macOS)
        return NSColor(hue: hue, saturation: saturation, brightness: brightness, alpha: alpha)
        #elseif os(iOS)
        return UIColor(hue: hue, saturation: saturation, brightness: brightness, alpha: alpha)
        #endif
    }

    func srgbComponents() -> (r: CGFloat, g: CGFloat, b: CGFloat, a: CGFloat) {
        #if os(macOS)
        let c = usingColorSpace(.sRGB) ?? self
        return (c.redComponent, c.greenComponent, c.blueComponent, c.alphaComponent)
        #elseif os(iOS)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        if getRed(&r, green: &g, blue: &b, alpha: &a) { return (r, g, b, a) }
        var w: CGFloat = 0
        if getWhite(&w, alpha: &a) { return (w, w, w, a) }
        return (0, 0, 0, 1)
        #endif
    }

    func hsbComponents() -> (h: CGFloat, s: CGFloat, b: CGFloat) {
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        #if os(macOS)
        (usingColorSpace(.sRGB) ?? self).getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        #elseif os(iOS)
        getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        #endif
        return (h, s, v)
    }
}

public extension Color {
    init(platformColor: PlatformColor) {
        #if os(macOS)
        self.init(nsColor: platformColor)
        #elseif os(iOS)
        self.init(uiColor: platformColor)
        #endif
    }
}

public extension PlatformImage {
    var cg: CGImage? {
        #if os(macOS)
        return cgImage(forProposedRect: nil, context: nil, hints: nil)
        #elseif os(iOS)
        return cgImage
        #endif
    }

    static func from(cgImage: CGImage) -> PlatformImage {
        #if os(macOS)
        return NSImage(cgImage: cgImage, size: NSSize(width: cgImage.width, height: cgImage.height))
        #elseif os(iOS)
        return UIImage(cgImage: cgImage)
        #endif
    }
}

public extension Image {
    init(platformImage: PlatformImage) {
        #if os(macOS)
        self.init(nsImage: platformImage)
        #elseif os(iOS)
        self.init(uiImage: platformImage)
        #endif
    }
}

/// Platform Wi-Fi SSID reader injected by macOS (CoreWLAN) or iOS (NEHotspotNetwork).
@MainActor
public protocol WifiProvider: AnyObject {
    var authorized: Bool { get }
    var denied: Bool { get }
    var onAuthorizationChange: (() -> Void)? { get set }
    func requestAccess()
    func current() -> String?
    func refreshAsync(_ completion: @escaping @MainActor (String?) -> Void)
}

public extension WifiProvider {
    func refreshAsync(_ completion: @escaping @MainActor (String?) -> Void) {
        completion(current())
    }
}

/// Silent in-memory AudioEngine for `--demo` mode and UI tests (avoids real AVPlayer HTTP fetches).
public final class DemoAudioEngine: NSObject, AudioEngine {
    private var listener: EngineListener?
    private var items: [EngineItem] = []
    private var index: Int32 = -1
    private var playing = false
    private var positionMs: Int64 = 0

    public override init() { super.init() }

    private func report() {
        let dur = (index >= 0 && Int(index) < items.count) ? items[Int(index)].durationMs : 0
        listener?.onStateChanged(state: EngineState(index: index, positionMs: positionMs, durationMs: dur, playing: playing, buffering: false))
    }

    public func setListener(listener: EngineListener) { self.listener = listener }
    public func setQueue(items: [EngineItem], startIndex: Int32, startPositionMs: Int64, playWhenReady: Bool) {
        self.items = items
        self.index = startIndex
        self.positionMs = startPositionMs
        self.playing = playWhenReady
        report()
    }
    public func play() { playing = true; report() }
    public func pause() { playing = false; report() }
    public func seekTo(positionMs: Int64) { self.positionMs = positionMs; report() }
    public func skipTo(index: Int32) { self.index = index; self.positionMs = 0; self.playing = true; report() }
    public func addItems(items: [EngineItem]) { self.items.append(contentsOf: items); report() }
    public func replaceQueue(items: [EngineItem], index: Int32) { self.items = items; self.index = index; report() }
    public func setRepeat(mode: Int32) {}
    public func setCrossfadeMs(durationMs: Int64) {}
}

/// Volatile in-memory KeyValueStore used by `--demo` mode and tests so real preferences and Keychain are untouched.
public final class InMemoryKeyValueStore: NSObject, KeyValueStore {
    private var values: [String: String] = [:]
    private let lock = NSLock()

    public override init() { super.init() }

    public func read(key: String) -> String? {
        lock.lock(); defer { lock.unlock() }
        return values[key]
    }

    public func write(key: String, value: String?) {
        lock.lock(); defer { lock.unlock() }
        if let value { values[key] = value } else { values.removeValue(forKey: key) }
    }
}

/// Settings in UserDefaults; credentials go to the Keychain instead.
public final class DefaultsStore: NSObject, KeyValueStore {
    private let defaults: UserDefaults
    private let keychain: Keychain
    private var secrets: [String: String?] = [:]
    private let lock = NSLock()

    public init(defaults: UserDefaults = .standard, service: String = Bundle.main.bundleIdentifier ?? "dev.filippo.groove") {
        self.defaults = defaults
        self.keychain = Keychain(service: service)
        super.init()
    }

    public func read(key: String) -> String? {
        guard SecretKeys.shared.isSecret(key: key) else { return defaults.string(forKey: key) }
        var clearLegacy = false
        let result: String? = {
            lock.lock(); defer { lock.unlock() }
            if let cached = secrets[key] { return cached }
            var value = keychain.read(key)
            if value == nil, let legacy = defaults.string(forKey: key) {
                value = legacy
                if keychain.write(key, legacy) { clearLegacy = true }
            }
            secrets[key] = .some(value)
            return value
        }()
        if clearLegacy { defaults.removeObject(forKey: key) }
        return result
    }

    public func write(key: String, value: String?) {
        guard SecretKeys.shared.isSecret(key: key) else {
            if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            return
        }
        var fallbackPlain: String?
        var removePlain = false
        lock.lock()
        if let value, !keychain.write(key, value) {
            fallbackPlain = value
        } else {
            if value == nil { keychain.delete(key) }
            removePlain = true
        }
        secrets[key] = .some(value)
        lock.unlock()
        // Mutate UserDefaults outside lock so its change notifications can never deadlock with main-thread reads.
        if let fallbackPlain {
            defaults.set(fallbackPlain, forKey: key)
        } else if removePlain {
            defaults.removeObject(forKey: key)
        }
    }
}

/// Generic-password items of one service in the Keychain.
public struct Keychain: Sendable {
    public let service: String

    public init(service: String) { self.service = service }

    private func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
    }

    public func read(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    public func write(_ account: String, _ value: String) -> Bool {
        let data = Data(value.utf8)
        let status = SecItemUpdate(query(account) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }
        var q = query(account)
        q[kSecValueData as String] = data
        #if os(iOS)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        #else
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        #endif
        return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }

    public func delete(_ account: String) { SecItemDelete(query(account) as CFDictionary) }
}

/// Stores API responses as files under Caches/<bundle id>/api.
public final class DiskCache: NSObject, ResponseCache {
    private let dir: URL = {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        var dir = base.appending(path: Bundle.main.bundleIdentifier ?? "dev.filippo.groove").appending(path: "api")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        excludeFromBackup(&dir)
        return dir
    }()

    public override init() { super.init() }

    public func read(key: String) -> String? { try? String(contentsOf: dir.appending(path: key), encoding: .utf8) }
    public func write(key: String, body: String) { try? body.write(to: dir.appending(path: key), atomically: true, encoding: .utf8) }

    public func clear() {
        let fm = FileManager.default
        if let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for f in files { try? fm.removeItem(at: f) }
        }
    }
}

public func excludeFromBackup(_ url: inout URL) {
    #if os(iOS)
    var values = URLResourceValues()
    values.isExcludedFromBackup = true
    try? url.setResourceValues(values)
    #endif
}
