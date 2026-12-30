import GrooveKit
import SwiftUI

struct IOSAlbumDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let client: SubsonicClient
    let id: String
    @State private var detail: AlbumDetail?
    @State private var loading = true
    @State private var revealVariants = false
    @State private var paletteOwner = UUID()

    var body: some View {
        List {
            if let album = detail {
                Section {
                    albumHeader(album)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 16, trailing: 16))
                        .listRowSeparator(.hidden)
                }

                let variantIds = model.variantIds(album.song)
                let hideMode = model.core.variantDisplay == .hide && !variantIds.isEmpty
                let visibleSongs = (hideMode && !revealVariants) ? album.song.filter { !variantIds.contains($0.id) } : album.song
                let dimmedIds = (hideMode && !revealVariants) ? Set<String>() : variantIds
                let discNums = visibleSongs.map { Int($0.discNumber?.int32Value ?? 1) }
                let multiDisc = Set(discNums).count > 1

                Section {
                    ForEach(Array(visibleSongs.enumerated()), id: \.element.id) { idx, song in
                        if multiDisc && (idx == 0 || discNums[idx - 1] != discNums[idx]) {
                            let d = discNums[idx]
                            let label = ["Disc \(d)", album.discTitle(disc: Int32(d))].compactMap { $0 }.joined(separator: " · ")
                            HStack(spacing: 6) {
                                Image(systemName: "opticaldisc").font(.caption)
                                Text(label).font(.caption.weight(.semibold))
                            }
                            .foregroundStyle(.secondary)
                            .padding(.top, idx == 0 ? 0 : 8)
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                        }
                        IOSSongRow(
                            song: song,
                            context: visibleSongs,
                            index: idx,
                            trackNumber: Int(song.track?.int32Value ?? Int32(idx + 1)),
                            dimmed: dimmedIds.contains(song.id)
                        )
                        .listRowBackground(Color.clear)
                    }
                    if hideMode {
                        let countLabel = variantIds.count == 1 ? "1 version" : "\(variantIds.count) versions"
                        Button {
                            withAnimation(.snappy(duration: 0.25)) { revealVariants.toggle() }
                        } label: {
                            Text(revealVariants ? "Hide \(countLabel)" : "\(countLabel) hidden · Show")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                        .listRowBackground(Color.clear)
                    }
                } footer: {
                    Text(formatTotal(visibleSongs))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.bottom, 20)
                }
            } else if loading {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 240)
                    .listRowBackground(Color.clear)
            } else {
                ContentUnavailableView("Album Unavailable", systemImage: "opticaldisc")
                    .listRowBackground(Color.clear)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationBarTitleDisplayMode(.inline)
        .task(id: id) { await load() }
        .onDisappear { model.clearPagePalette(owner: paletteOwner) }
    }

    @ViewBuilder
    private func albumHeader(_ album: AlbumDetail) -> some View {
        let saved = model.downloads.isSaved(id: album.id)
        let progress = model.downloads.progress[album.id]
        let isRegular = sizeClass == .regular
        let art = CoverView(coverArt: album.coverArt, size: 600, corner: 16, serverId: model.serverId(of: album.id))
            .frame(width: isRegular ? 220 : 210, height: isRegular ? 220 : 210)
            .shadow(color: .black.opacity(0.45), radius: 24, y: 12)
        let meta = VStack(alignment: isRegular ? .leading : .center, spacing: 6) {
            Text(album.name)
                .font(.display(isRegular ? 32 : 24))
                .multilineTextAlignment(isRegular ? .leading : .center)
            if let artist = album.artist {
                if let artistId = album.artistId {
                    NavigationLink(value: IOSRoute.artist(artistId)) {
                        Text(artist).font(.subheadline.weight(.medium)).foregroundStyle(model.palette.accentColor)
                    }
                    .buttonStyle(.plain)
                } else {
                    Text(artist).font(.subheadline).foregroundStyle(.secondary)
                }
            }
            if let year = album.year?.int32Value, year > 0 {
                Text("\(year)").font(.caption).foregroundStyle(.secondary)
            }
            let currentRating = model.rating(id: album.id, fallback: Int(album.userRating?.int32Value ?? 0))
            HStack(spacing: 4) {
                ForEach(1...5, id: \.self) { star in
                    Button {
                        model.setRating(id: album.id, current: currentRating, star == currentRating ? 0 : star)
                    } label: {
                        Image(systemName: star <= currentRating ? "star.fill" : "star")
                            .font(.caption)
                            .foregroundStyle(star <= currentRating ? model.palette.accentColor : .white.opacity(0.35))
                            .frame(width: 24, height: 24)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        let actions = HStack(spacing: 12) {
            AccentButton(title: "Play", icon: "play.fill") {
                model.play(album.song)
            }
            OutlineButton(title: "Shuffle", icon: "shuffle") {
                model.play(album.song, shuffle: true)
            }
            Button {
                if saved {
                    model.core.downloads.remove(collectionId: album.id)
                } else {
                    model.core.downloads.saveAlbum(album: album)
                }
            } label: {
                Image(systemName: progress != nil ? "arrow.down.circle.dotted" : saved ? "checkmark.circle.fill" : "arrow.down.circle")
                    .font(.title2)
                    .foregroundStyle(saved ? model.palette.accentColor : .white)
                    .frame(width: 38, height: 38)
            }
            .buttonStyle(.plain)
        }

        if isRegular {
            HStack(alignment: .bottom, spacing: 26) {
                art
                VStack(alignment: .leading, spacing: 16) {
                    meta
                    actions
                }
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 8)
        } else {
            VStack(spacing: 14) {
                art
                meta
                actions
            }
            .frame(maxWidth: .infinity)
        }
    }

    private func load() async {
        loading = true
        let fetched = (try? await model.core.loadAlbum(id: id)) ?? model.core.downloads.album(id: id)
        detail = fetched
        loading = false
        if let fetched, let url = model.coverURL(fetched.coverArt, size: 300, serverId: model.serverId(of: fetched.id)) {
            let p = await ImageLoader.shared.palette(url, headers: model.coverHeaders(coverArt: fetched.coverArt, serverId: model.serverId(of: fetched.id)))
            model.setPagePalette(p, owner: paletteOwner)
        }
    }
}

struct IOSPlaylistDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let client: SubsonicClient
    let id: String
    @State private var detail: PlaylistDetail?
    @State private var loading = true

    var body: some View {
        List {
            if let playlist = detail {
                Section {
                    let saved = model.downloads.isSaved(id: playlist.id)
                    let isRegular = sizeClass == .regular
                    let art = CoverView(coverArt: playlist.coverArt, size: 500, corner: 16, serverId: model.serverId(of: playlist.id))
                        .frame(width: isRegular ? 200 : 190, height: isRegular ? 200 : 190)
                    let actions = HStack(spacing: 12) {
                        AccentButton(title: "Play", icon: "play.fill") { model.play(playlist.entry) }
                        OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(playlist.entry, shuffle: true) }
                        Button {
                            if saved {
                                model.core.downloads.remove(collectionId: playlist.id)
                            } else {
                                model.core.downloads.savePlaylist(playlist: playlist)
                            }
                        } label: {
                            Image(systemName: saved ? "checkmark.circle.fill" : "arrow.down.circle")
                                .font(.title2)
                                .foregroundStyle(saved ? model.palette.accentColor : .white)
                        }
                        .buttonStyle(.plain)
                    }
                    Group {
                        if isRegular {
                            HStack(alignment: .bottom, spacing: 24) {
                                art
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(playlist.name).font(.display(32))
                                    Text(formatTotal(playlist.entry)).font(.subheadline).foregroundStyle(.secondary)
                                    actions.padding(.top, 4)
                                }
                                Spacer(minLength: 0)
                            }
                            .padding(.vertical, 8)
                        } else {
                            VStack(spacing: 14) {
                                art
                                Text(playlist.name).font(.display(24)).multilineTextAlignment(.center)
                                Text(formatTotal(playlist.entry)).font(.caption).foregroundStyle(.secondary)
                                actions
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: isRegular ? .leading : .center)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }

                Section {
                    ForEach(Array(playlist.entry.enumerated()), id: \.offset) { idx, song in
                        IOSSongRow(song: song, context: playlist.entry, index: idx, showArt: true)
                            .listRowBackground(Color.clear)
                    }
                    .onDelete { offsets in
                        model.removeFromPlaylist(playlist, indices: Array(offsets))
                        Task { await load() }
                    }
                } footer: {
                    Color.clear.frame(height: 20)
                }
            } else if loading {
                ProgressView().frame(maxWidth: .infinity, minHeight: 240).listRowBackground(Color.clear)
            } else {
                ContentUnavailableView("Playlist Unavailable", systemImage: "music.note.list").listRowBackground(Color.clear)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationBarTitleDisplayMode(.inline)
        .task(id: "\(id):\(model.playlistsVersion)") { await load() }
    }

    private func load() async {
        loading = true
        detail = (try? await model.core.loadPlaylist(id: id)) ?? model.core.downloads.playlist(id: id)
        loading = false
    }
}

struct IOSArtistDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let client: SubsonicClient
    let id: String
    @State private var artist: ArtistDetail?
    @State private var info: ArtistInfo?
    @State private var topSongs: [Song] = []
    @State private var appearsOn: [Album] = []
    @State private var bioExpanded = false
    @State private var loading = true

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

    private func playArtist(shuffle: Bool) {
        if !topSongs.isEmpty {
            model.play(topSongs, shuffle: shuffle)
            return
        }
        guard let artist else { return }
        Task {
            var all: [Song] = []
            for album in artist.album.prefix(20) {
                if let detail = try? await model.core.loadAlbum(id: album.id) {
                    all += detail.song
                }
            }
            if all.isEmpty {
                all = (try? await model.core.loadArtistAppearsOnSongs(artist: artist)) ?? []
            }
            if !all.isEmpty { model.play(all, shuffle: shuffle) }
        }
    }

    var body: some View {
        let isRegular = sizeClass == .regular
        let cols: [GridItem] = isRegular
            ? [GridItem(.adaptive(minimum: 168, maximum: 220), spacing: 18)]
            : Array(repeating: GridItem(.flexible(), spacing: 14), count: 2)
        ScrollView {
            if let artist {
                let hasPlayable = !topSongs.isEmpty || !artist.album.isEmpty || !appearsOn.isEmpty
                let coverFallback = artist.album.first ?? appearsOn.first
                let coverArt = artist.coverArt ?? coverFallback?.coverArt
                let coverSid = model.serverId(of: artist.coverArt) ?? model.serverId(of: artist.id) ?? coverFallback.flatMap { model.serverId(of: $0.id) }
                VStack(alignment: .leading, spacing: 24) {
                    if isRegular {
                        HStack(alignment: .center, spacing: 24) {
                            CoverView(coverArt: coverArt, size: 400, corner: 90, serverId: coverSid)
                                .frame(width: 160, height: 160)
                            VStack(alignment: .leading, spacing: 12) {
                                Text(artist.name).font(.display(36))
                                if hasPlayable {
                                    HStack(spacing: 12) {
                                        AccentButton(title: "Play", icon: "play.fill") { playArtist(shuffle: false) }
                                        OutlineButton(title: "Shuffle", icon: "shuffle") { playArtist(shuffle: true) }
                                    }
                                }
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(.top, 8)
                    } else {
                        VStack(spacing: 12) {
                            CoverView(coverArt: coverArt, size: 400, corner: 90, serverId: coverSid)
                                .frame(width: 150, height: 150)
                            Text(artist.name).font(.display(28)).multilineTextAlignment(.center)
                            if hasPlayable {
                                HStack(spacing: 12) {
                                    AccentButton(title: "Play", icon: "play.fill") { playArtist(shuffle: false) }
                                    OutlineButton(title: "Shuffle", icon: "shuffle") { playArtist(shuffle: true) }
                                }
                            }
                        }
                        .frame(maxWidth: .infinity)
                    }

                    if !topSongs.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Popular").font(.display(22))
                            ForEach(Array(topSongs.prefix(5).enumerated()), id: \.element.id) { idx, song in
                                IOSSongRow(song: song, context: topSongs, index: idx, showArt: true)
                            }
                        }
                    }

                    if let bio = biography {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("About").font(.display(20))
                            Text(bio)
                                .font(.subheadline)
                                .foregroundStyle(.white.opacity(0.8))
                                .lineSpacing(4)
                                .lineLimit(bioExpanded ? nil : 5)
                            if bio.count > 220 {
                                Button {
                                    withAnimation(.snappy(duration: 0.25)) { bioExpanded.toggle() }
                                } label: {
                                    Kicker(bioExpanded ? "Show less" : "Read more", size: 9)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(18)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .glassCard(radius: 20)
                    }

                    if !artist.album.isEmpty {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("Discography").font(.display(22))
                            LazyVGrid(columns: cols, spacing: 18) {
                                ForEach(artist.album, id: \.id) { album in
                                    NavigationLink(value: IOSRoute.album(album.id)) {
                                        AlbumTileCard(album: album)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    if !appearsOn.isEmpty {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("Appears On").font(.display(22))
                            LazyVGrid(columns: cols, spacing: 18) {
                                ForEach(appearsOn, id: \.id) { album in
                                    NavigationLink(value: IOSRoute.album(album.id)) {
                                        AlbumTileCard(album: album)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    if let similar = info?.similarArtist, !similar.isEmpty {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("Fans Also Like").font(.display(22))
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 16) {
                                    ForEach(similar, id: \.id) { item in
                                        NavigationLink(value: IOSRoute.artist(item.id)) {
                                            VStack(spacing: 8) {
                                                CoverView(coverArt: item.coverArt, size: 240, corner: 60, serverId: model.serverId(of: item.id))
                                                    .frame(width: 110, height: 110)
                                                Text(item.name)
                                                    .font(.subheadline.weight(.medium))
                                                    .lineLimit(1)
                                            }
                                            .frame(width: 116)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                }
                .grooveHorizontalPagePadding()
                .padding(.bottom, 20)
            } else if loading {
                ProgressView().frame(maxWidth: .infinity, minHeight: 240)
            } else {
                ContentUnavailableView("Artist Unavailable", systemImage: "music.mic")
            }
        }
        .groovePageBackground()
        .navigationBarTitleDisplayMode(.inline)
        .task(id: id) {
            loading = true
            let loaded: ArtistDetail?
            if model.offline {
                loaded = model.core.downloads.artist(id: id) ?? client.cachedArtist(id: id)
            } else if let unified = model.core.cachedUnifiedArtist(idOrKey: id) {
                loaded = unified
            } else if let remote = try? await client.artist(id: id) {
                loaded = remote
            } else {
                loaded = model.core.downloads.artist(id: id)
            }
            artist = loaded
            if let loaded, !model.offline {
                async let fetchedTop = try? model.core.loadArtistTopSongs(artist: loaded, count: 15)
                async let fetchedInfo = try? model.core.loadArtistInfo(idOrKey: loaded.id)
                async let fetchedAppears = try? model.core.loadArtistAppearsOn(artist: loaded)
                topSongs = (await fetchedTop) ?? []
                info = await fetchedInfo
                appearsOn = (await fetchedAppears) ?? []
            }
            loading = false
        }
    }
}

struct IOSDiscoverView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @State private var page: DiscoverPage?
    @State private var loading = true

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 26) {
                if !model.discoverShown {
                    let backendName = model.soulSync?.backend.displayName ?? "Discovery"
                    ContentUnavailableView(
                        "Discover Unavailable",
                        systemImage: "sparkles",
                        description: Text(
                            model.offline ? "Recommendations come back when you're online."
                            : model.soulSyncUnavailable ? "\(backendName) isn't reachable right now. It will come back automatically when reachable."
                            : "Connect Aurral or SoulSync in Settings to browse discovery mixes."
                        )
                    )
                } else if let page {
                    mixSection("Made for You", mixes: page.made)
                    mixSection("New Releases", mixes: page.fresh)
                    mixSection("Picks", mixes: page.picks)
                    mixSection("ListenBrainz", mixes: page.listenBrainz)
                } else if loading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 240)
                } else {
                    ContentUnavailableView("Discover Unavailable", systemImage: "sparkles", description: Text("Connect Aurral or SoulSync in Settings to browse discovery mixes."))
                }
            }
            .grooveHorizontalPagePadding()
            .padding(.bottom, 20)
        }
        .groovePageBackground()
        .navigationTitle("Discover")
        .refreshable { await load(refresh: true) }
        .task { await load(refresh: false) }
    }

    @ViewBuilder
    private func mixSection(_ title: String, mixes: [DiscoverMix]) -> some View {
        if !mixes.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text(title).font(.display(22))
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(mixes, id: \.key) { mix in
                            NavigationLink(value: IOSRoute.discoverMix(key: mix.key, name: mix.name)) {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverView(coverArt: nil, size: 320, corner: 12, url: mix.covers.first.flatMap(URL.init(string:)))
                                        .frame(width: 156, height: 156)
                                    Text(mix.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                                    Text(mix.blurb).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                                }
                                .frame(width: 156, alignment: .leading)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    private func load(refresh: Bool) async {
        loading = true
        page = try? await model.soulSync?.discovery.page(refresh: refresh)
        loading = false
    }
}

struct IOSDiscoverMixDetailView: View {
    @Environment(AppModel.self) private var model
    let key: String
    let name: String
    @State private var detail: DiscoverMixDetail?
    @State private var matches: [String: Song] = [:]

    var body: some View {
        List {
            if let detail {
                let playable = detail.tracks.compactMap { matches[$0.id] }
                Section {
                    VStack(spacing: 12) {
                        CoverView(coverArt: nil, size: 500, corner: 16, url: detail.mix.covers.first.flatMap(URL.init(string:)))
                            .frame(width: 200, height: 200)
                        Text(detail.mix.name).font(.display(24)).multilineTextAlignment(.center)
                        if !detail.mix.blurb.isEmpty {
                            Text(detail.mix.blurb).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                        }
                        HStack(spacing: 12) {
                            if !playable.isEmpty {
                                AccentButton(title: "Play", icon: "play.fill") { model.play(playable) }
                            }
                            let missing = detail.tracks.filter { matches[$0.id] == nil }
                            if !missing.isEmpty {
                                OutlineButton(title: "Wishlist \(missing.count)", icon: "plus") {
                                    model.request(discover: missing, key: key)
                                }
                            }
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }

                Section {
                    ForEach(detail.tracks, id: \.id) { track in
                        if let song = matches[track.id], let idx = playable.firstIndex(where: { $0.id == song.id }) {
                            IOSSongRow(song: song, context: playable, index: idx, showArt: true)
                                .listRowBackground(Color.clear)
                        } else {
                            HStack(spacing: 12) {
                                CoverView(coverArt: track.coverArt, size: 120, corner: 6, url: track.imageUrl.flatMap(URL.init(string:)))
                                    .frame(width: 44, height: 44)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(track.title).font(.body).foregroundStyle(.secondary).lineLimit(1)
                                    Text(track.artist).font(.caption).foregroundStyle(.tertiary).lineLimit(1)
                                }
                                Spacer()
                                Button {
                                    model.request(discover: [track])
                                } label: {
                                    Image(systemName: "plus.circle")
                                }
                                .buttonStyle(.plain)
                            }
                            .listRowBackground(Color.clear)
                        }
                    }
                } footer: {
                    Color.clear.frame(height: 84)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, minHeight: 240).listRowBackground(Color.clear)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationTitle(name)
        .task(id: key) {
            guard let ss = model.soulSync else { return }
            if let d = try? await ss.discovery.mix(key: key) {
                detail = d
                matches = (try? await model.core.libraryMatches(tracks: d.tracks)) ?? [:]
            }
        }
    }
}

struct IOSSongRow: View {
    @Environment(AppModel.self) private var model
    @AppStorage(UIKey.compactRows) private var compact = false
    @AppStorage(UIKey.swipeLeft) private var swipeLeftRaw = SwipeAction.addToQueue.rawValue
    @AppStorage(UIKey.swipeRight) private var swipeRightRaw = SwipeAction.playNext.rawValue

    let song: Song
    let context: [Song]
    let index: Int
    var trackNumber: Int? = nil
    var showArt = false
    var dimmed = false

    private var isCurrent: Bool { model.current?.id == song.id }
    private var leftAction: SwipeAction { SwipeAction(rawValue: swipeLeftRaw) ?? .addToQueue }
    private var rightAction: SwipeAction { SwipeAction(rawValue: swipeRightRaw) ?? .playNext }

    var body: some View {
        Button {
            model.playTrack(context, at: index)
        } label: {
            HStack(spacing: 12) {
                if showArt {
                    CoverView(coverArt: song.coverArt, size: 120, corner: 6, serverId: model.serverId(of: song.id))
                        .frame(width: compact ? 36 : 44, height: compact ? 36 : 44)
                } else if isCurrent {
                    EqualizerIcon(playing: model.now.playing, color: model.palette.accent)
                        .frame(width: 16, height: 14)
                        .frame(width: 24)
                } else if let trackNumber {
                    Text("\(trackNumber)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .frame(width: 24)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(song.title)
                        .font(compact ? .subheadline.weight(.medium) : .body.weight(.medium))
                        .foregroundStyle(isCurrent ? model.palette.accentColor : .primary)
                        .lineLimit(1)
                    if let artist = song.artist {
                        HStack(spacing: 5) {
                            if model.downloads.hasSong(id: song.id) {
                                Image(systemName: "arrow.down.circle.fill")
                                    .font(.caption2)
                                    .foregroundStyle(model.palette.accentColor)
                            }
                            Text(artist)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                }

                Spacer(minLength: 8)

                if model.isStarred(song) {
                    Image(systemName: "heart.fill")
                        .font(.caption)
                        .foregroundStyle(model.palette.accentColor)
                }

                Text(formatTime(Int64(song.duration) * 1000))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, compact ? 2 : 5)
            .opacity(dimmed ? 0.45 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .swipeActions(edge: .leading, allowsFullSwipe: true) {
            if rightAction != .none {
                swipeButton(rightAction)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            if leftAction != .none {
                swipeButton(leftAction)
            }
        }
        .contextMenu {
            Button("Start Radio", systemImage: "dot.radiowaves.left.and.right") { model.startSongRadio(song) }
            Button("Play Next", systemImage: "text.insert") { model.playNext([song]) }
            Button("Add to Queue", systemImage: "text.append") { model.addToQueue([song]) }
            Button(model.isStarred(song) ? "Unfavourite" : "Favourite", systemImage: model.isStarred(song) ? "heart.slash" : "heart") {
                model.toggleStar(song)
            }
            if !model.playlists.isEmpty {
                Menu("Add to Playlist", systemImage: "music.note.list") {
                    ForEach(model.playlists, id: \.id) { playlist in
                        Button(playlist.name) { model.addToPlaylist([song], playlist: playlist) }
                    }
                }
            }
            Divider()
            IOSShareMenu(target: IOSShareTarget(song))
        }
    }

    @ViewBuilder
    private func swipeButton(_ action: SwipeAction) -> some View {
        Button {
            switch action {
            case .playNext: model.playNext([song])
            case .addToQueue: model.addToQueue([song])
            case .star: model.toggleStar(song)
            case .none: break
            }
        } label: {
            Label(action.title, systemImage: action.symbol)
        }
        .tint(action == .star ? .pink : model.palette.accentColor)
    }
}
