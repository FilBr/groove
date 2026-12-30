import GrooveKit
import SwiftUI

private enum IOSSearchFilter: String, CaseIterable, Identifiable {
    case all = "All"
    case songs = "Songs"
    case artists = "Artists"
    case albums = "Albums"
    case playlists = "Playlists"
    var id: String { rawValue }
}

struct IOSSearchView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient

    @State private var query = ""
    @State private var filter: IOSSearchFilter = .all
    @State private var songs: [Song] = []
    @State private var albums: [Album] = []
    @State private var artists: [Artist] = []
    @State private var playlists: [Playlist] = []
    @State private var remoteTracks: [RemoteTrack] = []
    @State private var remoteAlbums: [RemoteAlbum] = []
    @State private var remoteArtists: [RemoteArtist] = []
    @State private var searching = false
    @State private var historyVersion = 0

    private var trimmed: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        List {
            if !trimmed.isEmpty {
                Section {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(IOSSearchFilter.allCases) { f in
                                Button {
                                    withAnimation(.snappy(duration: 0.2)) { filter = f }
                                } label: {
                                    Text(f.rawValue)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(filter == f ? .black : .white.opacity(0.85))
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 7)
                                        .background(
                                            Capsule().fill(filter == f ? .white : .white.opacity(0.1))
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                    .listRowSeparator(.hidden)
                }
            }

            if model.enabledServers.count > 1 && !model.showDownloaded {
                Section {
                    SourceFilterBar()
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                        .listRowSeparator(.hidden)
                }
            }

            if trimmed.isEmpty {
                recentHistorySection
            } else if searching && songs.isEmpty && albums.isEmpty && artists.isEmpty && playlists.isEmpty {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 160)
                    .listRowBackground(Color.clear)
            } else if songs.isEmpty && albums.isEmpty && artists.isEmpty && playlists.isEmpty && remoteTracks.isEmpty && remoteAlbums.isEmpty && remoteArtists.isEmpty {
                ContentUnavailableView.search(text: trimmed)
                    .listRowBackground(Color.clear)
            } else {
                let order = filter == .all
                    ? SearchRanking.shared.sectionOrder(query: trimmed, result: SearchResult(artist: artists, album: albums, song: songs))
                    : [.songs, .artists, .albums]
                ForEach(order, id: \.self) { kind in
                    if kind == .songs, (filter == .all || filter == .songs), !songs.isEmpty {
                        let shown = filter == .all ? Array(songs.prefix(6)) : songs
                        Section {
                            ForEach(Array(shown.enumerated()), id: \.element.id) { idx, song in
                                IOSSongRow(song: song, context: songs, index: idx, showArt: true)
                                    .listRowBackground(Color.clear)
                                    .simultaneousGesture(TapGesture().onEnded {
                                        model.core.searchHistory.addSong(song: song)
                                        historyVersion += 1
                                    })
                            }
                        } header: {
                            sectionHeader("Songs", showAll: filter == .all && songs.count > 6 ? { filter = .songs } : nil)
                        }
                    } else if kind == .albums, (filter == .all || filter == .albums), !albums.isEmpty {
                        let shown = filter == .all ? Array(albums.prefix(6)) : albums
                        Section {
                            ForEach(shown, id: \.id) { album in
                                NavigationLink(value: IOSRoute.album(album.id)) {
                                    AlbumListCard(album: album)
                                }
                                .listRowBackground(Color.clear)
                                .simultaneousGesture(TapGesture().onEnded {
                                    model.core.searchHistory.addAlbum(album: album)
                                    historyVersion += 1
                                })
                            }
                        } header: {
                            sectionHeader("Albums", showAll: filter == .all && albums.count > 6 ? { filter = .albums } : nil)
                        }
                    } else if kind == .artists, (filter == .all || filter == .artists), !artists.isEmpty {
                        let shown = filter == .all ? Array(artists.prefix(6)) : artists
                        Section {
                            ForEach(shown, id: \.id) { artist in
                                NavigationLink(value: IOSRoute.artist(artist.id)) {
                                    ArtistRowCard(artist: artist)
                                }
                                .listRowBackground(Color.clear)
                                .simultaneousGesture(TapGesture().onEnded {
                                    model.core.searchHistory.addArtist(artist: artist)
                                    historyVersion += 1
                                })
                            }
                        } header: {
                            sectionHeader("Artists", showAll: filter == .all && artists.count > 6 ? { filter = .artists } : nil)
                        }
                    }
                }
                if (filter == .all || filter == .playlists), !playlists.isEmpty {
                    let shown = filter == .all ? Array(playlists.prefix(6)) : playlists
                    Section {
                        ForEach(shown, id: \.id) { playlist in
                            NavigationLink(value: IOSRoute.playlist(playlist.id)) {
                                PlaylistRowCard(playlist: playlist)
                            }
                            .listRowBackground(Color.clear)
                            .simultaneousGesture(TapGesture().onEnded {
                                model.core.searchHistory.addPlaylist(playlist: playlist)
                                historyVersion += 1
                            })
                        }
                    } header: {
                        sectionHeader("Playlists", showAll: filter == .all && playlists.count > 6 ? { filter = .playlists } : nil)
                    }
                }

                if model.discoverShown && !model.showDownloaded {
                    remoteResultsSection
                }

                Section { Color.clear.frame(height: 84).listRowBackground(Color.clear).listRowSeparator(.hidden) }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .groovePageBackground()
        .navigationTitle("Search")
        .searchable(text: $query, prompt: "Songs, albums, artists, playlists")
        .task(id: "\(trimmed):\(model.sourceFilterKey):\(model.showDownloaded)") {
            await runSearch()
        }
    }

    @ViewBuilder
    private func sectionHeader(_ title: String, showAll: (() -> Void)? = nil) -> some View {
        HStack {
            Text(title)
            Spacer()
            if let showAll {
                Button("Show All", action: showAll)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(model.palette.accentColor)
            }
        }
    }

    @ViewBuilder
    private var remoteResultsSection: some View {
        let showSongs = (filter == .all || filter == .songs) && !remoteTracks.isEmpty
        let showAlbums = (filter == .all || filter == .albums) && !remoteAlbums.isEmpty
        if showSongs {
            Section("Not in your library · Songs") {
                ForEach(filter == .all ? Array(remoteTracks.prefix(5)) : remoteTracks, id: \.id) { track in
                    HStack(spacing: 12) {
                        CoverView(coverArt: nil, size: 120, corner: 6, url: track.imageUrl.flatMap(URL.init(string:)))
                            .frame(width: 44, height: 44)
                        let sub = [track.artist, track.albumTitle].filter { !$0.isEmpty }.joined(separator: " · ")
                        VStack(alignment: .leading, spacing: 2) {
                            Text(track.title).font(.body).lineLimit(1)
                            if !sub.isEmpty {
                                Text(sub).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                        }
                        Spacer()
                        Button {
                            model.request(track)
                        } label: {
                            Text("Request")
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Capsule().fill(.white.opacity(0.14)))
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowBackground(Color.clear)
                }
            }
        }
        if showAlbums {
            Section("Not in your library · Albums") {
                ForEach(filter == .all ? Array(remoteAlbums.prefix(6)) : remoteAlbums, id: \.id) { album in
                    HStack(spacing: 12) {
                        CoverView(coverArt: nil, size: 160, corner: 8, url: album.imageUrl.flatMap(URL.init(string:)))
                            .frame(width: 48, height: 48)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(album.title).font(.body.weight(.medium)).lineLimit(1)
                            Text([album.artist, album.typeLabel].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer()
                        Button {
                            model.request(album)
                        } label: {
                            Text("Request")
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Capsule().fill(.white.opacity(0.14)))
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowBackground(Color.clear)
                }
            }
        }
    }

    @ViewBuilder
    private var recentHistorySection: some View {
        let _ = historyVersion
        let items = model.core.searchHistory.list()
        if items.isEmpty {
            ContentUnavailableView(
                "Search Your Music",
                systemImage: "magnifyingglass",
                description: Text(model.useUnifiedLibrary ? "Search across all connected servers." : "Find songs, albums, artists, and playlists.")
            )
            .listRowBackground(Color.clear)
        } else {
            Section {
                ForEach(items, id: \.id) { item in
                    recentRow(item)
                        .listRowBackground(Color.clear)
                }
            } header: {
                HStack {
                    Text("Recent Searches")
                    Spacer()
                    Button("Clear") {
                        model.core.searchHistory.clear()
                        historyVersion += 1
                    }
                    .font(.caption)
                }
            }
        }
    }

    @ViewBuilder
    private func recentRow(_ item: RecentSearch) -> some View {
        let rowContent = HStack(spacing: 12) {
            CoverView(
                coverArt: item.coverArt,
                size: 120,
                corner: item.kind == .artist ? 999 : 6,
                serverId: model.serverId(of: item.id)
            )
            .frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(item.title).font(.body).lineLimit(1)
                let detail = [item.kind.label, item.subtitle].compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: " · ")
                if !detail.isEmpty {
                    Text(detail).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            Spacer()
            Button {
                model.core.searchHistory.remove(item: item)
                historyVersion += 1
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }

        switch item.kind {
        case .album:
            NavigationLink(value: IOSRoute.album(item.id)) { rowContent }
        case .artist:
            NavigationLink(value: IOSRoute.artist(item.id)) { rowContent }
        case .playlist:
            NavigationLink(value: IOSRoute.playlist(item.id)) { rowContent }
        case .song:
            Button {
                if let song = item.song {
                    model.core.searchHistory.add(item: item)
                    model.playSingleSong(song)
                } else {
                    query = item.title
                }
            } label: { rowContent }
            .buttonStyle(.plain)
        default:
            Button { query = item.title } label: { rowContent }.buttonStyle(.plain)
        }
    }

    private func runSearch() async {
        let q = trimmed
        guard !q.isEmpty else {
            songs = []; albums = []; artists = []; playlists = []
            remoteTracks = []; remoteAlbums = []; remoteArtists = []
            return
        }
        try? await Task.sleep(for: .milliseconds(180))
        guard !Task.isCancelled else { return }
        searching = true
        defer { searching = false }

        if model.showDownloaded {
            let local = SearchRanking.shared.rank(query: q, result: model.core.downloads.search(query: q))
            songs = local.song
            albums = local.album
            artists = local.artist
            playlists = model.core.downloads.playlists().filter { $0.name.localizedCaseInsensitiveContains(q) }
            remoteTracks = []; remoteAlbums = []; remoteArtists = []
            return
        }

        if model.useUnifiedLibrary {
            let res = model.core.library.search(query: q, filter: model.sourceFilter, limit: 50)
            let mapped = SearchResult(
                artist: res.artists.map {
                    Artist(id: $0.sourceIds.first?.encode() ?? $0.key, name: $0.name, albumCount: $0.albumCount, coverArt: $0.coverArt, musicBrainzId: $0.musicBrainzId)
                },
                album: res.albums,
                song: res.songs
            )
            let ranked = SearchRanking.shared.rank(query: q, result: mapped)
            songs = ranked.song
            albums = ranked.album
            artists = ranked.artist
            playlists = res.playlists
        } else if let found = try? await client.search(query: q) {
            let ranked = SearchRanking.shared.rank(query: q, result: found)
            songs = ranked.song
            albums = ranked.album
            artists = ranked.artist
            playlists = model.playlists.filter { $0.name.localizedCaseInsensitiveContains(q) }
        }

        if model.discoverShown, let discover = model.soulSync, !Task.isCancelled {
            if let remote = try? await discover.search(query: q), !Task.isCancelled {
                remoteTracks = remote.tracks.filter { t in !songs.contains { Names.shared.sameTrack(title: $0.title, artist: $0.artist, otherTitle: t.title, otherArtist: t.artist) } }
                remoteAlbums = remote.albums.filter { !Names.shared.owns(album: $0, albums: albums, songs: []) }
                remoteArtists = remote.artists.filter { a in !artists.contains { Names.shared.sameArtist(a: $0.name, b: a.name) } }
            }
        } else {
            remoteTracks = []; remoteAlbums = []; remoteArtists = []
        }
    }
}
