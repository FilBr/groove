import GrooveKit
import SwiftUI

let albumGrid = [GridItem(.adaptive(minimum: 170, maximum: 240), spacing: 24, alignment: .top)]
let artistGrid = [GridItem(.adaptive(minimum: 150, maximum: 200), spacing: 24, alignment: .top)]

/// Large page title with a small label above it.
struct PageHeader<Trailing: View>: View {
    let kicker: String
    let title: String
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 6) {
                Kicker(text: kicker).foregroundStyle(.secondary)
                Text(title).font(.display(52, weight: .black)).lineLimit(2)
                TitleRule().padding(.top, 10)
            }
            Spacer()
            trailing().padding(.bottom, 10)
        }
    }
}

extension PageHeader where Trailing == EmptyView {
    init(kicker: String, title: String) {
        self.init(kicker: kicker, title: title) { EmptyView() }
    }
}

/// Loads the palette of a cover for album-specific tinting.
struct CoverPalette: ViewModifier {
    @Environment(AppModel.self) private var model
    let coverArt: String?
    var serverId: String? = nil
    @Binding var palette: Palette?

    func body(content: Content) -> some View {
        let taskKey = "\(coverArt ?? "")|\(serverId ?? "")"
        content.task(id: taskKey) {
            guard let url = model.coverURL(coverArt, size: 300, serverId: serverId) else { return }
            let p = await ImageLoader.shared.palette(url, headers: model.coverHeaders(coverArt: coverArt, serverId: serverId))
            withAnimation(.easeInOut(duration: 0.4)) { palette = p }
        }
    }
}

/// Compact source-filter chip row shown only when more than one music server is enabled.
struct SourceFilterRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let enabled = model.enabledServers
        if enabled.count > 1 {
            let active = model.sourceFilter.serverIds
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    FilterChip(title: "All sources", selected: active.isEmpty) {
                        model.setSourceFilter([])
                    }
                    ForEach(enabled, id: \.id) { server in
                        let selected = active == [server.id]
                        FilterChip(title: server.name, selected: selected) {
                            model.setSourceFilter(selected ? [] : [server.id])
                        }
                    }
                }
            }
            .scrollIndicators(.never)
        }
    }
}

/// Tints the window backdrop with this page's palette while it is on screen.
struct PagePalette: ViewModifier {
    @Environment(AppModel.self) private var model
    let palette: Palette?
    @State private var owner = UUID()

    func body(content: Content) -> some View {
        content
            .onChange(of: palette, initial: true) { if let palette { model.setPagePalette(palette, owner: owner) } }
            .onDisappear { model.clearPagePalette(owner: owner) }
    }
}

extension View {
    func pagePalette(_ palette: Palette?) -> some View { modifier(PagePalette(palette: palette)) }

    func coverPalette(_ coverArt: String?, serverId: String? = nil, into palette: Binding<Palette?>) -> some View {
        modifier(CoverPalette(coverArt: coverArt, serverId: serverId, palette: palette))
    }
}

struct AlbumTile: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let album: Album
    var subtitle: String? = nil
    /// Passed in by grids that track the pointer once for all tiles; nil tracks it per tile.
    var hovered: Bool? = nil
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        let tile = VStack(alignment: .leading, spacing: 0) {
            CoverView(coverArt: album.coverArt, size: 400, corner: 10, serverId: model.serverId(of: album.id))
                .background { if hover { TileShadow(corner: 10, y: 5) } }
                .overlay(alignment: .bottomTrailing) {
                    if hover {
                        HoverPlayButton { model.playAlbum(album.id) }
                            .padding(10)
                            .transition(.opacity.combined(with: .scale(scale: 0.8)))
                    }
                }
                .scaleEffect(hover ? 1.02 : 1)
            Text(album.name).font(.display(15, weight: .semibold)).padding(.top, 10)
            Text(tileLine(subtitle ?? album.artist)).font(.system(size: 12)).foregroundStyle(.secondary).padding(.top, 3)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { searchHistory?.addAlbum(album: album); router.open(.album(album.id)) }
        .contextMenu {
            Button("Play") { model.playAlbum(album.id) }
            Button("Play Next") { model.playAlbumNext(album.id) }
            Button("Add to Queue") { model.addAlbumToQueue(album.id) }
            if let artistId = album.artistId {
                Button("Go to Artist") { router.open(.artist(artistId)) }
            }
            ShareMenu(item: ShareItem(title: album.name, artist: album.artist ?? "", album: true))
        }
        .animation(.easeOut(duration: 0.18), value: hover)
        if hovered == nil { tile.onHover { ownHover = $0 } } else { tile }
    }
}

/// Keeps a tile's text line even when empty, so every tile in a grid is the same height.
func tileLine(_ text: String?) -> String { (text ?? "").isEmpty ? " " : text! }

/// Hover shadow drawn only while hovered; a zero-opacity .shadow still costs on every tile.
struct TileShadow: View {
    var corner: CGFloat
    var y: CGFloat

    var body: some View {
        RoundedRectangle(cornerRadius: corner).fill(.black).shadow(color: .black.opacity(0.4), radius: 10, y: y)
    }
}

struct AlbumTileSkeleton: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            RoundedRectangle(cornerRadius: 10).fill(.white.opacity(0.08)).aspectRatio(1, contentMode: .fit)
            SkeletonBlock(width: 120, height: 12).padding(.top, 13)
            SkeletonBlock(width: 80, height: 9).padding(.top, 7)
        }
        .shimmer()
    }
}

struct ArtistTile: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let artist: Artist
    var hovered: Bool? = nil
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        let count = artist.albumCount
        let tile = VStack(spacing: 10) {
            CoverView(coverArt: artist.coverArt, size: 300, corner: 999, serverId: model.serverId(of: artist.id))
                .background { if hover { TileShadow(corner: 999, y: 2) } }
                .scaleEffect(hover ? 1.03 : 1)
            Text(artist.name).font(.display(15, weight: .semibold)).lineLimit(1)
            Kicker(text: count > 0 ? "\(count) album" + (count == 1 ? "" : "s") : " ", size: 8)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
        .onTapGesture { searchHistory?.addArtist(artist: artist); router.open(.artist(artist.id)) }
        .contextMenu {
            Button("Play") { model.playArtist(artist.id) }
            Button("Shuffle") { model.playArtist(artist.id, shuffle: true) }
            Button("Go to Artist") { searchHistory?.addArtist(artist: artist); router.open(.artist(artist.id)) }
        }
        .animation(.easeOut(duration: 0.18), value: hover)
        if hovered == nil { tile.onHover { ownHover = $0 } } else { tile }
    }
}

struct HomeView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @State private var featured: Album?
    @State private var discoverPage: DiscoverPage?
    @AppStorage(UIKey.homeSections) private var homeSections: String?

    var body: some View {
        let resolvedDiscover = discoverPage ?? model.soulSync?.discovery.cachedPage
        ScrollView {
            VStack(alignment: .leading, spacing: 44) {
                PageHeader(kicker: Date.now.formatted(.dateTime.weekday(.wide).day().month(.wide)), title: greeting) {
                    HStack(spacing: 10) {
                        if !model.offline { refreshButton }
                        AccentButton(title: model.offline ? "Shuffle downloads" : "Shuffle all", icon: "shuffle") {
                            if model.offline {
                                model.play(model.core.downloads.allSongs(), shuffle: true)
                            } else {
                                Task { if let songs = try? await client.randomSongs(size: 100) { model.play(songs) } }
                            }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)

                MacUpdateBanner()
                    .padding(.horizontal, Metrics.pagePadding)

                if model.now.remote != nil, let song = model.current {
                    let device = model.now.remoteDeviceName ?? "another device"
                    ContinueCard(song: song, label: model.now.playing ? "Playing on \(device)" : "Paused on \(device)", action: "Play on this Mac") {
                        if let me = model.devices.first(where: { $0.id == model.deviceId }) { model.playOn(me) }
                    }
                    .padding(.horizontal, Metrics.pagePadding)
                } else if let e = model.elsewhere {
                    let place = e.app.map { "in \($0)" } ?? "on another device"
                    ContinueCard(song: e.song, label: e.playing ? "Playing \(place)" : "Paused \(place)", action: "Continue here") {
                        model.core.continueHere()
                    }
                    .padding(.horizontal, Metrics.pagePadding)
                }

                if model.offline {
                    OfflineShelves()
                } else {
                    ForEach(HomeSection.visible(homeSections)) { section in
                        switch section {
                        case .featured:
                            Group {
                                if let featured { FeaturedAlbum(album: featured) } else { FeaturedSkeleton() }
                            }
                            .padding(.horizontal, Metrics.pagePadding)
                        case .made:
                            if model.discoverShown, let page = resolvedDiscover, !page.made.isEmpty {
                                MixShelf(title: "Made for you", mixes: page.made, route: .discover, section: .made)
                            }
                        case .releases:
                            if model.discoverShown, let page = resolvedDiscover, !page.releases.isEmpty {
                                RemoteAlbumShelf(title: "New releases", albums: page.releases, route: .discover, section: .releases)
                            }
                        case .newest, .recent, .frequent, .random:
                            AlbumShelf(client: client, section: section, type: section.rawValue, title: section.title)
                        }
                    }
                }
            }
            .padding(.vertical, 32)
        }
        .task(id: "\(model.libraryVersion)|\(model.useUnifiedLibrary)|\(model.libraryRevision)|\(model.sourceFilterKey)") {
            guard !model.offline else { return }
            if model.useUnifiedLibrary {
                let fresh = model.core.libraryAlbums(sortType: "newest", filter: model.sourceFilter, limit: 1, offset: 0).first
                if fresh != featured { withAnimation(.easeOut(duration: 0.25)) { featured = fresh } }
                return
            }
            if featured == nil { featured = client.cachedAlbumList(type: "newest", size: 1, offset: 0)?.first }
            if let fresh = try? await client.albumList(type: "newest", size: 1, offset: 0).first, fresh != featured {
                withAnimation(.easeOut(duration: 0.25)) { featured = fresh }
            }
        }
        .task(id: "\(model.soulSync?.baseUrl ?? "")|\(model.discoverShown)|\(model.libraryVersion)") {
            guard model.discoverShown, let soulSync = model.soulSync,
                  let found = try? await soulSync.discovery.page(refresh: false) else { return }
            withAnimation(.easeOut(duration: 0.25)) { discoverPage = found }
        }
    }

    private var refreshButton: some View {
                        Button(action: { model.refreshLibrary(clearImages: true) }) {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 12, weight: .semibold))
                                .frame(width: 30, height: 30)
                                .background(Circle().fill(.white.opacity(0.1)))
                                .overlay(Circle().strokeBorder(.white.opacity(0.15)))
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .help("Refresh library (⌘R)")
    }

    private var greeting: String {
        switch Calendar.current.component(.hour, from: .now) {
        case 5..<12: "Good morning"
        case 12..<18: "Good afternoon"
        default: "Good evening"
        }
    }
}

/// Same footprint as FeaturedAlbum, shown until the newest album is known.
private struct FeaturedSkeleton: View {
    var body: some View {
        let style = Appearance.shared.featuredStyle
        let coverSize: CGFloat = switch style {
        case .compact: 68
        case .banner: 112
        case .poster: 152
        }
        let radius: CGFloat = style == .compact ? 18 : 22
        HStack(alignment: .center, spacing: style == .compact ? 16 : 24) {
            RoundedRectangle(cornerRadius: 10).fill(.white.opacity(0.08)).frame(width: coverSize, height: coverSize)
            VStack(alignment: .leading, spacing: 0) {
                SkeletonBlock(width: 80, height: 9)
                SkeletonBlock(width: style == .compact ? 200 : 260, height: style == .compact ? 22 : 28, corner: 6).padding(.top, style == .compact ? 8 : 12)
                SkeletonBlock(width: 160, height: 12).padding(.top, style == .compact ? 6 : 10)
            }
            Spacer(minLength: 0)
            Capsule().fill(.white.opacity(0.08)).frame(width: 100, height: 38)
        }
        .shimmer()
        .padding(style == .compact ? 14 : style == .poster ? 24 : 18)
        .glassCard(radius: radius)
    }
}

/// Hero card for the newest album, tinted with its own cover colours.
/// Another device is playing: what it plays, with a button to continue on this Mac.
private struct ContinueCard: View {
    @Environment(AppModel.self) private var model
    let song: Song
    let label: String
    let action: String
    let onAction: () -> Void
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        let sid = model.serverId(of: song.id)
        HStack(spacing: 18) {
            CoverView(coverArt: song.coverArt, size: 160, corner: 8, serverId: sid)
                .frame(width: 60)
            VStack(alignment: .leading, spacing: 4) {
                Kicker(text: label).foregroundStyle(p.accentColor)
                Text(song.title).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                Text(song.artist ?? "").font(.system(size: 13)).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 12)
            AccentButton(title: action, icon: "laptopcomputer", palette: p, action: onAction)
        }
        .padding(14)
        .background(LinearGradient(colors: [p.accentColor.opacity(0.22), .clear], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 22))
        .glassCard()
        .coverPalette(song.coverArt, serverId: sid, into: $palette)
    }
}

private struct FeaturedAlbum: View {
    @Environment(AppModel.self) private var model
    let album: Album
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        let style = Appearance.shared.featuredStyle
        let coverSize: CGFloat = switch style {
        case .compact: 68
        case .banner: 112
        case .poster: 152
        }
        let titleSize: CGFloat = switch style {
        case .compact: 21
        case .banner: 30
        case .poster: 36
        }
        let radius: CGFloat = style == .compact ? 18 : 22
        let pad: CGFloat = style == .compact ? 14 : style == .poster ? 24 : 18
        let meta = [
            album.artist,
            album.year.map { "\($0)" },
            style == .poster && album.songCount > 0 ? "\(album.songCount) song" + (album.songCount == 1 ? "" : "s") : nil,
        ].compactMap { $0 }.joined(separator: " · ")

        let sid = model.serverId(of: album.id)
        HStack(alignment: .center, spacing: style == .compact ? 16 : 24) {
            NavigationLink(value: Route.album(album.id)) {
                CoverView(coverArt: album.coverArt, size: 400, corner: style == .poster ? 12 : 10, serverId: sid)
                    .frame(width: coverSize)
                    .shadow(color: .black.opacity(style == .poster ? 0.55 : 0.45), radius: style == .poster ? 18 : 12, y: 6)
            }
            .buttonStyle(.plain)
            NavigationLink(value: Route.album(album.id)) {
                VStack(alignment: .leading, spacing: 0) {
                    Kicker(text: "Just added", size: style == .poster ? 11 : 10).foregroundStyle(p.accentColor)
                    Text(album.name)
                        .font(.display(titleSize, weight: .black))
                        .lineLimit(style == .poster ? 2 : 1)
                        .padding(.top, style == .compact ? 4 : 8)
                    Text(meta)
                        .font(.system(size: style == .compact ? 13 : 14, weight: .medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .padding(.top, style == .compact ? 4 : 6)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer(minLength: 12)
            HStack(spacing: 10) {
                FeaturedStyleMenu()
                AccentButton(title: "Play", icon: "play.fill", palette: p) { model.playAlbum(album.id) }
            }
        }
        .padding(pad)
        .background(alignment: .leading) {
            LinearGradient(colors: [p.accentColor.opacity(style == .poster ? 0.34 : 0.25), .clear], startPoint: .leading, endPoint: .trailing)
                .clipShape(RoundedRectangle(cornerRadius: radius))
                .allowsHitTesting(false)
        }
        .glassCard(radius: radius)
        .coverPalette(album.coverArt, serverId: sid, into: $palette)
    }
}

/// Subtle inline icon button to switch Just Added's style directly on Home.
struct FeaturedStyleMenu: View {
    var body: some View {
        let current = Appearance.shared.featuredStyle
        Menu {
            ForEach(FeaturedStyle.allCases) { style in
                Button { Appearance.shared.setFeaturedStyle(style) } label: {
                    if style == current {
                        Label(style.title, systemImage: "checkmark")
                    } else {
                        Label(style.title, systemImage: style.symbol)
                    }
                }
            }
        } label: {
            Image(systemName: current.symbol)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.secondary)
                .frame(width: 30, height: 30)
                .contentShape(Circle())
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .frame(width: 30, height: 30)
        .background(Circle().fill(.white.opacity(0.08)))
        .overlay(Circle().strokeBorder(.white.opacity(0.18)))
        .contentShape(Circle())
        .help("Section style: \(current.title)")
    }
}

/// Subtle inline icon button to switch a Home shelf's style directly on Home.
struct ShelfStyleMenu: View {
    let section: HomeSection

    var body: some View {
        let current = Appearance.shared.shelfStyle(for: section)
        Menu {
            ForEach(ShelfStyle.allCases) { style in
                Button { Appearance.shared.setShelfStyle(style, for: section) } label: {
                    if style == current {
                        Label(style.title, systemImage: "checkmark")
                    } else {
                        Label(style.title, systemImage: style.symbol)
                    }
                }
            }
        } label: {
            Image(systemName: current.symbol)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.secondary)
                .frame(width: 30, height: 30)
                .contentShape(Circle())
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .frame(width: 30, height: 30)
        .background(Circle().fill(.white.opacity(0.08)))
        .overlay(Circle().strokeBorder(.white.opacity(0.18)))
        .contentShape(Circle())
        .help("Section style: \(current.title)")
    }
}

/// Inline header pill to switch a Library page's layout (Grid / Compact / List).
struct LibraryLayoutMenu: View {
    let kind: LibrarySectionKind

    var body: some View {
        let current = Appearance.shared.libraryLayout(for: kind)
        Menu {
            ForEach(LibraryLayout.allCases) { layout in
                Button { Appearance.shared.setLibraryLayout(layout, for: kind) } label: {
                    if layout == current {
                        Label(layout.title, systemImage: "checkmark")
                    } else {
                        Label(layout.title, systemImage: layout.symbol)
                    }
                }
            }
        } label: {
            Image(systemName: current.symbol)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 32, height: 32)
                .contentShape(Circle())
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .frame(width: 32, height: 32)
        .background(Circle().fill(.white.opacity(0.1)))
        .overlay(Circle().strokeBorder(.white.opacity(0.15)))
        .contentShape(Circle())
        .help("Layout: \(current.title)")
    }
}

/// Horizontal 2-row grid shelf used by ShelfStyle.quickGrid across Home shelves.
struct QuickGridShelf<Item, Cell: View>: View {
    let items: [Item]
    let id: KeyPath<Item, String>
    var width: CGFloat = 240
    @ViewBuilder let cell: (Item) -> Cell

    var body: some View {
        let pairs = stride(from: 0, to: items.count, by: 2).map { i in
            (items[i], i + 1 < items.count ? items[i + 1] : nil)
        }
        LazyHStack(alignment: .top, spacing: 12) {
            ForEach(pairs.indices, id: \.self) { i in
                let pair = pairs[i]
                VStack(spacing: 10) {
                    cell(pair.0).frame(width: width)
                    if let second = pair.1 {
                        cell(second).frame(width: width)
                    }
                }
                .id(pair.0[keyPath: id])
            }
        }
        .scrollTargetLayout()
    }
}

/// Horizontal paged list (4 floating rows per column, YouTube Music style), used by ShelfStyle.list across Home shelves.
struct PagedListShelf<Item, Row: View>: View {
    let items: [Item]
    let id: KeyPath<Item, String>
    var pageSize: Int = 4
    var pageWidth: CGFloat = 400
    @ViewBuilder let row: (Item) -> Row

    var body: some View {
        let pages = stride(from: 0, to: items.count, by: pageSize).map { i in
            Array(items[i..<min(i + pageSize, items.count)])
        }
        LazyHStack(alignment: .top, spacing: 24) {
            ForEach(pages.indices, id: \.self) { p in
                let slice = pages[p]
                VStack(spacing: 0) {
                    ForEach(slice.indices, id: \.self) { i in
                        if i > 0 { Divider().opacity(0.18).padding(.leading, 68) }
                        row(slice[i])
                    }
                }
                .frame(width: pageWidth, alignment: .topLeading)
                .id(slice[0][keyPath: id])
            }
        }
        .scrollTargetLayout()
    }
}

private struct AlbumShelf: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let section: HomeSection
    let type: String
    let title: String
    @State private var albums: [Album]?
    @State private var position = ScrollPosition(idType: String.self)

    var body: some View {
        let style = Appearance.shared.shelfStyle(for: section)
        VStack(alignment: .leading, spacing: 18) {
            SectionHeader(title: title, route: .shelf(type: type, title: title)) {
                HStack(spacing: 6) {
                    ShelfStyleMenu(section: section)
                    ShelfArrow(icon: "chevron.left") { page(-1, style: style) }
                    ShelfArrow(icon: "chevron.right") { page(1, style: style) }
                }
            }
            .padding(.horizontal, Metrics.pagePadding)

            ScrollView(.horizontal) {
                Group {
                    if let albums {
                        switch style {
                        case .tiles:
                            TileShelf(items: albums, id: \.id) { AlbumTile(album: $0, hovered: $1) }
                        case .compact:
                            TileShelf(items: albums, id: \.id, width: 140, spacing: 18) { AlbumTile(album: $0, hovered: $1) }
                        case .quickGrid:
                            QuickGridShelf(items: albums, id: \.id) { AlbumQuickCell(album: $0) }
                        case .cards:
                            TileShelf(items: albums, id: \.id, width: 264, spacing: 14) { AlbumShelfCard(album: $0, hovered: $1) }
                        case .list:
                            PagedListShelf(items: albums, id: \.id) { AlbumListRow(album: $0) }
                        }
                    } else if style == .list {
                        LazyHStack(alignment: .top, spacing: 24) {
                            ForEach(0..<3, id: \.self) { _ in
                                VStack(spacing: 10) {
                                    ForEach(0..<4, id: \.self) { _ in SkeletonBlock(height: 52, corner: 10) }
                                }
                                .frame(width: 400)
                                .shimmer()
                            }
                        }
                    } else {
                        let w: CGFloat = style == .compact ? 140 : 180
                        LazyHStack(alignment: .top, spacing: style == .compact ? 18 : 24) {
                            ForEach(0..<8, id: \.self) { _ in AlbumTileSkeleton().frame(width: w) }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)
                .padding(.vertical, 6)
            }
            .scrollIndicators(.never)
            .scrollPosition($position)
            .scrollTargetBehavior(.viewAligned)
            .scrollDisabled(albums == nil)
        }
        .task(id: "\(type)|\(model.libraryVersion)|\(model.useUnifiedLibrary)|\(model.libraryRevision)|\(model.sourceFilterKey)") { await load() }
    }

    private func load() async {
        if model.useUnifiedLibrary {
            let fresh = model.core.libraryAlbums(sortType: type, filter: model.sourceFilter, limit: 24, offset: 0)
            if fresh != albums { withAnimation(.easeOut(duration: 0.25)) { albums = fresh } }
            return
        }
        let cached = albums ?? client.cachedAlbumList(type: type, size: 24, offset: 0)
        if albums == nil, let cached { albums = cached }
        let fresh = try? await client.albumList(type: type, size: 24, offset: 0)
        // Random picks are refreshed for next launch only, so the row doesn't reshuffle while you look at it.
        if type == "random", cached != nil { return }
        guard let fresh, fresh != albums else {
            if albums == nil { albums = [] }
            return
        }
        withAnimation(.easeOut(duration: 0.25)) { albums = fresh }
    }

    private func page(_ direction: Int, style: ShelfStyle) {
        guard let albums, !albums.isEmpty else { return }
        let current = position.viewID(type: String.self).flatMap { id in albums.firstIndex { $0.id == id } } ?? 0
        let target: Int = switch style {
        case .list:
            min(max(((current / 4) + direction) * 4, 0), ((albums.count - 1) / 4) * 4)
        case .quickGrid:
            min(max(((current / 2) + direction * 2) * 2, 0), ((albums.count - 1) / 2) * 2)
        case .cards:
            min(max(current + direction * 2, 0), albums.count - 1)
        case .tiles, .compact:
            min(max(current + direction * 4, 0), albums.count - 1)
        }
        withAnimation(.smooth) { position.scrollTo(id: albums[target].id, anchor: .leading) }
    }
}

struct ShelfArrow: View {
    let icon: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 11, weight: .bold))
                .frame(width: 30, height: 30)
                .background(Circle().fill(.white.opacity(0.08)))
                .overlay(Circle().strokeBorder(.white.opacity(0.18)))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(.secondary)
    }
}

struct AlbumsView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    var type = "alphabeticalByName"
    var kicker = "Library"
    var title = "Albums"
    @State private var albums: [Album] = []
    @State private var done = false
    @State private var loading = false
    // Random picks come as one page, so the grid doesn't grow with repeats.
    private var pageSize: Int32 { type == "random" ? 60 : 500 }

    // Starts fetching the next page well before the end comes into view.
    private var prefetchId: String? { albums.count > 120 ? albums[albums.count - 120].id : albums.last?.id }

    var body: some View {
        let layout = Appearance.shared.libraryLayout(for: .albums)
        let unified = kicker == "Library" && model.useUnifiedLibrary
        let taskKey = "\(type)|\(model.libraryVersion)|\(unified ? "\(model.libraryRevision)|\(model.sourceFilterKey)" : "live")"
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                PageHeader(kicker: kicker, title: title) {
                    HStack(spacing: 8) {
                        if kicker == "Library" { AlbumSortMenu() }
                        LibraryLayoutMenu(kind: .albums)
                        if kicker == "Library" { DownloadedToggle() }
                    }
                }
                if kicker == "Library" { SourceFilterRow() }
                if unified, albums.isEmpty {
                    ContentUnavailableView("No Albums Yet", systemImage: "square.stack",
                                           description: Text("Sync your music sources in Settings to browse your unified library."))
                        .padding(.top, 40)
                } else {
                    switch layout {
                    case .grid:
                        TileRows(items: albums) { album, hover in
                            AlbumTile(album: album, hovered: hover).onAppear { if !unified, album.id == prefetchId { loadMore() } }
                        }
                    case .compact:
                        TileRows(items: albums, minWidth: 140, spacing: 18, rowSpacing: 24) { album, hover in
                            AlbumTile(album: album, hovered: hover).onAppear { if !unified, album.id == prefetchId { loadMore() } }
                        }
                    case .list:
                        LazyVStack(spacing: 4) {
                            ForEach(albums, id: \.id) { album in
                                AlbumListRow(album: album).onAppear { if !unified, album.id == prefetchId { loadMore() } }
                            }
                        }
                    }
                }
            }
            .padding(Metrics.pagePadding)
        }
        .task(id: taskKey) {
            if unified {
                albums = model.core.libraryAlbums(sortType: type, filter: model.sourceFilter, limit: 5_000, offset: 0)
                done = true
                return
            }
            let reload = !albums.isEmpty
            if !reload { albums = client.cachedAlbumList(type: type, size: pageSize, offset: 0) ?? [] }
            guard let fresh = try? await client.albumList(type: type, size: pageSize, offset: 0) else { return }
            if type == "random" {
                if albums.isEmpty || reload { albums = fresh }
                done = true
                return
            }
            if reload, type == "alphabeticalByName", albums.count > fresh.count, fresh.count == pageSize {
                let ids = Set(fresh.map(\.id))
                let merged = fresh + albums.filter { !ids.contains($0.id) && $0.name > (fresh.last?.name ?? "") }
                if merged != albums { albums = merged }
            } else {
                if fresh != albums { albums = fresh }
                done = fresh.count < pageSize
            }
        }
    }

    private func loadMore() {
        guard !loading, !done else { return }
        loading = true
        Task {
            let page = (try? await client.albumList(type: type, size: pageSize, offset: Int32(albums.count))) ?? []
            let ids = Set(albums.map(\.id))
            albums += page.filter { !ids.contains($0.id) }
            done = page.count < pageSize
            loading = false
        }
    }
}

/// Header pill menu to sort the Library Albums page directly.
struct AlbumSortMenu: View {
    @AppStorage(UIKey.albumSort) private var albumSort: String?
    private var current: AlbumSort { albumSort.flatMap(AlbumSort.init) ?? .alphabeticalByName }

    var body: some View {
        Menu {
            ForEach(AlbumSort.allCases) { sort in
                Button {
                    albumSort = sort == .alphabeticalByName ? nil : sort.rawValue
                } label: {
                    if sort == current {
                        Label(sort.title, systemImage: "checkmark")
                    } else {
                        Text(sort.title)
                    }
                }
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "arrow.up.arrow.down")
                    .font(.system(size: 11, weight: .semibold))
                Text(current.title)
                    .font(.system(size: 13, weight: .semibold))
            }
            .padding(.horizontal, 14)
            .frame(height: 32)
            .foregroundStyle(.white)
            .background(Capsule().fill(.white.opacity(0.1)))
            .overlay(Capsule().strokeBorder(.white.opacity(0.15)))
            .contentShape(Capsule())
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .fixedSize()
        .help("Sort albums")
    }
}

/// Compact cell for 2-row quick-access shelves (ShelfStyle.quickGrid).
struct AlbumQuickCell: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let album: Album
    @State private var hover = false

    var body: some View {
        HStack(spacing: 10) {
            CoverView(coverArt: album.coverArt, size: 160, corner: 6, serverId: model.serverId(of: album.id))
                .frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(album.name).font(.system(size: 13, weight: .semibold)).lineLimit(1)
                Text(tileLine(album.artist)).font(.system(size: 11)).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 4)
            if hover {
                Button { model.playAlbum(album.id) } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.black)
                        .frame(width: 24, height: 24)
                        .background(Circle().fill(.white))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(RoundedRectangle(cornerRadius: 10).fill(.white.opacity(hover ? 0.13 : 0.07)))
        .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(.white.opacity(0.09)))
        .contentShape(RoundedRectangle(cornerRadius: 10))
        .onHover { hover = $0 }
        .onTapGesture { searchHistory?.addAlbum(album: album); router.open(.album(album.id)) }
        .contextMenu {
            Button("Play") { model.playAlbum(album.id) }
            Button("Play Next") { model.playAlbumNext(album.id) }
            Button("Add to Queue") { model.addAlbumToQueue(album.id) }
            if let artistId = album.artistId {
                Button("Go to Artist") { router.open(.artist(artistId)) }
            }
            ShareMenu(item: ShareItem(title: album.name, artist: album.artist ?? "", album: true))
        }
        .animation(.easeOut(duration: 0.15), value: hover)
    }
}

/// Horizontal card used in Home shelves under ShelfStyle.cards.
struct AlbumShelfCard: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let album: Album
    var hovered: Bool? = nil
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        let card = HStack(spacing: 12) {
            CoverView(coverArt: album.coverArt, size: 160, corner: 8, serverId: model.serverId(of: album.id))
                .frame(width: 56, height: 56)
            VStack(alignment: .leading, spacing: 3) {
                Text(album.name).font(.display(14, weight: .semibold)).lineLimit(1)
                Text(tileLine(album.artist)).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 4)
            if hover {
                Button { model.playAlbum(album.id) } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.black)
                        .frame(width: 28, height: 28)
                        .background(Circle().fill(.white))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 14).fill(.white.opacity(hover ? 0.12 : 0.06)))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(.white.opacity(0.1)))
        .contentShape(RoundedRectangle(cornerRadius: 14))
        .onTapGesture { searchHistory?.addAlbum(album: album); router.open(.album(album.id)) }
        .contextMenu {
            Button("Play") { model.playAlbum(album.id) }
            Button("Play Next") { model.playAlbumNext(album.id) }
            Button("Add to Queue") { model.addAlbumToQueue(album.id) }
            if let artistId = album.artistId {
                Button("Go to Artist") { router.open(.artist(artistId)) }
            }
            ShareMenu(item: ShareItem(title: album.name, artist: album.artist ?? "", album: true))
        }
        .animation(.easeOut(duration: 0.15), value: hover)
        if hovered == nil { card.onHover { ownHover = $0 } } else { card }
    }
}

/// Scannable horizontal row for Albums in SectionLayout.list.
struct AlbumListRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let album: Album
    @State private var hover = false

    var body: some View {
        HStack(spacing: 14) {
            CoverView(coverArt: album.coverArt, size: 160, corner: 8, serverId: model.serverId(of: album.id))
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(album.name).font(.display(15, weight: .semibold)).lineLimit(1)
                Text([album.artist, album.year.map { "\($0)" }].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 12)
            if album.songCount > 0 {
                Text("\(album.songCount) song" + (album.songCount == 1 ? "" : "s"))
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
            }
            if hover {
                Button { model.playAlbum(album.id) } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.black)
                        .frame(width: 28, height: 28)
                        .background(Circle().fill(.white))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 12).fill(.white.opacity(hover ? 0.08 : 0)))
        .contentShape(RoundedRectangle(cornerRadius: 12))
        .onHover { hover = $0 }
        .onTapGesture { searchHistory?.addAlbum(album: album); router.open(.album(album.id)) }
        .contextMenu {
            Button("Play") { model.playAlbum(album.id) }
            Button("Play Next") { model.playAlbumNext(album.id) }
            Button("Add to Queue") { model.addAlbumToQueue(album.id) }
            if let artistId = album.artistId {
                Button("Go to Artist") { router.open(.artist(artistId)) }
            }
            ShareMenu(item: ShareItem(title: album.name, artist: album.artist ?? "", album: true))
        }
    }
}

/// Scannable horizontal row for Playlists in SectionLayout.list.
struct PlaylistListRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let playlist: Playlist
    @State private var hover = false

    var body: some View {
        HStack(spacing: 14) {
            CoverView(coverArt: playlist.coverArt, size: 160, corner: 8, serverId: model.serverId(of: playlist.id))
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(playlist.name).font(.display(15, weight: .semibold)).lineLimit(1)
                Text("\(playlist.songCount) song" + (playlist.songCount == 1 ? "" : "s")).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 12)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 12).fill(.white.opacity(hover ? 0.08 : 0)))
        .contentShape(RoundedRectangle(cornerRadius: 12))
        .onHover { hover = $0 }
        .onTapGesture { searchHistory?.addPlaylist(playlist: playlist); router.open(.playlist(playlist.id)) }
    }
}

/// Scannable horizontal row for Artists in LibraryLayout.list.
struct ArtistListRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let artist: Artist
    @State private var hover = false

    var body: some View {
        HStack(spacing: 14) {
            CoverView(coverArt: artist.coverArt, size: 160, corner: 999, serverId: model.serverId(of: artist.id))
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(artist.name).font(.display(15, weight: .semibold)).lineLimit(1)
                if artist.albumCount > 0 {
                    Text("\(artist.albumCount) album" + (artist.albumCount == 1 ? "" : "s"))
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 12)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 12).fill(.white.opacity(hover ? 0.08 : 0)))
        .contentShape(RoundedRectangle(cornerRadius: 12))
        .onHover { hover = $0 }
        .onTapGesture { searchHistory?.addArtist(artist: artist); router.open(.artist(artist.id)) }
    }
}

struct ArtistsView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient

    var body: some View {
        let layout = Appearance.shared.libraryLayout(for: .artists)
        if model.useUnifiedLibrary {
            let _ = (model.libraryRevision, model.sourceFilterKey)
            let artists = model.core.libraryArtists(filter: model.sourceFilter)
            artistsBody(artists, layout: layout)
        } else {
            Loading(id: "artists", cached: { client.cachedArtists() }, load: { try await client.artists() }) { artists in
                artistsBody(artists, layout: layout)
            }
        }
    }

    private func artistsBody(_ artists: [Artist], layout: LibraryLayout) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                PageHeader(kicker: "Library · \(artists.count) artists", title: "Artists") {
                    HStack(spacing: 8) {
                        LibraryLayoutMenu(kind: .artists)
                        DownloadedToggle()
                    }
                }
                SourceFilterRow()
                switch layout {
                case .grid:
                    TileRows(items: artists, minWidth: 150) { ArtistTile(artist: $0, hovered: $1) }
                case .compact:
                    TileRows(items: artists, minWidth: 120, spacing: 18, rowSpacing: 24) { ArtistTile(artist: $0, hovered: $1) }
                case .list:
                    LazyVStack(spacing: 4) {
                        ForEach(artists, id: \.id) { ArtistListRow(artist: $0) }
                    }
                }
            }
            .padding(Metrics.pagePadding)
        }
    }
}

struct PlaylistsView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient

    var body: some View {
        let layout = Appearance.shared.libraryLayout(for: .playlists)
        if model.useUnifiedLibrary {
            let _ = (model.libraryRevision, model.sourceFilterKey)
            let playlists = model.core.libraryPlaylists(filter: model.sourceFilter)
            playlistsBody(playlists, layout: layout)
        } else {
            Loading(id: "playlists", cached: { client.cachedPlaylists() }, load: { try await client.playlists() }) { playlists in
                playlistsBody(playlists, layout: layout)
            }
        }
    }

    @ViewBuilder private func playlistsBody(_ playlists: [Playlist], layout: LibraryLayout) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                PageHeader(kicker: "Library", title: "Playlists") {
                    HStack(spacing: 8) {
                        LibraryLayoutMenu(kind: .playlists)
                        DownloadedToggle()
                    }
                }
                SourceFilterRow()
                if playlists.isEmpty {
                    ContentUnavailableView("No Playlists", systemImage: "music.note.list")
                        .padding(.top, 40)
                } else {
                    switch layout {
                    case .grid:
                        TileRows(items: playlists) { PlaylistTile(playlist: $0, hovered: $1) }
                    case .compact:
                        TileRows(items: playlists, minWidth: 140, spacing: 18, rowSpacing: 24) { PlaylistTile(playlist: $0, hovered: $1) }
                    case .list:
                        LazyVStack(spacing: 4) {
                            ForEach(playlists, id: \.id) { PlaylistListRow(playlist: $0) }
                        }
                    }
                }
            }
            .padding(Metrics.pagePadding)
        }
    }
}

struct PlaylistTile: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Environment(\.searchHistory) private var searchHistory
    let playlist: Playlist
    var hovered: Bool? = nil
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        let tile = VStack(alignment: .leading, spacing: 3) {
            CoverView(coverArt: playlist.coverArt, size: 400, corner: 10, serverId: model.serverId(of: playlist.id))
                .background { if hover { TileShadow(corner: 10, y: 5) } }
                .scaleEffect(hover ? 1.02 : 1)
                .padding(.bottom, 7)
            Text(playlist.name).font(.display(15, weight: .semibold))
            Text("\(playlist.songCount) song" + (playlist.songCount == 1 ? "" : "s")).font(.system(size: 12)).foregroundStyle(.secondary)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { searchHistory?.addPlaylist(playlist: playlist); router.open(.playlist(playlist.id)) }
        .animation(.easeOut(duration: 0.18), value: hover)
        if hovered == nil { tile.onHover { ownHover = $0 } } else { tile }
    }
}

/// Lazy grid of fixed-size tiles (like the home shelves, so covers keep their size when the page width changes).
/// Rows in a LazyVStack scroll much lighter than LazyVGrid on macOS, and one hover tracker for the whole grid
/// replaces a costly .onHover on every tile.
struct TileRows<Item, Tile: View>: View {
    let items: [Item]
    var minWidth: CGFloat = 180
    var spacing: CGFloat = 24
    var rowSpacing: CGFloat = 32
    /// Caps the grid to a single row.
    var oneRow = false
    @ViewBuilder let tile: (Item, Bool) -> Tile
    @State private var measured: Int?
    @State private var size = SizeBox()
    @State private var hovered: Int?
    @State private var pointer = PointerWatch()

    private var columns: Int { measured ?? 1 }
    private func columns(for width: CGFloat) -> Int { max(1, Int((width + spacing) / (minWidth + spacing))) }
    private var count: Int { oneRow ? min(items.count, columns) : items.count }

    var body: some View {
        let n = columns
        let count = count
        LazyVStack(alignment: .leading, spacing: rowSpacing) {
            // Rows keyed by row number and tiles by position, so tiles slide when the column count changes.
            ForEach(Array(stride(from: 0, to: count, by: n).enumerated()), id: \.offset) { _, start in
                HStack(alignment: .top, spacing: spacing) {
                    ForEach(start..<min(start + n, count), id: \.self) { i in
                        tile(items[i], hovered == i).frame(width: minWidth)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        // Only the column count is state, so animated width changes don't rebuild the grid every frame.
        .onGeometryChange(for: Int.self) { columns(for: $0.size.width) } action: { new in
            if measured != nil { withAnimation(.snappy) { measured = new } } else { measured = new }
        }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { size.value = $0 }
        .onContinuousHover { phase in
            switch phase {
            case .active(let point):
                let next = self.index(at: point, columns: n, count: count)
                if pointer.moved() {
                    if next != hovered { hovered = next }
                } else if next != hovered, hovered != nil {
                    hovered = nil
                }
            case .ended:
                if hovered != nil { hovered = nil }
            }
        }
    }

    private func index(at point: CGPoint, columns n: Int, count: Int) -> Int? {
        let rows = (count + n - 1) / n
        let size = size.value
        guard rows > 0, size.width > 0 else { return nil }
        let tileWidth = minWidth
        let rowHeight = (size.height - rowSpacing * CGFloat(rows - 1)) / CGFloat(rows)
        let col = Int(point.x / (tileWidth + spacing)), row = Int(point.y / (rowHeight + rowSpacing))
        guard point.x >= 0, point.y >= 0, col < n, row < rows,
              point.x - CGFloat(col) * (tileWidth + spacing) <= tileWidth,
              point.y - CGFloat(row) * (rowHeight + rowSpacing) <= rowHeight else { return nil }
        let i = row * n + col
        return i < count ? i : nil
    }
}

/// Horizontal lazy row of fixed-width tiles with one hover tracker for the row.
struct TileShelf<Item, Tile: View>: View {
    let items: [Item]
    let id: KeyPath<Item, String>
    var width: CGFloat = 180
    var spacing: CGFloat = 24
    @ViewBuilder let tile: (Item, Bool) -> Tile
    @State private var hovered: Int?
    @State private var pointer = PointerWatch()

    var body: some View {
        LazyHStack(alignment: .top, spacing: spacing) {
            ForEach(items.indices, id: \.self) { i in tile(items[i], hovered == i).frame(width: width).id(items[i][keyPath: id]) }
        }
        .scrollTargetLayout()
        .onContinuousHover { phase in
            switch phase {
            case .active(let point):
                var next: Int?
                if point.x >= 0 {
                    let i = Int(point.x / (width + spacing))
                    if i < items.count, point.x - CGFloat(i) * (width + spacing) <= width { next = i }
                }
                if pointer.moved() {
                    if next != hovered { hovered = next }
                } else if next != hovered, hovered != nil {
                    hovered = nil
                }
            case .ended:
                if hovered != nil { hovered = nil }
            }
        }
    }
}

/// Tells real pointer moves from content scrolling under a still pointer, which drops the hover.
/// Holds a size for event handlers without making the view redraw when it changes.
final class SizeBox {
    var value: CGSize = .zero
}

final class PointerWatch {
    private var last = CGPoint(x: -1, y: -1)

    func moved() -> Bool {
        let now = NSEvent.mouseLocation
        defer { last = now }
        return now != last
    }
}

/// Opens pages from tiles without a NavigationLink in each one.
final class Router {
    var open: (Route) -> Void = { _ in }
}

extension EnvironmentValues {
    @Entry var router = Router()
    /// Set under search results: what's opened there goes into the recent searches.
    @Entry var searchHistory: SearchHistory? = nil
}
