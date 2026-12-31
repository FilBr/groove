import AppKit
import GrooveKit
import SwiftUI

/// Full-window Now Playing stage on macOS matching iPadOS landscape: Player + Full Lyrics + simultaneous Up Next Queue.
struct LyricsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.router) private var router
    @Binding var showQueue: Bool
    let openAlbum: (Song) -> Void
    let openArtist: (Song) -> Void
    let openArtistId: (String) -> Void
    let close: () -> Void

    @State private var showLyricsColumn = true
    @State private var showRemaining = true
    @State private var scrubbing = false
    @State private var scrubMs: Double = 0
    @State private var choosingArtist = false

    var body: some View {
        let p = model.palette
        ZStack {
            AmbientBackground(palette: p, still: !model.now.playing)
                .ignoresSafeArea()
            Color.black.opacity(0.28)
                .ignoresSafeArea()

            if let song = model.current {
                GeometryReader { geo in
                    let hasLyrics = model.lyricsLoading || (model.lyrics?.lines.isEmpty == false)
                    let showingLyrics = showLyricsColumn && hasLyrics
                    let threeColumns = showingLyrics && showQueue

                    VStack(spacing: 0) {
                        topBar(song: song)
                            .padding(.top, 12)
                            .padding(.horizontal, 24)

                        HStack(spacing: threeColumns ? 24 : 36) {
                            if showingLyrics {
                                let playerWidth: CGFloat = threeColumns
                                    ? min(360, max(290, geo.size.width * 0.28))
                                    : min(440, max(340, geo.size.width * 0.36))
                                let coverSide: CGFloat = threeColumns
                                    ? min(geo.size.height * 0.34, playerWidth - 36, 250)
                                    : min(geo.size.height * 0.42, playerWidth - 24, 330)

                                playerColumn(song: song, coverSide: coverSide, compact: threeColumns)
                                    .frame(width: playerWidth)
                                    .frame(maxHeight: .infinity)

                                lyricsColumn(compact: threeColumns)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    .transition(.opacity)
                            } else {
                                let coverSide = min(geo.size.height * 0.58, showQueue ? 350 : 450)
                                HStack(alignment: .center, spacing: 48) {
                                    CoverView(coverArt: song.coverArt, size: 900, corner: 20, serverId: model.serverId(of: song.id))
                                        .frame(width: coverSide, height: coverSide)
                                        .shadow(color: .black.opacity(0.5), radius: 32, y: 16)
                                        .scaleEffect(model.now.playing ? 1 : 0.95)
                                        .animation(.spring(response: 0.45, dampingFraction: 0.78), value: model.now.playing)

                                    VStack(alignment: .leading, spacing: 20) {
                                        trackHeader(song: song, titleSize: 34)
                                        transportStack(song: song, compact: false)
                                    }
                                    .frame(maxWidth: 440)
                                }
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                            }

                            if showQueue {
                                queueColumn(width: threeColumns ? min(310, max(260, geo.size.width * 0.25)) : 330)
                            }
                        }
                        .padding(.horizontal, threeColumns ? 28 : 44)
                        .padding(.top, 16)
                        .padding(.bottom, 12)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .animation(.snappy, value: showQueue)
                        .animation(.snappy, value: showLyricsColumn)

                        // Anchored bottom-right so toggling Up Next or Lyrics never shifts the buttons.
                        HStack(spacing: 16) {
                            Spacer()
                            BarToggle(icon: "quote.bubble", help: showLyricsColumn ? "Hide lyrics" : "Show lyrics", isOn: $showLyricsColumn)
                            BarToggle(icon: "list.bullet", help: showQueue ? "Hide Up Next" : "Show Up Next", isOn: $showQueue)
                        }
                        .padding(.horizontal, 28)
                        .padding(.bottom, 18)
                    }
                }
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "quote.opening").font(.system(size: 36)).foregroundStyle(.tertiary)
                    Text("Play something to open Now Playing.").font(.display(24, weight: .regular)).foregroundStyle(.secondary)
                    Button("Close", action: close)
                        .buttonStyle(.bordered)
                        .padding(.top, 8)
                }
            }
        }
        .animation(.easeInOut(duration: 0.6), value: p)
        .environment(\.colorScheme, .dark)
        .tint(p.accentColor)
    }

    private func topBar(song: Song) -> some View {
        ZStack {
            WindowDragArea()
                .frame(height: 36)

            HStack {
                CircleIconButton(icon: "chevron.down", help: "Close Now Playing (Esc)", size: 32, action: close)
                    .keyboardShortcut(.cancelAction)

                Spacer()

                VStack(spacing: 2) {
                    Kicker(text: model.playingOn.map { "Playing on \($0)" } ?? "Now playing", size: 9)
                        .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .secondary)
                    if let album = song.album, !album.isEmpty {
                        Button {
                            close()
                            openAlbum(song)
                        } label: {
                            Text(album)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                        }
                        .buttonStyle(.plain)
                        .disabled(song.albumId == nil)
                    }
                }

                Spacer()

                Menu {
                    Button {
                        model.startSongRadio(song)
                    } label: {
                        Label("Start Radio", systemImage: "dot.radiowaves.left.and.right")
                    }
                    Menu("Rate Song") {
                        ForEach(1...5, id: \.self) { stars in
                            Button {
                                model.setRating(song, stars)
                            } label: {
                                Label(String(repeating: "★", count: stars), systemImage: Int(song.userRating?.int32Value ?? 0) == stars ? "checkmark" : "star")
                            }
                        }
                        if Int(song.userRating?.int32Value ?? 0) > 0 {
                            Button("Clear Rating", role: .destructive) { model.setRating(song, 0) }
                        }
                    }
                    if song.albumId != nil {
                        Button {
                            close()
                            openAlbum(song)
                        } label: {
                            Label("Go to Album", systemImage: "square.stack")
                        }
                    }
                    if song.artistId != nil || !song.artists.isEmpty {
                        Button {
                            close()
                            openArtist(song)
                        } label: {
                            Label("Go to Artist", systemImage: "music.mic")
                        }
                    }
                    Button {
                        copySongLink(song)
                    } label: {
                        Label("Copy Song Link", systemImage: "link")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(.white.opacity(0.85))
                        .frame(width: 32, height: 32)
                }
                .menuStyle(.borderlessButton)
                .menuIndicator(.hidden)
                .fixedSize()
                .help("More options")
            }
        }
    }

    private func playerColumn(song: Song, coverSide: CGFloat, compact: Bool) -> some View {
        VStack(spacing: compact ? 14 : 18) {
            Spacer(minLength: 4)
            CoverView(coverArt: song.coverArt, size: 900, corner: 18, serverId: model.serverId(of: song.id))
                .frame(width: coverSide, height: coverSide)
                .shadow(color: .black.opacity(0.5), radius: 28, y: 14)
                .scaleEffect(model.now.playing ? 1 : 0.95)
                .animation(.spring(response: 0.45, dampingFraction: 0.78), value: model.now.playing)
            Spacer(minLength: 4)
            trackHeader(song: song, titleSize: compact ? 24 : 30)
            transportStack(song: song, compact: compact)
        }
    }

    private func trackHeader(song: Song, titleSize: CGFloat) -> some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 5) {
                Text(song.title)
                    .font(.display(titleSize))
                    .lineLimit(2)

                HStack(spacing: 8) {
                    if let artist = song.artist {
                        let credited = song.artists.uniqued()
                        Button {
                            if credited.count > 1 {
                                choosingArtist = true
                            } else {
                                close()
                                openArtist(song)
                            }
                        } label: {
                            Text(artist)
                                .font(.system(size: 14, weight: .medium))
                                .foregroundStyle(.white.opacity(0.75))
                                .lineLimit(1)
                        }
                        .buttonStyle(.plain)
                        .popover(isPresented: $choosingArtist, arrowEdge: .bottom) {
                            VStack(alignment: .leading, spacing: 4) {
                                ForEach(credited, id: \.id) { ref in
                                    Button(ref.name) {
                                        choosingArtist = false
                                        close()
                                        openArtistId(ref.id)
                                    }
                                    .buttonStyle(.plain)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                }
                            }
                            .padding(8)
                        }
                    }

                    if let quality = audioQualityLabel(song) {
                        Text(quality)
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .foregroundStyle(.white.opacity(0.72))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(.white.opacity(0.11), in: Capsule())
                    }
                }
            }
            Spacer(minLength: 6)
            Button { model.toggleStar(song) } label: {
                Image(systemName: model.isStarred(song) ? "heart.fill" : "heart")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(model.isStarred(song) ? model.palette.accentColor : .white.opacity(0.85))
                    .frame(width: 34, height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .help(model.isStarred(song) ? "Remove favourite" : "Favourite")
        }
    }

    private func transportStack(song: Song, compact: Bool) -> some View {
        let duration = max(1, Double(model.now.durationMs))
        let shownMs = scrubbing ? scrubMs : Double(model.position)

        return VStack(spacing: compact ? 12 : 16) {
            VStack(spacing: 6) {
                MacWaveformSeekView(
                    progress: min(1, max(0, shownMs / duration)),
                    seed: song.id.hashValue,
                    accent: model.palette.accentColor
                ) { frac in
                    scrubbing = true
                    scrubMs = frac * duration
                } onCommit: { frac in
                    scrubbing = false
                    model.seek(to: Int64(frac * duration))
                }
                .frame(height: compact ? 32 : 40)

                HStack {
                    Text(formatTime(Int64(shownMs)))
                    Spacer()
                    Button { showRemaining.toggle() } label: {
                        Text(showRemaining ? "-\(formatTime(max(0, model.now.durationMs - Int64(shownMs))))" : formatTime(model.now.durationMs))
                    }
                    .buttonStyle(.plain)
                }
                .font(.system(size: 11, weight: .medium).monospacedDigit())
                .foregroundStyle(.secondary)
            }

            HStack(spacing: compact ? 18 : 28) {
                Button { model.toggleShuffle() } label: {
                    Image(systemName: "shuffle")
                        .font(.system(size: compact ? 14 : 16, weight: .medium))
                        .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .white.opacity(0.65))
                }
                Button { model.previous() } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: compact ? 18 : 22))
                }
                Button { model.toggle() } label: {
                    Image(systemName: model.now.playing ? "pause.circle.fill" : "play.circle.fill")
                        .font(.system(size: compact ? 52 : 64))
                        .shadow(color: model.palette.accentColor.opacity(0.35), radius: 18, y: 4)
                }
                Button { model.next() } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: compact ? 18 : 22))
                }
                Button { model.cycleRepeat() } label: {
                    Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                        .font(.system(size: compact ? 14 : 16, weight: .medium))
                        .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .white.opacity(0.65))
                }
            }
            .buttonStyle(.plain)

            HStack(spacing: compact ? 12 : 16) {
                BarToggle(
                    icon: "infinity",
                    help: model.autoplay ? "Autoplay is on" : "Autoplay similar songs",
                    isOn: Binding(get: { model.autoplay }, set: { model.autoplay = $0 })
                )
                Button { model.startSongRadio(song) } label: {
                    Image(systemName: "dot.radiowaves.left.and.right")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help("Start radio from this song")
                SleepTimerControl()
                Spacer()
                DevicePicker()
                VolumeControl()
            }
        }
    }

    private func queueColumn(width: CGFloat) -> some View {
        QueueView()
            .environment(\.router, router)
            .frame(width: width)
            .background(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(Color(red: 0.09, green: 0.09, blue: 0.11).opacity(0.92))
                    .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(.white.opacity(0.12), lineWidth: 0.75))
            )
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .transition(.move(edge: .trailing).combined(with: .opacity))
    }

    @ViewBuilder
    private func lyricsColumn(compact: Bool) -> some View {
        if let lyrics = model.lyrics {
            if lyrics.synced {
                SyncedLyrics(lines: lyrics.lines, current: model.lyricLine, compact: compact)
            } else {
                ScrollView {
                    VStack(spacing: compact ? 12 : 16) {
                        ForEach(Array(lyrics.lines.enumerated()), id: \.offset) { _, line in
                            Text(line.value.isEmpty ? " " : line.value)
                                .font(.display(compact ? 21 : 25, weight: .semibold))
                                .foregroundStyle(.primary.opacity(0.85))
                                .multilineTextAlignment(.center)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 56)
                    .textSelection(.enabled)
                }
                .scrollIndicators(.never)
                .mask(LinearGradient(
                    stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.12),
                            .init(color: .black, location: 0.88), .init(color: .clear, location: 1)],
                    startPoint: .top, endPoint: .bottom
                ))
            }
        } else {
            VStack(spacing: 8) {
                Kicker(text: model.lyricsLoading ? "Loading" : "No lyrics").foregroundStyle(.tint)
                Text(model.lyricsLoading ? "Finding the words…" : "There are no lyrics for this song on your server.")
                    .font(.display(24, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func audioQualityLabel(_ song: Song) -> String? {
        let format = song.suffix?.uppercased().trimmingCharacters(in: .whitespaces)
        let depth = song.bitDepth?.intValue
        let rate = song.samplingRate?.intValue
        let bitrate = song.bitRate?.intValue
        var parts: [String] = []
        if let format, !format.isEmpty { parts.append(format) }
        if let depth, depth > 0, let rate, rate > 0 {
            let khz = Double(rate) / 1000.0
            let khzText = khz.truncatingRemainder(dividingBy: 1) == 0 ? "\(Int(khz))" : String(format: "%.1f", khz)
            parts.append("\(depth)-bit/\(khzText)kHz")
        } else if let bitrate, bitrate > 0 {
            parts.append("\(bitrate) kbps")
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private func copySongLink(_ song: Song) {
        Task {
            if let links = try? await model.core.songLinks(title: song.title, artist: song.artist ?? "", isrc: song.isrc.first) {
                let link = links.songLink ?? links.spotify
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(link, forType: .string)
                model.showToast("Copied link")
            }
        }
    }
}

private struct MacWaveformSeekView: View {
    let progress: Double
    let seed: Int
    let accent: Color
    let onScrub: (Double) -> Void
    let onCommit: (Double) -> Void

    private let barCount = 48

    var body: some View {
        GeometryReader { geo in
            HStack(alignment: .center, spacing: 3) {
                ForEach(0..<barCount, id: \.self) { i in
                    let frac = Double(i) / Double(barCount - 1)
                    Capsule()
                        .fill(frac <= progress ? accent : Color.white.opacity(0.24))
                        .frame(height: max(4, geo.size.height * barHeight(index: i)))
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        let frac = min(1, max(0, value.location.x / max(1, geo.size.width)))
                        onScrub(frac)
                    }
                    .onEnded { value in
                        let frac = min(1, max(0, value.location.x / max(1, geo.size.width)))
                        onCommit(frac)
                    }
            )
        }
    }

    private func barHeight(index: Int) -> CGFloat {
        let x = Double(abs(seed &+ index &* 2654435761) % 1000) / 1000.0
        let wave = sin(Double(index) * 0.45) * 0.25 + 0.5
        return CGFloat(0.22 + (x * 0.55 + wave * 0.45) * 0.72)
    }
}

/// Kept for PlayerBar's LyricPreview matched geometry backdrop.
struct LyricsCardBackground: View {
    var radius: CGFloat = 22

    var body: some View {
        RoundedRectangle(cornerRadius: radius)
            .fill(.ultraThinMaterial)
            .overlay(RoundedRectangle(cornerRadius: radius).fill(.black.opacity(0.3)))
            .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(.white.opacity(0.12)))
            .shadow(color: .black.opacity(0.3), radius: 30, y: 14)
    }
}

private struct SyncedLyrics: View {
    @Environment(AppModel.self) private var model
    let lines: [LyricLine]
    let current: Int
    var compact: Bool = false

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: compact ? 18 : 22) {
                    Color.clear.frame(height: 120)
                    ForEach(Array(lines.enumerated()), id: \.offset) { i, line in
                        LyricRow(
                            text: line.value,
                            state: i == current ? .current : i < current ? .past : .upcoming,
                            compact: compact
                        ) {
                            model.seek(to: line.start)
                        }
                        .id(i)
                    }
                    Color.clear.frame(height: 240)
                }
            }
            .scrollIndicators(.never)
            .mask(LinearGradient(
                stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.14),
                        .init(color: .black, location: 0.86), .init(color: .clear, location: 1)],
                startPoint: .top, endPoint: .bottom
            ))
            .onChange(of: current, initial: true) {
                withAnimation(.smooth(duration: 0.6)) { proxy.scrollTo(max(current, 0), anchor: UnitPoint(x: 0.5, y: 0.35)) }
            }
        }
    }
}

private struct LyricRow: View {
    enum State { case past, current, upcoming }
    let text: String
    let state: State
    var compact: Bool = false
    let seek: () -> Void
    @SwiftUI.State private var hover = false

    var body: some View {
        Text(text.isEmpty ? "♪" : text)
            .font(.display(compact ? (state == .current ? 26 : 22) : (state == .current ? 32 : 26), weight: .bold))
            .foregroundStyle(.primary.opacity(state == .current ? 1 : hover ? 0.75 : state == .past ? 0.35 : 0.52))
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity)
            .animation(.easeOut(duration: 0.3), value: state)
            .contentShape(Rectangle())
            .onTapGesture(perform: seek)
            .onHover { hover = $0 }
    }
}
