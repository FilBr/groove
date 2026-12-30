import GrooveKit
import SwiftUI

struct IOSHomeView: View {
    @Environment(AppModel.self) private var model
    @AppStorage(UIKey.homeSections) private var storedSections: String?
    let client: SubsonicClient

    @State private var newest: [Album] = []
    @State private var recent: [Album] = []
    @State private var frequent: [Album] = []
    @State private var random: [Album] = []
    @State private var discoverPage: DiscoverPage?
    @State private var loading = true

    private var visibleSections: [HomeSection] { HomeSection.visible(storedSections) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                if model.offline {
                    OfflineBanner()
                }
                IOSUpdateBanner()
                if let remoteSong = model.current, model.isRemote, let devName = model.now.remoteDeviceName {
                    RemoteContinueBanner(song: remoteSong, label: (model.now.playing ? "Playing on " : "Paused on ") + devName)
                } else if let elsewhere = model.elsewhere {
                    ElsewhereBanner(elsewhere: elsewhere)
                }

                if model.offline {
                    offlineHomeContent
                } else {
                    onlineHomeContent
                }
            }
            .grooveHorizontalPagePadding()
            .padding(.top, 8)
            .padding(.bottom, 20)
        }
        .groovePageBackground()
        .navigationTitle("Home")
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if !model.offline {
                    Button {
                        model.refreshLibrary(clearImages: true)
                        Task { await load(force: true) }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                }
                Button {
                    if model.offline {
                        model.play(model.core.downloads.allSongs(), shuffle: true)
                    } else {
                        Task {
                            if let songs = try? await client.randomSongs(size: 100), !songs.isEmpty {
                                model.play(songs)
                            }
                        }
                    }
                } label: {
                    Image(systemName: "shuffle")
                }
            }
        }
        .refreshable {
            model.refreshLibrary(clearImages: true)
            await load(force: true)
        }
        .task(id: "\(model.libraryVersion):\(model.offline):\(model.sourceFilterKey)") {
            await load(force: false)
        }
    }

    @ViewBuilder
    private var offlineHomeContent: some View {
        let albums = model.core.downloads.albums()
        let playlists = model.core.downloads.playlists()
        let cached = model.core.downloads.cachedSongs()

        if !albums.isEmpty {
            AlbumShelf(title: "Downloaded Albums", albums: albums, style: .tiles, route: nil)
        }
        if !playlists.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text("Downloaded Playlists").font(.display(22))
                ForEach(playlists, id: \.id) { playlist in
                    NavigationLink(value: IOSRoute.playlist(playlist.id)) {
                        PlaylistRowCard(playlist: playlist)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        if !cached.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("Recently Cached").font(.display(22))
                    Spacer()
                    Button("Shuffle") { model.play(cached, shuffle: true) }
                        .font(.subheadline.weight(.semibold))
                }
                ForEach(Array(cached.prefix(15).enumerated()), id: \.element.id) { idx, song in
                    IOSSongRow(song: song, context: cached, index: idx)
                }
            }
        }
        if albums.isEmpty && playlists.isEmpty && cached.isEmpty {
            ContentUnavailableView(
                "No Offline Music",
                systemImage: "arrow.down.circle",
                description: Text("Download albums or playlists while online to listen without a connection.")
            )
            .padding(.top, 40)
        }
    }

    @ViewBuilder
    private var onlineHomeContent: some View {
        let appearance = Appearance.shared
        ForEach(visibleSections) { section in
            switch section {
            case .featured:
                if let hero = newest.first {
                    FeaturedHeroCard(album: hero, style: appearance.featuredStyle)
                }
            case .newest:
                if !newest.isEmpty {
                    let showFeatured = visibleSections.contains(.featured)
                    let shelfAlbums = showFeatured ? Array(newest.dropFirst()) : newest
                    if !shelfAlbums.isEmpty {
                        AlbumShelf(
                            title: section.title,
                            albums: shelfAlbums,
                            style: appearance.shelfStyle(for: section),
                            route: .shelf(type: "newest", title: section.title)
                        )
                    }
                }
            case .recent:
                if !recent.isEmpty {
                    AlbumShelf(
                        title: section.title,
                        albums: recent,
                        style: appearance.shelfStyle(for: section),
                        route: .shelf(type: "recent", title: section.title)
                    )
                }
            case .made:
                if model.discoverShown, let mixes = discoverPage?.made, !mixes.isEmpty {
                    DiscoverMixShelf(title: section.title, mixes: mixes)
                }
            case .releases:
                if model.discoverShown, let fresh = discoverPage?.fresh, !fresh.isEmpty {
                    DiscoverMixShelf(title: section.title, mixes: fresh)
                }
            case .frequent:
                if !frequent.isEmpty {
                    AlbumShelf(
                        title: section.title,
                        albums: frequent,
                        style: appearance.shelfStyle(for: section),
                        route: .shelf(type: "frequent", title: section.title)
                    )
                }
            case .random:
                if !random.isEmpty {
                    AlbumShelf(
                        title: section.title,
                        albums: random,
                        style: appearance.shelfStyle(for: section),
                        route: .shelf(type: "random", title: section.title)
                    )
                }
            }
        }

        if loading && newest.isEmpty && recent.isEmpty {
            VStack(alignment: .leading, spacing: 16) {
                SkeletonBlock(height: 180, corner: 18)
                SkeletonBlock(width: 160, height: 24)
                HStack(spacing: 14) {
                    SkeletonBlock(width: 140, height: 140, corner: 10)
                    SkeletonBlock(width: 140, height: 140, corner: 10)
                }
            }
            .shimmer()
        }
    }

    private func load(force: Bool) async {
        guard !model.offline else { loading = false; return }
        loading = true
        if model.useUnifiedLibrary {
            let filter = model.sourceFilter
            newest = model.core.libraryAlbums(sortType: "newest", filter: filter, limit: 16, offset: 0)
            recent = model.core.libraryAlbums(sortType: "recent", filter: filter, limit: 16, offset: 0)
            frequent = model.core.libraryAlbums(sortType: "frequent", filter: filter, limit: 16, offset: 0)
            random = model.core.libraryAlbums(sortType: "random", filter: filter, limit: 16, offset: 0)
        } else {
            async let n = try? client.albumList(type: "newest", size: 16, offset: 0)
            async let r = try? client.albumList(type: "recent", size: 16, offset: 0)
            async let f = try? client.albumList(type: "frequent", size: 16, offset: 0)
            async let rnd = try? client.albumList(type: "random", size: 16, offset: 0)
            let (nv, rv, fv, rndv) = await (n, r, f, rnd)
            if let nv { newest = nv }
            if let rv { recent = rv }
            if let fv { frequent = fv }
            if let rndv { random = rndv }
        }
        if model.discoverShown, let ss = model.soulSync {
            discoverPage = try? await ss.discovery.page(refresh: force)
        }
        loading = false
    }
}

private struct OfflineBanner: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "icloud.slash")
                .font(.title3)
                .foregroundStyle(.secondary)
            VStack(alignment: .leading, spacing: 2) {
                Text(model.offlineOnly ? "Offline Mode" : "Offline")
                    .font(.subheadline.weight(.semibold))
                Text("Showing downloaded and cached music.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer()
            if model.offlineOnly {
                Button("Go Online") { model.core.setOfflineOnly(on: false) }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
            }
        }
        .padding(14)
        .glassCard(radius: 16)
    }
}

private struct RemoteContinueBanner: View {
    @Environment(AppModel.self) private var model
    let song: Song
    let label: String

    var body: some View {
        HStack(spacing: 12) {
            CoverView(coverArt: song.coverArt, size: 160, corner: 8, serverId: model.serverId(of: song.id))
                .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 2) {
                Kicker(label, size: 8)
                    .foregroundStyle(model.palette.accentColor)
                Text(song.title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                if let artist = song.artist, !artist.isEmpty {
                    Text(artist)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer()
            Button("Play Here") { model.playHere() }
                .buttonStyle(.borderedProminent)
                .tint(model.palette.accentColor)
                .controlSize(.small)
        }
        .padding(12)
        .glassCard(radius: 18)
    }
}

private struct ElsewhereBanner: View {
    @Environment(AppModel.self) private var model
    let elsewhere: Elsewhere

    var body: some View {
        HStack(spacing: 12) {
            CoverView(coverArt: elsewhere.song.coverArt, size: 160, corner: 8, serverId: model.serverId(of: elsewhere.song.id))
                .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 2) {
                Kicker((elsewhere.playing ? "Playing on " : "Paused on ") + (elsewhere.app ?? "another device"), size: 8)
                    .foregroundStyle(model.palette.accentColor)
                Text(elsewhere.song.title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                if let artist = elsewhere.song.artist, !artist.isEmpty {
                    Text(artist)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer()
            Button("Continue Here") { model.core.continueHere() }
                .buttonStyle(.borderedProminent)
                .tint(model.palette.accentColor)
                .controlSize(.small)
        }
        .padding(12)
        .glassCard(radius: 18)
    }
}

private struct FeaturedHeroCard: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let album: Album
    let style: FeaturedStyle

    private var isCompactWidth: Bool { sizeClass == .compact }

    var body: some View {
        NavigationLink(value: IOSRoute.album(album.id)) {
            Group {
                if style == .poster {
                    VStack(alignment: .leading, spacing: 14) {
                        CoverView(coverArt: album.coverArt, size: 600, corner: 14, serverId: model.serverId(of: album.id))
                            .frame(maxWidth: 320)
                        heroMeta
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    let coverSize: CGFloat = style == .compact ? 76 : (isCompactWidth ? 96 : 112)
                    HStack(spacing: isCompactWidth ? 12 : 16) {
                        CoverView(coverArt: album.coverArt, size: 400, corner: 12, serverId: model.serverId(of: album.id))
                            .frame(width: coverSize, height: coverSize)
                        heroMeta
                        Spacer(minLength: 0)
                    }
                }
            }
            .padding(16)
            .glassCard(radius: 20)
        }
        .buttonStyle(.plain)
    }

    private var heroMeta: some View {
        VStack(alignment: .leading, spacing: 6) {
            Kicker("Just Added")
                .foregroundStyle(model.palette.accentColor)
            Text(album.name)
                .font(.display(style == .compact ? 18 : 22))
                .lineLimit(2)
            if let artist = album.artist {
                Text(artist)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            HStack(spacing: isCompactWidth ? 8 : 10) {
                AccentButton(title: "Play", icon: "play.fill", compact: isCompactWidth) {
                    model.playAlbum(album.id)
                }
                OutlineButton(title: "Shuffle", icon: "shuffle", compact: isCompactWidth) {
                    model.playAlbum(album.id, shuffle: true)
                }
            }
            .padding(.top, 4)
        }
    }
}

struct AlbumShelf: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let title: String
    let albums: [Album]
    let style: ShelfStyle
    let route: IOSRoute?

    private var isRegular: Bool { sizeClass == .regular }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                if let route {
                    NavigationLink(value: route) {
                        HStack(spacing: 6) {
                            Text(title).font(.display(22))
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                } else {
                    Text(title).font(.display(22))
                }
                Spacer()
            }

            switch style {
            case .list:
                if isRegular {
                    let cols = [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]
                    LazyVGrid(columns: cols, spacing: 8) {
                        ForEach(albums.prefix(8), id: \.id) { album in
                            NavigationLink(value: IOSRoute.album(album.id)) {
                                AlbumListCard(album: album)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                } else {
                    LazyVStack(spacing: 6) {
                        ForEach(albums.prefix(6), id: \.id) { album in
                            NavigationLink(value: IOSRoute.album(album.id)) {
                                AlbumListCard(album: album)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            case .quickGrid:
                let cols = Array(repeating: GridItem(.flexible(), spacing: 10), count: isRegular ? 3 : 2)
                LazyVGrid(columns: cols, spacing: 10) {
                    ForEach(albums.prefix(isRegular ? 9 : 6), id: \.id) { album in
                        NavigationLink(value: IOSRoute.album(album.id)) {
                            HStack(spacing: 10) {
                                CoverView(coverArt: album.coverArt, size: 160, corner: 6, serverId: model.serverId(of: album.id))
                                    .frame(width: 48, height: 48)
                                Text(album.name)
                                    .font(.subheadline.weight(.semibold))
                                    .lineLimit(2)
                                Spacer(minLength: 0)
                            }
                            .padding(6)
                            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)
                    }
                }
            case .cards:
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(albums, id: \.id) { album in
                            NavigationLink(value: IOSRoute.album(album.id)) {
                                HStack(spacing: 12) {
                                    CoverView(coverArt: album.coverArt, size: 160, corner: 8, serverId: model.serverId(of: album.id))
                                        .frame(width: 56, height: 56)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(album.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                                        if let artist = album.artist, !artist.isEmpty {
                                            Text(artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        }
                                    }
                                    Spacer(minLength: 0)
                                }
                                .padding(10)
                                .frame(width: 248, alignment: .leading)
                                .glassCard(radius: 14)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            default:
                let tileSize: CGFloat = isRegular ? (style == .compact ? 144 : 176) : (style == .compact ? 128 : 156)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: isRegular ? 18 : 14) {
                        ForEach(albums, id: \.id) { album in
                            NavigationLink(value: IOSRoute.album(album.id)) {
                                AlbumTileCard(album: album, width: tileSize)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }
}

private struct DiscoverMixShelf: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    let title: String
    let mixes: [DiscoverMix]

    var body: some View {
        let tileSize: CGFloat = sizeClass == .regular ? 176 : 156
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.display(22))
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: sizeClass == .regular ? 18 : 14) {
                    ForEach(mixes, id: \.key) { mix in
                        NavigationLink(value: IOSRoute.discoverMix(key: mix.key, name: mix.name)) {
                            VStack(alignment: .leading, spacing: 8) {
                                MixCollageView(mix: mix, corner: 12)
                                    .frame(width: tileSize, height: tileSize)
                                Text(mix.name)
                                    .font(.subheadline.weight(.semibold))
                                    .lineLimit(1)
                                if !mix.blurb.isEmpty {
                                    Text(mix.blurb)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                }
                            }
                            .frame(width: tileSize, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

struct MixCollageView: View {
    let mix: DiscoverMix
    var corner: CGFloat = 12

    private static let flowImage: UIImage? = Bundle.main.url(forResource: "Flow", withExtension: "jpg")
        .flatMap { UIImage(contentsOfFile: $0.path) }

    var body: some View {
        let parsed = mix.covers.compactMap(URL.init(string:))
        Group {
            if mix.generated, let image = Self.flowImage {
                Color.clear
                    .aspectRatio(1, contentMode: .fit)
                    .overlay { Image(uiImage: image).resizable().scaledToFill() }
                    .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
            } else if parsed.count >= 4 {
                Grid(horizontalSpacing: 0, verticalSpacing: 0) {
                    GridRow {
                        CoverView(coverArt: nil, size: 200, corner: 0, url: parsed[0])
                        CoverView(coverArt: nil, size: 200, corner: 0, url: parsed[1])
                    }
                    GridRow {
                        CoverView(coverArt: nil, size: 200, corner: 0, url: parsed[2])
                        CoverView(coverArt: nil, size: 200, corner: 0, url: parsed[3])
                    }
                }
                .aspectRatio(1, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: corner))
            } else if let first = parsed.first {
                CoverView(coverArt: nil, size: 360, corner: corner, url: first)
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: corner).fill(.white.opacity(0.08))
                    Image(systemName: "sparkles").font(.title).foregroundStyle(.tertiary)
                }
                .aspectRatio(1, contentMode: .fit)
            }
        }
    }
}

struct AlbumTileCard: View {
    @Environment(AppModel.self) private var model
    let album: Album
    var width: CGFloat? = nil
    var subtitleOverride: String? = nil

    var body: some View {
        let subtitle = subtitleOverride ?? album.artist
        VStack(alignment: .leading, spacing: 6) {
            CoverView(coverArt: album.coverArt, size: 360, corner: 10, serverId: model.serverId(of: album.id))
                .frame(width: width, height: width)
            Text(album.name)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(width: width, alignment: .leading)
        .contextMenu {
            Button("Play", systemImage: "play.fill") { model.playAlbum(album.id) }
            Button("Shuffle", systemImage: "shuffle") { model.playAlbum(album.id, shuffle: true) }
            Button("Play Next", systemImage: "text.insert") { model.playAlbumNext(album.id) }
            Button("Add to Queue", systemImage: "text.append") { model.addAlbumToQueue(album.id) }
            Divider()
            IOSShareMenu(target: IOSShareTarget(album))
        }
    }
}

struct AlbumListCard: View {
    @Environment(AppModel.self) private var model
    let album: Album

    var body: some View {
        let meta = [
            album.artist,
            album.year.flatMap { $0.int32Value > 0 ? "\($0.int32Value)" : nil },
        ].compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: " · ")
        HStack(spacing: 12) {
            CoverView(coverArt: album.coverArt, size: 160, corner: 8, serverId: model.serverId(of: album.id))
                .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 2) {
                Text(album.name).font(.body.weight(.medium)).lineLimit(1)
                if !meta.isEmpty {
                    Text(meta).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            Spacer()
            if album.songCount > 0 {
                Text("\(album.songCount) song" + (album.songCount == 1 ? "" : "s"))
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}

struct PlaylistRowCard: View {
    @Environment(AppModel.self) private var model
    let playlist: Playlist

    var body: some View {
        HStack(spacing: 12) {
            CoverView(coverArt: playlist.coverArt, size: 160, corner: 8, serverId: model.serverId(of: playlist.id))
                .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 2) {
                Text(playlist.name).font(.body.weight(.medium)).lineLimit(1)
                Text("\(playlist.songCount) songs").font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}

struct IOSShelfAllView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let client: SubsonicClient
    let type: String
    let title: String
    @State private var albums: [Album] = []

    var body: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 14), count: sizeClass == .regular ? 4 : 2)
        ScrollView {
            LazyVGrid(columns: columns, spacing: 18) {
                ForEach(albums, id: \.id) { album in
                    NavigationLink(value: IOSRoute.album(album.id)) {
                        AlbumTileCard(album: album)
                    }
                    .buttonStyle(.plain)
                }
            }
            .grooveHorizontalPagePadding()
            .padding(.bottom, 20)
        }
        .groovePageBackground()
        .navigationTitle(title)
        .task {
            if model.useUnifiedLibrary {
                albums = model.core.libraryAlbums(sortType: type, filter: model.sourceFilter, limit: 60, offset: 0)
            } else {
                albums = (try? await client.albumList(type: type, size: 60, offset: 0)) ?? []
            }
        }
    }
}

private struct IOSUpdateBanner: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let avail = model.updateState as? UpdateState.Available, !avail.dismissed,
           let url = URL(string: avail.update.htmlUrl) {
            HStack(spacing: 12) {
                Image(systemName: "arrow.down.circle.fill")
                    .font(.title3)
                    .foregroundStyle(model.palette.accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Groove \(avail.update.version) is available")
                        .font(.subheadline.weight(.semibold))
                    Text("Download the latest release on GitHub.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Link("Download", destination: url)
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(model.palette.accentColor, in: Capsule())
                    .foregroundStyle(.black)
                Button { model.dismissUpdate(avail.update.version) } label: {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(14)
            .glassCard(radius: 18)
        }
    }
}
