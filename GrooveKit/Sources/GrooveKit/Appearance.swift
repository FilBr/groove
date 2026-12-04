import Observation
import SwiftUI

/// UserDefaults keys of the Settings -> Appearance and Playback choices.
public enum UIKey {
    public static let accent = "ui.accent"
    public static let visualStyle = "ui.visualStyle"
    public static let sectionStyles = "ui.sectionStyles"
    public static let compactRows = "ui.compactRows"
    public static let lyricsPreview = "ui.lyricsPreview"
    public static let homeSections = "ui.homeSections"
    public static let albumSort = "ui.albumSort"
    public static let doubleClick = "ui.doubleClick"
    public static let swipeLeft = "ui.swipeLeft"
    public static let swipeRight = "ui.swipeRight"
    public static let waveformSeekBar = "ui.waveformSeekBar"
}

public enum SwipeAction: String, CaseIterable, Identifiable, Sendable {
    case playNext, addToQueue, star, none
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .playNext: "Play next"
        case .addToQueue: "Add to queue"
        case .star: "Favourite"
        case .none: "Off"
        }
    }

    public var symbol: String {
        switch self {
        case .playNext: "text.insert"
        case .addToQueue: "text.append"
        case .star: "heart"
        case .none: "slash.circle"
        }
    }
}

public enum VisualStyle: String, CaseIterable, Identifiable, Sendable {
    case editorial, modern, minimal
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .editorial: "Editorial"
        case .modern: "Modern"
        case .minimal: "Minimal"
        }
    }

    public var summary: String {
        switch self {
        case .editorial: "Serif headlines and drifting album-art colour wash."
        case .modern: "Crisp sans headlines and static album-art wash."
        case .minimal: "Crisp sans headlines on a plain dark canvas."
        }
    }
}

public enum ShelfStyle: String, CaseIterable, Identifiable, Sendable {
    case tiles, compact, quickGrid, cards, list
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .tiles: "Tiles"
        case .compact: "Compact"
        case .quickGrid: "2-row grid"
        case .cards: "Cards"
        case .list: "List"
        }
    }

    public var symbol: String {
        switch self {
        case .tiles: "square.grid.2x2"
        case .compact: "square.grid.3x3"
        case .quickGrid: "rectangle.grid.2x2"
        case .cards: "rectangle.grid.1x2"
        case .list: "list.bullet"
        }
    }
}

public enum FeaturedStyle: String, CaseIterable, Identifiable, Sendable {
    case banner, compact, poster
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .banner: "Banner"
        case .compact: "Compact"
        case .poster: "Large poster"
        }
    }

    public var symbol: String {
        switch self {
        case .banner: "rectangle.inset.filled"
        case .compact: "rectangle.compress.vertical"
        case .poster: "rectangle.portrait.inset.filled"
        }
    }
}

public enum LibrarySectionKind: String, CaseIterable, Identifiable, Sendable {
    case albums, artists, playlists
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .albums: "Albums"
        case .artists: "Artists"
        case .playlists: "Playlists"
        }
    }
}

public enum LibraryLayout: String, CaseIterable, Identifiable, Sendable {
    case grid, compact, list
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .grid: "Grid"
        case .compact: "Compact"
        case .list: "List"
        }
    }

    public var symbol: String {
        switch self {
        case .grid: "square.grid.2x2"
        case .compact: "square.grid.3x3"
        case .list: "list.bullet"
        }
    }
}

/// Curated combinations of VisualStyle + per-section Home & Library styles.
public enum LayoutPreset: String, CaseIterable, Identifiable, Sendable {
    case editorial, quickAccess, collector, minimalist
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .editorial: "Editorial"
        case .quickAccess: "Quick Access"
        case .collector: "Collector"
        case .minimalist: "Minimalist"
        }
    }

    public var summary: String {
        switch self {
        case .editorial: "Serif headlines, drifting backdrop, classic poster shelves and grids."
        case .quickAccess: "Sans headlines, 2-row quick grids, horizontal Mix cards and compact grids."
        case .collector: "Large featured poster, compact shelves, paged lists for recent & releases."
        case .minimalist: "Plain dark canvas, sans headlines and clean scannable lists."
        }
    }

    public var visualStyle: VisualStyle {
        switch self {
        case .editorial, .collector: .editorial
        case .quickAccess: .modern
        case .minimalist: .minimal
        }
    }

    public var featuredStyle: FeaturedStyle {
        switch self {
        case .editorial: .banner
        case .quickAccess, .minimalist: .compact
        case .collector: .poster
        }
    }

    public func shelfStyle(for section: HomeSection) -> ShelfStyle {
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

    public func libraryLayout(for kind: LibrarySectionKind) -> LibraryLayout {
        switch (self, kind) {
        case (.editorial, _): .grid
        case (.quickAccess, .playlists): .list
        case (.quickAccess, _): .compact
        case (.collector, .artists): .compact
        case (.collector, _): .list
        case (.minimalist, _): .list
        }
    }

    public func matches(visualStyle: VisualStyle, styles: [String: String]) -> Bool {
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

    public func encodedStyles() -> String? {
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
public final class Appearance: @unchecked Sendable {
    public static let shared = Appearance()

    public private(set) var accent: PlatformColor?
    public private(set) var visualStyle: VisualStyle = .editorial
    public private(set) var sectionStyles: [String: String] = [:]
    @ObservationIgnored private var accentName: String?
    @ObservationIgnored private var rawStyles: String?

    private init() {
        read()
        NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: nil, queue: nil) { [weak self] _ in
            // Dispatch asynchronously so off-main UserDefaults writes never block on the main thread.
            DispatchQueue.main.async { self?.read() }
        }
    }

    public var activePreset: LayoutPreset? {
        LayoutPreset.allCases.first { $0.matches(visualStyle: visualStyle, styles: sectionStyles) }
    }

    public var featuredStyle: FeaturedStyle {
        sectionStyles[HomeSection.featured.rawValue].flatMap(FeaturedStyle.init) ?? .banner
    }

    public func shelfStyle(for section: HomeSection) -> ShelfStyle {
        sectionStyles[section.rawValue].flatMap(ShelfStyle.init) ?? .tiles
    }

    public func libraryLayout(for kind: LibrarySectionKind) -> LibraryLayout {
        sectionStyles[kind.rawValue].flatMap(LibraryLayout.init) ?? .grid
    }

    public func setVisualStyle(_ style: VisualStyle) {
        if style == .editorial {
            UserDefaults.standard.removeObject(forKey: UIKey.visualStyle)
        } else {
            UserDefaults.standard.set(style.rawValue, forKey: UIKey.visualStyle)
        }
        read()
    }

    public func setFeaturedStyle(_ style: FeaturedStyle) {
        setStyleValue(style == .banner ? nil : style.rawValue, forKey: HomeSection.featured.rawValue)
    }

    public func setShelfStyle(_ style: ShelfStyle, for section: HomeSection) {
        setStyleValue(style == .tiles ? nil : style.rawValue, forKey: section.rawValue)
    }

    public func setLibraryLayout(_ layout: LibraryLayout, for kind: LibrarySectionKind) {
        setStyleValue(layout == .grid ? nil : layout.rawValue, forKey: kind.rawValue)
    }

    public func apply(preset: LayoutPreset) {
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

    public static func decodeStyles(_ raw: String?) -> [String: String] {
        guard let raw, !raw.isEmpty else { return [:] }
        var map: [String: String] = [:]
        for pair in raw.split(separator: ",") {
            let parts = pair.split(separator: "=", maxSplits: 1)
            if parts.count == 2 { map[String(parts[0])] = String(parts[1]) }
        }
        return map
    }

    public static func encodeStyles(_ map: [String: String]) -> String? {
        guard !map.isEmpty else { return nil }
        return map.keys.sorted().map { "\($0)=\(map[$0]!)" }.joined(separator: ",")
    }
}

public struct AccentSwatch: Identifiable, Sendable {
    public let name: String
    public let hex: UInt32
    public var id: String { name.lowercased() }

    public init(name: String, hex: UInt32) {
        self.name = name
        self.hex = hex
    }

    public var color: PlatformColor {
        .srgb(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255)
    }

    public static let all = [
        AccentSwatch(name: "Rose", hex: 0xFF5A7A), AccentSwatch(name: "Coral", hex: 0xFF7A45), AccentSwatch(name: "Amber", hex: 0xF5B83D),
        AccentSwatch(name: "Lime", hex: 0x9BD84A), AccentSwatch(name: "Mint", hex: 0x3DDC97), AccentSwatch(name: "Teal", hex: 0x2BC7C9),
        AccentSwatch(name: "Sky", hex: 0x4DA3FF), AccentSwatch(name: "Violet", hex: 0x9B7BFF), AccentSwatch(name: "Pink", hex: 0xF06FCF),
    ]

    public static func named(_ id: String?) -> AccentSwatch? { all.first { $0.id == id } }
}

public enum HomeSection: String, CaseIterable, Identifiable, Sendable {
    case featured, newest, recent, made, releases, frequent, random
    public var id: String { rawValue }

    public static let shelfSections: [HomeSection] = [.newest, .recent, .made, .releases, .frequent, .random]

    public var title: String {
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
    public static func visible(_ stored: String?) -> [HomeSection] {
        guard let stored else { return allCases }
        var seen = Set<HomeSection>()
        var result: [HomeSection] = []
        for token in stored.split(separator: ",").map(String.init) {
            if token == "discover" {
                for s in [HomeSection.made, .releases] where seen.insert(s).inserted { result.append(s) }
            } else if let s = HomeSection(rawValue: token), seen.insert(s).inserted {
                result.append(s)
            }
        }
        return result
    }

    public static func store(_ sections: [HomeSection]) -> String? {
        sections == allCases ? nil : sections.map(\.rawValue).joined(separator: ",")
    }
}

public enum AlbumSort: String, CaseIterable, Identifiable, Sendable {
    case alphabeticalByName, alphabeticalByArtist, newest, recent, frequent
    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .alphabeticalByName: "Name"
        case .alphabeticalByArtist: "Artist"
        case .newest: "Recently Added"
        case .recent: "Recently Played"
        case .frequent: "Most Played"
        }
    }
}
