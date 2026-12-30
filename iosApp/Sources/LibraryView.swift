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
