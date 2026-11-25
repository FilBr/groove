import AppKit
import GrooveCore
import SwiftUI

/// A song or album to share, by name (plus ISRC when the library knows it).
struct ShareItem {
    let title: String
    let artist: String
    var isrc: String? = nil
    var album = false

    init(title: String, artist: String, isrc: String? = nil, album: Bool = false) {
        self.title = title
        self.artist = artist
        self.isrc = isrc
        self.album = album
    }

    init(_ song: Song) { self.init(title: song.title, artist: song.artist ?? "", isrc: song.isrc.first) }
}

/// Context-menu submenu with song.link / Spotify / YouTube Music links.
struct ShareMenu: View {
    @Environment(AppModel.self) private var model
    let item: ShareItem

    var body: some View {
        Menu("Share") {
            Button("Copy Link") { model.copySongLink(item) }
            Button("Copy Spotify Link") { model.copy(model.core.searchLinks(title: item.title, artist: item.artist).spotify) }
            Button("Copy YouTube Music Link") { model.copy(model.core.searchLinks(title: item.title, artist: item.artist).youtubeMusic) }
            Divider()
            Button("Open in Spotify") { model.open(model.core.searchLinks(title: item.title, artist: item.artist).spotify) }
            OpenInYouTubeMusic(item: item)
        }
    }
}

struct OpenInYouTubeMusic: View {
    @Environment(AppModel.self) private var model
    let item: ShareItem

    var body: some View {
        Button("Open in YouTube Music") { model.open(model.core.searchLinks(title: item.title, artist: item.artist).youtubeMusic) }
    }
}

extension AppModel {
    func copy(_ link: String, toast: String = "Link copied") {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(link, forType: .string)
        showToast(toast)
    }

    func open(_ link: String) {
        if let url = URL(string: link) { NSWorkspace.shared.open(url) }
    }

    /// Copies the song.link page, which opens the song in whichever service the recipient uses.
    func copySongLink(_ item: ShareItem) {
        Task {
            let links = (try? await item.album
                ? core.albumLinks(title: item.title, artist: item.artist)
                : core.songLinks(title: item.title, artist: item.artist, isrc: item.isrc))
                ?? core.searchLinks(title: item.title, artist: item.artist)
            copy(links.best, toast: links.songLink == nil ? "Not found on song.link, copied a Spotify search link" : "Link copied")
        }
    }
}
