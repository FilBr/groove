import AppKit
import Observation
import SwiftUI

/// UserDefaults keys of the Settings → Appearance and Home & Library choices.
enum UIKey {
    static let accent = "ui.accent"
    static let serifHeadings = "ui.serifHeadings"
    static let compactRows = "ui.compactRows"
    static let lyricsPreview = "ui.lyricsPreview"
    static let homeSections = "ui.homeSections"
    static let startPage = "ui.startPage"
    static let albumSort = "ui.albumSort"
    static let doubleClick = "ui.doubleClick"
}

/// The appearance choices fonts and palettes read outside views; reading them in a body keeps the view up to date.
@Observable
final class Appearance: @unchecked Sendable {
    static let shared = Appearance()

    private(set) var accent: NSColor?
    private(set) var serif = true
    @ObservationIgnored private var accentName: String?

    private init() {
        read()
        NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.read()
        }
    }

    private func read() {
        let defaults = UserDefaults.standard
        let name = defaults.string(forKey: UIKey.accent)
        if name != accentName {
            accentName = name
            accent = AccentSwatch.named(name)?.color
        }
        let serif = defaults.object(forKey: UIKey.serifHeadings) as? Bool ?? true
        if serif != self.serif { self.serif = serif }
    }
}

struct AccentSwatch: Identifiable {
    let name: String
    let hex: UInt32
    var id: String { name.lowercased() }

    var color: NSColor {
        NSColor(srgbRed: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }

    static let all = [
        AccentSwatch(name: "Rose", hex: 0xFF5A7A), AccentSwatch(name: "Coral", hex: 0xFF7A45), AccentSwatch(name: "Amber", hex: 0xF5B83D),
        AccentSwatch(name: "Lime", hex: 0x9BD84A), AccentSwatch(name: "Mint", hex: 0x3DDC97), AccentSwatch(name: "Teal", hex: 0x2BC7C9),
        AccentSwatch(name: "Sky", hex: 0x4DA3FF), AccentSwatch(name: "Violet", hex: 0x9B7BFF), AccentSwatch(name: "Pink", hex: 0xF06FCF),
    ]

    static func named(_ id: String?) -> AccentSwatch? { all.first { $0.id == id } }
}

enum HomeSection: String, CaseIterable, Identifiable {
    case featured, newest, recent, discover, frequent, random
    var id: String { rawValue }

    var title: String {
        switch self {
        case .featured: "Just Added"
        case .newest: "Recently Added"
        case .recent: "Recently Played"
        case .discover: "Made for You & New Releases"
        case .frequent: "Most Played"
        case .random: "Discover"
        }
    }

    /// The sections Home shows, in order; nil means all of them in the default order.
    static func visible(_ stored: String?) -> [HomeSection] {
        guard let stored else { return allCases }
        var seen = Set<HomeSection>()
        return stored.split(separator: ",").compactMap { HomeSection(rawValue: String($0)) }.filter { seen.insert($0).inserted }
    }

    static func store(_ sections: [HomeSection]) -> String? {
        sections == allCases ? nil : sections.map(\.rawValue).joined(separator: ",")
    }
}

/// Page the window opens on.
enum StartPage: String, CaseIterable, Identifiable {
    case home, albums, artists, playlists
    var id: String { rawValue }
    var title: String { rawValue.capitalized }

    var item: SidebarItem {
        switch self {
        case .home: .home
        case .albums: .albums
        case .artists: .artists
        case .playlists: .playlists
        }
    }
}

enum AlbumSort: String, CaseIterable, Identifiable {
    case alphabeticalByName, alphabeticalByArtist, newest, recent, frequent
    var id: String { rawValue }

    var title: String {
        switch self {
        case .alphabeticalByName: "Name"
        case .alphabeticalByArtist: "Artist"
        case .newest: "Recently Added"
        case .recent: "Recently Played"
        case .frequent: "Most Played"
        }
    }
}
