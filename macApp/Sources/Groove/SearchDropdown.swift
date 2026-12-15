import GrooveKit
import SwiftUI

/// Rows of the search dropdown and the one picked with the arrow keys, shared with the search field.
@MainActor @Observable
final class SearchSuggestions {
    struct Entry: Identifiable {
        let id: String
        let title: String
        let detail: String
        var coverArt: String? = nil
        var serverId: String? = nil
        var round = false
        var icon: String? = nil
        /// Set on recent searches, which can be removed.
        var recent: RecentSearch? = nil
        let action: () -> Void
    }

    var entries: [Entry] = [] { didSet { if let h = highlight, h >= entries.count { highlight = nil } } }
    var highlight: Int?

    func move(_ step: Int) {
        guard !entries.isEmpty else { return }
        let next = (highlight ?? (step > 0 ? -1 : entries.count)) + step
        highlight = next < 0 || next >= entries.count ? nil : next
    }

    /// Runs the highlighted row; false when none is.
    func activate() -> Bool {
        guard let h = highlight, entries.indices.contains(h) else { return false }
        entries[h].action()
        return true
    }
}

/// Spotify-style dropdown under the search field: recent searches before typing, the best few matches while typing.
struct SearchDropdown: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let query: String
    let playlists: [Playlist]
    let suggestions: SearchSuggestions
    let open: (Route) -> Void
    let showAll: () -> Void
    let done: () -> Void
    @State private var result: SearchResult?
    @State private var recents: [RecentSearch] = []
    @State private var hovered: String?

    private var trimmed: String { query.trimmingCharacters(in: .whitespaces) }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if trimmed.isEmpty {
                if recents.isEmpty {
                    Text("Artists, albums, songs and playlists you open from search show up here.")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .padding(14)
                } else {
                    HStack {
                        Kicker(text: "Recent searches", size: 9).foregroundStyle(.secondary)
                        Spacer()
                        Button("Clear") { model.core.searchHistory.clear(); reload() }
                            .buttonStyle(.plain)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.top, 10)
                    .padding(.bottom, 4)
                }
            }
            ForEach(Array(suggestions.entries.enumerated()), id: \.element.id) { i, entry in
                row(entry, index: i)
            }
        }
        .padding(6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16).fill(.ultraThinMaterial))
        .background(RoundedRectangle(cornerRadius: 16).fill(.black.opacity(0.35)))
        .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(.white.opacity(0.12)))
        .shadow(color: .black.opacity(0.4), radius: 24, y: 12)
        .onAppear { recents = model.core.searchHistory.list(); rebuild() }
        .onChange(of: trimmed) { rebuild() }
        .task(id: "\(trimmed)|\(model.useUnifiedLibrary)|\(model.libraryRevision)|\(model.sourceFilterKey)") {
            if trimmed.isEmpty {
                try? await model.core.searchHistory.refresh()
                reload()
                return
            }
            let q = trimmed
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled else { return }
            let fresh: SearchResult? = if model.offline {
                model.core.downloads.search(query: q)
            } else if model.useUnifiedLibrary {
                model.core.librarySearch(query: q, filter: model.sourceFilter, limit: 20)
            } else {
                try? await client.search(query: q)
            }
            guard !Task.isCancelled, let fresh else { return }
            result = fresh
            rebuild()
        }
    }

    private func row(_ entry: SearchSuggestions.Entry, index: Int) -> some View {
        let on = suggestions.highlight == index || hovered == entry.id
        return HStack(spacing: 12) {
            if let icon = entry.icon {
                Image(systemName: icon)
                    .font(.system(size: 14, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .foregroundStyle(.secondary)
            } else {
                CoverView(coverArt: entry.coverArt, size: 120, corner: entry.round ? 999 : 5, serverId: entry.serverId)
                    .frame(width: 36, height: 36)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.title).font(.system(size: 13, weight: .medium))
                if !entry.detail.isEmpty {
                    Text(entry.detail).font(.system(size: 11)).foregroundStyle(.secondary)
                }
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            if let recent = entry.recent {
                Button { model.core.searchHistory.remove(item: recent); reload() } label: {
                    Image(systemName: "xmark").font(.system(size: 10, weight: .semibold)).frame(width: 24, height: 24).contentShape(Circle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(.secondary)
                .opacity(on ? 1 : 0.5)
                .help("Remove from recent searches")
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 5)
        .background(RoundedRectangle(cornerRadius: 10).fill(.white.opacity(on ? 0.1 : 0)))
        .contentShape(Rectangle())
        .onHover { hovered = $0 ? entry.id : (hovered == entry.id ? nil : hovered) }
        .onTapGesture { entry.action() }
    }

    private func reload() {
        recents = model.core.searchHistory.list()
        rebuild()
    }

    /// Recents before typing; while typing, a few of each kind and a last row for the full results page.
    private func rebuild() {
        let history = model.core.searchHistory
        if trimmed.isEmpty {
            suggestions.entries = recents.map { item in
                SearchSuggestions.Entry(
                    id: "recent-\(item.kind.name)-\(item.id)", title: item.title,
                    detail: [item.kind.label, item.subtitle].compactMap { $0 }.joined(separator: " · "),
                    coverArt: item.coverArt, serverId: model.serverId(of: item.id), round: item.kind == .artist, recent: item
                ) { history.add(item: item); pick(item) }
            }
            return
        }
        var entries: [SearchSuggestions.Entry] = []
        let lists: [Playlist] = if model.offline {
            model.core.downloads.playlists().filter { $0.name.localizedCaseInsensitiveContains(trimmed) }
        } else if model.useUnifiedLibrary {
            model.core.librarySearchPlaylists(query: trimmed, filter: model.sourceFilter, limit: 10)
        } else {
            playlists.filter { $0.name.localizedCaseInsensitiveContains(trimmed) }
        }
        let ranked = SearchRanking.shared.suggestions(
            query: trimmed,
            result: result ?? SearchResult(artist: [], album: [], song: []),
            playlists: lists,
            limit: 8
        )
        for hit in ranked {
            switch hit {
            case let h as SearchSuggestion.ArtistHit:
                let a = h.artist
                entries.append(.init(id: "artist-\(a.id)", title: a.name, detail: "Artist", coverArt: a.coverArt, serverId: model.serverId(of: a.id), round: true) {
                    history.addArtist(artist: a); done(); open(.artist(a.id))
                })
            case let h as SearchSuggestion.AlbumHit:
                let a = h.album
                entries.append(.init(id: "album-\(a.id)", title: a.name, detail: ["Album", a.artist].compactMap { $0 }.joined(separator: " · "), coverArt: a.coverArt, serverId: model.serverId(of: a.id)) {
                    history.addAlbum(album: a); done(); open(.album(a.id))
                })
            case let h as SearchSuggestion.SongHit:
                let s = h.song
                entries.append(.init(id: "song-\(s.id)", title: s.title, detail: ["Song", s.artist].compactMap { $0 }.joined(separator: " · "), coverArt: s.coverArt, serverId: model.serverId(of: s.id)) {
                    history.addSong(song: s); done(); model.playSingleSong(s)
                })
            case let h as SearchSuggestion.PlaylistHit:
                let p = h.playlist
                entries.append(.init(id: "playlist-\(p.id)", title: p.name, detail: "Playlist", coverArt: p.coverArt, serverId: model.serverId(of: p.id)) {
                    history.addPlaylist(playlist: p); done(); open(.playlist(p.id))
                })
            default: break
            }
        }
        entries.append(.init(id: "all", title: "Show all results for “\(trimmed)”", detail: "", icon: "magnifyingglass", action: showAll))
        suggestions.entries = entries
    }

    private func pick(_ item: RecentSearch) {
        done()
        switch item.kind {
        case .song: if let song = item.song { model.playSingleSong(song) }
        case .album: open(.album(item.id))
        case .artist: open(.artist(item.id))
        case .playlist: open(.playlist(item.id))
        default: break
        }
    }
}
