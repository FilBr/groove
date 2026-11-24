import NaviCore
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
    @Binding var palette: Palette?

    func body(content: Content) -> some View {
        content.task(id: coverArt) {
            guard let url = model.coverURL(coverArt, size: 300) else { return }
            let p = await ImageLoader.shared.palette(url, headers: model.imageHeaders)
            withAnimation(.easeInOut(duration: 0.4)) { palette = p }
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

    func coverPalette(_ coverArt: String?, into palette: Binding<Palette?>) -> some View {
        modifier(CoverPalette(coverArt: coverArt, palette: palette))
    }
}

struct AlbumTile: View {
    @Environment(AppModel.self) private var model
    let album: Album
    var subtitle: String? = nil
    @State private var hover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .bottomTrailing) {
                NavigationLink(value: Route.album(album.id)) {
                    CoverView(coverArt: album.coverArt, size: 400, corner: 10)
                        .shadow(color: .black.opacity(hover ? 0.4 : 0), radius: 10, y: 5)
                        .scaleEffect(hover ? 1.02 : 1)
                }
                .buttonStyle(.plain)
                if hover {
                    HoverPlayButton { model.playAlbum(album.id) }
                        .padding(10)
                        .transition(.opacity.combined(with: .scale(scale: 0.8)))
                }
            }
            NavigationLink(value: Route.album(album.id)) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(album.name).font(.display(15, weight: .semibold)).foregroundStyle(.primary)
                    Text(subtitle ?? album.artist ?? "").font(.system(size: 12)).foregroundStyle(.secondary)
                }
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.top, 10)
        }
        .animation(.easeOut(duration: 0.18), value: hover)
        .onHover { hover = $0 }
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
    let artist: Artist
    @State private var hover = false

    var body: some View {
        NavigationLink(value: Route.artist(artist.id)) {
            VStack(spacing: 10) {
                CoverView(coverArt: artist.coverArt, size: 300, corner: 999)
                    .shadow(color: .black.opacity(hover ? 0.4 : 0), radius: 10, y: 2)
                    .scaleEffect(hover ? 1.03 : 1)
                Text(artist.name).font(.display(15, weight: .semibold)).lineLimit(1)
                if artist.albumCount > 0 {
                    Kicker(text: "\(artist.albumCount) album" + (artist.albumCount == 1 ? "" : "s"), size: 8)
                        .foregroundStyle(.secondary)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeOut(duration: 0.18), value: hover)
        .onHover { hover = $0 }
    }
}

struct HomeView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @State private var featured: Album?
    private let shelves = [("newest", "Recently Added"), ("recent", "Recently Played"), ("frequent", "Most Played"), ("random", "Discover")]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 44) {
                PageHeader(kicker: Date.now.formatted(.dateTime.weekday(.wide).day().month(.wide)), title: greeting) {
                    HStack(spacing: 10) {
                        Button(action: model.refreshLibrary) {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 12, weight: .semibold))
                                .frame(width: 30, height: 30)
                                .background(Circle().fill(.white.opacity(0.1)))
                                .overlay(Circle().strokeBorder(.white.opacity(0.15)))
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .help("Refresh library (⌘R)")
                        AccentButton(title: "Shuffle all", icon: "shuffle") {
                            Task { if let songs = try? await client.randomSongs(size: 100) { model.play(songs) } }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)

                if model.now.remote != nil, let song = model.current {
                    ContinueCard(song: song, device: model.now.remoteDeviceName ?? "another device", playing: model.now.playing)
                        .padding(.horizontal, Metrics.pagePadding)
                }

                Group {
                    if let featured { FeaturedAlbum(album: featured) } else { FeaturedSkeleton() }
                }
                .padding(.horizontal, Metrics.pagePadding)

                ForEach(shelves, id: \.0) { shelf in
                    AlbumShelf(client: client, type: shelf.0, title: shelf.1)
                }
            }
            .padding(.vertical, 32)
        }
        .task(id: model.libraryVersion) {
            if featured == nil { featured = client.cachedAlbumList(type: "newest", size: 1, offset: 0)?.first }
            if let fresh = try? await client.albumList(type: "newest", size: 1, offset: 0).first, fresh != featured {
                withAnimation(.easeOut(duration: 0.25)) { featured = fresh }
            }
        }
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
        HStack(alignment: .center, spacing: 24) {
            RoundedRectangle(cornerRadius: 10).fill(.white.opacity(0.08)).frame(width: 112, height: 112)
            VStack(alignment: .leading, spacing: 0) {
                SkeletonBlock(width: 80, height: 9)
                SkeletonBlock(width: 260, height: 28, corner: 6).padding(.top, 12)
                SkeletonBlock(width: 160, height: 12).padding(.top, 10)
            }
            Spacer(minLength: 0)
            Capsule().fill(.white.opacity(0.08)).frame(width: 100, height: 38)
        }
        .shimmer()
        .padding(18)
        .glassCard(radius: 22)
    }
}

/// Hero card for the newest album, tinted with its own cover colours.
/// Another device is playing: what it plays, with a button to continue on this Mac.
private struct ContinueCard: View {
    @Environment(AppModel.self) private var model
    let song: Song
    let device: String
    let playing: Bool
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        HStack(spacing: 18) {
            CoverView(coverArt: song.coverArt, size: 160, corner: 8)
                .frame(width: 60)
            VStack(alignment: .leading, spacing: 4) {
                Kicker(text: playing ? "Playing on \(device)" : "Paused on \(device)").foregroundStyle(p.accentColor)
                Text(song.title).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                Text(song.artist ?? "").font(.system(size: 13)).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 12)
            AccentButton(title: "Play on this Mac", icon: "laptopcomputer", palette: p) {
                if let me = model.devices.first(where: { $0.id == model.deviceId }) { model.playOn(me) }
            }
        }
        .padding(14)
        .background(LinearGradient(colors: [p.accentColor.opacity(0.22), .clear], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 22))
        .glassCard()
        .coverPalette(song.coverArt, into: $palette)
    }
}

private struct FeaturedAlbum: View {
    @Environment(AppModel.self) private var model
    let album: Album
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        HStack(alignment: .center, spacing: 24) {
            NavigationLink(value: Route.album(album.id)) {
                CoverView(coverArt: album.coverArt, size: 300, corner: 10)
                    .frame(width: 112)
                    .shadow(color: .black.opacity(0.45), radius: 12, y: 6)
            }
            .buttonStyle(.plain)
            NavigationLink(value: Route.album(album.id)) {
                VStack(alignment: .leading, spacing: 0) {
                    Kicker(text: "Just added").foregroundStyle(p.accentColor)
                    Text(album.name)
                        .font(.display(30, weight: .black))
                        .lineLimit(1)
                        .padding(.top, 8)
                    Text([album.artist, album.year.map { "\($0)" }].compactMap { $0 }.joined(separator: " · "))
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .padding(.top, 6)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer(minLength: 12)
            HStack(spacing: 10) {
                AccentButton(title: "Play", icon: "play.fill", palette: p) { model.playAlbum(album.id) }
            }
        }
        .padding(18)
        .background(alignment: .leading) {
            LinearGradient(colors: [p.accentColor.opacity(0.25), .clear], startPoint: .leading, endPoint: .trailing)
                .clipShape(RoundedRectangle(cornerRadius: 22))
                .allowsHitTesting(false)
        }
        .glassCard(radius: 22)
        .coverPalette(album.coverArt, into: $palette)
    }
}

private struct AlbumShelf: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let type: String
    let title: String
    @State private var albums: [Album]?
    @State private var position = ScrollPosition(idType: String.self)

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            SectionHeader(title: title, route: .shelf(type: type, title: title)) {
                HStack(spacing: 6) {
                    ShelfArrow(icon: "chevron.left") { page(-1) }
                    ShelfArrow(icon: "chevron.right") { page(1) }
                }
            }
            .padding(.horizontal, Metrics.pagePadding)

            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 24) {
                    if let albums {
                        ForEach(albums, id: \.id) { AlbumTile(album: $0).frame(width: 180) }
                    } else {
                        ForEach(0..<8, id: \.self) { _ in AlbumTileSkeleton().frame(width: 180) }
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, Metrics.pagePadding)
                .padding(.vertical, 6)
            }
            .scrollIndicators(.never)
            .scrollPosition($position)
            .scrollTargetBehavior(.viewAligned)
            .scrollDisabled(albums == nil)
        }
        .task(id: "\(type)|\(model.libraryVersion)") { await load() }
    }

    private func load() async {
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

    private func page(_ direction: Int) {
        guard let albums, !albums.isEmpty else { return }
        let current = position.viewID(type: String.self).flatMap { id in albums.firstIndex { $0.id == id } } ?? 0
        let target = min(max(current + direction * 4, 0), albums.count - 1)
        withAnimation(.smooth) { position.scrollTo(id: albums[target].id, anchor: .leading) }
    }
}

private struct ShelfArrow: View {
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
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                PageHeader(kicker: kicker, title: title)
                LazyVGrid(columns: albumGrid, spacing: 32) {
                    ForEach(albums, id: \.id) { album in
                        AlbumTile(album: album).onAppear { if album.id == prefetchId { loadMore() } }
                    }
                }
            }
            .padding(Metrics.pagePadding)
        }
        .task(id: model.libraryVersion) {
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

struct ArtistsView: View {
    let client: SubsonicClient

    var body: some View {
        Loading(id: "artists", cached: { client.cachedArtists() }, load: { try await client.artists() }) { artists in
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    PageHeader(kicker: "Library · \(artists.count) artists", title: "Artists")
                        LazyVGrid(columns: artistGrid, spacing: 32) {
                        ForEach(artists, id: \.id) { ArtistTile(artist: $0) }
                    }
                }
                .padding(Metrics.pagePadding)
            }
        }
    }
}

struct PlaylistsView: View {
    let client: SubsonicClient

    var body: some View {
        Loading(id: "playlists", cached: { client.cachedPlaylists() }, load: { try await client.playlists() }) { playlists in
            if playlists.isEmpty {
                ContentUnavailableView("No Playlists", systemImage: "music.note.list")
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 28) {
                        PageHeader(kicker: "Library", title: "Playlists")
                        LazyVGrid(columns: albumGrid, spacing: 32) {
                            ForEach(playlists, id: \.id) { PlaylistTile(playlist: $0) }
                        }
                    }
                    .padding(Metrics.pagePadding)
                }
            }
        }
    }
}

struct PlaylistTile: View {
    let playlist: Playlist
    @State private var hover = false

    var body: some View {
        NavigationLink(value: Route.playlist(playlist.id)) {
            VStack(alignment: .leading, spacing: 3) {
                CoverView(coverArt: playlist.coverArt, size: 400, corner: 10)
                    .shadow(color: .black.opacity(hover ? 0.4 : 0), radius: 10, y: 5)
                    .scaleEffect(hover ? 1.02 : 1)
                    .padding(.bottom, 7)
                Text(playlist.name).font(.display(15, weight: .semibold)).foregroundStyle(.primary)
                Text("\(playlist.songCount) songs").font(.system(size: 12)).foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeOut(duration: 0.18), value: hover)
        .onHover { hover = $0 }
    }
}
