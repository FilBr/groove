import AppKit
import NaviCore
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

/// Download / progress / downloaded pill for an album or playlist header.
struct DownloadButton: View {
    @Environment(AppModel.self) private var model
    let target: DownloadTarget
    @State private var confirmRemove = false

    var body: some View {
        let state = model.downloads
        let progress = state.progress[target.id]
        Group {
            if let progress {
                OutlineButton(title: progress.failed > 0 ? "\(progress.failed) failed · Retry" : "Downloading \(progress.done)/\(progress.total)",
                              icon: progress.failed > 0 ? "exclamationmark.arrow.circlepath" : "arrow.down.circle") {
                    if progress.failed > 0 { model.core.downloads.retry() } else { confirmRemove = true }
                }
            } else if state.isSaved(id: target.id) {
                OutlineButton(title: "Downloaded", icon: "checkmark.circle.fill") { confirmRemove = true }
            } else {
                OutlineButton(title: "Download", icon: "arrow.down.circle") { save() }
            }
        }
        .help(state.isSaved(id: target.id) ? "Saved for offline listening. Click to remove." : "Save for offline listening")
        .confirmationDialog("Remove the downloaded copy?", isPresented: $confirmRemove) {
            Button("Remove Download", role: .destructive) { model.core.downloads.remove(collectionId: target.id) }
        } message: {
            Text("You can still stream it while online.")
        }
    }

    private func save() {
        switch target {
        case .album(let a): model.core.downloads.saveAlbum(album: a)
        case .playlist(let p): model.core.downloads.savePlaylist(playlist: p)
        }
    }
}

struct DownloadsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let state = model.downloads
        if state.collections.isEmpty {
            ContentUnavailableView("No Downloads", systemImage: "arrow.down.circle",
                                   description: Text("Use Download on an album or playlist to listen without a connection."))
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    PageHeader(kicker: "Library", title: "Downloads") {
                        Text(ByteCountFormatter.string(fromByteCount: state.bytes, countStyle: .file))
                            .font(.system(size: 13)).foregroundStyle(.secondary)
                    }
                    TileRows(items: state.collections) { DownloadTile(collection: $0, hovered: $1) }
                }
                .padding(Metrics.pagePadding)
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
            CoverView(coverArt: collection.coverArt, size: 400, corner: 10)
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
            Text(progress.map { "Downloading \($0.done)/\($0.total)" } ?? tileLine(collection.isAlbum ? collection.artist : "Playlist"))
                .font(.system(size: 12)).foregroundStyle(.secondary).padding(.top, 3)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture { router.open(collection.isAlbum ? .album(collection.id) : .playlist(collection.id)) }
        .animation(.easeOut(duration: 0.18), value: hovered)
        .contextMenu {
            Button("Play") { model.play(model.core.downloads.songs(collectionId: collection.id)) }
            Button("Remove Download", role: .destructive) { model.core.downloads.remove(collectionId: collection.id) }
        }
    }
}

/// Settings rows for offline copies: space used, open the folder, remove all.
struct DownloadsSettings: View {
    @Environment(AppModel.self) private var model
    @State private var confirm = false

    var body: some View {
        let state = model.downloads
        LabeledContent("Downloads") {
            Text(state.collections.isEmpty ? "None" :
                "\(state.collections.count) saved · \(ByteCountFormatter.string(fromByteCount: state.bytes, countStyle: .file))")
        }
        HStack {
            Button("Show in Finder") { NSWorkspace.shared.open(AppModel.downloadsFolder) }
            Button("Remove All Downloads", role: .destructive) { confirm = true }.disabled(state.collections.isEmpty)
        }
        .confirmationDialog("Remove all downloads?", isPresented: $confirm) {
            Button("Remove All", role: .destructive) { model.core.downloads.removeAll() }
        }
    }
}
