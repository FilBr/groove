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
            Button("Copy Spotify Link") { Task { model.copy(await model.spotifyLink(item)) } }
            Button("Copy YouTube Music Link") { Task { model.copy(await model.youTubeMusicLink(item)) } }
            Divider()
            Button("Open in Spotify") { Task { model.open(await model.spotifyLink(item)) } }
            OpenInYouTubeMusic(item: item)
        }
    }
}

struct OpenInYouTubeMusic: View {
    @Environment(AppModel.self) private var model
    let item: ShareItem

    var body: some View {
        Button("Open in YouTube Music") { Task { model.open(await model.youTubeMusicLink(item)) } }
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
            if let page = links?.songLink {
                copy(page)
            } else {
                copy(await spotifyLink(item), toast: "Not found on song.link, copied a Spotify link")
            }
        }
    }

    /// The Spotify page when the Spotify keys are set (Settings → Integrations), else a Spotify search.
    func spotifyLink(_ item: ShareItem) async -> String {
        (try? await core.spotifyLink(title: item.title, artist: item.artist, isrc: item.isrc, album: item.album))
            ?? core.searchLinks(title: item.title, artist: item.artist).spotify
    }

    /// The YouTube Music page when the YouTube key is set, else a YouTube Music search.
    func youTubeMusicLink(_ item: ShareItem) async -> String {
        (try? await core.youTubeMusicLink(title: item.title, artist: item.artist, album: item.album))
            ?? core.searchLinks(title: item.title, artist: item.artist).youtubeMusic
    }
}
