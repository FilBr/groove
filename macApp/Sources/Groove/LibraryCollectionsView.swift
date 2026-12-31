import GrooveKit
import SwiftUI

struct FavouritesView: View {
    @Environment(AppModel.self) private var model
    @State private var showTopRated = false
    @State private var songs: [Song] = []
    @State private var loading = true

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                PageHeader(
                    kicker: songs.isEmpty ? "Library" : "Library · \(songs.count) \(songs.count == 1 ? "song" : "songs")",
                    title: showTopRated ? "Top Rated" : "Favourites"
                ) {
                    if !songs.isEmpty {
                        HStack(spacing: 10) {
                            AccentButton(title: "Play", icon: "play.fill") { model.play(songs, at: 0) }
                            OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(songs, shuffle: true) }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)

                HStack(spacing: 8) {
                    CollectionFilterPill(title: "Favourites", selected: !showTopRated) { showTopRated = false }
                    CollectionFilterPill(title: "Top Rated", selected: showTopRated) { showTopRated = true }
                    Spacer()
                }
                .padding(.horizontal, Metrics.pagePadding)

                if loading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 200)
                } else if songs.isEmpty {
                    EmptyMessage(
                        title: showTopRated ? "No top-rated songs yet" : "No favourite songs yet",
                        detail: showTopRated ? "Rate songs 4 or 5 stars to see them collected here." : "Click the heart on any song to add it to Favourites."
                    )
                    .padding(.horizontal, Metrics.pagePadding)
                } else {
                    TrackList(songs: songs, style: .withArtwork)
                        .padding(.horizontal, Metrics.pagePadding)
                }
            }
            .padding(.bottom, 32)
        }
        .task(id: "\(showTopRated)|\(model.sourceFilterKey)|\(model.libraryRevision)|\(model.libraryVersion)") {
            await load()
        }
    }

    private func load() async {
        loading = songs.isEmpty
        if showTopRated {
            songs = model.core.topRatedSongs(filter: model.sourceFilter, minRating: 4)
        } else {
            songs = (try? await model.core.favouriteSongs(filter: model.sourceFilter)) ?? []
        }
        loading = false
    }
}

struct HistoryView: View {
    @Environment(AppModel.self) private var model
    @State private var songs: [Song] = []

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                PageHeader(
                    kicker: songs.isEmpty ? "Library" : "Library · \(songs.count) \(songs.count == 1 ? "track" : "tracks")",
                    title: "History"
                ) {
                    if !songs.isEmpty {
                        HStack(spacing: 10) {
                            AccentButton(title: "Play", icon: "play.fill") { model.play(songs, at: 0) }
                            OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(songs, shuffle: true) }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)

                if songs.isEmpty {
                    EmptyMessage(
                        title: "No listening history yet",
                        detail: "Songs you play appear here in chronological order."
                    )
                    .padding(.horizontal, Metrics.pagePadding)
                } else {
                    TrackList(songs: songs, style: .withArtwork)
                        .padding(.horizontal, Metrics.pagePadding)
                }
            }
            .padding(.bottom, 32)
        }
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)|\(model.libraryVersion)") {
            songs = model.core.recentHistorySongs(filter: model.sourceFilter)
        }
    }
}

struct GenresView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @State private var genres: [GenreSummary] = []
    @State private var loading = true

    private let columns = [GridItem(.adaptive(minimum: 210, maximum: 280), spacing: 14)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                PageHeader(
                    kicker: genres.isEmpty ? "Library" : "Library · \(genres.count) \(genres.count == 1 ? "genre" : "genres")",
                    title: "Genres"
                )
                .padding(.horizontal, Metrics.pagePadding)

                if loading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 200)
                } else if genres.isEmpty {
                    EmptyMessage(title: "No genres indexed", detail: "Genres appear once your library finishes syncing.")
                        .padding(.horizontal, Metrics.pagePadding)
                } else {
                    LazyVGrid(columns: columns, spacing: 14) {
                        ForEach(genres, id: \.name) { genre in
                            CollectionBucketCard(
                                title: genre.name,
                                subtitle: bucketSubtitle(albums: Int(genre.albumCount), songs: Int(genre.songCount)),
                                coverArt: genre.coverArt,
                                serverId: genre.coverArtServerId
                            ) {
                                router.open(.genre(genre.name))
                            }
                        }
                    }
                    .padding(.horizontal, Metrics.pagePadding)
                }
            }
            .padding(.bottom, 32)
        }
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)|\(model.libraryVersion)") {
            loading = genres.isEmpty
            genres = (try? await model.core.libraryGenres(filter: model.sourceFilter)) ?? []
            loading = false
        }
    }
}

struct YearsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @State private var decades: [YearBucket] = []

    private let columns = [GridItem(.adaptive(minimum: 210, maximum: 280), spacing: 14)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                PageHeader(
                    kicker: decades.isEmpty ? "Library" : "Library · \(decades.count) \(decades.count == 1 ? "decade" : "decades")",
                    title: "Years"
                )
                .padding(.horizontal, Metrics.pagePadding)

                if decades.isEmpty {
                    EmptyMessage(title: "No release years indexed", detail: "Decades appear once your library finishes syncing.")
                        .padding(.horizontal, Metrics.pagePadding)
                } else {
                    LazyVGrid(columns: columns, spacing: 14) {
                        ForEach(decades, id: \.decade) { bucket in
                            CollectionBucketCard(
                                title: bucket.label,
                                subtitle: bucketSubtitle(albums: Int(bucket.albumCount), songs: Int(bucket.songCount)),
                                coverArt: bucket.coverArt,
                                serverId: bucket.coverArtServerId
                            ) {
                                router.open(.decade(Int(bucket.decade)))
                            }
                        }
                    }
                    .padding(.horizontal, Metrics.pagePadding)
                }
            }
            .padding(.bottom, 32)
        }
        .task(id: "\(model.sourceFilterKey)|\(model.libraryRevision)|\(model.libraryVersion)") {
            decades = model.core.libraryDecades(filter: model.sourceFilter)
        }
    }
}

struct GenreDetailView: View {
    @Environment(AppModel.self) private var model
    let name: String
    @State private var albums: [Album] = []
    @State private var songs: [Song] = []
    @State private var loading = true

    var body: some View {
        CollectionDetailScroll(kicker: "Genre", title: name, albums: albums, songs: songs, loading: loading)
            .task(id: "\(name)|\(model.sourceFilterKey)|\(model.libraryRevision)") {
                loading = songs.isEmpty && albums.isEmpty
                albums = model.core.genreAlbums(genre: name, filter: model.sourceFilter)
                songs = (try? await model.core.genreSongs(genre: name, filter: model.sourceFilter)) ?? []
                loading = false
            }
    }
}

struct DecadeDetailView: View {
    @Environment(AppModel.self) private var model
    let decade: Int
    @State private var albums: [Album] = []
    @State private var songs: [Song] = []

    var body: some View {
        CollectionDetailScroll(kicker: "Decade", title: "\(decade)s", albums: albums, songs: songs, loading: false)
            .task(id: "\(decade)|\(model.sourceFilterKey)|\(model.libraryRevision)") {
                albums = model.core.decadeAlbums(decade: Int32(decade), filter: model.sourceFilter)
                songs = model.core.decadeSongs(decade: Int32(decade), filter: model.sourceFilter)
            }
    }
}

private struct CollectionDetailScroll: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    let kicker: String
    let title: String
    let albums: [Album]
    let songs: [Song]
    let loading: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                PageHeader(
                    kicker: songs.isEmpty ? kicker : "\(kicker) · \(songs.count) \(songs.count == 1 ? "song" : "songs")",
                    title: title
                ) {
                    if !songs.isEmpty {
                        HStack(spacing: 10) {
                            AccentButton(title: "Play", icon: "play.fill") { model.play(songs, at: 0) }
                            OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(songs, shuffle: true) }
                        }
                    }
                }
                .padding(.horizontal, Metrics.pagePadding)

                if loading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 200)
                } else if albums.isEmpty && songs.isEmpty {
                    EmptyMessage(title: "Nothing here yet", detail: "No matching albums or songs found.")
                        .padding(.horizontal, Metrics.pagePadding)
                } else {
                    if !albums.isEmpty {
                        VStack(alignment: .leading, spacing: 14) {
                            Text("Albums")
                                .font(.display(20))
                                .padding(.horizontal, Metrics.pagePadding)
                            ScrollView(.horizontal, showsIndicators: false) {
                                LazyHStack(alignment: .top, spacing: 16) {
                                    ForEach(albums, id: \.id) { album in
                                        AlbumTile(album: album).frame(width: 160)
                                    }
                                }
                                .padding(.horizontal, Metrics.pagePadding)
                            }
                        }
                    }
                    if !songs.isEmpty {
                        VStack(alignment: .leading, spacing: 14) {
                            Text("Songs")
                                .font(.display(20))
                                .padding(.horizontal, Metrics.pagePadding)
                            TrackList(songs: songs, style: .withArtwork)
                                .padding(.horizontal, Metrics.pagePadding)
                        }
                    }
                }
            }
            .padding(.bottom, 32)
        }
    }
}

private struct CollectionBucketCard: View {
    @Environment(AppModel.self) private var model
    let title: String
    let subtitle: String
    let coverArt: String?
    let serverId: String?
    let action: () -> Void
    @State private var hover = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                if let coverArt {
                    CoverView(coverArt: coverArt, size: 160, corner: 8, serverId: serverId)
                        .frame(width: 48, height: 48)
                } else {
                    RoundedRectangle(cornerRadius: 8)
                        .fill(model.palette.accentColor.opacity(0.22))
                        .frame(width: 48, height: 48)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14.5, weight: .semibold))
                        .lineLimit(1)
                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
            }
            .padding(12)
            .background(
                LinearGradient(
                    colors: [model.palette.accentColor.opacity(hover ? 0.28 : 0.16), .clear],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .glassCard(radius: 16)
        }
        .buttonStyle(.plain)
        .onHover { hover = $0 }
    }
}

private struct CollectionFilterPill: View {
    let title: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12.5, weight: .semibold))
                .foregroundStyle(selected ? .black : .white.opacity(0.85))
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(selected ? Color.white : Color.white.opacity(0.09), in: Capsule())
        }
        .buttonStyle(.plain)
    }
}

private struct EmptyMessage: View {
    let title: String
    let detail: String

    var body: some View {
        ContentUnavailableView(title, systemImage: "music.note", description: Text(detail))
            .frame(maxWidth: .infinity, minHeight: 200)
    }
}

private func bucketSubtitle(albums: Int, songs: Int) -> String {
    var parts: [String] = []
    if albums > 0 { parts.append("\(albums) \(albums == 1 ? "album" : "albums")") }
    if songs > 0 { parts.append("\(songs) \(songs == 1 ? "song" : "songs")") }
    return parts.joined(separator: " · ")
}
