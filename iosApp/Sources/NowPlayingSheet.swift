import AVKit
import GrooveKit
import SwiftUI

struct NowPlayingSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var sizeClass
    @AppStorage(UIKey.waveformSeekBar) private var waveformSeekBar = true
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true

    var startWithLyrics: Bool = false
    var onNavigate: ((IOSRoute) -> Void)? = nil

    enum Panel: String, CaseIterable {
        case artwork = "Playing"
        case lyrics = "Lyrics"
        case queue = "Up Next"
    }

    @State private var panel: Panel = .artwork
    @State private var showQueueDrawer = false
    @State private var showLandscapeLyrics = true
    @State private var showFullLyrics = false
    @State private var scrubbing = false
    @State private var scrubMs: Double = 0
    @State private var showRemaining = true
    @State private var showDevices = false
    @State private var shareItem: ShareItem?

    var body: some View {
        ZStack {
            AmbientBackground(palette: model.palette, still: !model.now.playing)
                .ignoresSafeArea()

            GeometryReader { geo in
                let isRegular = sizeClass == .regular
                let isLandscape = geo.size.width > geo.size.height

                VStack(spacing: isRegular ? 16 : 14) {
                    topBar

                    if isRegular {
                        HStack(spacing: showQueueDrawer && isLandscape ? 22 : 28) {
                            if let song = model.current {
                                if isLandscape {
                                    iPadLandscapeStage(song: song, size: geo.size)
                                } else {
                                    iPadPortraitStage(song: song, size: geo.size)
                                }
                            } else {
                                ContentUnavailableView("Nothing Playing", systemImage: "music.note")
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                            }

                            if showQueueDrawer {
                                queueDrawer(width: isLandscape ? min(300, geo.size.width * 0.27) : 340)
                            }
                        }
                        .padding(.horizontal, isLandscape ? (showQueueDrawer ? 28 : 40) : 32)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .animation(.snappy, value: showQueueDrawer)
                        .animation(.snappy, value: showLandscapeLyrics)

                        // Anchored bottom-right so Up Next sits directly under the right-hand queue drawer and never jumps.
                        HStack(spacing: 18) {
                            Spacer()
                            let lyricsActive = isLandscape ? showLandscapeLyrics : showFullLyrics
                            Button {
                                if isLandscape {
                                    withAnimation(.snappy) { showLandscapeLyrics.toggle() }
                                } else {
                                    showFullLyrics = true
                                }
                            } label: {
                                Image(systemName: "quote.bubble")
                                    .font(.title3)
                                    .foregroundStyle(lyricsActive ? model.palette.accentColor : .white.opacity(0.85))
                                    .frame(width: 38, height: 38)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Lyrics")

                            Button {
                                withAnimation(.snappy) { showQueueDrawer.toggle() }
                            } label: {
                                Image(systemName: "list.bullet")
                                    .font(.title3)
                                    .foregroundStyle(showQueueDrawer ? model.palette.accentColor : .white.opacity(0.85))
                                    .frame(width: 38, height: 38)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Up Next")
                        }
                        .padding(.horizontal, 28)
                    } else {
                        Picker("View", selection: $panel) {
                            ForEach(Panel.allCases, id: \.self) { p in
                                Text(p.rawValue).tag(p)
                            }
                        }
                        .pickerStyle(.segmented)
                        .padding(.horizontal, 24)

                        Group {
                            switch panel {
                            case .artwork:
                                if let song = model.current {
                                    phoneArtworkStage(song: song, size: geo.size)
                                } else {
                                    ContentUnavailableView("Nothing Playing", systemImage: "music.note")
                                }
                            case .lyrics:
                                SyncedLyricsView(centered: true)
                                    .padding(.horizontal, 12)
                                    .background(Color(red: 0.07, green: 0.07, blue: 0.09).opacity(0.86), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                                    .padding(.horizontal, 16)
                            case .queue:
                                QueueListView()
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                        if let song = model.current {
                            transportControls(song: song, isRegular: false)
                        }
                    }
                }
                .padding(.top, 10)
                .padding(.bottom, isRegular ? 28 : 20)
                .onAppear {
                    if startWithLyrics {
                        if isRegular && isLandscape {
                            showLandscapeLyrics = true
                        } else if isRegular {
                            showFullLyrics = true
                        } else {
                            panel = .lyrics
                        }
                    }
                }
                .onChange(of: isLandscape) { _, landscape in
                    // Landscape iPad shows full lyrics inline, so dismiss the portrait-only full-screen lyrics sheet.
                    if isRegular && landscape && showFullLyrics {
                        showFullLyrics = false
                        showLandscapeLyrics = true
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $showFullLyrics) {
            IOSLyricsView { showFullLyrics = false }
                .environment(model)
                .preferredColorScheme(.dark)
        }
        .sheet(isPresented: $showDevices) {
            DevicesSpeakersSheet()
                .environment(model)
                .preferredColorScheme(.dark)
                .presentationSizing(.fitted)
        }
        .sheet(item: $shareItem) { item in
            ActivityShareSheet(url: item.url)
                .presentationDetents([.medium, .large])
        }
    }

    private func queueDrawer(width: CGFloat) -> some View {
        QueueListView(onClose: { withAnimation(.snappy) { showQueueDrawer = false } })
            .frame(width: width)
            .glassCard(radius: 22)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .transition(.move(edge: .trailing).combined(with: .opacity))
    }

    @ViewBuilder
    private func iPadLandscapeStage(song: Song, size: CGSize) -> some View {
        let hasLyrics = model.lyricsLoading || (model.lyrics?.lines.isEmpty == false)
        let showingLyrics = showLandscapeLyrics && hasLyrics
        let threeColumns = showingLyrics && showQueueDrawer

        if showingLyrics {
            let playerWidth: CGFloat = threeColumns ? min(340, max(290, size.width * 0.30)) : min(420, size.width * 0.39)
            let coverSide: CGFloat = threeColumns
                ? min(size.height * 0.34, playerWidth - 36, 250)
                : min(size.height * 0.42, playerWidth - 24, 320)

            HStack(alignment: .center, spacing: threeColumns ? 22 : 36) {
                VStack(spacing: threeColumns ? 14 : 18) {
                    Spacer(minLength: 4)
                    swipeableCover(song: song, side: coverSide, corner: 18)
                    Spacer(minLength: 4)
                    trackHeader(song: song, titleSize: threeColumns ? 24 : 28)
                    transportControls(
                        song: song,
                        isRegular: true,
                        isLandscape: true,
                        compact: threeColumns,
                        horizontalPadding: 0
                    )
                }
                .frame(width: playerWidth)
                .frame(maxHeight: .infinity)

                SyncedLyricsView(centered: true, compact: threeColumns)
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0),
                                .init(color: .black, location: 0.09),
                                .init(color: .black, location: 0.91),
                                .init(color: .clear, location: 1),
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .transition(.opacity)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            let maxSide = min(size.height * 0.66, showQueueDrawer ? 360 : 460)
            HStack(alignment: .center, spacing: 44) {
                swipeableCover(song: song, side: maxSide, corner: 22)

                VStack(alignment: .leading, spacing: 20) {
                    trackHeader(song: song, titleSize: 32)
                    transportControls(song: song, isRegular: true, isLandscape: true, horizontalPadding: 0)
                }
                .frame(maxWidth: 440)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    @ViewBuilder
    private func iPadPortraitStage(song: Song, size: CGSize) -> some View {
        let availableWidth = showQueueDrawer ? max(300, size.width - 420) : min(size.width - 96, 620)
        let coverSide = min(availableWidth, size.height * 0.43, 460)
        VStack(spacing: 22) {
            Spacer(minLength: 8)
            swipeableCover(song: song, side: coverSide, corner: 22)
            Spacer(minLength: 8)
            VStack(alignment: .leading, spacing: 18) {
                trackHeader(song: song, titleSize: 32)
                if lyricsPreview {
                    lyricsPeekBlock(song: song)
                }
                transportControls(song: song, isRegular: true, isLandscape: false, horizontalPadding: 0)
            }
            .frame(maxWidth: max(coverSide, 560))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    @ViewBuilder
    private func phoneArtworkStage(song: Song, size: CGSize) -> some View {
        let hasLyricsPeek = lyricsPreview
            && (model.lyrics?.lines.contains { !$0.value.trimmingCharacters(in: .whitespaces).isEmpty } == true)
        let coverSide = min(size.width - 64, size.height * (hasLyricsPeek ? 0.30 : 0.40), hasLyricsPeek ? 260 : 360)
        VStack(spacing: hasLyricsPeek ? 10 : 16) {
            Spacer(minLength: 4)
            swipeableCover(song: song, side: coverSide, corner: 18)
            Spacer(minLength: 4)
            VStack(alignment: .leading, spacing: hasLyricsPeek ? 8 : 12) {
                trackHeader(song: song, titleSize: 24)
                if lyricsPreview {
                    lyricsPeekBlock(song: song)
                }
            }
            .padding(.horizontal, 28)
        }
    }

    private func swipeableCover(song: Song, side: CGFloat, corner: CGFloat) -> some View {
        CoverView(coverArt: song.coverArt, size: 900, corner: corner, serverId: model.serverId(of: song.id))
            .frame(width: side, height: side)
            .shadow(color: .black.opacity(0.45), radius: 32, y: 16)
            .scaleEffect(model.now.playing ? 1 : 0.94)
            .animation(.spring(response: 0.45, dampingFraction: 0.78), value: model.now.playing)
            .gesture(
                DragGesture(minimumDistance: 28)
                    .onEnded { value in
                        if abs(value.translation.width) > abs(value.translation.height) * 1.4 {
                            if value.translation.width < -80 { model.next() }
                            else if value.translation.width > 80 { model.previous() }
                        } else if value.translation.height > 110 && abs(value.translation.width) < 80 {
                            dismiss()
                        }
                    }
            )
    }

    @ViewBuilder
    private func trackHeader(song: Song, titleSize: CGFloat) -> some View {
        HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 5) {
                Text(song.title)
                    .font(.display(titleSize))
                    .lineLimit(2)

                HStack(spacing: 8) {
                    artistLink(song)
                    if let quality = audioQualityLabel(song) {
                        Text(quality)
                            .font(.caption2.weight(.semibold).monospacedDigit())
                            .foregroundStyle(.white.opacity(0.7))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(.white.opacity(0.11), in: Capsule())
                    }
                }
            }
            Spacer(minLength: 8)
            Button { model.toggleStar(song) } label: {
                Image(systemName: model.isStarred(song) ? "heart.fill" : "heart")
                    .font(.title2)
                    .foregroundStyle(model.isStarred(song) ? model.palette.accentColor : .white)
                    .frame(width: 40, height: 40)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(model.isStarred(song) ? "Remove Favourite" : "Favourite")
        }
    }

    @ViewBuilder
    private func artistLink(_ song: Song) -> some View {
        let credited = song.artists
        if credited.count > 1, let onNavigate {
            Menu {
                ForEach(credited, id: \.id) { ref in
                    Button(ref.name) { onNavigate(.artist(ref.id)) }
                }
            } label: {
                Text(song.artist ?? "")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white.opacity(0.75))
                    .lineLimit(1)
            }
        } else if let artistId = song.artistId ?? credited.first?.id, let onNavigate {
            Button {
                onNavigate(.artist(artistId))
            } label: {
                Text(song.artist ?? "")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white.opacity(0.75))
                    .lineLimit(1)
            }
            .buttonStyle(.plain)
        } else {
            Text(song.artist ?? "")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.white.opacity(0.72))
                .lineLimit(1)
        }
    }

    @ViewBuilder
    private func lyricsPeekBlock(song: Song) -> some View {
        if let lyrics = model.lyrics {
            let nonEmpty = lyrics.lines.filter { !$0.value.trimmingCharacters(in: .whitespaces).isEmpty }
            if !nonEmpty.isEmpty {
                let rawIdx = lyrics.synced ? model.lyricLine : 0
                let currentText: String = {
                    if lyrics.synced && rawIdx < 0 { return "♪" }
                    let idx = max(0, min(rawIdx, lyrics.lines.count - 1))
                    let text = lyrics.lines[idx].value.trimmingCharacters(in: .whitespaces)
                    return text.isEmpty ? "♪" : text
                }()
                let nextText: String? = {
                    let start = (lyrics.synced && rawIdx < 0) ? 0 : max(0, rawIdx) + 1
                    guard start < lyrics.lines.count else { return nil }
                    return lyrics.lines[start...].first { !$0.value.trimmingCharacters(in: .whitespaces).isEmpty }?.value
                }()
                let isRegular = sizeClass == .regular
                let lineSize: CGFloat = isRegular ? 21 : 17

                Button {
                    if isRegular {
                        showFullLyrics = true
                    } else {
                        panel = .lyrics
                    }
                } label: {
                    // Matches Android LyricsPeek: centered equal-size display serif, white active + dimmed next.
                    VStack(alignment: .center, spacing: isRegular ? 6 : 4) {
                        Text(currentText)
                            .font(.display(lineSize, weight: .bold))
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                            .lineLimit(isRegular ? 2 : 1)
                            .minimumScaleFactor(0.85)
                        if let nextText {
                            Text(nextText)
                                .font(.display(lineSize, weight: .bold))
                                .foregroundStyle(.white.opacity(0.45))
                                .multilineTextAlignment(.center)
                                .lineLimit(isRegular ? 2 : 1)
                                .minimumScaleFactor(0.85)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: isRegular ? 76 : 46, alignment: .center)
                    .padding(.vertical, isRegular ? 4 : 2)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .animation(.easeInOut(duration: 0.25), value: rawIdx)
            }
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

    private var topBar: some View {
        HStack {
            Button { dismiss() } label: {
                Image(systemName: "chevron.down")
                    .font(.title3.weight(.semibold))
                    .frame(width: 40, height: 40)
            }
            .buttonStyle(.plain)

            Spacer()

            VStack(spacing: 2) {
                Kicker(model.playingOn.map { "Playing on \($0)" } ?? "Now Playing", size: 10)
                    .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .secondary)
                if let song = model.current, let album = song.album, !album.isEmpty {
                    if let albumId = song.albumId, let onNavigate {
                        Button {
                            onNavigate(.album(albumId))
                        } label: {
                            Text(album)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                        }
                        .buttonStyle(.plain)
                    } else {
                        Text(album)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                    }
                }
            }

            Spacer()

            if let song = model.current {
                Menu {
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
                    if let albumId = song.albumId, let onNavigate {
                        Button { onNavigate(.album(albumId)) } label: {
                            Label("Go to Album", systemImage: "square.stack")
                        }
                    }
                    if let artistId = song.artistId ?? song.artists.first?.id, let onNavigate {
                        Button { onNavigate(.artist(artistId)) } label: {
                            Label("Go to Artist", systemImage: "music.mic")
                        }
                    }
                    Button {
                        model.startSongRadio(song)
                    } label: {
                        Label("Start Radio", systemImage: "dot.radiowaves.left.and.right")
                    }
                    IOSShareMenu(target: IOSShareTarget(song)) { url in
                        shareItem = ShareItem(url: url)
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.title3)
                        .frame(width: 40, height: 40)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("More Options")
            } else {
                Color.clear.frame(width: 40, height: 40)
            }
        }
        .padding(.horizontal, 20)
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 20)
                .onEnded { value in
                    if value.translation.height > 80 && abs(value.translation.width) < 80 {
                        dismiss()
                    }
                }
        )
    }

    @ViewBuilder
    private func transportControls(
        song: Song,
        isRegular: Bool,
        isLandscape: Bool = false,
        compact: Bool = false,
        horizontalPadding: CGFloat = 28
    ) -> some View {
        let duration = max(1, Double(model.now.durationMs))
        let shownMs = scrubbing ? scrubMs : Double(model.position)

        VStack(spacing: compact ? 12 : (isRegular ? 18 : 14)) {
            VStack(spacing: 6) {
                if waveformSeekBar {
                    WaveformSeekView(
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
                    .frame(height: compact ? 34 : (isRegular ? 44 : 36))
                } else {
                    Slider(
                        value: Binding(
                            get: { shownMs },
                            set: { scrubMs = $0 }
                        ),
                        in: 0...duration,
                        onEditingChanged: { editing in
                            scrubbing = editing
                            if !editing { model.seek(to: Int64(scrubMs)) }
                        }
                    )
                    .tint(model.palette.accentColor)
                }

                HStack {
                    Text(formatTime(Int64(shownMs)))
                    Spacer()
                    Button {
                        showRemaining.toggle()
                    } label: {
                        Text(showRemaining ? "-\(formatTime(max(0, model.now.durationMs - Int64(shownMs))))" : formatTime(model.now.durationMs))
                    }
                    .buttonStyle(.plain)
                }
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
            }
            .padding(.horizontal, horizontalPadding)

            HStack(spacing: compact ? 18 : (isRegular ? 34 : 26)) {
                Button { model.toggleShuffle() } label: {
                    Image(systemName: "shuffle")
                        .font(compact ? .body : .title3)
                        .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .white.opacity(0.65))
                }
                Button { model.previous() } label: {
                    Image(systemName: "backward.fill").font(compact ? .title3 : (isRegular ? .title : .title2))
                }
                Button { model.toggle() } label: {
                    Image(systemName: model.now.playing ? "pause.circle.fill" : "play.circle.fill")
                        .font(.system(size: compact ? 58 : (isRegular ? 74 : 64)))
                        .shadow(color: model.palette.accentColor.opacity(0.35), radius: 18, y: 4)
                }
                Button { model.next() } label: {
                    Image(systemName: "forward.fill").font(compact ? .title3 : (isRegular ? .title : .title2))
                }
                Button { model.cycleRepeat() } label: {
                    Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                        .font(compact ? .body : .title3)
                        .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .white.opacity(0.65))
                }
            }
            .buttonStyle(.plain)

            HStack(spacing: compact ? 8 : 14) {
                Button {
                    model.autoplay.toggle()
                } label: {
                    Image(systemName: "infinity")
                        .font(compact ? .body : .title3)
                        .foregroundStyle(model.autoplay ? model.palette.accentColor : .white.opacity(0.68))
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(model.autoplay ? "Autoplay On" : "Autoplay Off")

                Button {
                    model.startSongRadio(song)
                } label: {
                    Image(systemName: "dot.radiowaves.left.and.right")
                        .font(compact ? .body : .title3)
                        .foregroundStyle(.white.opacity(0.78))
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Start Radio")

                IOSSleepTimerButton(compact: compact)

                if isRegular { Spacer() }

                Button {
                    model.findSpeakersIfStale()
                    showDevices = true
                } label: {
                    Label(model.playingOn ?? "Speakers & Devices", systemImage: "hifispeaker.and.appletv")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .white.opacity(0.88))
                        .background(.white.opacity(0.1), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Speakers & Devices")

                if !isRegular {
                    Spacer()

                    HStack(spacing: 18) {
                        Button {
                            panel = panel == .lyrics ? .artwork : .lyrics
                        } label: {
                            Image(systemName: "quote.bubble")
                                .font(.title3)
                                .foregroundStyle(panel == .lyrics ? model.palette.accentColor : .white.opacity(0.85))
                                .frame(width: 34, height: 34)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Lyrics")

                        Button {
                            panel = panel == .queue ? .artwork : .queue
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.title3)
                                .foregroundStyle(panel == .queue ? model.palette.accentColor : .white.opacity(0.85))
                                .frame(width: 34, height: 34)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Up Next")
                    }
                }
            }
            .padding(.horizontal, horizontalPadding)
        }
    }
}

private struct IOSSleepTimerButton: View {
    @Environment(AppModel.self) private var model
    let compact: Bool

    var body: some View {
        let timer = model.sleepTimer
        Menu {
            if timer.active {
                Text("Sleep timer: \(timer.label)")
            }
            if timer.mode == .duration {
                Button("+10 minutes") { model.extendSleepTimer(minutes: 10) }
            }
            ForEach([15, 30, 45, 60], id: \.self) { mins in
                Button("\(mins) minutes") { model.startSleepTimer(minutes: mins) }
            }
            Button("End of track") { model.startSleepTimerEndOfTrack() }
            if timer.active {
                Button("Turn Off", role: .destructive) { model.cancelSleepTimer() }
            }
        } label: {
            if timer.active {
                HStack(spacing: 4) {
                    Image(systemName: "moon.zzz.fill")
                        .font(.caption2.weight(.semibold))
                    Text(timer.shortLabel)
                        .font(.caption2.weight(.semibold).monospacedDigit())
                }
                .foregroundStyle(model.palette.accentColor)
                .padding(.horizontal, 9)
                .padding(.vertical, 6)
                .background(model.palette.accentColor.opacity(0.18), in: Capsule())
            } else {
                Image(systemName: "moon.zzz")
                    .font(compact ? .body : .title3)
                    .foregroundStyle(.white.opacity(0.74))
                    .frame(width: 34, height: 34)
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(timer.active ? "Sleep Timer \(timer.label)" : "Sleep Timer")
    }
}

private struct ShareItem: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

struct IOSShareTarget {
    let title: String
    let artist: String
    var isrc: String? = nil
    var album: Bool = false

    init(_ song: Song) {
        self.title = song.title
        self.artist = song.artist ?? ""
        self.isrc = song.isrc.first
        self.album = false
    }

    init(_ album: Album) {
        self.title = album.name
        self.artist = album.artist ?? ""
        self.isrc = nil
        self.album = true
    }
}

/// Share submenu offering song.link, Spotify, and YouTube Music (plus direct Open actions), matching macOS and Android.
struct IOSShareMenu: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    let target: IOSShareTarget
    var onShareURL: ((URL) -> Void)? = nil

    var body: some View {
        Menu("Share", systemImage: "square.and.arrow.up") {
            Button("song.link", systemImage: "link") {
                Task { await shareSongLink() }
            }
            Button("Spotify", systemImage: "link") {
                Task { deliver(await spotifyLink()) }
            }
            Button("YouTube Music", systemImage: "link") {
                Task { deliver(await youtubeMusicLink()) }
            }
            Divider()
            Button("Open in Spotify", systemImage: "arrow.up.right.square") {
                Task {
                    if let url = URL(string: await spotifyLink()) { openURL(url) }
                }
            }
            Button("Open in YouTube Music", systemImage: "arrow.up.right.square") {
                Task {
                    if let url = URL(string: await youtubeMusicLink()) { openURL(url) }
                }
            }
        }
    }

    private func shareSongLink() async {
        let links = try? await (target.album
            ? model.core.albumLinks(title: target.title, artist: target.artist)
            : model.core.songLinks(title: target.title, artist: target.artist, isrc: target.isrc))
        if let page = links?.songLink {
            deliver(page)
        } else {
            let fallback = await spotifyLink()
            model.showToast("Not found on song.link, using Spotify link")
            deliver(fallback)
        }
    }

    private func spotifyLink() async -> String {
        (try? await model.core.spotifyLink(title: target.title, artist: target.artist, isrc: target.isrc, album: target.album))
            ?? model.core.searchLinks(title: target.title, artist: target.artist).spotify
    }

    private func youtubeMusicLink() async -> String {
        (try? await model.core.youTubeMusicLink(title: target.title, artist: target.artist, album: target.album))
            ?? model.core.searchLinks(title: target.title, artist: target.artist).youtubeMusic
    }

    private func deliver(_ link: String) {
        guard let url = URL(string: link) else {
            model.showToast("Couldn't build share link")
            return
        }
        if let onShareURL {
            onShareURL(url)
        } else {
            presentSystemShareSheet(url: url)
        }
    }

    private func presentSystemShareSheet(url: URL) {
        guard let scene = UIApplication.shared.connectedScenes.first(where: { $0.activationState == .foregroundActive }) as? UIWindowScene,
              let root = scene.windows.first(where: { $0.isKeyWindow })?.rootViewController else {
            UIPasteboard.general.string = url.absoluteString
            model.showToast("Link copied")
            return
        }
        var top = root
        while let presented = top.presentedViewController { top = presented }
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        if let pop = controller.popoverPresentationController {
            pop.sourceView = top.view
            pop.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 0, height: 0)
            pop.permittedArrowDirections = []
        }
        top.present(controller, animated: true)
    }
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

/// Deterministic waveform scrubber for iOS Now Playing.
struct WaveformSeekView: View {
    let progress: Double
    let seed: Int
    let accent: Color
    let onScrub: (Double) -> Void
    let onCommit: (Double) -> Void

    private let barCount = 44

    var body: some View {
        GeometryReader { geo in
            HStack(alignment: .center, spacing: 3) {
                ForEach(0..<barCount, id: \.self) { i in
                    let frac = Double(i) / Double(barCount - 1)
                    let heightFrac = barHeight(index: i)
                    Capsule()
                        .fill(frac <= progress ? accent : Color.white.opacity(0.24))
                        .frame(height: max(4, geo.size.height * heightFrac))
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

/// Dedicated full-screen high-contrast lyrics view (mirrors macOS LyricsView; full player controls on iPad left column).
struct IOSLyricsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @AppStorage(UIKey.waveformSeekBar) private var waveformSeekBar = true
    let close: () -> Void

    @State private var scrubbing = false
    @State private var scrubMs: Double = 0
    @State private var showDevices = false

    var body: some View {
        ZStack {
            Color(red: 0.07, green: 0.07, blue: 0.09)
                .ignoresSafeArea()

            if let song = model.current {
                CoverView(coverArt: song.coverArt, size: 300, corner: 0, serverId: model.serverId(of: song.id))
                    .scaleEffect(1.6)
                    .blur(radius: 90)
                    .opacity(0.22)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
                    .ignoresSafeArea()
                    .allowsHitTesting(false)

                if sizeClass == .regular {
                    HStack(alignment: .center, spacing: 44) {
                        iPadPlayerColumn(song: song)
                            .frame(width: 300)

                        SyncedLyricsView(centered: true)
                            .frame(maxWidth: 660, maxHeight: .infinity)
                    }
                    .padding(.horizontal, 44)
                    .padding(.vertical, 32)
                } else {
                    VStack(spacing: 12) {
                        VStack(spacing: 2) {
                            Text(song.title).font(.headline).lineLimit(1)
                            if let artist = song.artist {
                                Text(artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                        }
                        .padding(.top, 16)
                        SyncedLyricsView(centered: true)
                    }
                    .padding(.horizontal, 12)
                }
            } else {
                ContentUnavailableView("No Lyrics", systemImage: "quote.bubble", description: Text("Play something to see its lyrics."))
            }
        }
        .overlay(alignment: .topTrailing) {
            Button(action: close) {
                Image(systemName: "chevron.down")
                    .font(.body.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(.white.opacity(0.14), in: Circle())
            }
            .buttonStyle(.plain)
            .padding(20)
            .accessibilityLabel("Close Lyrics")
        }
        .sheet(isPresented: $showDevices) {
            DevicesSpeakersSheet()
                .environment(model)
                .preferredColorScheme(.dark)
                .presentationSizing(.fitted)
        }
    }

    @ViewBuilder
    private func iPadPlayerColumn(song: Song) -> some View {
        let duration = max(1, Double(model.now.durationMs))
        let shownMs = scrubbing ? scrubMs : Double(model.position)

        VStack(alignment: .leading, spacing: 16) {
            CoverView(coverArt: song.coverArt, size: 600, corner: 18, serverId: model.serverId(of: song.id))
                .frame(width: 280, height: 280)
                .shadow(color: .black.opacity(0.5), radius: 24, y: 12)

            VStack(alignment: .leading, spacing: 4) {
                Kicker(model.playingOn.map { "Playing on \($0)" } ?? "Now Playing", size: 10)
                    .foregroundStyle(model.palette.accentColor)
                HStack(alignment: .top, spacing: 8) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(song.title)
                            .font(.display(26))
                            .lineLimit(2)
                        if let artist = song.artist {
                            Text(artist)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white.opacity(0.74))
                                .lineLimit(1)
                        }
                        if let album = song.album, !album.isEmpty {
                            Text(album)
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.48))
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 4)
                    Button { model.toggleStar(song) } label: {
                        Image(systemName: model.isStarred(song) ? "heart.fill" : "heart")
                            .font(.title3)
                            .foregroundStyle(model.isStarred(song) ? model.palette.accentColor : .white.opacity(0.85))
                            .frame(width: 34, height: 34)
                    }
                    .buttonStyle(.plain)
                }
            }

            VStack(spacing: 6) {
                if waveformSeekBar {
                    WaveformSeekView(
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
                    .frame(height: 32)
                } else {
                    Slider(
                        value: Binding(
                            get: { shownMs },
                            set: { scrubMs = $0 }
                        ),
                        in: 0...duration,
                        onEditingChanged: { editing in
                            scrubbing = editing
                            if !editing { model.seek(to: Int64(scrubMs)) }
                        }
                    )
                    .tint(model.palette.accentColor)
                }

                HStack {
                    Text(formatTime(Int64(shownMs)))
                    Spacer()
                    Text(formatTime(model.now.durationMs))
                }
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.secondary)
            }

            HStack {
                Button { model.toggleShuffle() } label: {
                    Image(systemName: "shuffle")
                        .font(.body)
                        .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .white.opacity(0.65))
                }
                Spacer()
                Button { model.previous() } label: {
                    Image(systemName: "backward.fill").font(.title3)
                }
                Spacer()
                Button { model.toggle() } label: {
                    Image(systemName: model.now.playing ? "pause.circle.fill" : "play.circle.fill")
                        .font(.system(size: 52))
                }
                Spacer()
                Button { model.next() } label: {
                    Image(systemName: "forward.fill").font(.title3)
                }
                Spacer()
                Button { model.cycleRepeat() } label: {
                    Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                        .font(.body)
                        .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .white.opacity(0.65))
                }
            }
            .buttonStyle(.plain)

            Button {
                model.findSpeakersIfStale()
                showDevices = true
            } label: {
                Label(model.playingOn ?? "Speakers & Devices", systemImage: "hifispeaker.and.appletv")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .white.opacity(0.85))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(.white.opacity(0.1), in: Capsule())
            }
            .buttonStyle(.plain)
        }
    }
}

struct SyncedLyricsView: View {
    @Environment(AppModel.self) private var model
    var centered: Bool = true
    var compact: Bool = false

    var body: some View {
        if model.lyricsLoading {
            ProgressView("Loading lyrics…")
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let lyrics = model.lyrics, !lyrics.lines.isEmpty {
            let activeSize: CGFloat = compact ? 23 : 28
            let inactiveSize: CGFloat = compact ? 18 : 22
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: centered ? .center : .leading, spacing: compact ? 16 : 20) {
                        ForEach(Array(lyrics.lines.enumerated()), id: \.offset) { idx, line in
                            let active = lyrics.synced && idx == model.lyricLine
                            let past = lyrics.synced && model.lyricLine >= 0 && idx < model.lyricLine
                            let ink: Color = if !lyrics.synced {
                                Color.white.opacity(0.88)
                            } else if active {
                                Color.white
                            } else if past {
                                Color.white.opacity(0.35)
                            } else {
                                Color.white.opacity(0.65)
                            }
                            Text(line.value.isEmpty ? "♪" : line.value)
                                .font(.display(active ? activeSize : inactiveSize, weight: active ? .bold : .semibold))
                                .foregroundStyle(ink)
                                .multilineTextAlignment(centered ? .center : .leading)
                                .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
                                .id(idx)
                                .onTapGesture {
                                    if lyrics.synced { model.seek(to: line.start) }
                                }
                        }
                    }
                    .padding(.horizontal, compact ? 14 : 24)
                    .padding(.vertical, 48)
                }
                .scrollIndicators(.never)
                .onAppear {
                    if lyrics.synced && model.lyricLine >= 0 {
                        proxy.scrollTo(model.lyricLine, anchor: .center)
                    }
                }
                .onChange(of: model.lyricLine) { _, newLine in
                    guard newLine >= 0 else { return }
                    withAnimation(.easeInOut(duration: 0.35)) {
                        proxy.scrollTo(newLine, anchor: .center)
                    }
                }
            }
        } else {
            ContentUnavailableView("No Lyrics", systemImage: "quote.bubble", description: Text("Lyrics aren't available for this track."))
        }
    }
}

struct QueueListView: View {
    @Environment(AppModel.self) private var model
    var onClose: (() -> Void)? = nil

    private enum QueueRowItem: Identifiable {
        case current(Int, Song)
        case upNextHeader(Bool)
        case upcoming(Int, Int, Song)

        var id: String {
            switch self {
            case .current(let idx, let song): "cur:\(idx):\(song.id)"
            case .upNextHeader(let has): "hdr:\(has)"
            case .upcoming(let idx, _, let song): "up:\(idx):\(song.id)"
            }
        }
    }

    var body: some View {
        let queue = model.now.queue
        let currentIndex = Int(model.now.index)
        if queue.isEmpty {
            ZStack(alignment: .topTrailing) {
                ContentUnavailableView("Queue Empty", systemImage: "list.bullet")
                if let onClose {
                    Button(action: onClose) {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title3)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .padding(16)
                }
            }
        } else {
            let base = max(0, currentIndex)
            let hasCurrent = base < queue.count
            let upcomingIndices = base + 1 < queue.count ? Array((base + 1)..<queue.count) : []
            let hasUpcoming = !upcomingIndices.isEmpty
            let items: [QueueRowItem] = {
                var rows: [QueueRowItem] = []
                if hasCurrent {
                    rows.append(.current(base, queue[base]))
                }
                rows.append(.upNextHeader(hasUpcoming))
                for idx in upcomingIndices {
                    rows.append(.upcoming(idx, idx - base, queue[idx]))
                }
                return rows
            }()

            VStack(spacing: 0) {
                // Pinned header keeps the kicker and close button aligned without a reorder grabber beside them.
                HStack {
                    Kicker(model.playingOn.map { "Playing on \($0)" } ?? "Now Playing", size: 10)
                        .foregroundStyle(model.palette.accentColor)
                    Spacer()
                    if let onClose {
                        Button(action: onClose) {
                            Image(systemName: "xmark.circle.fill")
                                .font(.title3)
                                .foregroundStyle(.white.opacity(0.45))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 6)

                List {
                    ForEach(items) { item in
                        switch item {
                        case .current(let qIndex, let song):
                            HStack(spacing: 12) {
                                CoverView(
                                    coverArt: song.coverArt,
                                    size: 200,
                                    corner: 8,
                                    serverId: model.serverId(of: song.id)
                                )
                                .frame(width: 52, height: 52)
                                .shadow(color: .black.opacity(0.35), radius: 8, y: 3)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(song.title)
                                        .font(.display(17))
                                        .foregroundStyle(.white)
                                        .lineLimit(2)
                                    Text(song.artist ?? "")
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 4)
                                EqualizerIcon(playing: model.now.playing, color: model.palette.accent)
                                    .frame(width: 14, height: 12)
                            }
                            .padding(.vertical, 6)
                            .listRowBackground(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(.white.opacity(0.08))
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 2)
                            )
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: 6, leading: 18, bottom: 6, trailing: 10))
                            .deleteDisabled(true)
                            .contextMenu {
                                if qIndex < queue.count - 1 {
                                    Button { model.moveInQueue(from: qIndex, to: queue.count - 1) } label: {
                                        Label("Move to Bottom", systemImage: "arrow.down.to.line")
                                    }
                                }
                            }

                        case .upNextHeader(let hasUpcoming):
                            VStack(alignment: .leading, spacing: 8) {
                                HStack(alignment: .firstTextBaseline) {
                                    Text("Up Next")
                                        .font(.display(21))
                                        .foregroundStyle(.white)
                                    Spacer()
                                    if hasUpcoming {
                                        let remaining = max(0, queue.count - base)
                                        Text("\(remaining) song" + (remaining == 1 ? "" : "s") + " · Drag or swipe")
                                            .font(.caption2)
                                            .foregroundStyle(.white.opacity(0.45))
                                    }
                                }
                                TitleRule(width: 32)
                                if !hasUpcoming {
                                    Text("Nothing queued.")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .padding(.top, 4)
                                }
                            }
                            .padding(.top, 10)
                            .padding(.bottom, 4)
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                            .moveDisabled(true)
                            .deleteDisabled(true)

                        case .upcoming(let qIndex, let number, let song):
                            SwipeToRemoveQueueRow(
                                onTap: { model.skip(to: qIndex) },
                                onRemove: { model.removeFromQueue(qIndex) }
                            ) {
                                HStack(spacing: 10) {
                                    Text(String(format: "%02d", number))
                                        .font(.display(13, weight: .regular).monospacedDigit())
                                        .foregroundStyle(.white.opacity(0.38))
                                        .frame(width: 22, alignment: .leading)
                                    CoverView(
                                        coverArt: song.coverArt,
                                        size: 120,
                                        corner: 6,
                                        serverId: model.serverId(of: song.id)
                                    )
                                    .frame(width: 38, height: 38)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(song.title)
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.white)
                                            .lineLimit(1)
                                        Text(song.artist ?? "")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 4)
                                    if model.isStarred(song) {
                                        Image(systemName: "heart.fill")
                                            .font(.caption2)
                                            .foregroundStyle(model.palette.accentColor)
                                    }
                                    Text(formatTime(Int64(song.duration) * 1000))
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.vertical, 3)
                                .contentShape(Rectangle())
                            }
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: 3, leading: 14, bottom: 3, trailing: 10))
                            .deleteDisabled(true)
                            .contextMenu {
                                Button { model.skip(to: qIndex) } label: {
                                    Label("Play Now", systemImage: "play.fill")
                                }
                                Button { model.startSongRadio(song) } label: {
                                    Label("Start Radio", systemImage: "dot.radiowaves.left.and.right")
                                }
                                Button { model.moveInQueue(from: qIndex, to: base) } label: {
                                    Label("Move to Top", systemImage: "arrow.up.to.line")
                                }
                                if qIndex < queue.count - 1 {
                                    Button { model.moveInQueue(from: qIndex, to: queue.count - 1) } label: {
                                        Label("Move to Bottom", systemImage: "arrow.down.to.line")
                                    }
                                }
                                Divider()
                                Button(role: .destructive) { model.removeFromQueue(qIndex) } label: {
                                    Label("Remove from Queue", systemImage: "minus.circle")
                                }
                            }
                        }
                    }
                    .onMove { from, to in
                        guard let source = from.first, hasCurrent else { return }
                        let lastQueueIndex = queue.count - 1
                        let fromIndex: Int
                        let toIndex: Int
                        if source == 0 {
                            guard to >= 2 else { return }
                            fromIndex = base
                            toIndex = to == 2
                                ? min(base + 1, lastQueueIndex)
                                : min(base + to - 2, lastQueueIndex)
                        } else if source >= 2 {
                            fromIndex = base + source - 1
                            if to == 0 {
                                toIndex = base
                            } else if to <= 2 {
                                toIndex = min(base + 1, lastQueueIndex)
                            } else if to > source {
                                toIndex = min(base + to - 2, lastQueueIndex)
                            } else {
                                toIndex = min(base + to - 1, lastQueueIndex)
                            }
                        } else {
                            return
                        }
                        if fromIndex != toIndex, fromIndex <= lastQueueIndex, toIndex <= lastQueueIndex {
                            model.moveInQueue(from: fromIndex, to: toIndex)
                        }
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .environment(\.editMode, .constant(.active))
            }
        }
    }
}

/// Enables swipe-left-to-remove on edit-mode List rows (where UIKit disables built-in swipeActions) without blocking vertical scrolling or drag handles.
private struct SwipeToRemoveQueueRow<Content: View>: View {
    let onTap: () -> Void
    let onRemove: () -> Void
    @ViewBuilder let content: () -> Content

    @State private var offsetX: CGFloat = 0
    @State private var revealed = false
    @State private var crossedFullSwipe = false

    private let revealWidth: CGFloat = 76
    private let fullSwipeThreshold: CGFloat = 126

    var body: some View {
        ZStack(alignment: .trailing) {
            if offsetX < -2 {
                Button(role: .destructive) {
                    withAnimation(.snappy(duration: 0.18)) {
                        offsetX = 0
                        revealed = false
                    }
                    onRemove()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "trash.fill")
                            .font(.caption.weight(.semibold))
                        if abs(offsetX) >= revealWidth - 4 {
                            Text("Remove")
                                .font(.caption.weight(.semibold))
                                .lineLimit(1)
                        }
                    }
                    .foregroundStyle(.white)
                    .frame(width: max(0, min(abs(offsetX) - 6, 160)), height: 38)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(crossedFullSwipe ? Color.red : Color.red.opacity(0.88))
                    )
                }
                .buttonStyle(.plain)
            }

            content()
                .overlay {
                    HorizontalSwipePanView(
                        isRevealed: revealed,
                        onTap: {
                            if revealed {
                                withAnimation(.snappy(duration: 0.2)) {
                                    offsetX = 0
                                    revealed = false
                                }
                            } else {
                                onTap()
                            }
                        },
                        onChanged: { dx in
                            let base: CGFloat = revealed ? -revealWidth : 0
                            let next = min(0, max(-170, base + dx))
                            offsetX = next
                            let pastFull = next <= -fullSwipeThreshold
                            if pastFull != crossedFullSwipe {
                                crossedFullSwipe = pastFull
                                if pastFull {
                                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                }
                            }
                        },
                        onEnded: { dx, vx in
                            let base: CGFloat = revealed ? -revealWidth : 0
                            let finalX = min(0, base + dx)
                            crossedFullSwipe = false
                            if finalX <= -fullSwipeThreshold || (vx < -700 && finalX < -42) {
                                withAnimation(.snappy(duration: 0.18)) {
                                    offsetX = 0
                                    revealed = false
                                }
                                onRemove()
                            } else if finalX <= -revealWidth * 0.55 {
                                withAnimation(.snappy(duration: 0.22)) {
                                    offsetX = -revealWidth
                                    revealed = true
                                }
                            } else {
                                withAnimation(.snappy(duration: 0.22)) {
                                    offsetX = 0
                                    revealed = false
                                }
                            }
                        }
                    )
                }
                .offset(x: offsetX)
        }
        .clipped()
    }
}

private struct HorizontalSwipePanView: UIViewRepresentable {
    let isRevealed: Bool
    let onTap: () -> Void
    let onChanged: (CGFloat) -> Void
    let onEnded: (CGFloat, CGFloat) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear

        let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handlePan(_:)))
        pan.delegate = context.coordinator
        view.addGestureRecognizer(pan)

        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleTap))
        tap.require(toFail: pan)
        view.addGestureRecognizer(tap)

        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.parent = self
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: HorizontalSwipePanView
        init(parent: HorizontalSwipePanView) { self.parent = parent }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return true }
            let v = pan.velocity(in: pan.view)
            guard abs(v.x) > abs(v.y) * 1.4 else { return false }
            return v.x < 0 || parent.isRevealed
        }

        @objc func handlePan(_ pan: UIPanGestureRecognizer) {
            let tx = pan.translation(in: pan.view).x
            switch pan.state {
            case .began, .changed:
                parent.onChanged(tx)
            case .ended, .cancelled, .failed:
                parent.onEnded(tx, pan.velocity(in: pan.view).x)
            default:
                break
            }
        }

        @objc func handleTap() {
            parent.onTap()
        }
    }
}

/// Native AirPlay route picker button; when [fullRow] is true, stretches to cover a full tappable row.
struct AirPlayPickerView: UIViewRepresentable {
    var fullRow: Bool = false

    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = fullRow ? .clear : .white
        picker.activeTintColor = fullRow ? .clear : .systemOrange
        picker.prioritizesVideoDevices = false
        return picker
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

struct DevicesSpeakersSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let content = VStack(spacing: 0) {
            HStack {
                Text("Speakers & Devices")
                    .font(.headline)
                Spacer()
                Button("Done") { dismiss() }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(model.palette.accentColor)
                    .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.top, 18)
            .padding(.bottom, 12)

            Divider().overlay(.white.opacity(0.1))

            ViewThatFits(in: .vertical) {
                contentStack
                ScrollView { contentStack }
                    .frame(maxHeight: 540)
            }
        }
        .background(Color(red: 0.09, green: 0.09, blue: 0.11).ignoresSafeArea())

        // Sheets on iPad report compact horizontalSizeClass, so check userInterfaceIdiom for fitted sheet width.
        if UIDevice.current.userInterfaceIdiom == .pad {
            content
                .frame(width: 440)
                .fixedSize(horizontal: false, vertical: true)
        } else {
            content
                .frame(maxWidth: .infinity)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var contentStack: some View {
        VStack(alignment: .leading, spacing: 20) {
            sheetSection(title: "This Device & Groove Connect") {
                deviceRow(
                    title: "This device",
                    subtitle: model.playingHere && model.now.playing ? "Playing · \(UIDevice.current.name)" : UIDevice.current.name,
                    icon: UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone",
                    selected: model.playingHere,
                    playing: model.playingHere && model.now.playing
                ) {
                    if model.castTarget != nil { model.stopCasting() }
                    model.playHere()
                }

                let others = model.devices.filter { $0.id != model.deviceId }
                if others.isEmpty {
                    Divider().overlay(.white.opacity(0.08)).padding(.leading, 42)
                    Text(model.hubConnected ? "Open Groove on another device signed in to this server and it shows up here." : "Can't reach other devices right now.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                }

                ForEach(others, id: \.id) { device in
                    Divider().overlay(.white.opacity(0.08)).padding(.leading, 42)
                    let selected = device.id == model.activeDeviceId && model.castTarget == nil
                    let platformLabel = Self.platformName(device.platform)
                    let speakerNote = selected ? model.now.remote?.state.speaker.map { "on \($0)" } : nil
                    let subtitle = selected ? ("Playing · " + (speakerNote ?? platformLabel)) : platformLabel
                    deviceRow(
                        title: device.name,
                        subtitle: subtitle,
                        icon: Self.deviceIcon(device.platform),
                        selected: selected,
                        playing: selected && model.now.playing
                    ) {
                        model.playOn(device)
                    }
                    if selected && model.isRemote && model.remoteVolume != nil {
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text("\(device.name) Volume")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(Int((model.outputVolume * 100).rounded()))%")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            Slider(value: Binding(
                                get: { model.outputVolume },
                                set: { model.outputVolume = $0 }
                            ), in: 0...1)
                            .tint(model.palette.accentColor)
                        }
                        .padding(.horizontal, 14)
                        .padding(.bottom, 10)
                    }
                }
            }

            sheetSection(
                title: "Network Speakers",
                trailing: AnyView(
                    Button("Refresh") { model.findSpeakers() }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(model.palette.accentColor)
                        .buttonStyle(.plain)
                )
            ) {
                if model.castTargets.isEmpty {
                    Text(model.castSearching ? "Looking for speakers…" : model.core.cast.homeAssistant.configured ? "No network speakers found." : "No speakers found on this network. Set up Home Assistant in Settings → Speakers for Music Assistant speakers.")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                } else {
                    ForEach(Array(model.castTargets.enumerated()), id: \.element.id) { idx, target in
                        if idx > 0 { Divider().overlay(.white.opacity(0.08)).padding(.leading, 42) }
                        let active = target.id == model.castTarget?.id
                        deviceRow(
                            title: target.name,
                            subtitle: active ? "Playing" : (target.detail.isEmpty ? "Speaker" : target.detail),
                            icon: "hifispeaker.fill",
                            selected: active,
                            playing: active && model.now.playing
                        ) {
                            if active { model.stopCasting() } else { model.castTo(target) }
                        }
                    }
                }

                if model.castTarget != nil {
                    Divider().overlay(.white.opacity(0.08))
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("Speaker Volume")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text("\(Int((model.outputVolume * 100).rounded()))%")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: Binding(
                            get: { model.outputVolume },
                            set: { model.outputVolume = $0 }
                        ), in: 0...1)
                        .tint(model.palette.accentColor)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                }
            }

            sheetSection(title: "AirPlay") {
                #if targetEnvironment(simulator)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 12) {
                        Image(systemName: "airplayaudio")
                            .font(.body)
                            .foregroundStyle(.secondary)
                            .frame(width: 22)
                        Text("AirPlay & Bluetooth Audio")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Spacer()
                    }
                    Text("Only available on a physical iPhone or iPad.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.leading, 34)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                #else
                ZStack {
                    AirPlayPickerView(fullRow: true)
                        .frame(maxWidth: .infinity, minHeight: 44)
                    HStack(spacing: 12) {
                        Image(systemName: "airplayaudio")
                            .font(.body)
                            .foregroundStyle(.white.opacity(0.85))
                            .frame(width: 22)
                        Text("AirPlay & Bluetooth Audio")
                            .font(.subheadline)
                            .foregroundStyle(.white)
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .allowsHitTesting(false)
                }
                #endif
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 16)
    }

    private func sheetSection<Content: View>(
        title: String,
        trailing: AnyView? = nil,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.leading, 4)
                Spacer()
                if let trailing { trailing }
            }
            VStack(alignment: .leading, spacing: 0) {
                content()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }

    private func deviceRow(title: String, subtitle: String? = nil, icon: String, selected: Bool, playing: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.body)
                    .foregroundStyle(selected ? model.palette.accentColor : .white.opacity(0.85))
                    .frame(width: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(selected ? .semibold : .regular))
                        .foregroundStyle(selected ? model.palette.accentColor : .white)
                        .lineLimit(1)
                    if let subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer()
                if playing {
                    EqualizerIcon(playing: true, color: model.palette.accent)
                        .frame(width: 16, height: 14)
                } else if selected {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(model.palette.accentColor)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 11)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private static func platformName(_ platform: String) -> String {
        switch platform {
        case "android": "Android"
        case "ios": "iPhone"
        case "ipados": "iPad"
        case "macos": "Mac"
        case "windows": "Windows"
        case "linux": "Linux"
        default: "Computer"
        }
    }

    private static func deviceIcon(_ platform: String) -> String {
        switch platform {
        case "android": "smartphone"
        case "ios": "iphone"
        case "ipados": "ipad"
        case "macos": "laptopcomputer"
        default: "desktopcomputer"
        }
    }
}
