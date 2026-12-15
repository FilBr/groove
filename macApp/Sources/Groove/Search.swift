import GrooveKit
import SwiftUI

private enum SearchFilter: String, CaseIterable {
    case all = "All", songs = "Songs", artists = "Artists", albums = "Albums", playlists = "Playlists"
}

/// Spotify-style results: filter chips, a top result beside the best songs, then one row per category.
struct SearchView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let query: String
    let playlists: [Playlist]
    @State private var result: SearchResult?
    @State private var searched = ""
    @State private var filter: SearchFilter = .all
    @State private var width: CGFloat = 900

    private var trimmed: String { query.trimmingCharacters(in: .whitespaces) }
    private var matchingPlaylists: [Playlist] {
        if model.offline {
            return model.core.downloads.playlists().filter { $0.name.localizedCaseInsensitiveContains(trimmed) }
        }
        if model.useUnifiedLibrary {
            _ = (model.libraryRevision, model.sourceFilterKey)
            return model.core.librarySearchPlaylists(query: trimmed, filter: model.sourceFilter, limit: 50)
        }
        return playlists.filter { $0.name.localizedCaseInsensitiveContains(trimmed) }
    }

    var body: some View {
        let unified = model.useUnifiedLibrary
        let taskKey = "\(trimmed)|\(model.libraryVersion)|\(model.offline)|\(unified ? "\(model.libraryRevision)|\(model.sourceFilterKey)" : "live")"
        ScrollView {
            VStack(alignment: .leading, spacing: 36) {
                VStack(alignment: .leading, spacing: 10) {
                    chips
                    if !model.offline { SourceFilterRow() }
                }
                if let result { results(result) } else { SearchSkeleton(columns: columns(min: 170)) }
            }
            .padding(.horizontal, Metrics.pagePadding)
            .padding(.top, 16)
            .padding(.bottom, Metrics.pagePadding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 - 2 * Metrics.pagePadding }
        }
        .debugBottom()
        .environment(\.searchHistory, model.core.searchHistory)
        .task(id: taskKey) {
            let q = trimmed
            if q != searched { try? await Task.sleep(for: .milliseconds(250)) }
            guard !Task.isCancelled, !q.isEmpty else { return }
            // Offline, search what's downloaded instead.
            if model.offline {
                result = SearchRanking.shared.rank(query: q, result: model.core.downloads.search(query: q))
                searched = q
                return
            }
            if unified {
                result = SearchRanking.shared.rank(query: q, result: model.core.librarySearch(query: q, filter: model.sourceFilter, limit: 50))
                searched = q
                return
            }
            if let fresh = try? await client.search(query: q), !Task.isCancelled {
                let ranked = SearchRanking.shared.rank(query: q, result: fresh)
                withAnimation(.easeOut(duration: 0.2)) { result = ranked }
                searched = q
            }
        }
    }

    private var chips: some View {
        HStack(spacing: 8) {
            ForEach(SearchFilter.allCases, id: \.self) { f in
                FilterChip(title: f.rawValue, selected: filter == f) { withAnimation(.snappy(duration: 0.25)) { filter = f } }
            }
        }
    }

    @ViewBuilder private func results(_ r: SearchResult) -> some View {
        let lists = matchingPlaylists
        if r.artist.isEmpty && r.album.isEmpty && r.song.isEmpty && lists.isEmpty {
            if model.offline {
                ContentUnavailableView("No Results", systemImage: "icloud.slash",
                                       description: Text("Nothing in your downloads matches “\(trimmed)”.")).padding(.top, 60)
            } else if model.discoverShown {
                Text("Nothing in your library matches “\(trimmed)”").font(.system(size: 14)).foregroundStyle(.secondary)
                RemoteSearchResults(query: trimmed, library: r, columns: { columns(min: $0) })
            } else {
                ContentUnavailableView.search(text: trimmed).padding(.top, 60)
            }
        } else {
            switch filter {
            case .all: overview(r, lists)
            case .songs: section(r.song.isEmpty) { TrackList(songs: r.song, style: .withArtwork).padding(10).glassCard() }
            case .artists: section(r.artist.isEmpty) {
                TileRows(items: r.artist, minWidth: 150) { ArtistTile(artist: $0, hovered: $1) }
            }
            case .albums: section(r.album.isEmpty) {
                TileRows(items: r.album) { AlbumTile(album: $0, hovered: $1) }
            }
            case .playlists: section(lists.isEmpty) {
                TileRows(items: lists) { PlaylistTile(playlist: $0, hovered: $1) }
            }
            }
        }
    }

    @ViewBuilder private func overview(_ r: SearchResult, _ lists: [Playlist]) -> some View {
        let top = TopResult.pick(for: trimmed, in: r)
        if top != nil || !r.song.isEmpty {
            HStack(alignment: .top, spacing: 24) {
                if let top {
                    VStack(alignment: .leading, spacing: 14) {
                        SearchHeading(title: "Top result")
                        TopResultCard(top: top, play: { play(top) })
                            .frame(height: 236)
                            .simultaneousGesture(TapGesture().onEnded { top.record(in: model.core.searchHistory) })
                    }
                    .frame(width: r.song.isEmpty ? nil : min(420, width * 0.42))
                }
                if !r.song.isEmpty {
                    VStack(alignment: .leading, spacing: 14) {
                        SearchHeading(title: "Songs", showAll: r.song.count > 4 ? { filter = .songs } : nil)
                        TrackList(songs: Array(r.song.prefix(4)), style: .withArtwork, details: false)
                            .padding(6)
                            .frame(minHeight: 236, alignment: .top)
                            .glassCard()
                    }
                }
            }
        }
        let order = SearchRanking.shared.sectionOrder(query: trimmed, result: r)
        ForEach(order, id: \.self) { kind in
            if kind == .artists && !r.artist.isEmpty {
                row("Artists", items: r.artist, min: 150, filter: .artists) { ArtistTile(artist: $0, hovered: $1) }
            } else if kind == .albums && !r.album.isEmpty {
                row("Albums", items: r.album, min: 170, filter: .albums) { AlbumTile(album: $0, hovered: $1) }
            }
        }
        if !lists.isEmpty {
            row("Playlists", items: lists, min: 170, filter: .playlists) { PlaylistTile(playlist: $0, hovered: $1) }
        }
        RemoteSearchResults(query: trimmed, library: r, columns: { columns(min: $0) })
    }

    /// A single row of tiles sized to the window, with "Show all" when more are hidden.
    private func row<T, Tile: View>(_ title: String, items: [T], min: CGFloat, filter target: SearchFilter, @ViewBuilder tile: @escaping (T, Bool) -> Tile) -> some View {
        let count = columns(min: min)
        return VStack(alignment: .leading, spacing: 14) {
            SearchHeading(title: title, showAll: items.count > count ? { withAnimation(.snappy(duration: 0.25)) { filter = target } } : nil)
            TileRows(items: items, minWidth: min, rowSpacing: 24, oneRow: true, tile: tile)
        }
    }

    private func columns(min: CGFloat) -> Int { max(1, Int((width + 24) / (min + 24))) }

    @ViewBuilder private func section<Content: View>(_ empty: Bool, @ViewBuilder content: () -> Content) -> some View {
        if empty {
            Text("No \(filter.rawValue.lowercased()) match “\(trimmed)”")
                .font(.system(size: 14))
                .foregroundStyle(.secondary)
                .padding(.top, 20)
        } else {
            content()
        }
    }

    private func play(_ top: TopResult) {
        switch top {
        case .song(let song): model.playSingleSong(song)
        case .album(let album): model.playAlbum(album.id)
        case .artist(let artist):
            Task {
                var detail = model.core.cachedUnifiedArtist(idOrKey: artist.id)
                if detail == nil { detail = try? await client.artist(id: artist.id) }
                guard let detail else { return }
                var songs: [Song] = []
                for album in detail.album {
                    if let a = try? await model.core.loadAlbum(id: album.id) { songs += a.song }
                }
                model.play(songs)
            }
        }
    }
}

extension Artist: @retroactive Identifiable {}
extension Album: @retroactive Identifiable {}
extension Playlist: @retroactive Identifiable {}

private enum TopResult {
    case artist(Artist), album(Album), song(Song)

    /// Prefers whichever first hit matches the query best; artists win ties, then albums.
    static func pick(for query: String, in r: SearchResult) -> TopResult? {
        let q = query.lowercased()
        func score(_ name: String) -> Int {
            let s = name.lowercased()
            return s == q ? 3 : s.hasPrefix(q) ? 2 : s.contains(q) ? 1 : 0
        }
        var best: (TopResult, Int)?
        let candidates: [(TopResult, Int)] = [
            r.artist.first.map { (.artist($0), score($0.name)) },
            r.album.first.map { (.album($0), score($0.name)) },
            r.song.first.map { (.song($0), score($0.title)) },
        ].compactMap { $0 }
        for c in candidates where best == nil || c.1 > best!.1 { best = c }
        return best?.0
    }

    var title: String {
        switch self {
        case .artist(let a): a.name
        case .album(let a): a.name
        case .song(let s): s.title
        }
    }

    var kind: String {
        switch self {
        case .artist: "Artist"
        case .album: "Album"
        case .song: "Song"
        }
    }

    var subtitle: String? {
        switch self {
        case .artist: nil
        case .album(let a): a.artist
        case .song(let s): s.artist
        }
    }

    var coverArt: String? {
        switch self {
        case .artist(let a): a.coverArt
        case .album(let a): a.coverArt
        case .song(let s): s.coverArt
        }
    }

    var entityId: String {
        switch self {
        case .artist(let a): a.id
        case .album(let a): a.id
        case .song(let s): s.id
        }
    }

    func record(in history: SearchHistory) {
        switch self {
        case .artist(let a): history.addArtist(artist: a)
        case .album(let a): history.addAlbum(album: a)
        case .song(let s): history.addSong(song: s)
        }
    }

    var route: Route? {
        switch self {
        case .artist(let a): .artist(a.id)
        case .album(let a): .album(a.id)
        case .song(let s): s.albumId.map { .album($0) }
        }
    }
}

private struct TopResultCard: View {
    @Environment(AppModel.self) private var model
    let top: TopResult
    let play: () -> Void
    @State private var hover = false

    var body: some View {
        Group {
            if let route = top.route {
                NavigationLink(value: route) { card }
            } else {
                Button(action: play) { card }
            }
        }
        .buttonStyle(.plain)
        .overlay(alignment: .bottomTrailing) {
            if hover {
                HoverPlayButton(action: play)
                    .scaleEffect(1.2)
                    .padding(24)
                    .transition(.opacity.combined(with: .offset(y: 8)))
            }
        }
        .animation(.easeOut(duration: 0.18), value: hover)
        .onHover { hover = $0 }
    }

    private var card: some View {
        let isArtist = if case .artist = top { true } else { false }
        return VStack(alignment: .leading, spacing: 0) {
            CoverView(coverArt: top.coverArt, size: 300, corner: isArtist ? 999 : 8, serverId: model.serverId(of: top.entityId))
                .frame(width: 100)
                .shadow(color: .black.opacity(0.45), radius: 12, y: 6)
            Spacer(minLength: 14)
            Text(top.title)
                .font(.display(30, weight: .black))
                .lineLimit(2)
                .minimumScaleFactor(0.7)
            HStack(spacing: 8) {
                Kicker(text: top.kind, size: 8)
                    .padding(.horizontal, 9)
                    .frame(height: 20)
                    .background(Capsule().fill(.white.opacity(0.12)))
                if let subtitle = top.subtitle {
                    Text(subtitle).font(.system(size: 13, weight: .medium)).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            .padding(.top, 8)
        }
        .padding(22)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(RoundedRectangle(cornerRadius: 22).fill(.white.opacity(hover ? 0.06 : 0)))
        .glassCard()
        .contentShape(RoundedRectangle(cornerRadius: 22))
    }
}

private struct SearchHeading: View {
    let title: String
    var showAll: (() -> Void)? = nil

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title).font(.display(24))
            Spacer()
            if let showAll {
                Button(action: showAll) {
                    Kicker(text: "Show all", size: 9).foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

private struct SearchSkeleton: View {
    let columns: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 36) {
            HStack(alignment: .top, spacing: 24) {
                VStack(alignment: .leading, spacing: 14) {
                    SkeletonBlock(width: 120, height: 18)
                    RoundedRectangle(cornerRadius: 22).fill(.white.opacity(0.06)).frame(height: 236)
                }
                .frame(maxWidth: 420)
                VStack(alignment: .leading, spacing: 14) {
                    SkeletonBlock(width: 80, height: 18)
                    VStack(spacing: 18) {
                        ForEach(0..<4, id: \.self) { _ in
                            HStack(spacing: 16) {
                                SkeletonBlock(width: 40, height: 40, corner: 6)
                                VStack(alignment: .leading, spacing: 6) {
                                    SkeletonBlock(width: 180, height: 11)
                                    SkeletonBlock(width: 120, height: 9)
                                }
                                Spacer()
                            }
                        }
                    }
                    .padding(16)
                    .frame(height: 236, alignment: .top)
                    .background(RoundedRectangle(cornerRadius: 22).fill(.white.opacity(0.04)))
                }
            }
            VStack(alignment: .leading, spacing: 14) {
                SkeletonBlock(width: 100, height: 18)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 24, alignment: .top), count: columns), spacing: 24) {
                    ForEach(0..<columns, id: \.self) { _ in AlbumTileSkeleton() }
                }
            }
        }
        .shimmer()
    }
}

