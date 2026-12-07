import GrooveKit
import SwiftUI

enum TrackStyle {
    case numbered(albumArtist: String?)
    case withArtwork
}

/// Track rows separated by hairlines: double-click to play, the hover play button needs one click.
/// With details on, rows also show favourite, plays, rating and audio format when there's room.
struct TrackList: View {
    @Environment(AppModel.self) private var model
    @Environment(\.searchHistory) private var searchHistory
    let songs: [Song]
    let style: TrackStyle
    var details = true
    var sources = true
    var showsArtist = true
    /// Ids of rows shown faded: versions skipped when shuffling (Settings → Playback).
    var dimmed: Set<String> = []
    /// Set on playlist pages: removes the entries at the given positions.
    var remove: (([Int]) -> Void)?
    /// Set on playlist pages: moves the entries at the given positions to an insertion point (0...count).
    var move: (([Int], Int) -> Void)?
    /// Set on album pages: adds disc headers when the album spans several discs.
    var discTitle: ((Int) -> String?)?
    @State private var width: CGFloat = 0
    @State private var dragFrom: Int?
    @State private var dropAt: Int?
    @State private var selection: Set<Int> = []
    @State private var anchor: Int?
    @State private var hovered: Int?
    @State private var pointer = PointerWatch()
    @AppStorage(UIKey.compactRows) private var compact = false

    private var rowHeight: CGFloat { style.rowHeight(compact: compact) }

    private var columns: TrackColumns {
        guard details else { return .none }
        return width > (style.isArtwork ? 1040 : 760) ? .full : .compact
    }

    /// Width of each of the Artist and Album columns; only mixed lists (playlists, search) get them.
    private var sourceWidth: CGFloat? {
        guard details, sources, style.isArtwork, width > 720 else { return nil }
        var fixed: CGFloat = 20 + 40 + TrackMetrics.heart + TrackMetrics.rating + TrackMetrics.time + 16 * 7
        if columns == .full { fixed += TrackMetrics.plays + TrackMetrics.format + 32 }
        return max(100, (width - fixed) * 0.27)
    }

    /// Only width changes that alter the columns, so animated resizes (queue) don't rebuild every row each frame.
    private func layoutWidth(_ width: CGFloat) -> CGFloat {
        if details && sources && style.isArtwork { return width.rounded() }
        return width > (style.isArtwork ? 1040 : 760) ? 10_000 : 0
    }

    var body: some View {
        let sources = sourceWidth
        let discs = discTitle == nil ? nil : discNumbers(songs.map { $0.discNumber.map { Int($0.int32Value) } })
        let tops = rowTops(discs: discs)
        LazyVStack(spacing: 0) {
            if columns != .none { TrackHeader(style: style, columns: columns, sourceWidth: sources) }
            ForEach(Array(songs.enumerated()), id: \.offset) { i, song in
                if let discs, i == 0 || discs[i - 1] != discs[i] {
                    DiscHeader(disc: discs[i], title: discTitle?(discs[i]), first: i == 0)
                } else if i > 0 {
                    Rectangle().fill(.white.opacity(0.06)).frame(height: 1).padding(.horizontal, 10)
                }
                TrackRow(
                    song: song, index: i, style: style, columns: columns, sourceWidth: sources, showsArtist: showsArtist,
                    hover: hovered == i, selected: selection.contains(i), compact: compact,
                    targets: selection.contains(i) && selection.count > 1 ? selection.sorted().map { songs[$0] } : [song],
                    select: { select(i) },
                    remove: remove.map { remove in
                        { remove(moving(i)); selection = [] }
                    },
                    move: move.map { move in
                        { to in move(moving(i), to); selection = [] }
                    },
                    count: songs.count
                ) {
                    searchHistory?.addSong(song: song)
                    model.playTrack(songs, at: i)
                }
                .opacity(dragFrom.map { moving($0).contains(i) } == true || (model.offline && !model.downloads.playable(id: song.id)) || dimmed.contains(song.id) ? 0.4 : 1)
            }
        }
        .overlay(alignment: .topLeading) {
            if let dropAt {
                Capsule().fill(.tint).frame(height: 2).padding(.horizontal, 10)
                    .offset(y: dropLineY(dropAt, tops: tops) - 1)
                    .allowsHitTesting(false)
            }
        }
        .gesture(reorder(tops: tops), isEnabled: move != nil)
        .onGeometryChange(for: CGFloat.self) { layoutWidth($0.size.width) } action: { width = $0 }
        .onContinuousHover { phase in
            switch phase {
            case .active(let point):
                let next = rowIndex(at: point.y, tops: tops)
                if pointer.moved() {
                    if next != hovered { hovered = next }
                } else if next != hovered, hovered != nil {
                    // Content scrolled under a still pointer; keep hover when re-fired on the same row.
                    hovered = nil
                }
            case .ended:
                if hovered != nil { hovered = nil }
            }
        }
        .task(id: songs.count) {
            guard style.isArtwork else { return }
            var seen = Set<String>()
            let covers = songs.compactMap { song -> (key: String, url: URL, headers: [String: String])? in
                guard let art = song.coverArt else { return nil }
                let sid = model.serverId(of: song.id)
                let cacheKey = "\(model.coverCacheKey(art, serverId: sid))@120"
                guard seen.insert(cacheKey).inserted, ImageLoader.shared.cached(key: cacheKey) == nil,
                      let url = model.coverURL(art, size: 120, serverId: sid) else { return nil }
                return (cacheKey, url, model.coverHeaders(coverArt: art, serverId: sid))
            }
            await ImageLoader.shared.prefetch(covers)
        }
        .onExitCommand { selection = [] }
        .onChange(of: songs.map(\.id)) { selection = []; anchor = nil }
    }

    /// The selection when the row is part of it, otherwise just the row.
    private func moving(_ i: Int) -> [Int] {
        selection.contains(i) && selection.count > 1 ? selection.sorted() : [i]
    }

    /// Exact y-origin of each track row in LazyVStack coordinates, including TrackHeader, DiscHeaders, and 1pt hairlines.
    private func rowTops(discs: [Int]?) -> [CGFloat] {
        var y: CGFloat = columns != .none ? TrackMetrics.header : 0
        var tops: [CGFloat] = []
        tops.reserveCapacity(songs.count)
        for i in 0..<songs.count {
            if let discs, i == 0 || discs[i - 1] != discs[i] {
                y += i == 0 ? DiscHeader.firstHeight : DiscHeader.nextHeight
            } else if i > 0 {
                y += 1
            }
            tops.append(y)
            y += rowHeight
        }
        return tops
    }

    private func rowIndex(at y: CGFloat, tops: [CGFloat]) -> Int? {
        var lo = 0
        var hi = tops.count - 1
        while lo <= hi {
            let mid = (lo + hi) >> 1
            let top = tops[mid]
            if y < top {
                hi = mid - 1
            } else if y >= top + rowHeight {
                lo = mid + 1
            } else {
                return mid
            }
        }
        return nil
    }

    private func dropLineY(_ slot: Int, tops: [CGFloat]) -> CGFloat {
        if slot < tops.count { return tops[slot] }
        guard let last = tops.last else { return columns != .none ? TrackMetrics.header : 0 }
        return last + rowHeight
    }

    private func dropSlot(at y: CGFloat, tops: [CGFloat]) -> Int {
        for (i, top) in tops.enumerated() {
            if y < top + rowHeight * 0.5 { return i }
        }
        return tops.count
    }

    /// Drag rows (or the selection) to a new position; a line shows where they'll land.
    private func reorder(tops: [CGFloat]) -> some Gesture {
        DragGesture(minimumDistance: 6)
            .onChanged { value in
                if dragFrom == nil {
                    guard let from = rowIndex(at: value.startLocation.y, tops: tops) else { return }
                    dragFrom = from
                    hovered = nil
                }
                dropAt = dropSlot(at: value.location.y, tops: tops)
            }
            .onEnded { _ in
                if let from = dragFrom, let to = dropAt, let move {
                    let rows = moving(from)
                    // Dropping inside or right next to a contiguous block changes nothing.
                    let block = rows.last! - rows.first! + 1 == rows.count
                    if !(block && to >= rows.first! && to <= rows.last! + 1) { move(rows, to) }
                    selection = []
                }
                dragFrom = nil
                dropAt = nil
            }
    }

    /// Finder-style: click selects one, ⌘ toggles, ⇧ extends from the last click.
    private func select(_ i: Int) {
        let flags = NSEvent.modifierFlags
        if flags.contains(.shift), let anchor {
            selection.formUnion(min(anchor, i)...max(anchor, i))
        } else if flags.contains(.command) {
            if selection.contains(i) { selection.remove(i) } else { selection.insert(i) }
            anchor = i
        } else {
            selection = [i]
            anchor = i
        }
    }
}

enum TrackColumns { case none, compact, full }

/// What an album or artist track list shows once skipped versions are dimmed or hidden (Settings → Playback).
struct VariantFilter {
    let songs: [Song]
    let dimmed: Set<String>
    let footer: String?

    @MainActor init(_ all: [Song], model: AppModel, reveal: Bool) {
        let ids = model.variantIds(all)
        let count = ids.count == 1 ? "1 version" : "\(ids.count) versions"
        if ids.isEmpty {
            (songs, dimmed, footer) = (all, [], nil)
        } else if model.core.variantDisplay == .hide {
            (songs, dimmed, footer) = reveal ? (all, ids, "Hide \(count)") : (all.filter { !ids.contains($0.id) }, [], "\(count) hidden · Show")
        } else {
            (songs, dimmed, footer) = (all, ids, nil)
        }
    }
}

/// The "versions hidden · Show" line under a filtered track list.
struct VariantToggle: View {
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Kicker(text: label, size: 9).foregroundStyle(.secondary)
        }
        .buttonStyle(.plain)
        .padding(.leading, 12)
    }
}

private enum TrackMetrics {
    static let heart: CGFloat = 22
    static let plays: CGFloat = 64
    static let rating: CGFloat = 76
    static let format: CGFloat = 96
    static let time: CGFloat = 44
    static let header: CGFloat = 30
}

private extension TrackStyle {
    func rowHeight(compact: Bool) -> CGFloat { compact ? (isArtwork ? 44 : 36) : (isArtwork ? 56 : 46) }
}

/// Disc number of each track, or nil when everything is on one disc.
func discNumbers(_ discs: [Int?]) -> [Int]? {
    let list = discs.map { $0 ?? 1 }
    return Set(list).count > 1 ? list : nil
}

/// "Disc 2 · Bonus" label above each disc's tracks on multi-disc albums.
struct DiscHeader: View {
    static let firstHeight: CGFloat = 32
    static let nextHeight: CGFloat = 44
    let disc: Int
    let title: String?
    let first: Bool

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "opticaldisc").font(.system(size: 12))
            Text(["Disc \(disc)", title].compactMap { $0 }.joined(separator: " · ")).font(.system(size: 12, weight: .semibold)).lineLimit(1)
            Spacer()
        }
        .foregroundStyle(.secondary)
        .padding(.horizontal, 10)
        .padding(.bottom, 6)
        .frame(height: first ? Self.firstHeight : Self.nextHeight, alignment: .bottom)
    }
}

private struct TrackHeader: View {
    let style: TrackStyle
    let columns: TrackColumns
    let sourceWidth: CGFloat?

    var body: some View {
        HStack(spacing: 16) {
            Text(style.isArtwork ? "" : "#").frame(width: style.isArtwork ? 40 : 30)
            Text("Title")
            Spacer(minLength: 12)
            if let sourceWidth {
                Text("Artist").frame(width: sourceWidth, alignment: .leading)
                Text("Album").frame(width: sourceWidth, alignment: .leading)
            }
            Color.clear.frame(width: TrackMetrics.heart, height: 1)
            if columns == .full { Text("Plays").frame(width: TrackMetrics.plays, alignment: .trailing) }
            Text("Rating").frame(width: TrackMetrics.rating, alignment: .leading)
            if columns == .full { Text("Format").frame(width: TrackMetrics.format, alignment: .trailing) }
            Image(systemName: "clock").frame(width: TrackMetrics.time, alignment: .trailing)
        }
        .font(.kicker(8))
        .tracking(1.4)
        .textCase(.uppercase)
        .foregroundStyle(.white.opacity(0.4))
        .padding(.horizontal, 10)
        .frame(height: TrackMetrics.header)
        .overlay(alignment: .bottom) { Rectangle().fill(.white.opacity(0.08)).frame(height: 1).padding(.horizontal, 10) }
    }
}

private struct TrackRow: View {
    @Environment(AppModel.self) private var model
    let song: Song
    let index: Int
    let style: TrackStyle
    let columns: TrackColumns
    var sourceWidth: CGFloat? = nil
    var showsArtist = true
    /// Set by TrackList, which tracks the pointer once for all rows.
    var hover = false
    var selected = false
    var compact = false
    /// Songs the context menu acts on: the selection when this row is part of it.
    var targets: [Song] = []
    var select: () -> Void = {}
    var remove: (() -> Void)?
    var move: ((Int) -> Void)?
    var count = 0
    let play: () -> Void

    var body: some View {
        let isCurrent = model.current?.id == song.id
        HStack(spacing: 16) {
            leading(isCurrent: isCurrent)
            VStack(alignment: .leading, spacing: 2) {
                Text(song.title)
                    .font(.system(size: 14, weight: isCurrent ? .semibold : .regular))
                    .foregroundStyle(isCurrent ? AnyShapeStyle(.tint) : AnyShapeStyle(.primary))
                let mark = downloadMark
                if subtitle != nil || mark != nil {
                    HStack(spacing: 5) {
                        if let mark { SongDownloadBadge(mark: mark) }
                        if let subtitle {
                            HStack(spacing: 0) {
                                if subtitle.artist { ArtistLinks(song: song, live: hover, size: 12) }
                                if subtitle.artist && subtitle.album { Text(" · ").font(.system(size: 12)).foregroundStyle(.white.opacity(0.6)).fixedSize() }
                                if subtitle.album { TrackLink(text: song.album, route: song.albumId.map { .album($0) }, live: hover, size: 12) }
                            }
                        }
                    }
                }
            }
            .lineLimit(1)
            Spacer(minLength: 12)
            if let sourceWidth {
                ArtistLinks(song: song, live: hover).frame(width: sourceWidth, alignment: .leading)
                TrackLink(text: song.album, route: song.albumId.map { .album($0) }, live: hover).frame(width: sourceWidth, alignment: .leading)
            }
            if columns != .none {
                FavouriteButton(starred: model.isStarred(song), rowHover: hover) { model.toggleStar(song) }
                    .frame(width: TrackMetrics.heart)
                if columns == .full {
                    Text(plays)
                        .font(.system(size: 12).monospacedDigit())
                        .foregroundStyle(.white.opacity((song.playCount?.int32Value ?? 0) > 0 ? 0.6 : 0.25))
                        .frame(width: TrackMetrics.plays, alignment: .trailing)
                }
                RatingStars(rating: model.rating(song), rowHover: hover) { model.setRating(song, $0) }
                    .frame(width: TrackMetrics.rating, alignment: .leading)
                if columns == .full {
                    FormatBadge(song: song).frame(width: TrackMetrics.format, alignment: .trailing)
                }
            }
            Text(formatTime(Int64(song.duration) * 1000))
                .font(.system(size: 12).monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(width: TrackMetrics.time, alignment: .trailing)
        }
        .padding(.horizontal, 10)
        .frame(height: style.rowHeight(compact: compact))
        .background(RoundedRectangle(cornerRadius: 10).fill(selected ? AnyShapeStyle(.tint.opacity(0.22)) : AnyShapeStyle(Color.white.opacity(hover ? 0.08 : 0))))
        .contentShape(Rectangle())
        .simultaneousGesture(TapGesture(count: 2).onEnded(play))
        .simultaneousGesture(TapGesture(count: 1).onEnded(select))
        .help(hover ? info : "")
        .contextMenu {
            let songs = targets.isEmpty ? [song] : targets
            if songs.count > 1 {
                Button("Play \(songs.count) Songs") { model.play(songs) }
                Button("Play \(songs.count) Songs Next") { model.playNext(songs) }
                Button("Add \(songs.count) Songs to Queue") { model.addToQueue(songs) }
                AddToPlaylistMenu(songs: songs)
            } else {
                Button("Play", action: play)
                Button("Start Radio") { model.startSongRadio(song) }
                Button("Play Next") { model.playNext(songs) }
                Button("Add to Queue") { model.addToQueue(songs) }
                AddToPlaylistMenu(songs: songs)
            }
            if let remove {
                Button(songs.count > 1 ? "Remove \(songs.count) Songs from Playlist" : "Remove from Playlist", role: .destructive, action: remove)
            }
            if let move {
                Button("Move to Top") { move(0) }
                Button("Move to Bottom") { move(count) }
            }
            Divider()
            Button(model.isStarred(song) ? "Remove from Favourites" : "Add to Favourites") { model.toggleStar(song) }
            Menu("Rate") {
                ForEach(1...5, id: \.self) { n in
                    Button(String(repeating: "★", count: n)) { model.setRating(song, n) }
                }
                Button("Clear Rating") { model.setRating(song, 0) }
            }
            if songs.count == 1 {
                GoToMenu(song: song)
                ShareMenu(item: ShareItem(song))
            }
        }
    }

    @ViewBuilder private func leading(isCurrent: Bool) -> some View {
        ZStack {
            if case .withArtwork = style {
                CoverView(coverArt: song.coverArt, size: 120, corner: compact ? 5 : 6, serverId: model.serverId(of: song.id))
                    .frame(width: compact ? 32 : 40)
                    .opacity(isCurrent || hover ? 0.3 : 1)
            } else if !isCurrent && !hover {
                Text(song.track.map { String(format: "%02d", $0.int32Value) } ?? String(format: "%02d", index + 1))
                    .font(.display(17, weight: .regular).monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            if hover {
                Button(action: play) {
                    Image(systemName: "play.fill")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help("Play")
            } else if isCurrent {
                EqualizerIcon(playing: model.now.playing, color: model.palette.accent)
                    .frame(width: 14, height: 13)
            }
        }
        .font(.system(size: 13, weight: .semibold))
        .frame(width: style.isArtwork ? 40 : 30, height: compact ? 32 : 40)
    }

    private var downloadMark: SongDownloadMark? {
        let d = model.downloads
        if d.hasSong(id: song.id) { return .saved }
        guard d.isPending(id: song.id) else { return nil }
        return model.downloadActive[song.id].map { .receiving($0) } ?? .waiting
    }

    /// Which names the line under the title shows; each one opens its page.
    private var subtitle: (artist: Bool, album: Bool)? {
        if sourceWidth != nil { return nil }
        let line: (artist: Bool, album: Bool)
        switch style {
        case .numbered(let albumArtist):
            line = (song.artist != nil && song.artist != albumArtist, false)
        case .withArtwork:
            line = (showsArtist && song.artist?.isEmpty == false, song.album?.isEmpty == false)
        }
        return line.artist || line.album ? line : nil
    }

    private var plays: String {
        let n = Int(song.playCount?.int32Value ?? 0)
        return n == 0 ? "—" : n == 1 ? "1 play" : "\(n) plays"
    }

    /// Hover tooltip with the less common metadata.
    private var info: String {
        var parts: [String] = []
        if let genre = song.genre, !genre.isEmpty { parts.append(genre) }
        if let year = song.year { parts.append("\(year.int32Value)") }
        if let bpm = song.bpm?.int32Value, bpm > 0 { parts.append("\(bpm) BPM") }
        if let bitRate = song.bitRate?.int32Value, bitRate > 0 { parts.append("\(bitRate) kbps") }
        if let size = song.size?.int64Value, size > 0 {
            parts.append(ByteCountFormatter.string(fromByteCount: size, countStyle: .file))
        }
        if let played = song.played.flatMap({ try? Date($0, strategy: .iso8601) }) {
            parts.append("Last played " + played.formatted(.relative(presentation: .named)))
        }
        return parts.joined(separator: " · ")
    }
}

/// Each credited artist as its own link, falling back to the plain artist field.
private struct ArtistLinks: View {
    let song: Song
    var live = false
    var size: CGFloat = 13

    var body: some View {
        let refs = song.artists.reduce(into: [ArtistRef]()) { list, ref in
            if !list.contains(where: { $0.id == ref.id }) { list.append(ref) }
        }
        if refs.isEmpty {
            TrackLink(text: song.artist, route: song.artistId.map { .artist($0) }, live: live, size: size)
        } else {
            HStack(spacing: 0) {
                ForEach(Array(refs.enumerated()), id: \.element.id) { i, ref in
                    if i > 0 { Text(", ").font(.system(size: size)).foregroundStyle(.white.opacity(0.6)).fixedSize() }
                    TrackLink(text: ref.name, route: .artist(ref.id), live: live, size: size).layoutPriority(Double(refs.count - i))
                }
            }
            .clipped()
        }
    }
}

/// Artist or album name in a track row; underlines on hover and opens its page.
private struct TrackLink: View {
    @Environment(\.router) private var router
    let text: String?
    let route: Route?
    /// Only the hovered row gets the interactive version.
    var live = false
    var size: CGFloat = 13
    @State private var hover = false

    var body: some View {
        if let text, !text.isEmpty {
            if let route, live {
                Text(text)
                    .foregroundStyle(.white.opacity(hover ? 1 : 0.6))
                    .underline(hover, color: .white.opacity(0.5))
                    .contentShape(Rectangle())
                    .onTapGesture { router.open(route) }
                    .onHover { hover = $0 }
                    .font(.system(size: size))
                    .lineLimit(1)
                    .help(text)
            } else {
                Text(text).font(.system(size: size)).foregroundStyle(.white.opacity(0.6)).lineLimit(1)
            }
        }
    }
}

private struct FavouriteButton: View {
    let starred: Bool
    let rowHover: Bool
    let action: () -> Void
    @State private var hover = false

    var body: some View {
        if rowHover { button } else if starred {
            Image(systemName: "heart.fill").font(.system(size: 12, weight: .semibold)).foregroundStyle(.tint).frame(width: 22, height: 22)
        } else {
            Color.clear.frame(width: 22, height: 22)
        }
    }

    private var button: some View {
        Button(action: action) {
            Image(systemName: starred ? "heart.fill" : "heart")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(starred ? AnyShapeStyle(.tint) : AnyShapeStyle(.white.opacity(hover ? 0.9 : 0.5)))
                .scaleEffect(hover ? 1.15 : 1)
                .frame(width: 22, height: 22)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opacity(starred || rowHover ? 1 : 0)
        .onHover { hover = $0 }
        .animation(.spring(duration: 0.25, bounce: 0.4), value: starred)
        .help(starred ? "Remove from Favourites" : "Add to Favourites")
    }
}

/// Five small stars; hovering previews a rating and clicking sets it (click the same star to clear).
private struct RatingStars: View {
    let rating: Int
    let rowHover: Bool
    var size: CGFloat = 10
    let set: (Int) -> Void
    @State private var preview: Int?

    var body: some View {
        if rowHover { stars } else if rating > 0 {
            HStack(spacing: 2) {
                ForEach(1...5, id: \.self) { n in
                    Image(systemName: n <= rating ? "star.fill" : "star")
                        .font(.system(size: size, weight: .semibold))
                        .foregroundStyle(n <= rating ? AnyShapeStyle(.tint) : AnyShapeStyle(.white.opacity(0.3)))
                        .frame(width: size + 3, height: max(22, size + 8))
                }
            }
        } else {
            Color.clear.frame(height: max(22, size + 8))
        }
    }

    private var stars: some View {
        let shown = preview ?? rating
        return HStack(spacing: 2) {
            ForEach(1...5, id: \.self) { n in
                Button { set(n) } label: {
                    Image(systemName: n <= shown ? "star.fill" : "star")
                        .font(.system(size: size, weight: .semibold))
                        .foregroundStyle(n <= shown ? AnyShapeStyle(preview != nil ? AnyShapeStyle(.white) : AnyShapeStyle(.tint)) : AnyShapeStyle(.white.opacity(0.3)))
                        .frame(width: size + 3, height: max(22, size + 8))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { inside in
                    if inside { preview = n } else if preview == n { preview = nil }
                }
            }
        }
        .opacity(rating > 0 || rowHover ? 1 : 0)
        .help(rating > 0 ? "Rated \(rating) of 5" : "Rate")
    }
}

/// Codec plus resolution, e.g. "FLAC 24/96" or "MP3 320"; lossless formats are tinted.
private struct FormatBadge: View {
    let song: Song

    var body: some View {
        if let suffix = song.suffix?.uppercased(), !suffix.isEmpty {
            let lossless = ["FLAC", "ALAC", "WAV", "AIFF", "APE", "WV"].contains(suffix)
            Text([suffix, detail].compactMap { $0 }.joined(separator: " "))
                .font(.kicker(8))
                .tracking(0.6)
                .lineLimit(1)
                .foregroundStyle(lossless ? AnyShapeStyle(.tint) : AnyShapeStyle(.white.opacity(0.55)))
                .padding(.horizontal, 7)
                .frame(height: 18)
                .overlay(Capsule().strokeBorder(lossless ? AnyShapeStyle(.tint.opacity(0.5)) : AnyShapeStyle(.white.opacity(0.18))))
        }
    }

    private var detail: String? {
        if let depth = song.bitDepth?.int32Value, let rate = song.samplingRate?.int32Value, depth > 0, rate > 0 {
            let khz = Double(rate) / 1000
            return "\(depth)/" + (khz.rounded() == khz ? "\(Int(khz))" : String(format: "%.1f", khz))
        }
        if let bitRate = song.bitRate?.int32Value, bitRate > 0 { return "\(bitRate)" }
        return nil
    }
}

private extension TrackStyle {
    var isArtwork: Bool { if case .withArtwork = self { true } else { false } }
}

private struct CollectionHeader: View {
    @Environment(AppModel.self) private var model
    let kicker: String
    let title: String
    let artist: String?
    var artistRoute: Route?
    let meta: String
    let coverArt: String?
    var serverId: String? = nil
    let songs: [Song]
    /// Album id and its server rating, when the collection can be rated.
    var rating: (id: String, value: Int)?
    var download: DownloadTarget?
    @State private var palette: Palette?

    var body: some View {
        let p = palette ?? .fallback
        HStack(alignment: .bottom, spacing: 36) {
            CoverView(coverArt: coverArt, size: 600, corner: 14, serverId: serverId)
                .frame(width: 270)
                .shadow(color: .black.opacity(0.5), radius: 24, y: 12)
            VStack(alignment: .leading, spacing: 0) {
                Kicker(text: kicker).foregroundStyle(p.accentColor)
                Text(title)
                    .font(.display(48, weight: .black))
                    .lineLimit(3)
                    .minimumScaleFactor(0.6)
                    .padding(.top, 10)
                TitleRule().padding(.top, 14)
                if let artist {
                    Group {
                        if let artistRoute {
                            NavigationLink(value: artistRoute) { Text(artist) }.buttonStyle(.plain)
                        } else {
                            Text(artist)
                        }
                    }
                    .font(.system(size: 18, weight: .semibold))
                    .padding(.top, 14)
                }
                Text(meta)
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
                    .padding(.top, 6)
                if let download { DownloadStatus(id: download.id).padding(.top, 4) }
                if let rating {
                    let current = model.rating(id: rating.id, fallback: rating.value)
                    RatingStars(rating: current, rowHover: true, size: 15) { model.setRating(id: rating.id, current: current, $0) }
                        .padding(.top, 6)
                }
                HStack(spacing: 10) {
                    AccentButton(title: "Play", icon: "play.fill", palette: p) { model.play(songs) }
                    OutlineButton(title: "Shuffle", icon: "shuffle") { model.play(songs, shuffle: true) }
                    if let download { DownloadButton(target: download, accent: p.accentColor) }
                }
                .padding(.top, 22)
            }
            .padding(.bottom, 4)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, Metrics.pagePadding)
        .padding(.top, 30)
        .padding(.bottom, 12)
        .tint(p.accentColor)
        .coverPalette(coverArt, serverId: serverId, into: $palette)
        .pagePalette(palette)
    }
}

struct AlbumView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let id: String
    @State private var revealVariants = false

    var body: some View {
        let sid = model.serverId(of: id)
        let loadId = sid != nil ? "\(id)|\(model.libraryRevision)" : id
        Loading(id: loadId, cached: {
            if sid != nil { return model.core.library.albumDetail(canonicalId: id) ?? model.core.downloads.album(id: id) }
            return client.cachedAlbum(id: id) ?? model.core.downloads.album(id: id)
        }, load: {
            guard let album = try await model.core.loadAlbum(id: id) else {
                throw NSError(domain: "Groove", code: 404, userInfo: [NSLocalizedDescriptionKey: "Album not found"])
            }
            model.core.downloads.syncAlbum(album: album)
            return album
        }) { album in
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    CollectionHeader(
                        kicker: "Album" + (album.year.map { " · \($0)" } ?? ""),
                        title: album.name,
                        artist: album.artist,
                        artistRoute: album.artistId.map { Route.artist($0) },
                        meta: formatTotal(album.song),
                        coverArt: album.coverArt,
                        serverId: model.serverId(of: album.id),
                        songs: album.song,
                        rating: (album.id, Int(album.userRating?.int32Value ?? 0)),
                        download: .album(album)
                    )
                    let variants = VariantFilter(album.song, model: model, reveal: revealVariants)
                    TrackList(songs: variants.songs, style: .numbered(albumArtist: album.artist), dimmed: variants.dimmed,
                              discTitle: { album.discTitle(disc: Int32($0)) })
                        .padding(10)
                        .glassCard()
                        .padding(.horizontal, Metrics.pagePadding)
                    if let footer = variants.footer {
                        VariantToggle(label: footer) { withAnimation(.snappy(duration: 0.3)) { revealVariants.toggle() } }
                            .padding(.horizontal, Metrics.pagePadding)
                            .padding(.top, -10)
                    }
                    MissingTracks(album: album)
                        .padding(.horizontal, Metrics.pagePadding)
                        .padding(.top, 20)
                }
                .padding(.bottom, Metrics.pagePadding)
            }
            .debugBottom()
        }
    }
}

struct PlaylistView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    let id: String

    var body: some View {
        let sid = model.serverId(of: id)
        let loadId = sid != nil ? "\(id)|\(model.libraryRevision)" : id
        Loading(id: loadId, cached: {
            if sid != nil { return model.core.library.playlistDetail(canonicalId: id) ?? model.core.downloads.playlist(id: id) }
            return client.cachedPlaylist(id: id) ?? model.core.downloads.playlist(id: id)
        }, load: {
            guard let playlist = try await model.core.loadPlaylist(id: id) else {
                throw NSError(domain: "Groove", code: 404, userInfo: [NSLocalizedDescriptionKey: "Playlist not found"])
            }
            model.core.downloads.syncPlaylist(playlist: playlist)
            return playlist
        }) { playlist in
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    CollectionHeader(kicker: "Playlist", title: playlist.name, artist: nil, meta: formatTotal(playlist.entry),
                                     coverArt: playlist.coverArt, serverId: model.serverId(of: playlist.id), songs: playlist.entry, download: .playlist(playlist))
                    PlaylistTracks(playlist: playlist)
                        .padding(10)
                        .glassCard()
                        .padding(.horizontal, Metrics.pagePadding)
                    .padding(.bottom, Metrics.pagePadding)
                }
            }
        }
    }
}

/// Playlist entries, reordered on screen straight away while the server catches up.
private struct PlaylistTracks: View {
    @Environment(AppModel.self) private var model
    let playlist: PlaylistDetail
    @State private var order: [Song]?

    var body: some View {
        let songs = order ?? playlist.entry
        TrackList(songs: songs, style: .withArtwork,
                  remove: { model.removeFromPlaylist(playlist, indices: $0) },
                  move: { rows, to in
                      var list = songs
                      let moved = rows.map { list[$0] }
                      let insert = to - rows.filter { $0 < to }.count
                      for i in rows.reversed() { list.remove(at: i) }
                      list.insert(contentsOf: moved, at: insert)
                      order = list
                      model.setPlaylistSongs(playlist, songs: list)
                  })
            .onChange(of: playlist.entry.map(\.id)) { order = nil }
    }
}

struct QueueView: View {
    @Environment(AppModel.self) private var model
    @State private var dropTarget: Int?
    @AppStorage(UIKey.compactRows) private var compact = false

    var body: some View {
        let queue = model.now.queue
        let index = Int(model.now.index)
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if let song = model.current {
                    VStack(alignment: .leading, spacing: 10) {
                        Kicker(text: model.playingOn.map { "Playing on \($0)" } ?? "Now playing")
                            .foregroundStyle(model.palette.accentColor)
                        HStack(spacing: 12) {
                            CoverView(coverArt: song.coverArt, size: 300, corner: 6, serverId: model.serverId(of: song.id)).frame(width: 60, height: 60)
                                .shadow(color: .black.opacity(0.3), radius: 6, y: 3)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(song.title).font(.display(17))
                                Text(song.artist ?? "").font(.system(size: 12)).foregroundStyle(.secondary)
                            }
                            .lineLimit(2)
                            Spacer(minLength: 4)
                            Image(systemName: "line.3.horizontal")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.white.opacity(0.5))
                        }
                        .padding(8)
                        .background(RoundedRectangle(cornerRadius: 10).fill(.white.opacity(0.06)))
                        .overlay(alignment: .top) {
                            if dropTarget == index { Capsule().fill(.tint).frame(height: 2).offset(y: -1) }
                        }
                        .contentShape(Rectangle())
                        .draggable("groove-queue:\(index)") {
                            Text(song.title).font(.system(size: 13)).padding(8).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 8))
                        }
                        .dropDestination(for: String.self) { items, _ in
                            dropTarget = nil
                            guard let from = items.first.flatMap({ $0.hasPrefix("groove-queue:") ? Int($0.dropFirst(13)) : nil }), from != index else { return false }
                            model.moveInQueue(from: from, to: from < index ? index - 1 : index)
                            return true
                        } isTargeted: { on in
                            if on { dropTarget = index } else if dropTarget == index { dropTarget = nil }
                        }
                        .help("Drag to move in queue")
                    }
                }
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline) {
                        Text("Up Next").font(.display(22))
                        Spacer()
                        if queue.count > 1 {
                            Text("Drag to reorder")
                                .font(.system(size: 11))
                                .foregroundStyle(.tertiary)
                        }
                    }
                    TitleRule(width: 32)
                }
                let upcoming = queue.indices.filter { $0 > index }
                if upcoming.isEmpty {
                    Text("Nothing queued.").font(.system(size: 13)).foregroundStyle(.secondary)
                } else {
                    LazyVStack(spacing: 0) {
                        ForEach(upcoming, id: \.self) { i in
                            QueueRow(song: queue[i], number: i - index, index: i, first: index + 1, last: queue.count - 1, target: $dropTarget, compact: compact) { model.skip(to: i) }
                        }
                        // Bottom drop target so any row (including Now Playing) can be dropped at the end of Up Next.
                        Color.clear
                            .frame(height: 28)
                            .overlay(alignment: .top) {
                                if dropTarget == queue.count { Capsule().fill(.tint).frame(height: 2) }
                            }
                            .contentShape(Rectangle())
                            .dropDestination(for: String.self) { items, _ in
                                dropTarget = nil
                                guard let from = items.first.flatMap({ $0.hasPrefix("groove-queue:") ? Int($0.dropFirst(13)) : nil }),
                                      from != queue.count - 1 else { return false }
                                model.moveInQueue(from: from, to: queue.count - 1)
                                return true
                            } isTargeted: { on in
                                if on { dropTarget = queue.count } else if dropTarget == queue.count { dropTarget = nil }
                            }
                    }
                }
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// An upcoming song: drag it onto another row to move it there; right-click to move or remove it.
private struct QueueRow: View {
    @Environment(AppModel.self) private var model
    let song: Song
    let number: Int
    let index: Int
    let first: Int
    let last: Int
    @Binding var target: Int?
    var compact = false
    let play: () -> Void
    @State private var hover = false
    @State private var hoverRemove = false

    var body: some View {
        HStack(spacing: 10) {
            HStack(spacing: 10) {
                Text(String(format: "%02d", number))
                    .font(.display(13, weight: .regular).monospacedDigit())
                    .foregroundStyle(.tertiary)
                    .frame(width: 20, alignment: .leading)
                CoverView(coverArt: song.coverArt, size: 120, corner: compact ? 4 : 6, serverId: model.serverId(of: song.id)).frame(width: compact ? 26 : 34)
                VStack(alignment: .leading, spacing: 1) {
                    Text(song.title).font(.system(size: 13))
                    Text(song.artist ?? "").font(.system(size: 11)).foregroundStyle(.secondary)
                }
                .lineLimit(1)
                Spacer(minLength: 4)
            }
            .contentShape(Rectangle())
            .onTapGesture(count: 2, perform: play)
            .draggable("groove-queue:\(index)") {
                Text(song.title).font(.system(size: 13)).padding(8).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 8))
            }

            // Kept outside double-click and draggable modifiers so single-clicking X removes immediately.
            if hover {
                Button { model.removeFromQueue(index) } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white.opacity(hoverRemove ? 1 : 0.65))
                        .frame(width: 22, height: 22)
                        .background(Circle().fill(.white.opacity(hoverRemove ? 0.16 : 0.08)))
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .onHover { hoverRemove = $0 }
                .help("Remove from Queue")
                .accessibilityLabel("Remove from Queue")
            }

            Image(systemName: "line.3.horizontal")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(.white.opacity(hover ? 0.85 : 0.42))
                .padding(.trailing, 4)
                .onHover { inside in
                    if inside { NSCursor.openHand.push() } else { NSCursor.pop() }
                }
                .draggable("groove-queue:\(index)") {
                    Text(song.title).font(.system(size: 13)).padding(8).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 8))
                }
        }
        .padding(.vertical, compact ? 3 : 6)
        .padding(.horizontal, 4)
        .background(RoundedRectangle(cornerRadius: 8).fill(hover ? Color.white.opacity(0.08) : .clear))
        .overlay(alignment: .top) {
            if target == index { Capsule().fill(.tint).frame(height: 2).offset(y: -1) }
        }
        .contentShape(Rectangle())
        .onHover { hover = $0 }
        .dropDestination(for: String.self) { items, _ in
            target = nil
            guard let from = items.first.flatMap({ $0.hasPrefix("groove-queue:") ? Int($0.dropFirst(13)) : nil }), from != index else { return false }
            model.moveInQueue(from: from, to: from < index ? index - 1 : index)
            return true
        } isTargeted: { on in
            if on { target = index } else if target == index { target = nil }
        }
        .contextMenu {
            Button("Play Now", action: play)
            Button("Start Radio") { model.startSongRadio(song) }
            if index > first { Button("Move to Top") { model.moveInQueue(from: index, to: first) } }
            if index < last { Button("Move to Bottom") { model.moveInQueue(from: index, to: last) } }
            Divider()
            GoToMenu(song: song)
            Divider()
            Button("Remove from Queue", role: .destructive) { model.removeFromQueue(index) }
        }
    }
}

/// "Go to Album" and "Go to Artist"; a song credited to several artists gets a submenu to pick one.
struct GoToMenu: View {
    @Environment(\.router) private var router
    let song: Song

    var body: some View {
        if let id = song.albumId { Button("Go to Album") { router.open(.album(id)) } }
        let artists = song.artists.uniqued()
        if artists.count > 1 {
            Menu("Go to Artist") {
                ForEach(artists, id: \.id) { artist in Button(artist.name) { router.open(.artist(artist.id)) } }
            }
        } else if let id = artists.first?.id ?? song.artistId {
            Button("Go to Artist") { router.open(.artist(id)) }
        }
    }
}

/// "Add to Playlist" submenu: existing playlists, or a new one.
struct AddToPlaylistMenu: View {
    @Environment(AppModel.self) private var model
    let songs: [Song]

    var body: some View {
        Menu(songs.count > 1 ? "Add \(songs.count) Songs to Playlist" : "Add to Playlist") {
            Button("New Playlist…") { model.newPlaylist(songs) }
            if !model.playlists.isEmpty { Divider() }
            ForEach(model.playlists, id: \.id) { p in
                Button(p.name) { model.addToPlaylist(songs, playlist: p) }
            }
        }
    }
}
