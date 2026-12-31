import GrooveKit
import SwiftUI

struct IOSLibraryView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @AppStorage(UIKey.albumSort) private var albumSortRaw = GrooveKit.AlbumSort.alphabeticalByName.rawValue

    let client: SubsonicClient
    @State private var section: LibrarySectionKind
    @State private var albums: [Album] = []
    @State private var hasMoreAlbums = false
    @State private var loadingMoreAlbums = false
    @State private var artists: [Artist] = []
    @State private var playlists: [Playlist] = []
    @State private var loading = false

    init(client: SubsonicClient, initialSection: LibrarySectionKind = .albums) {
        self.client = client
        _section = State(initialValue: initialSection)
    }

    private var currentSort: GrooveKit.AlbumSort {
        GrooveKit.AlbumSort(rawValue: albumSortRaw) ?? .alphabeticalByName
    }

    private var gridColumns: [GridItem] {
        let layout = Appearance.shared.libraryLayout(for: section)
        if sizeClass == .regular {
            let minWidth: CGFloat = layout == .compact ? 140 : 176
            return [GridItem(.adaptive(minimum: minWidth, maximum: 230), spacing: 16)]
        }
        let count = layout == .compact ? 3 : 2
        return Array(repeating: GridItem(.flexible(), spacing: 14), count: count)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if sizeClass == .regular {
                    HStack(spacing: 14) {
                        Picker("Section", selection: $section) {
                            ForEach(LibrarySectionKind.allCases) { kind in
                                Text(kind.title).tag(kind)
                            }
                        }
                        .pickerStyle(.segmented)
                        .frame(maxWidth: 340)

                        Spacer(minLength: 8)
                        filterControls
                    }
                } else {
                    Picker("Section", selection: $section) {
                        ForEach(LibrarySectionKind.allCases) { kind in
                            Text(kind.title).tag(kind)
                        }
                    }
                    .pickerStyle(.segmented)
                    filterRow
                }

                if model.enabledServers.count > 1 && !model.showDownloaded {
                    SourceFilterBar()
                }

                if !model.showDownloaded {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            quickCollectionLink("Favourites", icon: "heart.fill", route: .favourites)
                            quickCollectionLink("Top Rated", icon: "star.fill", route: .topRated)
                            quickCollectionLink("Genres", icon: "guitars", route: .genres)
                            quickCollectionLink("Years", icon: "calendar", route: .years)
                            quickCollectionLink("History", icon: "clock.arrow.circlepath", route: .history)
                        }
                    }
                }

                switch section {
                case .albums:
                    albumsContent
                case .artists:
                    artistsContent
                case .playlists:
                    playlistsContent
                }
            }
            .grooveHorizontalPagePadding()
            .padding(.top, 8)
            .padding(.bottom, 20)
        }
        .groovePageBackground()
        .navigationTitle("Library")
        .refreshable { await load() }
        .task(id: "\(section.rawValue):\(albumSortRaw):\(model.showDownloaded):\(model.sourceFilterKey):\(model.libraryVersion):\(model.libraryRevision)") {
            await load()
        }
    }

    private func quickCollectionLink(_ title: String, icon: String, route: IOSRoute) -> some View {
        NavigationLink(value: route) {
            Label(title, systemImage: icon)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white.opacity(0.9))
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(.white.opacity(0.1), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var filterRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            filterControls
        }
    }

    private var filterControls: some View {
        HStack(spacing: 10) {
            FilterChip(title: "Downloaded", selected: model.showDownloaded) {
                if !model.offline { model.downloadedOnly.toggle() }
            }
            .opacity(model.offline ? 0.7 : 1)

            if section == .albums && !model.showDownloaded {
                Menu {
                    ForEach(GrooveKit.AlbumSort.allCases) { sort in
                        Button {
                            albumSortRaw = sort.rawValue
                        } label: {
                            if sort == currentSort {
                                Label(sort.title, systemImage: "checkmark")
                            } else {
                                Text(sort.title)
                            }
                        }
                    }
                } label: {
                    Label(currentSort.title, systemImage: "arrow.up.arrow.down")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .frame(height: 32)
                        .background(Capsule().fill(.white.opacity(0.1)))
                }
            }

            Menu {
                ForEach(LibraryLayout.allCases) { layout in
                    Button {
                        Appearance.shared.setLibraryLayout(layout, for: section)
                    } label: {
                        Label(layout.title, systemImage: layout.symbol)
                    }
                }
            } label: {
                let layout = Appearance.shared.libraryLayout(for: section)
                Image(systemName: layout.symbol)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 34, height: 32)
                    .background(Capsule().fill(.white.opacity(0.1)))
            }
        }
    }

    @ViewBuilder
    private var albumsContent: some View {
        let layout = Appearance.shared.libraryLayout(for: .albums)
        if albums.isEmpty && !loading {
            ContentUnavailableView("No Albums", systemImage: "square.stack", description: Text(model.showDownloaded ? "Download albums to see them here." : "No albums found."))
                .padding(.top, 40)
        } else if layout == .list {
            LazyVStack(spacing: 6) {
                ForEach(albums, id: \.id) { album in
                    NavigationLink(value: IOSRoute.album(album.id)) {
                        AlbumListCard(album: album)
                    }
                    .buttonStyle(.plain)
                    .onAppear {
                        if album.id == albums.last?.id { Task { await loadMoreAlbums() } }
                    }
                }
            }
        } else {
            LazyVGrid(columns: gridColumns, spacing: 18) {
                ForEach(albums, id: \.id) { album in
                    NavigationLink(value: IOSRoute.album(album.id)) {
                        AlbumTileCard(album: album)
                    }
                    .buttonStyle(.plain)
                    .onAppear {
                        if album.id == albums.last?.id { Task { await loadMoreAlbums() } }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var artistsContent: some View {
        let layout = Appearance.shared.libraryLayout(for: .artists)
        if artists.isEmpty && !loading {
            ContentUnavailableView("No Artists", systemImage: "music.mic", description: Text(model.showDownloaded ? "Download albums to see artists offline." : "No artists found."))
                .padding(.top, 40)
        } else if layout == .list {
            LazyVStack(spacing: 6) {
                ForEach(artists, id: \.id) { artist in
                    NavigationLink(value: IOSRoute.artist(artist.id)) {
                        ArtistRowCard(artist: artist)
                    }
                    .buttonStyle(.plain)
                }
            }
        } else {
            LazyVGrid(columns: gridColumns, spacing: 18) {
                ForEach(artists, id: \.id) { artist in
                    NavigationLink(value: IOSRoute.artist(artist.id)) {
                        VStack(spacing: 6) {
                            CoverView(coverArt: artist.coverArt, size: 300, corner: 100, serverId: model.serverId(of: artist.id))
                            Text(artist.name)
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                            if artist.albumCount > 0 {
                                Text("\(artist.albumCount) album" + (artist.albumCount == 1 ? "" : "s"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    @ViewBuilder
    private var playlistsContent: some View {
        let layout = Appearance.shared.libraryLayout(for: .playlists)
        if playlists.isEmpty && !loading {
            ContentUnavailableView("No Playlists", systemImage: "music.note.list", description: Text(model.showDownloaded ? "Download playlists to see them offline." : "No playlists found."))
                .padding(.top, 40)
        } else if layout == .list {
            LazyVStack(spacing: 6) {
                ForEach(playlists, id: \.id) { playlist in
                    NavigationLink(value: IOSRoute.playlist(playlist.id)) {
                        PlaylistRowCard(playlist: playlist)
                    }
                    .buttonStyle(.plain)
                }
            }
        } else {
            LazyVGrid(columns: gridColumns, spacing: 18) {
                ForEach(playlists, id: \.id) { playlist in
                    NavigationLink(value: IOSRoute.playlist(playlist.id)) {
                        VStack(alignment: .leading, spacing: 6) {
                            CoverView(coverArt: playlist.coverArt, size: 360, corner: 10, serverId: model.serverId(of: playlist.id))
                            Text(playlist.name)
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                            Text("\(playlist.songCount) song" + (playlist.songCount == 1 ? "" : "s"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                    .contextMenu {
                        Button("Play", systemImage: "play.fill") { model.playPlaylist(playlist.id) }
                        Button("Shuffle", systemImage: "shuffle") { model.playPlaylist(playlist.id, shuffle: true) }
                    }
                }
            }
        }
    }

    private func load() async {
        loading = true
        defer { loading = false }

        if model.showDownloaded {
            albums = model.core.downloads.albums()
            artists = model.core.downloads.artists()
            playlists = model.core.downloads.playlists()
            return
        }

        if model.useUnifiedLibrary {
            switch section {
            case .albums:
                albums = model.core.libraryAlbums(sortType: currentSort.rawValue, filter: model.sourceFilter, limit: 2000, offset: 0)
            case .artists:
                artists = model.core.libraryArtists(filter: model.sourceFilter)
            case .playlists:
                playlists = model.core.libraryPlaylists(filter: model.sourceFilter)
            }
            return
        }

        switch section {
        case .albums:
            let page = (try? await client.albumList(type: currentSort.rawValue, size: 120, offset: 0)) ?? []
            albums = page
            hasMoreAlbums = page.count == 120
        case .artists:
            artists = (try? await client.artists()) ?? []
        case .playlists:
            let remote = (try? await client.playlists()) ?? []
            playlists = remote
            model.playlists = remote
        }
    }

    private func loadMoreAlbums() async {
        guard hasMoreAlbums, !loadingMoreAlbums, !model.showDownloaded, !model.useUnifiedLibrary else { return }
        loadingMoreAlbums = true
        defer { loadingMoreAlbums = false }
        let page = (try? await client.albumList(type: currentSort.rawValue, size: 120, offset: Int32(albums.count))) ?? []
        let existing = Set(albums.map(\.id))
        let fresh = page.filter { !existing.contains($0.id) }
        albums += fresh
        hasMoreAlbums = page.count == 120 && !fresh.isEmpty
    }
}

struct SourceFilterBar: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let selected = model.sourceFilter.serverIds
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                FilterChip(title: "All Sources", selected: selected.isEmpty) {
                    model.setSourceFilter([])
                }
                ForEach(model.enabledServers, id: \.id) { server in
                    FilterChip(title: server.name, selected: selected.contains(server.id)) {
                        if selected == [server.id] {
                            model.setSourceFilter([])
                        } else {
                            model.setSourceFilter([server.id])
                        }
                    }
                }
            }
        }
    }
}

struct IOSFavouritesView: View {
    @Environment(AppModel.self) private var model
    @State private var showTopRated: Bool
    @State private var songs: [Song] = []
    @State private var loading = true

    init(initialTopRated: Bool = false) {
        _showTopRated = State(initialValue: initialTopRated)
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 12) {
                    Picker("View", selection: $showTopRated) {
                        Text("Favourites").tag(false)
                        Text("Top Rated").tag(true)
                    }
                    .pickerStyle(.segmented)

                    if !songs.isEmpty {
                        HStack(spacing: 12) {
                            Button { model.play(songs, at: 0) } label: {
                                Label("Play", systemImage: "play.fill")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(model.palette.accentColor, in: Capsule())
                                    .foregroundStyle(model.palette.onAccent)
                            }
                            .buttonStyle(.plain)

                            Button { model.play(songs, shuffle: true) } label: {
                                Label("Shuffle", systemImage: "shuffle")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(.white.opacity(0.12), in: Capsule())
                                    .foregroundStyle(.white)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
            }

            if loading {
                ProgressView().frame(maxWidth: .infinity, minHeight: 160).listRowBackground(Color.clear)
            } else if songs.isEmpty {
                ContentUnavailableView(
                    showTopRated ? "No Top-Rated Songs" : "No Favourite Songs",
                    systemImage: showTopRated ? "star" : "heart",
                    description: Text(showTopRated ? "Rate songs 4 or 5 stars to collect them here." : "Tap the heart on any song to add it to Favourites.")
                )
                .listRowBackground(Color.clear)
            } else {
                ForEach(Array(songs.enumerated()), id: \.offset) { idx, song in
                    IOSSongRow(song: song, context: songs, index: idx, showArt: true)
                        .listRowBackground(Color.clear)
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationTitle(showTopRated ? "Top Rated" : "Favourites")
        .task(id: "\(showTopRated)|\(model.sourceFilterKey)|\(model.libraryRevision)") {
            loading = songs.isEmpty
            if showTopRated {
                songs = model.core.topRatedSongs(filter: model.sourceFilter, minRating: 4)
            } else {
                songs = (try? await model.core.favouriteSongs(filter: model.sourceFilter)) ?? []
            }
            loading = false
        }
    }
}

struct IOSHistoryView: View {
    @Environment(AppModel.self) private var model
    @State private var songs: [Song] = []

    var body: some View {
        List {
            if !songs.isEmpty {
                Section {
                    HStack(spacing: 12) {
                        Button { model.play(songs, at: 0) } label: {
                            Label("Play", systemImage: "play.fill")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(model.palette.accentColor, in: Capsule())
                                .foregroundStyle(model.palette.onAccent)
                        }
                        .buttonStyle(.plain)

                        Button { model.play(songs, shuffle: true) } label: {
                            Label("Shuffle", systemImage: "shuffle")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(.white.opacity(0.12), in: Capsule())
                                .foregroundStyle(.white)
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }
            }

            if songs.isEmpty {
                ContentUnavailableView("No Listening History", systemImage: "clock.arrow.circlepath", description: Text("Songs you play appear here in chronological order."))
                    .listRowBackground(Color.clear)
            } else {
                ForEach(Array(songs.enumerated()), id: \.offset) { idx, song in
                    IOSSongRow(song: song, context: songs, index: idx, showArt: true)
                        .listRowBackground(Color.clear)
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationTitle("History")
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)") {
            songs = model.core.recentHistorySongs(filter: model.sourceFilter)
        }
    }
}

struct IOSGenresView: View {
    @Environment(AppModel.self) private var model
    @State private var genres: [GenreSummary] = []
    @State private var loading = true

    private let columns = [GridItem(.adaptive(minimum: 155, maximum: 240), spacing: 12)]

    var body: some View {
        ScrollView {
            if loading {
                ProgressView().frame(maxWidth: .infinity, minHeight: 200)
            } else if genres.isEmpty {
                ContentUnavailableView("No Genres Indexed", systemImage: "guitars", description: Text("Genres appear once your library finishes syncing."))
                    .padding(.top, 40)
            } else {
                LazyVGrid(columns: columns, spacing: 12) {
                    ForEach(genres, id: \.name) { genre in
                        NavigationLink(value: IOSRoute.genre(genre.name)) {
                            IOSCollectionBucketCard(
                                title: genre.name,
                                subtitle: iosBucketSubtitle(albums: Int(genre.albumCount), songs: Int(genre.songCount)),
                                coverArt: genre.coverArt,
                                serverId: genre.coverArtServerId
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .grooveHorizontalPagePadding()
                .padding(.vertical, 12)
            }
        }
        .groovePageBackground()
        .navigationTitle("Genres")
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)") {
            loading = genres.isEmpty
            genres = (try? await model.core.libraryGenres(filter: model.sourceFilter)) ?? []
            loading = false
        }
    }
}

struct IOSYearsView: View {
    @Environment(AppModel.self) private var model
    @State private var decades: [YearBucket] = []

    private let columns = [GridItem(.adaptive(minimum: 155, maximum: 240), spacing: 12)]

    var body: some View {
        ScrollView {
            if decades.isEmpty {
                ContentUnavailableView("No Release Years", systemImage: "calendar", description: Text("Decades appear once your library finishes syncing."))
                    .padding(.top, 40)
            } else {
                LazyVGrid(columns: columns, spacing: 12) {
                    ForEach(decades, id: \.decade) { bucket in
                        NavigationLink(value: IOSRoute.decade(Int(bucket.decade))) {
                            IOSCollectionBucketCard(
                                title: bucket.label,
                                subtitle: iosBucketSubtitle(albums: Int(bucket.albumCount), songs: Int(bucket.songCount)),
                                coverArt: bucket.coverArt,
                                serverId: bucket.coverArtServerId
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .grooveHorizontalPagePadding()
                .padding(.vertical, 12)
            }
        }
        .groovePageBackground()
        .navigationTitle("Years")
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)") {
            decades = model.core.libraryDecades(filter: model.sourceFilter)
        }
    }
}

struct IOSGenreDetailView: View {
    @Environment(AppModel.self) private var model
    let name: String
    @State private var albums: [Album] = []
    @State private var songs: [Song] = []
    @State private var loading = true

    var body: some View {
        IOSCollectionDetailView(title: name, albums: albums, songs: songs, loading: loading)
            .task(id: "\(name)|\(model.sourceFilterKey)|\(model.libraryRevision)") {
                loading = songs.isEmpty && albums.isEmpty
                albums = model.core.genreAlbums(genre: name, filter: model.sourceFilter)
                songs = (try? await model.core.genreSongs(genre: name, filter: model.sourceFilter)) ?? []
                loading = false
            }
    }
}

struct IOSDecadeDetailView: View {
    @Environment(AppModel.self) private var model
    let decade: Int
    @State private var albums: [Album] = []
    @State private var songs: [Song] = []

    var body: some View {
        IOSCollectionDetailView(title: "\(decade)s", albums: albums, songs: songs, loading: false)
            .task(id: "\(decade)|\(model.sourceFilterKey)|\(model.libraryRevision)") {
                albums = model.core.decadeAlbums(decade: Int32(decade), filter: model.sourceFilter)
                songs = model.core.decadeSongs(decade: Int32(decade), filter: model.sourceFilter)
            }
    }
}

private struct IOSCollectionDetailView: View {
    @Environment(AppModel.self) private var model
    let title: String
    let albums: [Album]
    let songs: [Song]
    let loading: Bool

    var body: some View {
        List {
            if !songs.isEmpty {
                Section {
                    HStack(spacing: 12) {
                        Button { model.play(songs, at: 0) } label: {
                            Label("Play", systemImage: "play.fill")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(model.palette.accentColor, in: Capsule())
                                .foregroundStyle(model.palette.onAccent)
                        }
                        .buttonStyle(.plain)

                        Button { model.play(songs, shuffle: true) } label: {
                            Label("Shuffle", systemImage: "shuffle")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(.white.opacity(0.12), in: Capsule())
                                .foregroundStyle(.white)
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }
            }

            if loading {
                ProgressView().frame(maxWidth: .infinity, minHeight: 160).listRowBackground(Color.clear)
            } else if albums.isEmpty && songs.isEmpty {
                ContentUnavailableView("Nothing Here Yet", systemImage: "music.note")
                    .listRowBackground(Color.clear)
            } else {
                if !albums.isEmpty {
                    Section("Albums") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(alignment: .top, spacing: 14) {
                                ForEach(albums, id: \.id) { album in
                                    NavigationLink(value: IOSRoute.album(album.id)) {
                                        AlbumTileCard(album: album)
                                            .frame(width: 144)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.vertical, 4)
                        }
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                    }
                }
                if !songs.isEmpty {
                    Section("Songs") {
                        ForEach(Array(songs.enumerated()), id: \.offset) { idx, song in
                            IOSSongRow(song: song, context: songs, index: idx, showArt: true)
                                .listRowBackground(Color.clear)
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationTitle(title)
    }
}

private struct IOSCollectionBucketCard: View {
    @Environment(AppModel.self) private var model
    let title: String
    let subtitle: String
    let coverArt: String?
    let serverId: String?

    var body: some View {
        HStack(spacing: 10) {
            if let coverArt {
                CoverView(coverArt: coverArt, size: 120, corner: 8, serverId: serverId)
                    .frame(width: 44, height: 44)
            } else {
                RoundedRectangle(cornerRadius: 8)
                    .fill(model.palette.accentColor.opacity(0.22))
                    .frame(width: 44, height: 44)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 2)
        }
        .padding(10)
        .background(
            LinearGradient(
                colors: [model.palette.accentColor.opacity(0.18), .clear],
                startPoint: .leading,
                endPoint: .trailing
            )
        )
        .glassCard(radius: 14)
    }
}

private func iosBucketSubtitle(albums: Int, songs: Int) -> String {
    var parts: [String] = []
    if albums > 0 { parts.append("\(albums) \(albums == 1 ? "album" : "albums")") }
    if songs > 0 { parts.append("\(songs) \(songs == 1 ? "song" : "songs")") }
    return parts.joined(separator: " · ")
}

struct ArtistRowCard: View {
    @Environment(AppModel.self) private var model
    let artist: Artist

    var body: some View {
        HStack(spacing: 12) {
            CoverView(coverArt: artist.coverArt, size: 120, corner: 24, serverId: model.serverId(of: artist.id))
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 2) {
                Text(artist.name).font(.body.weight(.medium)).lineLimit(1)
                if artist.albumCount > 0 {
                    Text("\(artist.albumCount) albums").font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}
