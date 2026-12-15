import GrooveKit
import SwiftUI

struct ArtistView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let id: String

    var body: some View {
        let _ = (model.libraryRevision, model.sourceFilterKey)
        if !model.offline, let unified = model.core.cachedUnifiedArtist(idOrKey: id) {
            ArtistPage(client: client, artist: unified)
        } else {
            // Offline, only the downloaded albums can play.
            Loading(id: id, cached: {
                model.offline ? model.core.downloads.artist(id: id) ?? client.cachedArtist(id: id) : client.cachedArtist(id: id) ?? model.core.downloads.artist(id: id)
            }, load: { try await client.artist(id: id) }) { artist in
                ArtistPage(client: client, artist: artist)
            }
        }
    }
}

private enum ReleaseKind: String, CaseIterable {
    case all = "All", albums = "Albums", eps = "EPs", singles = "Singles", compilations = "Compilations", live = "Live", appearsOn = "Appears on"

    init(_ album: Album) {
        let types = album.releaseTypes.map { $0.lowercased() }
        if album.isCompilation?.boolValue == true || types.contains("compilation") { self = .compilations }
        else if types.contains("live") { self = .live }
        else if types.contains("ep") { self = .eps }
        else if types.contains("single") { self = .singles }
        else { self = .albums }
    }

    var label: String {
        switch self {
        case .all, .albums, .appearsOn: "Album"
        case .eps: "EP"
        case .singles: "Single"
        case .compilations: "Compilation"
        case .live: "Live"
        }
    }
}

private struct ArtistPage: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let artist: ArtistDetail
    @State private var info: ArtistInfo?
    @State private var songs: [Song]?
    @State private var popular: [Song] = []
    @State private var showAllPopular = false
    @State private var revealVariants = false
    @State private var filter: ReleaseKind = .all
    @State private var appearsOn: [Album] = []
    @State private var palette: Palette?
    @State private var wide = false
    @State private var pastMiddle = false

    private var albums: [Album] {
        artist.album.sorted { ($0.year?.intValue ?? 0) > ($1.year?.intValue ?? 0) }
    }

    private var kinds: [ReleaseKind] {
        var present = Set(artist.album.map(ReleaseKind.init))
        if !appearsOn.isEmpty { present.insert(.appearsOn) }
        return present.count > 1 ? ReleaseKind.allCases.filter { $0 == .all || present.contains($0) } : []
    }

    var body: some View {
        let p = palette ?? .fallback
        ScrollView {
            VStack(alignment: .leading, spacing: 44) {
                ArtistHero(artist: artist, appearsOn: appearsOn, songs: songs, popular: popular, palette: p, playRadio: playRadio)
                Group {
                    if wide, let bio = biography {
                        HStack(alignment: .top, spacing: 28) {
                            popularSection
                            AboutCard(text: bio).frame(width: 340)
                        }
                    } else {
                        popularSection
                        if let bio = biography { AboutCard(text: bio) }
                    }
                }
                discography
                MissingReleases(artistName: artist.name, owned: artist.album, songs: songs)
                if let similar = info?.similarArtist, !similar.isEmpty { similarSection(similar) }
            }
            .padding(.horizontal, Metrics.pagePadding)
            .padding(.bottom, Metrics.pagePadding)
            // Only the threshold is state, so animated width changes (queue) don't rebuild the page every frame.
            .onGeometryChange(for: Bool.self) { $0.size.width > 1080 } action: { wide = $0 }
        }
        // When the page reflows (queue opened), keep whichever end is nearer in place so what's on screen stays put.
        .onScrollGeometryChange(for: Bool.self) { $0.visibleRect.midY > $0.contentSize.height / 2 } action: { pastMiddle = $1 }
        .defaultScrollAnchor(pastMiddle ? .bottom : .top, for: .sizeChanges)
        .debugBottom()
        .tint(p.accentColor)
        .coverPalette(artist.coverArt ?? artist.album.first?.coverArt,
                      serverId: model.serverId(of: artist.coverArt) ?? model.serverId(of: artist.id) ?? artist.album.first.flatMap { model.serverId(of: $0.id) },
                      into: $palette)
        .pagePalette(palette)
        .task(id: "\(artist.id)|\(model.libraryVersion)|\(model.libraryRevision)") { await load() }
    }

    @ViewBuilder private var popularSection: some View {
        if !popular.isEmpty {
            VStack(alignment: .leading, spacing: 16) {
                SectionHeader(title: "Popular")
                let variants = VariantFilter(popular, model: model, reveal: revealVariants)
                TrackList(songs: Array(variants.songs.prefix(showAllPopular ? 10 : 5)), style: .withArtwork, sources: false, showsArtist: false, dimmed: variants.dimmed)
                    .padding(10)
                    .glassCard()
                if let footer = variants.footer {
                    VariantToggle(label: footer) { withAnimation(.snappy(duration: 0.3)) { revealVariants.toggle() } }
                }
                if variants.songs.count > 5 {
                    Button { withAnimation(.snappy(duration: 0.3)) { showAllPopular.toggle() } } label: {
                        Kicker(text: showAllPopular ? "Show less" : "Show more", size: 9).foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .padding(.leading, 12)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if songs == nil {
            VStack(alignment: .leading, spacing: 16) {
                SectionHeader(title: "Popular")
                VStack(spacing: 14) {
                    ForEach(0..<5, id: \.self) { _ in SkeletonBlock(width: nil, height: 36) }
                }
                .padding(16)
                .glassCard()
                .shimmer()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var discography: some View {
        let featuredOnly = albums.isEmpty && !appearsOn.isEmpty
        let showAppears = featuredOnly || filter == .appearsOn
        let shown = showAppears ? appearsOn : albums.filter { filter == .all || ReleaseKind($0) == filter }
        return Group {
            if !shown.isEmpty {
                VStack(alignment: .leading, spacing: 18) {
                    SectionHeader(title: featuredOnly ? "Appears on" : "Discography") {
                        if !featuredOnly {
                            HStack(spacing: 8) {
                                ForEach(kinds, id: \.self) { kind in
                                    FilterChip(title: kind.rawValue, selected: filter == kind) {
                                        withAnimation(.snappy(duration: 0.25)) { filter = kind }
                                    }
                                }
                            }
                        }
                    }
                    TileRows(items: shown) { album, hover in
                        AlbumTile(album: album, subtitle: [album.year.map { "\($0.intValue)" }, showAppears ? album.artist : ReleaseKind(album).label]
                            .compactMap { $0 }.joined(separator: " · "), hovered: hover)
                    }
                }
            }
        }
    }

    private func similarSection(_ similar: [Artist]) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            SectionHeader(title: "Fans also like")
            // A scrolling shelf like the home page's, so it doesn't reflow when the page width changes.
            ScrollView(.horizontal) {
                TileShelf(items: similar, id: \.id, width: 150) { ArtistTile(artist: $0, hovered: $1) }
                    .padding(.horizontal, Metrics.pagePadding)
                    .padding(.vertical, 6)
            }
            .scrollIndicators(.never)
            .padding(.horizontal, -Metrics.pagePadding)
        }
    }

    private var biography: String? {
        guard let raw = info?.biography else { return nil }
        let text = raw
            .replacingOccurrences(of: "<a [^>]*>.*?</a>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : text
    }

    private func load() async {
        let isLiveId = model.serverId(of: artist.id) == nil && !artist.id.hasPrefix("mbid:") && !artist.id.hasPrefix("name:") && !artist.id.hasPrefix("id:")
        if isLiveId {
            info = client.cachedArtistInfo(id: artist.id)
        }
        if let fresh = try? await model.core.loadArtistInfo(idOrKey: artist.id) {
            withAnimation(.easeOut(duration: 0.25)) { info = fresh }
        }
        if let found = try? await model.core.loadArtistAppearsOn(artist: artist) {
            appearsOn = found
        }

        let reload = songs != nil
        var all: [Song] = []
        if albums.isEmpty {
            all = (try? await model.core.loadArtistAppearsOnSongs(artist: artist)) ?? []
        }
        for album in albums.prefix(60) {
            if Task.isCancelled { return }
            if model.serverId(of: album.id) != nil {
                if let detail = model.core.library.albumDetail(canonicalId: album.id) {
                    all += detail.song
                } else if let detail = try? await model.core.loadAlbum(id: album.id) {
                    all += detail.song
                }
            } else if !reload, let detail = client.cachedAlbum(id: album.id) {
                all += detail.song
            } else if let detail = try? await client.album(id: album.id) {
                all += detail.song
            }
        }
        let own = all.filter { $0.artistId == artist.id || $0.artists.contains { $0.id == artist.id } }
        let mine = own.isEmpty ? all : own
        var top = (try? await model.core.loadArtistTopSongs(artist: artist, count: 10)) ?? []
        if top.isEmpty {
            top = mine.filter { ($0.playCount?.intValue ?? 0) > 0 }
                .sorted { ($0.playCount?.intValue ?? 0) > ($1.playCount?.intValue ?? 0) }
                .prefix(10).map { $0 }
            if top.count < 5 { top += mine.filter { s in !top.contains { $0.id == s.id } }.prefix(10 - top.count) }
        }
        withAnimation(.easeOut(duration: 0.25)) {
            songs = mine
            popular = top
        }
    }

    private func playRadio() {
        Task {
            guard let radio = try? await client.artistRadio(artistId: artist.id, count: 50), !radio.isEmpty else {
                if let songs { model.play(songs, shuffle: true) }
                return
            }
            model.play(radio)
        }
    }
}

private struct ArtistHero: View {
    @Environment(AppModel.self) private var model
    let artist: ArtistDetail
    let appearsOn: [Album]
    let songs: [Song]?
    let popular: [Song]
    let palette: Palette
    let playRadio: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: 40) {
            ZStack {
                Circle().fill(palette.accentColor.opacity(0.35)).blur(radius: 50).frame(width: 300, height: 300)
                let fallbackCover = artist.album.first ?? appearsOn.first
                let coverSid = model.serverId(of: artist.coverArt) ?? model.serverId(of: artist.id) ?? fallbackCover.flatMap { model.serverId(of: $0.id) }
                CoverView(coverArt: artist.coverArt ?? fallbackCover?.coverArt, size: 600, corner: 999, serverId: coverSid)
                    .frame(width: 230)
                    .overlay(Circle().strokeBorder(.white.opacity(0.12), lineWidth: 1))
                    .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
            }
            .frame(width: 250, height: 250)
            VStack(alignment: .leading, spacing: 0) {
                Kicker(text: "Artist").foregroundStyle(palette.accentColor)
                Text(artist.name)
                    .font(.display(64, weight: .black))
                    .lineLimit(2)
                    .minimumScaleFactor(0.5)
                    .padding(.top, 10)
                TitleRule().padding(.top, 14)
                Text(stats)
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
                    .padding(.top, 14)
                if !genres.isEmpty {
                    HStack(spacing: 6) {
                        ForEach(genres, id: \.self) { genre in
                            Text(genre)
                                .font(.system(size: 11, weight: .semibold))
                                .padding(.horizontal, 10)
                                .frame(height: 22)
                                .background(Capsule().fill(.white.opacity(0.1)))
                        }
                    }
                    .padding(.top, 12)
                }
                HStack(spacing: 10) {
                    AccentButton(title: "Play", icon: "play.fill", palette: palette) { play(shuffle: false) }
                    OutlineButton(title: "Shuffle", icon: "shuffle") { play(shuffle: true) }
                    OutlineButton(title: "Radio", icon: "dot.radiowaves.left.and.right", action: playRadio)
                }
                .padding(.top, 22)
                .disabled(songs == nil && popular.isEmpty)
            }
            Spacer(minLength: 0)
        }
        .padding(.top, 30)
    }

    private func play(shuffle: Bool) {
        if shuffle, let songs { model.play(songs, shuffle: true) }
        else if !popular.isEmpty { model.play(popular) }
        else if let songs { model.play(songs, shuffle: shuffle) }
    }

    private var stats: String {
        let albums = artist.album
        var parts = albums.isEmpty && !appearsOn.isEmpty
            ? ["\(appearsOn.count) appearance" + (appearsOn.count == 1 ? "" : "s")]
            : ["\(albums.count) release" + (albums.count == 1 ? "" : "s")]
        let count = songs?.count ?? albums.reduce(0) { $0 + Int($1.songCount) }
        parts.append("\(count) songs")
        let years = albums.compactMap { $0.year?.intValue }.filter { $0 > 0 }
        if let lo = years.min(), let hi = years.max() { parts.append(lo == hi ? "\(lo)" : "\(lo)–\(hi)") }
        let plays = albums.reduce(0) { $0 + ($1.playCount?.intValue ?? 0) }
        if plays > 0 { parts.append("\(plays.formatted()) plays") }
        return parts.joined(separator: " · ")
    }

    private var genres: [String] {
        var counts: [String: Int] = [:]
        for genre in artist.album.compactMap(\.genre) where !genre.isEmpty { counts[genre, default: 0] += 1 }
        // Ties broken by name: dictionary order differs between redraws, which made the tags swap places.
        return counts.sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }.prefix(4).map(\.key)
    }
}

private struct AboutCard: View {
    let text: String
    @State private var expanded = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: "About")
            Text(text)
                .font(.system(size: 13))
                .foregroundStyle(.white.opacity(0.8))
                .lineSpacing(4)
                .lineLimit(expanded ? nil : 7)
            Button { withAnimation(.snappy(duration: 0.3)) { expanded.toggle() } } label: {
                Kicker(text: expanded ? "Show less" : "Read more", size: 9)
            }
            .buttonStyle(.plain)
        }
        .padding(22)
        .frame(maxWidth: .infinity, alignment: .leading)
        .glassCard()
    }
}
