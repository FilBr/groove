import GrooveKit
import SwiftUI

// MARK: - Status

/// A track's place in SoulSync's pipeline as a short label.
private struct StatusLabel {
    let text: String
    let icon: String
    var progress: Double? = nil

    static let wishlisted = StatusLabel(text: "Wishlisted", icon: "bookmark.fill")

    init(text: String, icon: String) {
        self.text = text
        self.icon = icon
    }

    init?(_ status: TrackAcquire?) {
        guard let status else { return nil }
        switch status.state {
        case .wishlisted: (text, icon) = ("Wishlisted", "bookmark.fill")
        case .searching: (text, icon) = ("Searching", "magnifyingglass")
        case .downloading: (text, icon, progress) = ("\(status.progress)%", "arrow.down", Double(status.progress) / 100)
        case .importing: (text, icon) = ("Importing", "gearshape")
        case .downloaded: (text, icon) = ("Awaiting scan", "checkmark")
        default: return nil
        }
    }

    init?(_ status: AlbumAcquire?) {
        guard let status, !status.isEmpty else { return nil }
        if status.active > 0 {
            (text, icon, progress) = (status.progress > 0 ? "Downloading \(status.progress)%" : "Searching",
                                      "arrow.down", Double(status.progress) / 100)
        } else if status.wishlisted > 0 {
            (text, icon) = ("Wishlisted", "bookmark.fill")
        } else {
            (text, icon) = ("Downloaded", "checkmark")
        }
    }
}

private struct StatusBadge: View {
    let label: StatusLabel

    var body: some View {
        HStack(spacing: 5) {
            if let progress = label.progress, progress > 0 {
                ProgressRing(progress: progress).frame(width: 11, height: 11)
            } else {
                Image(systemName: label.icon).font(.system(size: 9, weight: .bold))
            }
            Text(label.text).font(.system(size: 11, weight: .semibold)).monospacedDigit()
        }
        .padding(.horizontal, 9)
        .frame(height: 22)
        .background(Capsule().fill(.black.opacity(0.55)))
        .background(Capsule().fill(.ultraThinMaterial))
        .overlay(Capsule().strokeBorder(.white.opacity(0.15)))
    }
}

private struct ProgressRing: View {
    let progress: Double

    var body: some View {
        ZStack {
            Circle().stroke(.white.opacity(0.25), lineWidth: 2)
            Circle().trim(from: 0, to: progress).stroke(.white, style: StrokeStyle(lineWidth: 2, lineCap: .round))
                .rotationEffect(.degrees(-90))
        }
        .animation(.easeOut(duration: 0.4), value: progress)
    }
}

/// Request button or pipeline status for one track.
struct TrackRequestControl: View {
    @Environment(AppModel.self) private var model
    let track: RemoteTrack
    var album: RemoteAlbum? = nil
    var owned = false
    /// SoulSync already has it on the wishlist, before the wishlist snapshot catches up.
    var wanted = false
    var onRequest: (() -> Void)? = nil

    var body: some View {
        let status = model.status(track)
        Group {
            if owned {
                Label("In library", systemImage: "checkmark.circle.fill")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.secondary)
            } else if model.requesting.contains(track.id) || model.requesting.contains(status?.wishlistId ?? "-") {
                ProgressView().controlSize(.small)
            } else if let label = StatusLabel(status) {
                StatusBadge(label: label)
                    .contextMenu {
                        if let status, status.wishlistId != nil {
                            Button("Remove from \(model.discoverQueue)") { model.unwish(status, title: track.title) }
                        }
                    }
                    .help(status?.detail ?? label.text)
            } else if wanted {
                StatusBadge(label: .wishlisted)
            } else {
                Button(action: request) {
                    Label(status?.state == .failed ? "Retry" : "Request", systemImage: "plus")
                        .font(.system(size: 11, weight: .bold))
                        .padding(.horizontal, 10)
                        .frame(height: 24)
                        .background(Capsule().fill(.white.opacity(0.12)))
                        .overlay(Capsule().strokeBorder(.white.opacity(0.2)))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .help(status?.detail ?? "Add this track to the \(model.discoverName) \(model.discoverQueue)")
            }
        }
        .frame(width: 118, alignment: .trailing)
    }

    private func request() {
        if let onRequest { return onRequest() }
        if let album { model.request(album, tracks: [track.id]) } else { model.request(track) }
    }
}

/// Small pill for section-level actions.
struct PillButton: View {
    let title: String
    var icon: String? = nil
    var filled = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let icon { Image(systemName: icon).font(.system(size: 11, weight: .bold)) }
                Text(title).font(.system(size: 13, weight: .semibold))
            }
            .foregroundStyle(filled ? Color.black : Color.white)
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(Capsule().fill(filled ? Color.white : Color.white.opacity(0.1)))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

struct ToastView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let text = model.toast {
            Text(text)
                .font(.system(size: 13, weight: .medium))
                .padding(.horizontal, 18)
                .frame(height: 38)
                .glassCard(radius: 19)
                .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }
}

// MARK: - Tiles

struct RemoteAlbumTile: View {
    @Environment(AppModel.self) private var model
    let album: RemoteAlbum
    var subtitle: String? = nil
    var selecting = false
    var selected = false
    var toggle: () -> Void = {}
    /// Passed in by grids that track the pointer once for all tiles; nil tracks it per tile.
    var hovered: Bool? = nil
    @Environment(\.router) private var router
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        let label = StatusLabel(model.status(album))
        let busy = model.requesting.contains(album.id)
        VStack(alignment: .leading, spacing: 0) {
            ZStack {
                link {
                    CoverView(coverArt: nil, corner: 10, url: album.imageUrl.flatMap(URL.init(string:)))
                        .saturation(selecting && !selected ? 0.4 : 1)
                        .opacity(selecting && !selected ? 0.65 : 1)
                        .background { if hover { TileShadow(corner: 10, y: 5) } }
                        .scaleEffect(hover ? 1.02 : 1)
                }
                VStack {
                    HStack {
                        if let label { StatusBadge(label: label) }
                        Spacer()
                        if selecting {
                            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(.white, selected ? Color.accentColor : .clear)
                                .shadow(color: .black.opacity(0.5), radius: 4)
                                .allowsHitTesting(false)
                        }
                    }
                    Spacer()
                    HStack {
                        Spacer()
                        if busy {
                            ProgressView().controlSize(.small)
                                .frame(width: 40, height: 40)
                                .background(Circle().fill(.ultraThinMaterial))
                        } else if hover, !selecting, label == nil {
                            Button { model.request(album) } label: {
                                Image(systemName: "plus")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(.black)
                                    .frame(width: 40, height: 40)
                                    .background(Circle().fill(.white))
                                    .shadow(color: .black.opacity(0.35), radius: 6, y: 2)
                                    .contentShape(Circle())
                            }
                            .buttonStyle(.plain)
                            .help("Request this \(album.typeLabel.lowercased()) via \(model.discoverName)")
                            .transition(.opacity.combined(with: .scale(scale: 0.8)))
                        }
                    }
                }
                .padding(10)
            }
            link {
                VStack(alignment: .leading, spacing: 3) {
                    Text(album.title).font(.display(15, weight: .semibold)).foregroundStyle(.primary)
                    Text(subtitle ?? album.artist).font(.system(size: 12)).foregroundStyle(.secondary)
                }
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .padding(.top, 10)
        }
        .animation(.easeOut(duration: 0.18), value: hover)
        .animation(.easeOut(duration: 0.18), value: selected)
        .modifier(OwnHover(enabled: hovered == nil, hover: $ownHover))
        .contextMenu {
            Button("Request \(album.typeLabel)") { model.request(album) }
            if label != nil { Button("Remove from \(model.discoverQueue)") { model.unwish(album) } }
            Divider()
            OpenInYouTubeMusic(item: ShareItem(title: album.title, artist: album.artist, album: true))
            ShareMenu(item: ShareItem(title: album.title, artist: album.artist, album: true))
        }
    }

    @ViewBuilder private func link<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        if selecting {
            Button(action: toggle) { content() }.buttonStyle(.plain)
        } else {
            content().contentShape(Rectangle()).onTapGesture { router.open(.remoteAlbum(album)) }
        }
    }
}

struct RemoteArtistTile: View {
    let artist: RemoteArtist
    var hovered: Bool? = nil
    var note: String? = nil
    @Environment(\.router) private var router
    @State private var ownHover = false

    var body: some View {
        let hover = hovered ?? ownHover
        VStack(spacing: 10) {
            CoverView(coverArt: nil, corner: 999, url: artist.imageUrl.flatMap(URL.init(string:)))
                .background { if hover { TileShadow(corner: 999, y: 2) } }
                .scaleEffect(hover ? 1.03 : 1)
            Text(artist.name).font(.display(15, weight: .semibold)).lineLimit(1)
            if let note, !note.isEmpty {
                Text(note).font(.system(size: 11)).foregroundStyle(.secondary).lineLimit(2).multilineTextAlignment(.center)
            } else {
                Kicker(text: "Not in library", size: 8).foregroundStyle(.secondary)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture { router.open(.remoteArtist(artist)) }
        .animation(.easeOut(duration: 0.18), value: hover)
        .modifier(OwnHover(enabled: hovered == nil, hover: $ownHover))
    }
}

/// Per-view hover tracking, only for tiles used outside a grid that tracks the pointer itself.
struct OwnHover: ViewModifier {
    let enabled: Bool
    @Binding var hover: Bool

    func body(content: Content) -> some View {
        if enabled { content.onHover { hover = $0 } } else { content }
    }
}

// MARK: - Track rows

struct RemoteTrackList: View {
    let tracks: [RemoteTrack]
    var album: RemoteAlbum? = nil
    var artwork = false
    var albumArtist: String? = nil
    var owned: Set<String> = []

    var body: some View {
        let discs = artwork ? nil : discNumbers(tracks.map { Int($0.disc) })
        LazyVStack(spacing: 0) {
            ForEach(Array(tracks.enumerated()), id: \.element.id) { i, track in
                if let discs, i == 0 || discs[i - 1] != discs[i] {
                    DiscHeader(disc: discs[i], title: nil, first: i == 0)
                } else if i > 0 {
                    Rectangle().fill(.white.opacity(0.06)).frame(height: 1).padding(.horizontal, 10)
                }
                RemoteTrackRow(track: track, index: i, album: album, artwork: artwork, albumArtist: albumArtist,
                               owned: owned.contains(track.id))
            }
        }
    }
}

private struct RemoteTrackRow: View {
    let track: RemoteTrack
    let index: Int
    let album: RemoteAlbum?
    let artwork: Bool
    let albumArtist: String?
    let owned: Bool
    @State private var hover = false

    var body: some View {
        HStack(spacing: 16) {
            Group {
                if artwork {
                    CoverView(coverArt: nil, size: 120, corner: 6, url: track.imageUrl.flatMap(URL.init(string:)))
                } else {
                    Text(String(format: "%02d", track.number > 0 ? Int(track.number) : index + 1))
                        .font(.display(17, weight: .regular).monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            .frame(width: artwork ? 40 : 30, height: 40)
            VStack(alignment: .leading, spacing: 2) {
                Text(track.title).font(.system(size: 14))
                if let subtitle { Text(subtitle).font(.system(size: 12)).foregroundStyle(.secondary) }
            }
            .lineLimit(1)
            .opacity(owned ? 0.6 : 1)
            Spacer(minLength: 12)
            TrackRequestControl(track: track, album: album, owned: owned)
            Text(formatTime(track.durationMs))
                .font(.system(size: 12).monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(width: 44, alignment: .trailing)
        }
        .padding(.horizontal, 10)
        .frame(height: artwork ? 56 : 46)
        .background(RoundedRectangle(cornerRadius: 10).fill(hover ? Color.white.opacity(0.06) : .clear))
        .contentShape(Rectangle())
        .onHover { hover = $0 }
        .contextMenu {
            let item = ShareItem(title: track.title, artist: track.artist)
            if !owned { OpenInYouTubeMusic(item: item) }
            ShareMenu(item: item)
        }
    }

    private var subtitle: String? {
        if artwork { return [track.artist, track.albumTitle].filter { !$0.isEmpty }.joined(separator: " · ") }
        return albumArtist.map { Names.shared.sameArtist(a: track.artist, b: $0) } == true ? nil : track.artist
    }
}

// MARK: - Discography

private enum RemoteKind: String, CaseIterable {
    case all = "All", albums = "Albums", eps = "EPs", singles = "Singles", compilations = "Compilations"

    init(_ album: RemoteAlbum) {
        switch album.albumType {
        case "ep": self = .eps
        case "single": self = .singles
        case "compilation": self = .compilations
        default: self = .albums
        }
    }
}

/// A grid of remote releases with type filters and multi-select requesting.
struct RemoteDiscography: View {
    @Environment(AppModel.self) private var model
    let title: String
    var note: String? = nil
    let albums: [RemoteAlbum]
    @State private var filter: RemoteKind?
    @State private var selecting = false
    @State private var selection: Set<String> = []

    private var kinds: [RemoteKind] {
        let present = Set(albums.map(RemoteKind.init))
        return present.count > 1 ? RemoteKind.allCases.filter { $0 == .all || present.contains($0) } : []
    }

    private var current: RemoteKind {
        filter ?? (albums.contains { RemoteKind($0) == .albums } && kinds.count > 2 ? .albums : .all)
    }

    var body: some View {
        let shown = albums.filter { current == .all || RemoteKind($0) == current }
        VStack(alignment: .leading, spacing: 18) {
            SectionHeader(title: title) { actions(shown) }
            HStack(spacing: 8) {
                ForEach(kinds, id: \.self) { kind in
                    FilterChip(title: kind.rawValue, selected: current == kind) {
                        withAnimation(.snappy(duration: 0.25)) { filter = kind }
                    }
                }
                if let note {
                    Text(note).font(.system(size: 12)).foregroundStyle(.secondary).padding(.leading, kinds.isEmpty ? 0 : 6)
                }
            }
            TileRows(items: shown) { album, hover in
                RemoteAlbumTile(
                    album: album,
                    subtitle: [album.year.isEmpty ? nil : album.year, album.typeLabel].compactMap { $0 }.joined(separator: " · "),
                    selecting: selecting,
                    selected: selection.contains(album.id),
                    toggle: { toggle(album) },
                    hovered: hover
                )
            }
        }
    }

    @ViewBuilder private func actions(_ shown: [RemoteAlbum]) -> some View {
        if model.soulSync != nil, !model.offline {
            HStack(spacing: 8) {
                if selecting {
                    let all = Set(shown.map(\.id))
                    PillButton(title: all.isSubset(of: selection) ? "Select None" : "Select All") {
                        selection = all.isSubset(of: selection) ? selection.subtracting(all) : selection.union(all)
                    }
                    PillButton(title: "Cancel") { withAnimation(.snappy(duration: 0.25)) { endSelection() } }
                    PillButton(title: selection.isEmpty ? "Request" : "Request \(selection.count)", icon: "plus", filled: !selection.isEmpty) {
                        model.request(albums: albums.filter { selection.contains($0.id) })
                        withAnimation(.snappy(duration: 0.25)) { endSelection() }
                    }
                    .disabled(selection.isEmpty)
                } else {
                    PillButton(title: "Select", icon: "checkmark.circle") { withAnimation(.snappy(duration: 0.25)) { selecting = true } }
                }
            }
        }
    }

    private func toggle(_ album: RemoteAlbum) {
        if selection.contains(album.id) { selection.remove(album.id) } else { selection.insert(album.id) }
    }

    private func endSelection() {
        selecting = false
        selection = []
    }
}

/// Releases by a library artist that SoulSync knows about but the library doesn't have.
struct MissingReleases: View {
    @Environment(AppModel.self) private var model
    let artistName: String
    let owned: [Album]
    let songs: [Song]?
    @State private var albums: [RemoteAlbum]?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(width: 0, height: 0)
            if model.discoverEnabled, let albums, let songs {
                let missing = albums.filter { !Names.shared.owns(album: $0, albums: owned, songs: songs) }
                if !missing.isEmpty {
                    RemoteDiscography(title: "Not in your library", note: "From \(model.discoverName)", albums: missing)
                        .transition(.opacity)
                }
            }
        }
        .task(id: "\(artistName)|\(model.soulSync?.baseUrl ?? "")|\(model.showMissing)") {
            guard model.discoverEnabled, let soulSync = model.soulSync else { return }
            guard let artist = try? await soulSync.findArtist(name: artistName),
                  let found = try? await soulSync.discography(artistId: artist.id, artistName: artist.name) else { return }
            withAnimation(.easeOut(duration: 0.25)) { albums = found }
        }
        .task(id: model.soulSync?.baseUrl) { await model.followSoulSync() }
    }
}

/// Tracks of a library album that the library is missing.
struct MissingTracks: View {
    @Environment(AppModel.self) private var model
    let album: AlbumDetail
    @State private var remote: RemoteAlbumDetail?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(width: 0, height: 0)
            if model.discoverEnabled, let remote {
                let missing = Names.shared.missing(detail: remote, songs: album.song)
                if !missing.isEmpty {
                    VStack(alignment: .leading, spacing: 16) {
                        SectionHeader(title: "Missing from this album") {
                            let open = missing.filter { model.status($0)?.state ?? .missing == .missing || model.status($0)?.state == .failed }
                            if model.requesting.contains(remote.album.id) {
                                ProgressView().controlSize(.small)
                            } else if !open.isEmpty {
                                PillButton(title: open.count == 1 ? "Request 1 track" : "Request \(open.count) tracks", icon: "plus", filled: true) {
                                    model.request(remote.album, tracks: open.map(\.id))
                                }
                            }
                        }
                        Text("\(remote.album.title) has \(remote.tracks.count) tracks on \(remote.album.source.capitalized); \(missing.count) aren't in your library.")
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                        RemoteTrackList(tracks: missing, album: remote.album, albumArtist: album.artist)
                            .padding(10)
                            .glassCard()
                    }
                    .transition(.opacity)
                }
            }
        }
        .task(id: "\(album.id)|\(model.soulSync?.baseUrl ?? "")|\(model.showMissing)") {
            guard model.discoverEnabled, let soulSync = model.soulSync, let artist = album.artist else { return }
            guard let found = try? await soulSync.search(query: "\(artist) \(album.name)") else { return }
            let candidates = found.albums.filter { Names.shared.sameArtist(a: $0.artist, b: artist) }
            guard let match = candidates.first(where: { $0.title.lowercased() == album.name.lowercased() })
                    ?? candidates.first(where: { Names.shared.same(a: $0.title, b: album.name) }),
                  let detail = try? await soulSync.album(album: match) else { return }
            withAnimation(.easeOut(duration: 0.25)) { remote = detail }
        }
        .task(id: model.soulSync?.baseUrl) { await model.followSoulSync() }
    }
}

// MARK: - Search

/// SoulSync search results that aren't in the library.
struct RemoteSearchResults: View {
    @Environment(AppModel.self) private var model
    let query: String
    let library: SearchResult
    let columns: (CGFloat) -> Int
    @State private var result: RemoteSearch?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(width: 0, height: 0)
            if model.discoverEnabled, let result {
                let artists = result.artists.filter { a in !library.artist.contains { Names.shared.sameArtist(a: $0.name, b: a.name) } }
                let albums = result.albums.filter { !Names.shared.owns(album: $0, albums: library.album, songs: []) }
                let tracks = result.tracks.filter { t in
                    !library.song.contains { Names.shared.sameTrack(title: $0.title, artist: $0.artist, otherTitle: t.title, otherArtist: t.artist) }
                }
                if !artists.isEmpty || !albums.isEmpty || !tracks.isEmpty {
                    VStack(alignment: .leading, spacing: 28) {
                        HStack(alignment: .firstTextBaseline, spacing: 12) {
                            Text("Not in your library").font(.display(30))
                            Kicker(text: "From \(model.discoverName)", size: 9).foregroundStyle(.secondary)
                        }
                        .padding(.top, 8)
                        if !tracks.isEmpty {
                            VStack(alignment: .leading, spacing: 14) {
                                Text("Songs").font(.display(22))
                                RemoteTrackList(tracks: Array(tracks.prefix(5)), artwork: true).padding(6).glassCard()
                            }
                        }
                        if !artists.isEmpty { tiles("Artists", min: 150, items: artists) { RemoteArtistTile(artist: $0, hovered: $1) } }
                        if !albums.isEmpty {
                            tiles("Albums", min: 170, items: albums) { album, hover in
                                RemoteAlbumTile(album: album, subtitle: [album.artist, album.typeLabel].joined(separator: " · "), hovered: hover)
                            }
                        }
                    }
                    .transition(.opacity)
                }
            }
        }
        .task(id: query) {
            result = nil
            guard model.discoverEnabled, let soulSync = model.soulSync else { return }
            try? await Task.sleep(for: .milliseconds(450))
            guard !Task.isCancelled, let found = try? await soulSync.search(query: query), !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.25)) { result = found }
            await model.refreshSoulSync()
        }
    }

    private func tiles<T: AnyObject, Tile: View>(_ title: String, min: CGFloat, items: [T], @ViewBuilder tile: @escaping (T, Bool) -> Tile) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title).font(.display(22))
            TileRows(items: items, minWidth: min, rowSpacing: 24, oneRow: true, tile: tile)
        }
    }
}

// MARK: - Pages

private struct NeedsSoulSync: View {
    var body: some View {
        ContentUnavailableView("Discovery Isn't Set Up", systemImage: "arrow.down.circle",
                               description: Text("Add an Aurral or SoulSync instance in Settings to browse music outside your library."))
    }
}

/// An artist that isn't in the library: their whole discography, ready to request.
struct RemoteArtistView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let artist: RemoteArtist

    var body: some View {
        if let soulSync = model.soulSync {
            Loading(id: artist.id, load: { try await soulSync.discography(artistId: artist.id, artistName: artist.name) }) { albums in
                RemoteArtistPage(artist: artist, albums: albums)
            }
        } else {
            NeedsSoulSync()
        }
    }
}

private struct RemoteArtistPage: View {
    @Environment(AppModel.self) private var model
    let artist: RemoteArtist
    let albums: [RemoteAlbum]
    @State private var palette: Palette?
    @State private var confirm = false

    private var fullAlbums: [RemoteAlbum] { albums.filter { $0.albumType == "album" } }

    var body: some View {
        let p = palette ?? .fallback
        ScrollView {
            VStack(alignment: .leading, spacing: 44) {
                HStack(alignment: .center, spacing: 40) {
                    ZStack {
                        Circle().fill(p.accentColor.opacity(0.35)).blur(radius: 50).frame(width: 300, height: 300)
                        CoverView(coverArt: nil, size: 600, corner: 999, url: imageURL)
                            .frame(width: 230)
                            .overlay(Circle().strokeBorder(.white.opacity(0.12), lineWidth: 1))
                            .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
                    }
                    .frame(width: 250, height: 250)
                    VStack(alignment: .leading, spacing: 0) {
                        Kicker(text: "Artist · Not in your library").foregroundStyle(p.accentColor)
                        Text(artist.name)
                            .font(.display(64, weight: .black))
                            .lineLimit(2)
                            .minimumScaleFactor(0.5)
                            .padding(.top, 10)
                        TitleRule().padding(.top, 14)
                        Text(stats).font(.system(size: 13)).foregroundStyle(.secondary).padding(.top, 14)
                        HStack(spacing: 10) {
                            if !fullAlbums.isEmpty {
                                AccentButton(title: fullAlbums.count == 1 ? "Request album" : "Request all \(fullAlbums.count) albums",
                                             icon: "plus", palette: p) { confirm = true }
                            }
                        }
                        .padding(.top, 22)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 30)
                RemoteDiscography(title: "Discography", albums: albums)
            }
            .padding(.horizontal, Metrics.pagePadding)
            .padding(.bottom, Metrics.pagePadding)
        }
        .tint(p.accentColor)
        .pagePalette(palette)
        .task(id: artist.id) {
            guard let imageURL else { return }
            let found = await ImageLoader.shared.palette(imageURL, headers: model.soulSync?.discovery.imageHeaders(url: imageURL.absoluteString) ?? [:])
            withAnimation(.easeInOut(duration: 0.4)) { palette = found }
        }
        .task { await model.followSoulSync() }
        .confirmationDialog("Request \(fullAlbums.count) albums by \(artist.name)?", isPresented: $confirm) {
            Button("Request \(fullAlbums.count) Albums") { model.request(albums: fullAlbums) }
        } message: {
            Text("Every track on these albums goes to the \(model.discoverName) \(model.discoverQueue). EPs and singles aren't included; select them separately.")
        }
    }

    private var imageURL: URL? { artist.imageUrl.flatMap(URL.init(string:)) }

    private var stats: String {
        var parts: [String] = []
        let counts = [("album", "albums"), ("ep", "EPs"), ("single", "singles")].compactMap { type, plural -> String? in
            let n = albums.filter { $0.albumType == type }.count
            return n == 0 ? nil : n == 1 ? "1 \(type == "ep" ? "EP" : type)" : "\(n) \(plural)"
        }
        parts += counts
        let years = albums.compactMap { Int($0.year) }
        if let lo = years.min(), let hi = years.max() { parts.append(lo == hi ? "\(lo)" : "\(lo)–\(hi)") }
        if !artist.source.isEmpty { parts.append("via \(artist.source.capitalized)") }
        return parts.joined(separator: " · ")
    }
}

/// An album from SoulSync, with tracks the library already has marked.
struct RemoteAlbumView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let album: RemoteAlbum

    var body: some View {
        if let soulSync = model.soulSync {
            Loading(id: album.id, load: { try await soulSync.album(album: album) }) { detail in
                RemoteAlbumPage(client: client, detail: detail)
            }
        } else {
            NeedsSoulSync()
        }
    }
}

private struct RemoteAlbumPage: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let detail: RemoteAlbumDetail
    @State private var owned: Set<String> = []
    @State private var libraryAlbum: String?
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        let album = detail.album
        let open = detail.tracks.filter { !owned.contains($0.id) && [.missing, .failed].contains(model.status($0)?.state ?? .missing) }
        let wished = detail.tracks.contains { model.status($0)?.wishlistId != nil }
        let place = owned.isEmpty ? "Not in your library" : owned.count == detail.tracks.count ? "In your library" : "Partly in your library"
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack(alignment: .bottom, spacing: 36) {
                    CoverView(coverArt: nil, size: 600, corner: 14, url: imageURL)
                        .frame(width: 270)
                        .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
                    VStack(alignment: .leading, spacing: 0) {
                        Kicker(text: [album.typeLabel, album.year.isEmpty ? nil : album.year, place]
                            .compactMap { $0 }.joined(separator: " · "))
                            .foregroundStyle(p.accentColor)
                        Text(album.title)
                            .font(.display(48, weight: .black))
                            .lineLimit(3)
                            .minimumScaleFactor(0.6)
                            .padding(.top, 10)
                        TitleRule().padding(.top, 14)
                        Text(album.artist).font(.system(size: 18, weight: .semibold)).padding(.top, 14)
                        Text(meta).font(.system(size: 13)).foregroundStyle(.secondary).padding(.top, 6)
                        HStack(spacing: 10) {
                            if model.requesting.contains(album.id) {
                                ProgressView().controlSize(.small).frame(height: 38)
                            } else if !open.isEmpty {
                                AccentButton(title: open.count == detail.tracks.count ? "Request \(album.typeLabel)" : "Request \(open.count) missing",
                                             icon: "plus", palette: p) {
                                    model.request(album, tracks: open.count == detail.tracks.count ? [] : open.map(\.id))
                                }
                            }
                            if let libraryAlbum {
                                NavigationLink(value: Route.album(libraryAlbum)) {
                                    Label("OPEN IN LIBRARY", systemImage: "music.note.list")
                                        .font(.kicker(11))
                                        .tracking(1.2)
                                        .padding(.horizontal, 20)
                                        .frame(height: 38)
                                        .foregroundStyle(.white)
                                        .background(Capsule().fill(.white.opacity(0.1)))
                                        .overlay(Capsule().strokeBorder(.white.opacity(0.2)))
                                        .contentShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                            if wished {
                                OutlineButton(title: "Remove from \(model.discoverQueue)", icon: "bookmark.slash") { model.unwish(album) }
                            }
                            if let label = StatusLabel(model.status(album)) { StatusBadge(label: label) }
                        }
                        .padding(.top, 22)
                    }
                    .padding(.bottom, 4)
                    Spacer(minLength: 0)
                }
                .padding(.top, 30)
                .padding(.bottom, 12)
                RemoteTrackList(tracks: detail.tracks, album: album, albumArtist: album.artist, owned: owned)
                    .padding(10)
                    .glassCard()
            }
            .padding(.horizontal, Metrics.pagePadding)
            .padding(.bottom, Metrics.pagePadding)
        }
        .tint(p.accentColor)
        .pagePalette(palette)
        .task(id: album.id) {
            guard let imageURL else { return }
            let found = await ImageLoader.shared.palette(imageURL, headers: model.soulSync?.discovery.imageHeaders(url: imageURL.absoluteString) ?? [:])
            withAnimation(.easeInOut(duration: 0.4)) { palette = found }
        }
        .task(id: "\(album.id)|\(model.libraryVersion)") {
            guard let result = try? await client.search(query: album.title) else { return }
            let songs = result.song.filter { Names.shared.same(a: $0.album, b: album.title) && Names.shared.sameArtist(a: $0.artist, b: album.artist) }
            let matched = detail.tracks.compactMap { Names.shared.librarySong(track: $0, songs: songs) }
            withAnimation(.easeOut(duration: 0.25)) {
                owned = Set(detail.tracks.filter { Names.shared.librarySong(track: $0, songs: songs) != nil }.map(\.id))
                libraryAlbum = matched.first?.albumId
            }
        }
        .task { await model.followSoulSync() }
    }

    private var imageURL: URL? { detail.album.imageUrl.flatMap(URL.init(string:)) }

    private var meta: String {
        let total = detail.tracks.reduce(Int64(0)) { $0 + $1.durationMs } / 60_000
        var parts = ["\(detail.tracks.count) tracks", "\(total) min"]
        if !owned.isEmpty { parts.append("\(owned.count) in your library") }
        if !detail.album.source.isEmpty { parts.append("via \(detail.album.source.capitalized)") }
        return parts.joined(separator: " · ")
    }
}
