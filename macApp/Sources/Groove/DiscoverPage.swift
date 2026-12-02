import GrooveCore
import SwiftUI

// MARK: - Page

/// SoulSync's recommendations: mixes, new releases and artists, with missing music ready to request.
struct DiscoverView: View {
    @Environment(AppModel.self) private var model
    @State private var refresh = 0

    var body: some View {
        if let soulSync = model.soulSync, model.discoverEnabled {
            Loading(id: "discover|\(soulSync.settings.url)|\(refresh)", load: { try await soulSync.discovery.page(refresh: refresh > 0) }) { page in
                ScrollView {
                    VStack(alignment: .leading, spacing: 44) {
                        PageHeader(kicker: "From SoulSync", title: "Discover") {
                            Button { refresh += 1 } label: {
                                Image(systemName: "arrow.clockwise")
                                    .font(.system(size: 12, weight: .semibold))
                                    .frame(width: 30, height: 30)
                                    .background(Circle().fill(.white.opacity(0.1)))
                                    .overlay(Circle().strokeBorder(.white.opacity(0.15)))
                                    .contentShape(Circle())
                            }
                            .buttonStyle(.plain)
                            .help("Reload recommendations")
                        }
                        .padding(.horizontal, Metrics.pagePadding)
                        DiscoverSections(page: page)
                    }
                    .padding(.vertical, 32)
                }
                .task { await model.followSoulSync() }
            }
        } else {
            ContentUnavailableView("Discover Isn't Available", systemImage: "sparkles",
                                   description: Text(model.offline ? "Recommendations come back when you're online."
                                                     : "Add your SoulSync instance in Settings to get recommendations."))
        }
    }
}

private struct DiscoverSections: View {
    let page: DiscoverPage

    var body: some View {
        if page.isEmpty {
            ContentUnavailableView("Nothing Yet", systemImage: "sparkles",
                                   description: Text("SoulSync hasn't built any recommendations yet. Open its Discover page to get it started."))
        }
        if !page.made.isEmpty { MixShelf(title: "Made for you", mixes: page.made) }
        if !page.releases.isEmpty { RemoteAlbumShelf(title: "New releases", albums: page.releases) }
        if !page.fresh.isEmpty { MixShelf(title: "New for you", mixes: page.fresh) }
        if !page.artists.isEmpty { DiscoverArtistShelf(title: "Artists for you", artists: page.artists) }
        if !page.groups.isEmpty { BecauseShelf(groups: page.groups) }
        if !page.picks.isEmpty { MixShelf(title: "Picks", mixes: page.picks) }
        if !page.played.isEmpty { DiscoverArtistShelf(title: "Based on what you play", artists: page.played) }
        if let season = page.season {
            RemoteAlbumShelf(title: [season.icon, season.name].filter { !$0.isEmpty }.joined(separator: " "), note: season.description_, albums: season.albums)
        }
        if !page.listenBrainz.isEmpty { MixShelf(title: "ListenBrainz", mixes: page.listenBrainz) }
        if !page.editorial.isEmpty { EditorialShelf(playlists: page.editorial) }
    }
}

/// Home's slice of Discover: SoulSync's own mixes and new releases.
struct HomeDiscoverShelves: View {
    @Environment(AppModel.self) private var model
    @State private var page: DiscoverPage?

    var body: some View {
        VStack(alignment: .leading, spacing: 44) {
            if model.discoverEnabled, let page {
                if !page.made.isEmpty { MixShelf(title: "Made for you", mixes: page.made, route: .discover) }
                if !page.releases.isEmpty { RemoteAlbumShelf(title: "New releases", albums: page.releases, route: .discover) }
            }
        }
        .task(id: "\(model.soulSync?.settings.url ?? "")|\(model.discoverEnabled)") {
            guard model.discoverEnabled, let soulSync = model.soulSync,
                  let found = try? await soulSync.discovery.page(refresh: false) else { return }
            withAnimation(.easeOut(duration: 0.25)) { page = found }
        }
    }
}

// MARK: - Shelves

private struct ShelfFrame<Content: View>: View {
    let title: String
    var note: String? = nil
    var route: Route? = nil
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 4) {
                SectionHeader(title: title, route: route) { EmptyView() }
                if let note, !note.isEmpty { Text(note).font(.system(size: 12)).foregroundStyle(.secondary) }
            }
            .padding(.horizontal, Metrics.pagePadding)
            ScrollView(.horizontal) {
                content()
                    .padding(.horizontal, Metrics.pagePadding)
                    .padding(.vertical, 6)
            }
            .scrollIndicators(.never)
        }
    }
}

struct MixShelf: View {
    let title: String
    let mixes: [DiscoverMix]
    var route: Route? = nil

    var body: some View {
        ShelfFrame(title: title, route: route) {
            TileShelf(items: mixes, id: \.key) { MixTile(mix: $0, hovered: $1) }
        }
    }
}

private struct RemoteAlbumShelf: View {
    let title: String
    var note: String? = nil
    let albums: [RemoteAlbum]
    var route: Route? = nil

    var body: some View {
        ShelfFrame(title: title, note: note, route: route) {
            TileShelf(items: albums, id: \.id) { album, hover in
                RemoteAlbumTile(album: album, subtitle: [album.artist, album.typeLabel].filter { !$0.isEmpty }.joined(separator: " · "), hovered: hover)
            }
        }
    }
}

private struct DiscoverArtistShelf: View {
    let title: String
    let artists: [DiscoverArtist]

    var body: some View {
        ShelfFrame(title: title) {
            TileShelf(items: artists, id: \.id, width: 160) { artist, hover in
                RemoteArtistTile(artist: artist.asRemote(), hovered: hover, note: artist.reason)
            }
        }
    }
}

private struct EditorialShelf: View {
    let playlists: [DiscoverPlaylist]

    var body: some View {
        ShelfFrame(title: "Editorial playlists", note: playlists.first.map { _ in "From Deezer" }) {
            TileShelf(items: playlists, id: \.id) { EditorialTile(playlist: $0, hovered: $1) }
        }
    }
}

private struct BecauseShelf: View {
    let groups: [DiscoverGroup]

    var body: some View {
        VStack(alignment: .leading, spacing: 44) {
            ForEach(groups, id: \.artist) { group in
                VStack(alignment: .leading, spacing: 16) {
                    HStack(spacing: 14) {
                        CoverView(coverArt: group.coverArt, size: 120, corner: 999,
                                  url: group.coverArt == nil ? group.imageUrl.flatMap(URL.init(string:)) : nil)
                            .frame(width: 46)
                        VStack(alignment: .leading, spacing: 2) {
                            Kicker(text: "Because you listen to", size: 9).foregroundStyle(.secondary)
                            Text(group.artist).font(.display(28))
                        }
                        Spacer()
                        if !group.reason.isEmpty { Text(group.reason).font(.system(size: 12)).foregroundStyle(.secondary) }
                    }
                    DiscoverTrackList(tracks: group.tracks, key: "because|\(group.artist)")
                        .padding(10)
                        .glassCard()
                }
            }
        }
        .padding(.horizontal, Metrics.pagePadding)
    }
}

// MARK: - Tiles

/// Up to four covers in a square, like a playlist's.
struct Collage: View {
    let urls: [String]
    var corner: CGFloat = 10

    static let flow = "groove:flow"
    private static let flowImage = Bundle.main.url(forResource: "Flow", withExtension: "jpg").flatMap(NSImage.init(contentsOf:))

    var body: some View {
        let parsed = urls.compactMap(URL.init(string:))
        Group {
            if urls == [Self.flow], let image = Self.flowImage {
                Image(nsImage: image).resizable().scaledToFill()
                    .aspectRatio(1, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: corner))
            } else if parsed.count >= 4 {
                Grid(horizontalSpacing: 0, verticalSpacing: 0) {
                    GridRow { cell(parsed[0]); cell(parsed[1]) }
                    GridRow { cell(parsed[2]); cell(parsed[3]) }
                }
                .aspectRatio(1, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: corner))
            } else if let first = parsed.first {
                CoverView(coverArt: nil, size: 400, corner: corner, url: first)
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: corner).fill(.white.opacity(0.08))
                    Image(systemName: "sparkles").font(.title).foregroundStyle(.tertiary)
                }
                .aspectRatio(1, contentMode: .fit)
            }
        }
    }

    private func cell(_ url: URL) -> some View { CoverView(coverArt: nil, size: 200, corner: 0, url: url) }
}

extension DiscoverMix {
    /// Mixes SoulSync builds on opening (Flow) get their own artwork.
    var artwork: [String] { generated ? [Collage.flow] : covers }
}

private struct MixTile: View {
    @Environment(\.router) private var router
    let mix: DiscoverMix
    var hovered = false

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Collage(urls: mix.artwork)
                .background { if hovered { TileShadow(corner: 10, y: 5) } }
                .scaleEffect(hovered ? 1.02 : 1)
                .padding(.bottom, 7)
            Text(mix.name).font(.display(15, weight: .semibold))
            Text(tileLine(mix.blurb)).font(.system(size: 12)).foregroundStyle(.secondary)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { router.open(.discoverMix(key: mix.key, name: mix.name)) }
        .animation(.easeOut(duration: 0.18), value: hovered)
    }
}

private struct EditorialTile: View {
    @Environment(\.router) private var router
    let playlist: DiscoverPlaylist
    var hovered = false

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            CoverView(coverArt: nil, size: 400, corner: 10, url: playlist.imageUrl.flatMap(URL.init(string:)))
                .background { if hovered { TileShadow(corner: 10, y: 5) } }
                .scaleEffect(hovered ? 1.02 : 1)
                .padding(.bottom, 7)
            Text(playlist.title).font(.display(15, weight: .semibold))
            Text(tileLine([playlist.creator, playlist.trackCount > 0 ? "\(playlist.trackCount) songs" : ""].filter { !$0.isEmpty }.joined(separator: " · ")))
                .font(.system(size: 12)).foregroundStyle(.secondary)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { router.open(.discoverPlaylist(playlist)) }
        .animation(.easeOut(duration: 0.18), value: hovered)
    }
}

// MARK: - Songs

/// SoulSync's songs: owned ones play from the library, missing ones can be requested.
struct DiscoverTrackList: View {
    @Environment(AppModel.self) private var model
    let tracks: [DiscoverTrack]
    let key: String
    @State private var matches: [String: Song] = [:]

    var body: some View {
        LazyVStack(spacing: 0) {
            ForEach(Array(tracks.enumerated()), id: \.element.id) { i, track in
                if i > 0 { Rectangle().fill(.white.opacity(0.06)).frame(height: 1).padding(.horizontal, 10) }
                DiscoverTrackRow(track: track, song: matches[track.id]) { play(from: track) }
            }
        }
        .task(id: "\(key)|\(tracks.count)|\(model.libraryVersion)") { await match() }
    }

    private func match() async {
        guard let found = try? await model.core.libraryMatches(tracks: tracks) else { return }
        matches = found
    }

    private func play(from track: DiscoverTrack) {
        let songs = tracks.compactMap { matches[$0.id] }
        guard let song = matches[track.id], let index = songs.firstIndex(of: song) else { return }
        model.playTrack(songs, at: index)
    }
}

private struct DiscoverTrackRow: View {
    @Environment(AppModel.self) private var model
    let track: DiscoverTrack
    let song: Song?
    let play: () -> Void
    @State private var hover = false

    var body: some View {
        let isCurrent = song != nil && model.current?.id == song?.id
        HStack(spacing: 16) {
            ZStack {
                CoverView(coverArt: song?.coverArt ?? track.coverArt, size: 120, corner: 6,
                          url: song?.coverArt == nil && track.coverArt == nil ? track.imageUrl.flatMap(URL.init(string:)) : nil)
                if hover, song != nil {
                    RoundedRectangle(cornerRadius: 6).fill(.black.opacity(0.45))
                    Image(systemName: "play.fill").font(.system(size: 13, weight: .bold))
                }
            }
            .frame(width: 40, height: 40)
            .onTapGesture { if song != nil { play() } }
            VStack(alignment: .leading, spacing: 2) {
                Text(track.title)
                    .font(.system(size: 14, weight: isCurrent ? .semibold : .regular))
                    .foregroundStyle(isCurrent ? AnyShapeStyle(.tint) : AnyShapeStyle(.primary))
                Text([track.artist, track.album].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.system(size: 12)).foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .opacity(track.owned && song == nil ? 0.6 : 1)
            Spacer(minLength: 12)
            TrackRequestControl(track: track.asRemote(), owned: track.owned, wanted: track.wanted) {
                model.request(discover: [track])
            }
            Text(formatTime(track.durationMs))
                .font(.system(size: 12).monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(width: 44, alignment: .trailing)
        }
        .padding(.horizontal, 10)
        .frame(height: 56)
        .background(RoundedRectangle(cornerRadius: 10).fill(hover ? Color.white.opacity(0.06) : .clear))
        .contentShape(Rectangle())
        .onHover { hover = $0 }
        .simultaneousGesture(TapGesture(count: 2).onEnded { if song != nil { play() } })
        .help(track.owned && song == nil ? "SoulSync has this song, but it wasn't found in Navidrome" : "")
        .contextMenu {
            if let song {
                Button("Play", action: play)
                Button("Play Next") { model.playNext([song]) }
                Button("Add to Queue") { model.addToQueue([song]) }
                AddToPlaylistMenu(songs: [song])
                GoToMenu(song: song)
                ShareMenu(item: ShareItem(song))
            } else {
                OpenInYouTubeMusic(item: ShareItem(title: track.title, artist: track.artist))
                ShareMenu(item: ShareItem(title: track.title, artist: track.artist))
            }
        }
    }
}

// MARK: - Mix and playlist pages

struct DiscoverMixView: View {
    @Environment(AppModel.self) private var model
    let key: String
    let name: String

    var body: some View {
        if let soulSync = model.soulSync {
            Loading(id: "mix|\(key)", load: { try await soulSync.discovery.mix(key: key) }) { detail in
                DiscoverSongsPage(key: key, kicker: detail.mix.section == "listenbrainz" ? "ListenBrainz" : "Mix",
                                  title: detail.mix.name, blurb: detail.mix.blurb, covers: detail.mix.artwork, tracks: detail.tracks)
            }
        } else {
            ContentUnavailableView("SoulSync Isn't Set Up", systemImage: "sparkles")
        }
    }
}

struct DiscoverPlaylistView: View {
    @Environment(AppModel.self) private var model
    let playlist: DiscoverPlaylist

    var body: some View {
        if let soulSync = model.soulSync {
            Loading(id: "playlist|\(playlist.id)", load: { try await soulSync.discovery.playlist(playlist: playlist) }) { detail in
                DiscoverSongsPage(key: "deezer|\(playlist.id)", kicker: ["Playlist", playlist.creator].filter { !$0.isEmpty }.joined(separator: " · "),
                                  title: detail.playlist.title, blurb: detail.description_,
                                  covers: [detail.playlist.imageUrl].compactMap { $0 }, tracks: detail.tracks)
            }
        } else {
            ContentUnavailableView("SoulSync Isn't Set Up", systemImage: "sparkles")
        }
    }
}

private struct DiscoverSongsPage: View {
    @Environment(AppModel.self) private var model
    let key: String
    let kicker: String
    let title: String
    let blurb: String
    let covers: [String]
    let tracks: [DiscoverTrack]
    @State private var matches: [String: Song] = [:]
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        let songs = tracks.compactMap { matches[$0.id] }
        let open = tracks.filter { !$0.owned && !$0.wanted && [.missing, .failed].contains(model.status($0.asRemote())?.state ?? .missing) }
        let owned = tracks.filter(\.owned).count
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack(alignment: .bottom, spacing: 36) {
                    Collage(urls: covers, corner: 14)
                        .frame(width: 270)
                        .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
                    VStack(alignment: .leading, spacing: 0) {
                        Kicker(text: kicker).foregroundStyle(p.accentColor)
                        Text(title)
                            .font(.display(48, weight: .black))
                            .lineLimit(3)
                            .minimumScaleFactor(0.6)
                            .padding(.top, 10)
                        TitleRule().padding(.top, 14)
                        if !blurb.isEmpty {
                            Text(blurb).font(.system(size: 15)).foregroundStyle(.secondary).lineLimit(3).padding(.top, 14)
                        }
                        Text(meta(owned: owned)).font(.system(size: 13)).foregroundStyle(.secondary).padding(.top, 6)
                        HStack(spacing: 10) {
                            if !songs.isEmpty {
                                AccentButton(title: "Play", icon: "play.fill", palette: p) { model.play(songs) }
                                OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(songs, shuffle: true) }
                            }
                            if model.requesting.contains(key) {
                                ProgressView().controlSize(.small).frame(height: 38)
                            } else if !open.isEmpty {
                                OutlineButton(title: open.count == 1 ? "Request 1 missing" : "Request \(open.count) missing", icon: "plus") {
                                    model.request(discover: open, key: key)
                                }
                            }
                        }
                        .padding(.top, 22)
                    }
                    .padding(.bottom, 4)
                    Spacer(minLength: 0)
                }
                .padding(.top, 30)
                .padding(.bottom, 12)
                if tracks.isEmpty {
                    Text("This one's empty right now.").font(.system(size: 13)).foregroundStyle(.secondary)
                } else {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(tracks.enumerated()), id: \.element.id) { i, track in
                            if i > 0 { Rectangle().fill(.white.opacity(0.06)).frame(height: 1).padding(.horizontal, 10) }
                            DiscoverTrackRow(track: track, song: matches[track.id]) {
                                if let song = matches[track.id], let index = songs.firstIndex(of: song) { model.playTrack(songs, at: index) }
                            }
                        }
                    }
                    .padding(10)
                    .glassCard()
                }
            }
            .padding(.horizontal, Metrics.pagePadding)
            .padding(.bottom, Metrics.pagePadding)
        }
        .tint(p.accentColor)
        .pagePalette(palette)
        .task(id: key) {
            guard let url = covers.first.flatMap(URL.init(string:)) else { return }
            let found = await ImageLoader.shared.palette(url, headers: model.soulSync?.discovery.imageHeaders(url: url.absoluteString) ?? [:])
            withAnimation(.easeInOut(duration: 0.4)) { palette = found }
        }
        .task(id: "\(key)|\(model.libraryVersion)") {
            if let found = try? await model.core.libraryMatches(tracks: tracks) { matches = found }
        }
        .task { await model.followSoulSync() }
    }

    private func meta(owned: Int) -> String {
        let minutes = tracks.reduce(Int64(0)) { $0 + $1.durationMs } / 60_000
        var parts = ["\(tracks.count) songs"]
        if minutes > 0 { parts.append("\(minutes) min") }
        parts.append(owned == tracks.count ? "all in your library" : "\(owned) in your library")
        return parts.joined(separator: " · ")
    }
}
