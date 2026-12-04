import AppKit
import Observation
import SwiftUI

/// UserDefaults keys of the Settings → Appearance and Playback choices.
enum UIKey {
    static let accent = "ui.accent"
    static let visualStyle = "ui.visualStyle"
    static let sectionStyles = "ui.sectionStyles"
    static let compactRows = "ui.compactRows"
    static let lyricsPreview = "ui.lyricsPreview"
    static let homeSections = "ui.homeSections"
    static let albumSort = "ui.albumSort"
    static let doubleClick = "ui.doubleClick"
}

enum VisualStyle: String, CaseIterable, Identifiable {
    case editorial, modern, minimal
    var id: String { rawValue }

    var title: String {
        switch self {
        case .editorial: "Editorial"
        case .modern: "Modern"
        case .minimal: "Minimal"
        }
    }

    var summary: String {
        switch self {
        case .editorial: "Serif headlines and drifting album-art colour wash."
        case .modern: "Crisp sans headlines and static album-art wash."
        case .minimal: "Crisp sans headlines on a plain dark canvas."
        }
    }
}

enum ShelfStyle: String, CaseIterable, Identifiable {
    case tiles, compact, quickGrid, cards, list
    var id: String { rawValue }

    var title: String {
        switch self {
        case .tiles: "Tiles"
        case .compact: "Compact"
        case .quickGrid: "2-row grid"
        case .cards: "Cards"
        case .list: "List"
        }
    }

    var symbol: String {
        switch self {
        case .tiles: "square.grid.2x2"
        case .compact: "square.grid.3x3"
        case .quickGrid: "rectangle.grid.2x2"
        case .cards: "rectangle.grid.1x2"
        case .list: "list.bullet"
        }
    }
}

enum FeaturedStyle: String, CaseIterable, Identifiable {
    case banner, compact, poster
    var id: String { rawValue }

    var title: String {
        switch self {
        case .banner: "Banner"
        case .compact: "Compact"
        case .poster: "Large poster"
        }
    }

    var symbol: String {
        switch self {
        case .banner: "rectangle.inset.filled"
        case .compact: "rectangle.compress.vertical"
        case .poster: "rectangle.portrait.inset.filled"
        }
    }
}

enum LibrarySectionKind: String, CaseIterable, Identifiable {
    case albums, artists, playlists
    var id: String { rawValue }

    var title: String {
        switch self {
        case .albums: "Albums"
        case .artists: "Artists"
        case .playlists: "Playlists"
        }
    }
}

enum LibraryLayout: String, CaseIterable, Identifiable {
    case grid, compact, list
    var id: String { rawValue }

    var title: String {
        switch self {
        case .grid: "Grid"
        case .compact: "Compact"
        case .list: "List"
        }
    }

    var symbol: String {
        switch self {
        case .grid: "square.grid.2x2"
        case .compact: "square.grid.3x3"
        case .list: "list.bullet"
        }
    }
}

/// Curated combinations of VisualStyle + per-section Home & Library styles.
enum LayoutPreset: String, CaseIterable, Identifiable {
    case editorial, quickAccess, collector, minimalist
    var id: String { rawValue }

    var title: String {
        switch self {
        case .editorial: "Editorial"
        case .quickAccess: "Quick Access"
        case .collector: "Collector"
        case .minimalist: "Minimalist"
        }
    }

    var summary: String {
        switch self {
        case .editorial: "Serif headlines, drifting backdrop, classic poster shelves and grids."
        case .quickAccess: "Sans headlines, 2-row quick grids, horizontal Mix cards and compact grids."
        case .collector: "Large featured poster, compact shelves, paged lists for recent & releases."
        case .minimalist: "Plain dark canvas, sans headlines and clean scannable lists."
        }
    }

    var visualStyle: VisualStyle {
        switch self {
        case .editorial, .collector: .editorial
        case .quickAccess: .modern
        case .minimalist: .minimal
        }
    }

    var featuredStyle: FeaturedStyle {
        switch self {
        case .editorial: .banner
        case .quickAccess, .minimalist: .compact
        case .collector: .poster
        }
    }

    func shelfStyle(for section: HomeSection) -> ShelfStyle {
        switch (self, section) {
        case (.editorial, _): .tiles

        case (.quickAccess, .recent), (.quickAccess, .frequent): .quickGrid
        case (.quickAccess, .made): .cards
        case (.quickAccess, .newest): .tiles
        case (.quickAccess, _): .compact

        case (.collector, .recent), (.collector, .releases): .list
        case (.collector, .made): .cards
        case (.collector, _): .compact

        case (.minimalist, .recent), (.minimalist, .releases), (.minimalist, .frequent): .list
        case (.minimalist, _): .compact
        }
    }

    func libraryLayout(for kind: LibrarySectionKind) -> LibraryLayout {
        switch (self, kind) {
        case (.editorial, _): .grid
        case (.quickAccess, .playlists): .list
        case (.quickAccess, _): .compact
        case (.collector, .artists): .compact
        case (.collector, _): .list
        case (.minimalist, _): .list
        }
    }

    func matches(visualStyle: VisualStyle, styles: [String: String]) -> Bool {
        guard visualStyle == self.visualStyle else { return false }
        if (styles[HomeSection.featured.rawValue].flatMap(FeaturedStyle.init) ?? .banner) != featuredStyle { return false }
        for s in HomeSection.shelfSections {
            if (styles[s.rawValue].flatMap(ShelfStyle.init) ?? .tiles) != shelfStyle(for: s) { return false }
        }
        for k in LibrarySectionKind.allCases {
            if (styles[k.rawValue].flatMap(LibraryLayout.init) ?? .grid) != libraryLayout(for: k) { return false }
        }
        return true
    }

    func encodedStyles() -> String? {
        var pairs: [String] = []
        if featuredStyle != .banner { pairs.append("\(HomeSection.featured.rawValue)=\(featuredStyle.rawValue)") }
        for s in HomeSection.shelfSections {
            let v = shelfStyle(for: s)
            if v != .tiles { pairs.append("\(s.rawValue)=\(v.rawValue)") }
        }
        for k in LibrarySectionKind.allCases {
            let v = libraryLayout(for: k)
            if v != .grid { pairs.append("\(k.rawValue)=\(v.rawValue)") }
        }
        return pairs.isEmpty ? nil : pairs.joined(separator: ",")
    }
}

/// The appearance choices palettes and views read; reading them in a body keeps the view up to date.
@Observable
final class Appearance: @unchecked Sendable {
    static let shared = Appearance()

    private(set) var accent: NSColor?
    private(set) var visualStyle: VisualStyle = .editorial
    private(set) var sectionStyles: [String: String] = [:]
    @ObservationIgnored private var accentName: String?
    @ObservationIgnored private var rawStyles: String?

    private init() {
        read()
        NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.read()
        }
    }

    var activePreset: LayoutPreset? {
        LayoutPreset.allCases.first { $0.matches(visualStyle: visualStyle, styles: sectionStyles) }
    }

    var featuredStyle: FeaturedStyle {
        sectionStyles[HomeSection.featured.rawValue].flatMap(FeaturedStyle.init) ?? .banner
    }

    func shelfStyle(for section: HomeSection) -> ShelfStyle {
        sectionStyles[section.rawValue].flatMap(ShelfStyle.init) ?? .tiles
    }

    func libraryLayout(for kind: LibrarySectionKind) -> LibraryLayout {
        sectionStyles[kind.rawValue].flatMap(LibraryLayout.init) ?? .grid
    }

    func setVisualStyle(_ style: VisualStyle) {
        if style == .editorial {
            UserDefaults.standard.removeObject(forKey: UIKey.visualStyle)
        } else {
            UserDefaults.standard.set(style.rawValue, forKey: UIKey.visualStyle)
        }
        read()
    }

    func setFeaturedStyle(_ style: FeaturedStyle) {
        setStyleValue(style == .banner ? nil : style.rawValue, forKey: HomeSection.featured.rawValue)
    }

    func setShelfStyle(_ style: ShelfStyle, for section: HomeSection) {
        setStyleValue(style == .tiles ? nil : style.rawValue, forKey: section.rawValue)
    }

    func setLibraryLayout(_ layout: LibraryLayout, for kind: LibrarySectionKind) {
        setStyleValue(layout == .grid ? nil : layout.rawValue, forKey: kind.rawValue)
    }

    func apply(preset: LayoutPreset) {
        if preset.visualStyle == .editorial {
            UserDefaults.standard.removeObject(forKey: UIKey.visualStyle)
        } else {
            UserDefaults.standard.set(preset.visualStyle.rawValue, forKey: UIKey.visualStyle)
        }
        if let encoded = preset.encodedStyles() {
            UserDefaults.standard.set(encoded, forKey: UIKey.sectionStyles)
        } else {
            UserDefaults.standard.removeObject(forKey: UIKey.sectionStyles)
        }
        read()
    }

    private func setStyleValue(_ value: String?, forKey key: String) {
        var next = sectionStyles
        if let value { next[key] = value } else { next.removeValue(forKey: key) }
        let encoded = Self.encodeStyles(next)
        if let encoded {
            UserDefaults.standard.set(encoded, forKey: UIKey.sectionStyles)
        } else {
            UserDefaults.standard.removeObject(forKey: UIKey.sectionStyles)
        }
        read()
    }

    private func read() {
        let name = UserDefaults.standard.string(forKey: UIKey.accent)
        if name != accentName {
            accentName = name
            accent = AccentSwatch.named(name)?.color
        }
        let style = UserDefaults.standard.string(forKey: UIKey.visualStyle).flatMap(VisualStyle.init) ?? .editorial
        if style != visualStyle { visualStyle = style }
        let raw = UserDefaults.standard.string(forKey: UIKey.sectionStyles)
        if raw != rawStyles {
            rawStyles = raw
            sectionStyles = Self.decodeStyles(raw)
        }
    }

    static func decodeStyles(_ raw: String?) -> [String: String] {
        guard let raw, !raw.isEmpty else { return [:] }
        var map: [String: String] = [:]
        for pair in raw.split(separator: ",") {
            let parts = pair.split(separator: "=", maxSplits: 1)
            if parts.count == 2 { map[String(parts[0])] = String(parts[1]) }
        }
        return map
    }

    static func encodeStyles(_ map: [String: String]) -> String? {
        guard !map.isEmpty else { return nil }
        return map.keys.sorted().map { "\($0)=\(map[$0]!)" }.joined(separator: ",")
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
    case featured, newest, recent, made, releases, frequent, random
    var id: String { rawValue }

    static let shelfSections: [HomeSection] = [.newest, .recent, .made, .releases, .frequent, .random]

    var title: String {
        switch self {
        case .featured: "Just Added"
        case .newest: "Recently Added"
        case .recent: "Recently Played"
        case .made: "Made for You"
        case .releases: "New Releases"
        case .frequent: "Most Played"
        case .random: "Discover"
        }
    }

    /// The sections Home shows, in order; nil means all of them in the default order.
    static func visible(_ stored: String?) -> [HomeSection] {
        guard let stored else { return allCases }
        var seen = Set<HomeSection>()
        var result: [HomeSection] = []
        for token in stored.split(separator: ",").map(String.init) {
            // Backward compatibility: older versions stored "discover" for both SoulSync Home shelves.
            if token == "discover" {
                for s in [HomeSection.made, .releases] where seen.insert(s).inserted { result.append(s) }
            } else if let s = HomeSection(rawValue: token), seen.insert(s).inserted {
                result.append(s)
            }
        }
        return result
    }

    static func store(_ sections: [HomeSection]) -> String? {
        sections == allCases ? nil : sections.map(\.rawValue).joined(separator: ",")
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
