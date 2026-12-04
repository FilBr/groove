import AppKit
import GrooveCore
import SwiftUI

/// What a collection header can save for offline listening.
enum DownloadTarget {
    case album(AlbumDetail)
    case playlist(PlaylistDetail)

    var id: String {
        switch self {
        case .album(let a): a.id
        case .playlist(let p): p.id
        }
    }
}

/// Spotify-style download toggle for an album or playlist header.
struct DownloadButton: View {
    @Environment(AppModel.self) private var model
    let target: DownloadTarget
    let accent: Color
    @State private var confirmRemove = false
    @State private var options = false

    var body: some View {
        let state = model.downloads
        let progress = state.progress[target.id]
        let saved = state.isSaved(id: target.id)
        let paused = progress?.paused ?? false
        let failed = (progress?.failed ?? 0) > 0 && !paused
        let done = saved && progress == nil
        Button {
            if failed { model.core.downloads.retry() } else if progress != nil { options = true } else if saved { confirmRemove = true } else { save() }
        } label: {
            ZStack {
                Circle().fill(done ? AnyShapeStyle(accent) : AnyShapeStyle(.white.opacity(0.1)))
                if !done { Circle().strokeBorder(.white.opacity(0.2)) }
                if progress != nil {
                    Circle().inset(by: 1.5).stroke(.white.opacity(0.12), lineWidth: 3)
                    Circle().inset(by: 1.5)
                        .trim(from: 0, to: fraction)
                        .stroke(paused ? AnyShapeStyle(.secondary) : AnyShapeStyle(accent), style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                        .animation(.easeOut(duration: 0.3), value: fraction)
                }
                Image(systemName: paused ? "pause.fill" : failed ? "arrow.clockwise" : "arrow.down")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(done ? AnyShapeStyle(.black) : progress != nil && !paused ? AnyShapeStyle(accent) : AnyShapeStyle(.white))
            }
            .frame(width: 38, height: 38)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .help(paused ? "Download paused" : failed ? "Retry the songs that failed" : progress != nil ? "Downloading" : saved ? "Downloaded. Click to remove." : "Download for offline listening")
        .confirmationDialog(paused ? "Download paused" : "Downloading", isPresented: $options) {
            if paused {
                Button("Resume Download") { model.core.downloads.resume(collectionId: target.id) }
            } else {
                Button("Pause Download") { model.core.downloads.pause(collectionId: target.id) }
            }
            Button("Remove Download", role: .destructive) { model.core.downloads.remove(collectionId: target.id) }
        } message: {
            Text("Songs downloaded so far stay on this Mac either way.")
        }
        .confirmationDialog("Remove the downloaded copy?", isPresented: $confirmRemove) {
            Button("Remove Download", role: .destructive) { model.core.downloads.remove(collectionId: target.id) }
        } message: {
            Text("You can still stream it while online.")
        }
    }

    /// Done songs plus partly received ones, so the ring moves within a song too.
    private var fraction: CGFloat {
        guard let c = model.downloads.collection(id: target.id), !c.songIds.isEmpty else { return 0 }
        let done = c.songIds.reduce(0.0) { sum, id in
            sum + (model.downloads.hasSong(id: id) ? 1 : Double(model.downloadActive[id] ?? 0) / 100)
        }
        return min(1, done / Double(c.songIds.count))
    }

    private func save() {
        switch target {
        case .album(let a): model.core.downloads.saveAlbum(album: a)
        case .playlist(let p): model.core.downloads.savePlaylist(playlist: p)
        }
    }
}

/// "Downloading 34 of 208" under a collection header while it fetches.
struct DownloadStatus: View {
    @Environment(AppModel.self) private var model
    let id: String

    var body: some View {
        if let p = model.downloads.progress[id] {
            Text(p.paused ? "Paused · \(p.done) of \(p.total) downloaded"
                : p.failed > 0 ? "\(p.failed) couldn't download · click the button to retry" : "Downloading \(p.done + 1) of \(p.total)")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }
}

enum SongDownloadMark: Equatable {
    case waiting, saved
    case receiving(Int)
}

/// Small arrow badge before a track's artist: filled when saved, a ring while receiving, faint while waiting.
struct SongDownloadBadge: View {
    let mark: SongDownloadMark

    var body: some View {
        Group {
            switch mark {
            case .saved:
                Image(systemName: "arrow.down")
                    .font(.system(size: 7, weight: .heavy))
                    .foregroundStyle(.black)
                    .frame(width: 12, height: 12)
                    .background(Circle().fill(.tint))
            case .waiting:
                Image(systemName: "arrow.down").font(.system(size: 9, weight: .semibold)).foregroundStyle(.tertiary)
            case .receiving(let percent):
                ZStack {
                    Circle().stroke(.white.opacity(0.2), lineWidth: 1.5)
                    Circle().trim(from: 0, to: CGFloat(percent) / 100)
                        .stroke(.tint, style: StrokeStyle(lineWidth: 1.5, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                }
                .padding(1)
            }
        }
        .frame(width: 12, height: 12)
        .help(mark == .saved ? "Downloaded" : "Downloading")
    }
}

/// Header pill that limits the Library to what's downloaded; stuck on while offline.
struct DownloadedToggle: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let on = model.showDownloaded
        Button { model.downloadedOnly.toggle() } label: {
            Label("Downloaded", systemImage: "arrow.down.circle\(on ? ".fill" : "")")
                .font(.system(size: 13, weight: .semibold))
                .padding(.horizontal, 14)
                .frame(height: 32)
                .foregroundStyle(on ? .black : .white)
                .background(Capsule().fill(on ? AnyShapeStyle(.white) : AnyShapeStyle(.white.opacity(0.1))))
                .overlay(Capsule().strokeBorder(.white.opacity(on ? 0 : 0.15)))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(model.offline)
        .help(model.offline ? "Offline: only downloads are shown" : on ? "Show everything" : "Show only downloads")
    }
}

/// Albums, artists or playlists that are downloaded, rebuilt from the downloads index.
struct DownloadedLibrary: View {
    enum Kind { case albums, artists, playlists }
    @Environment(AppModel.self) private var model
    let kind: Kind

    var body: some View {
        // Read so the page refreshes as songs are saved or removed.
        let _ = (model.downloads.songIds, model.downloads.collections)
        let downloads = model.core.downloads
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                switch kind {
                case .albums:
                    let layout = Appearance.shared.libraryLayout(for: .albums)
                    let albums = downloads.albums()
                    PageHeader(kicker: "Library · Downloaded", title: "Albums") {
                        HStack(spacing: 8) {
                            LibraryLayoutMenu(kind: .albums)
                            DownloadedToggle()
                        }
                    }
                    if albums.isEmpty {
                        empty("Albums")
                    } else {
                        switch layout {
                        case .grid: TileRows(items: albums) { AlbumTile(album: $0, hovered: $1) }
                        case .compact: TileRows(items: albums, minWidth: 140, spacing: 18, rowSpacing: 24) { AlbumTile(album: $0, hovered: $1) }
                        case .list: LazyVStack(spacing: 4) { ForEach(albums, id: \.id) { AlbumListRow(album: $0) } }
                        }
                    }
                case .artists:
                    let layout = Appearance.shared.libraryLayout(for: .artists)
                    let pictures = model.client.map { c in Dictionary((c.cachedArtists() ?? []).map { ($0.id, $0.coverArt) }, uniquingKeysWith: { a, _ in a }) } ?? [:]
                    let artists = downloads.artists().map { a in Artist(id: a.id, name: a.name, albumCount: a.albumCount, coverArt: pictures[a.id] ?? nil, musicBrainzId: nil) }
                    PageHeader(kicker: "Library · Downloaded", title: "Artists") {
                        HStack(spacing: 8) {
                            LibraryLayoutMenu(kind: .artists)
                            DownloadedToggle()
                        }
                    }
                    if artists.isEmpty {
                        empty("Artists")
                    } else {
                        switch layout {
                        case .grid: TileRows(items: artists, minWidth: 150) { ArtistTile(artist: $0, hovered: $1) }
                        case .compact: TileRows(items: artists, minWidth: 120, spacing: 18, rowSpacing: 24) { ArtistTile(artist: $0, hovered: $1) }
                        case .list: LazyVStack(spacing: 4) { ForEach(artists, id: \.id) { ArtistListRow(artist: $0) } }
                        }
                    }
                case .playlists:
                    let layout = Appearance.shared.libraryLayout(for: .playlists)
                    let playlists = downloads.playlists()
                    PageHeader(kicker: "Library · Downloaded", title: "Playlists") {
                        HStack(spacing: 8) {
                            LibraryLayoutMenu(kind: .playlists)
                            DownloadedToggle()
                        }
                    }
                    if playlists.isEmpty {
                        empty("Playlists")
                    } else {
                        switch layout {
                        case .grid: TileRows(items: playlists) { PlaylistTile(playlist: $0, hovered: $1) }
                        case .compact: TileRows(items: playlists, minWidth: 140, spacing: 18, rowSpacing: 24) { PlaylistTile(playlist: $0, hovered: $1) }
                        case .list: LazyVStack(spacing: 4) { ForEach(playlists, id: \.id) { PlaylistListRow(playlist: $0) } }
                        }
                    }
                }
            }
            .padding(Metrics.pagePadding)
        }
    }

    private func empty(_ what: String) -> some View {
        ContentUnavailableView("No Downloaded \(what)", systemImage: "arrow.down.circle",
                               description: Text("Use Download on an album or playlist to listen without a connection."))
            .padding(.top, 40)
    }
}

/// Offline Home: downloaded playlists and albums plus recently played songs from the cache, the only things that play.
struct OfflineShelves: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let state = model.downloads
        let saved = state.collections.filter { c in c.songIds.contains { state.songIds.contains($0) } }
        let recent = Array(model.core.downloads.cachedSongs().filter { !state.songIds.contains($0.id) }.prefix(10))
        if !recent.isEmpty {
            VStack(alignment: .leading, spacing: 18) {
                SectionHeader(title: "Played Recently")
                TrackList(songs: recent, style: .withArtwork, details: false).padding(10).glassCard()
            }
            .padding(.horizontal, Metrics.pagePadding)
        }
        if saved.isEmpty && recent.isEmpty {
            ContentUnavailableView("You're Offline", systemImage: "icloud.slash",
                                   description: Text("Download albums and playlists to listen without a connection."))
                .padding(.top, 40)
        } else if !saved.isEmpty {
            ForEach([("Downloaded Playlists", saved.filter { !$0.isAlbum }), ("Downloaded Albums", saved.filter { $0.isAlbum })], id: \.0) { title, list in
                if !list.isEmpty {
                    VStack(alignment: .leading, spacing: 18) {
                        SectionHeader(title: title).padding(.horizontal, Metrics.pagePadding)
                        ScrollView(.horizontal) {
                            TileShelf(items: list, id: \.id) { DownloadTile(collection: $0, hovered: $1) }
                                .padding(.horizontal, Metrics.pagePadding)
                                .padding(.vertical, 6)
                        }
                        .scrollIndicators(.never)
                    }
                }
            }
        }
    }
}

private struct DownloadTile: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    let collection: DownloadedCollection
    let hovered: Bool

    var body: some View {
        let progress = model.downloads.progress[collection.id]
        VStack(alignment: .leading, spacing: 0) {
            CoverView(coverArt: collection.coverArt, size: 400, corner: 10, serverId: model.serverId(of: collection.id))
                .background { if hovered { TileShadow(corner: 10, y: 5) } }
                .overlay(alignment: .bottomTrailing) {
                    if hovered {
                        HoverPlayButton { model.play(model.core.downloads.songs(collectionId: collection.id)) }
                            .padding(10)
                            .transition(.opacity.combined(with: .scale(scale: 0.8)))
                    }
                }
                .scaleEffect(hovered ? 1.02 : 1)
            Text(collection.name).font(.display(15, weight: .semibold)).padding(.top, 10)
            Text(progress.map { $0.paused ? "Paused · \($0.done) of \($0.total)" : "Downloading \($0.done) of \($0.total)" } ?? tileLine(collection.isAlbum ? collection.artist : "Playlist"))
                .font(.system(size: 12)).foregroundStyle(.secondary).padding(.top, 3)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { router.open(collection.isAlbum ? .album(collection.id) : .playlist(collection.id)) }
        .animation(.easeOut(duration: 0.18), value: hovered)
        .contextMenu {
            Button("Play") { model.play(model.core.downloads.songs(collectionId: collection.id)) }
            if collection.paused {
                Button("Resume Download") { model.core.downloads.resume(collectionId: collection.id) }
            } else if progress != nil {
                Button("Pause Download") { model.core.downloads.pause(collectionId: collection.id) }
            }
            Button("Remove Download", role: .destructive) { model.core.downloads.remove(collectionId: collection.id) }
        }
    }
}

/// Settings rows for offline copies: space used, open the folder, remove all.
/// Shown at the foot of the sidebar while offline: what still plays, and a way back online or to the downloads.
struct OfflineBadge: View {
    @Environment(AppModel.self) private var model
    let compact: Bool
    let openDownloads: () -> Void

    var body: some View {
        let title = model.offlineOnly ? "Offline mode" : "Can't reach server"
        let detail = model.offlineOnly ? "Only downloads play. Click to go online." : "Playing downloads. Click to see them."
        Button {
            if model.offlineOnly { model.core.setOfflineOnly(on: false) } else { openDownloads() }
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "icloud.slash").font(.system(size: 14, weight: .semibold))
                if !compact {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(title).font(.system(size: 12, weight: .semibold))
                        Text(model.offlineOnly ? "Click to go online" : "Playing downloads").font(.system(size: 11)).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
            }
            .padding(.horizontal, compact ? 0 : 12)
            .padding(.vertical, 9)
            .frame(maxWidth: .infinity)
            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help("\(title). \(detail)")
        .padding(.horizontal, 10)
        .padding(.bottom, 10)
    }
}

struct DownloadsSettings: View {
    @Environment(AppModel.self) private var model
    @State private var confirm = false

    var body: some View {
        let state = model.downloads
        let unfinished = Array(state.progress.values)
        Toggle(isOn: Binding(get: { model.offlineOnly }, set: { model.core.setOfflineOnly(on: $0) })) {
            Text("Offline mode")
            Text("Plays only what's downloaded and makes no requests to your server.")
        }
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Saved downloads")
                Text(state.collections.isEmpty ? "None" :
                    "\(state.collections.count) saved · \(ByteCountFormatter.string(fromByteCount: state.bytes, countStyle: .file))")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            IconButton(title: "Show in Finder", systemImage: "folder") {
                NSWorkspace.shared.open(AppModel.downloadsFolder)
            }
            if unfinished.contains(where: { !$0.paused }) {
                IconButton(title: "Pause downloads", systemImage: "pause") {
                    model.core.downloads.pauseAll()
                }
            } else if unfinished.contains(where: { $0.paused }) {
                IconButton(title: "Resume downloads", systemImage: "play") {
                    model.core.downloads.resumeAll()
                }
            }
            IconButton(title: "Remove all downloads", systemImage: "trash", role: .destructive, enabled: !state.collections.isEmpty) {
                confirm = true
            }
        }
        .confirmationDialog("Remove all downloads?", isPresented: $confirm) {
            Button("Remove all", role: .destructive) { model.core.downloads.removeAll() }
        } message: {
            Text("You can still stream these albums and playlists while online.")
        }
    }
}

/// Size of the rolling cache of played and upcoming songs, and a way to empty it.
struct SongCacheSettings: View {
    @Environment(AppModel.self) private var model
    @State private var position = 0.0
    @State private var confirmClear = false
    private static let gb: Int64 = 1024 * 1024 * 1024
    private static let sizes: [Int64] = [0, 1, 2, 5, 10, 20].map { $0 * gb }

    var body: some View {
        let state = model.downloads
        LabeledContent("Cache limit") { Text(Self.label(size)).monospacedDigit() }
        Slider(value: $position, in: 0...Double(Self.sizes.count - 1), step: 1) {
            Text("Cache limit")
        } minimumValueLabel: {
            Text(Self.label(Self.sizes[0])).font(.caption).foregroundStyle(.secondary)
        } maximumValueLabel: {
            Text(Self.label(Self.sizes[Self.sizes.count - 1])).font(.caption).foregroundStyle(.secondary)
        } onEditingChanged: { editing in
            if !editing { model.core.setSongCacheLimit(bytes: size) }
        }
        .labelsHidden()
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Cached songs")
                Text(state.cached.isEmpty ? "Nothing cached" :
                    "\(state.cached.count) songs · \(ByteCountFormatter.string(fromByteCount: state.cacheBytes, countStyle: .file))")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            IconButton(title: "Clear song cache", systemImage: "trash", role: .destructive, enabled: !state.cached.isEmpty) {
                confirmClear = true
            }
        }
        .confirmationDialog("Clear the song cache?", isPresented: $confirmClear) {
            Button("Clear cache", role: .destructive) { model.core.downloads.clearCache() }
        }
        .onAppear {
            let limit = (model.core.songCacheLimit.value as? KotlinLong)?.int64Value ?? 0
            position = Double(Self.sizes.firstIndex(of: limit) ?? 0)
        }
    }

    private var size: Int64 { Self.sizes[min(max(Int(position.rounded()), 0), Self.sizes.count - 1)] }

    private static func label(_ size: Int64) -> String { size == 0 ? "Off" : "\(size / gb) GB" }
}
