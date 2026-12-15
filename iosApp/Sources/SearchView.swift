import GrooveKit
import SwiftUI

struct IOSSearchView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient

    @State private var query = ""
    @State private var songs: [Song] = []
    @State private var albums: [Album] = []
    @State private var artists: [Artist] = []
    @State private var playlists: [Playlist] = []
    @State private var searching = false
    @State private var historyVersion = 0

    private var trimmed: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        List {
            if model.enabledServers.count > 1 && !model.showDownloaded {
                Section {
                    SourceFilterBar()
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                }
            }

            if trimmed.isEmpty {
                recentHistorySection
            } else if searching && songs.isEmpty && albums.isEmpty && artists.isEmpty {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 160)
                    .listRowBackground(Color.clear)
            } else if songs.isEmpty && albums.isEmpty && artists.isEmpty && playlists.isEmpty {
                ContentUnavailableView.search(text: trimmed)
                    .listRowBackground(Color.clear)
            } else {
                let order = SearchRanking.shared.sectionOrder(
                    query: trimmed,
                    result: SearchResult(artist: artists, album: albums, song: songs)
                )
                ForEach(order, id: \.self) { kind in
                    if kind == .songs, !songs.isEmpty {
                        Section("Songs") {
                            ForEach(Array(songs.prefix(15).enumerated()), id: \.element.id) { idx, song in
                                IOSSongRow(song: song, context: songs, index: idx, showArt: true)
                                    .listRowBackground(Color.clear)
                            }
                        }
                    } else if kind == .albums, !albums.isEmpty {
                        Section("Albums") {
                            ForEach(albums.prefix(12), id: \.id) { album in
                                NavigationLink(value: IOSRoute.album(album.id)) {
                                    AlbumListCard(album: album)
                                }
                                .listRowBackground(Color.clear)
                                .simultaneousGesture(TapGesture().onEnded {
                                    model.core.searchHistory.addAlbum(album: album)
                                    historyVersion += 1
                                })
                            }
                        }
                    } else if kind == .artists, !artists.isEmpty {
                        Section("Artists") {
                            ForEach(artists.prefix(10), id: \.id) { artist in
                                NavigationLink(value: IOSRoute.artist(artist.id)) {
                                    ArtistRowCard(artist: artist)
                                }
                                .listRowBackground(Color.clear)
                                .simultaneousGesture(TapGesture().onEnded {
                                    model.core.searchHistory.addArtist(artist: artist)
                                    historyVersion += 1
                                })
                            }
                        }
                    }
                }
                if !playlists.isEmpty {
                    Section("Playlists") {
                        ForEach(playlists.prefix(10), id: \.id) { playlist in
                            NavigationLink(value: IOSRoute.playlist(playlist.id)) {
                                PlaylistRowCard(playlist: playlist)
                            }
                            .listRowBackground(Color.clear)
                            .simultaneousGesture(TapGesture().onEnded {
                                model.core.searchHistory.addPlaylist(playlist: playlist)
                                historyVersion += 1
                            })
                        }
                    }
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
                    Button {
                        query = item.title
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "clock")
                                .foregroundStyle(.secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title).font(.body)
                                if let sub = item.subtitle, !sub.isEmpty {
                                    Text(sub).font(.caption).foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                        }
                    }
                    .buttonStyle(.plain)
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

    private func runSearch() async {
        let q = trimmed
        guard !q.isEmpty else {
            songs = []; albums = []; artists = []; playlists = []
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
            return
        }

        if model.useUnifiedLibrary {
            let res = model.core.library.search(query: q, filter: model.sourceFilter, limit: 30)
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
            return
        }

        if let remote = try? await client.search(query: q) {
            let ranked = SearchRanking.shared.rank(query: q, result: remote)
            songs = ranked.song
            albums = ranked.album
            artists = ranked.artist
            playlists = model.playlists.filter { $0.name.localizedCaseInsensitiveContains(q) }
        }
    }
}
