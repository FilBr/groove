import AVKit
import GrooveKit
import SwiftUI

/// Full-width bar at the bottom of the window, tinted with the current cover's colours.
struct PlayerBar: View {
    @Environment(AppModel.self) private var model
    @Binding var showQueue: Bool
    @Binding var showLyrics: Bool
    let lyricsSpace: Namespace.ID
    let openAlbum: (Song) -> Void
    let openArtist: (Song) -> Void
    let openArtistId: (String) -> Void
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true

    var body: some View {
        let p = model.palette
        HStack(spacing: 24) {
            NowPlayingInfo(openAlbum: openAlbum, openArtist: openArtist, openArtistId: openArtistId)
                .frame(minWidth: 200, maxWidth: .infinity, alignment: .leading)
            VStack(spacing: 6) {
                TransportControls()
                ProgressBar()
            }
            .frame(minWidth: 320, idealWidth: 460, maxWidth: 560)
            HStack(spacing: 14) {
                ViewThatFits(in: .horizontal) {
                    if model.current != nil && lyricsPreview {
                        LyricPreview(showLyrics: $showLyrics, lyricsSpace: lyricsSpace)
                            .frame(minWidth: 220, idealWidth: 220, maxWidth: 440, alignment: .leading)
                    }
                    Color.clear.frame(width: 0, height: 0)
                }
                .frame(maxWidth: .infinity, alignment: .trailing)
                if !lyricsPreview && model.current != nil {
                    BarToggle(icon: "quote.bubble", help: showLyrics ? "Close lyrics" : "Open lyrics", isOn: $showLyrics)
                }
                BarToggle(
                    icon: "infinity",
                    help: model.autoplay ? "Autoplay is on: similar songs play when the queue ends" : "Autoplay similar songs when the queue ends",
                    isOn: Binding(get: { model.autoplay }, set: { model.autoplay = $0 })
                )
                SleepTimerControl()
                BarToggle(icon: "list.bullet", help: "Up Next", isOn: $showQueue)
                DevicePicker()
                VolumeControl()
                if model.current != nil {
                    BarToggle(icon: "arrow.up.left.and.arrow.down.right", help: "Now Playing", isOn: $showLyrics)
                }
            }
            .frame(minWidth: 200, maxWidth: .infinity, alignment: .trailing)
        }
        .padding(.horizontal, 18)
        .frame(height: 74)
        .background {
            RoundedRectangle(cornerRadius: 22)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: 22).fill(.black.opacity(0.3)))
                .overlay(LinearGradient(colors: [p.accentColor.opacity(0.12), .clear], startPoint: .leading, endPoint: .trailing)
                    .clipShape(RoundedRectangle(cornerRadius: 22)))
                .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(.white.opacity(0.12)))
                .shadow(color: .black.opacity(0.35), radius: 24, y: 10)
                .animation(.easeInOut(duration: 0.6), value: p)
        }
        .environment(\.colorScheme, .dark)
        .tint(p.accentColor)
    }
}

/// Cover, title and album (both open the album) and the artist (opens the artist page).
private struct NowPlayingInfo: View {
    @Environment(AppModel.self) private var model
    let openAlbum: (Song) -> Void
    let openArtist: (Song) -> Void
    let openArtistId: (String) -> Void
    @State private var hoverAlbum = false

    var body: some View {
        if let song = model.current {
            HStack(spacing: 12) {
                Button { openAlbum(song) } label: {
                    HStack(spacing: 12) {
                        CoverView(coverArt: song.coverArt, size: 120, corner: 6, serverId: model.serverId(of: song.id))
                            .frame(width: 44)
                            .shadow(color: .black.opacity(0.4), radius: 4, y: 2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(song.title)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(.white)
                            if let album = song.album {
                                Text(album)
                                    .font(.system(size: 12))
                                    .foregroundStyle(.white.opacity(0.5))
                            }
                        }
                        .underline(hoverAlbum, color: .white.opacity(0.4))
                        .lineLimit(1)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { hoverAlbum = $0 }
                .help(song.album.map { "Go to \($0)" } ?? "")
                .disabled(song.albumId == nil)

                if let artist = song.artist {
                    ArtistLink(name: artist, device: model.playingOn, artists: song.artists.uniqued(), pick: openArtistId) { openArtist(song) }
                        .layoutPriority(1)
                }
            }
            .contextMenu {
                Button("Start Radio") { model.startSongRadio(song) }
                Button(model.isStarred(song) ? "Remove from Favourites" : "Add to Favourites") { model.toggleStar(song) }
                if song.albumId != nil {
                    Button("Go to Album") { openAlbum(song) }
                }
                if song.artistId != nil || !song.artists.isEmpty {
                    Button("Go to Artist") { openArtist(song) }
                }
                ShareMenu(item: ShareItem(song))
            }
        } else {
            Kicker(text: "Nothing playing").foregroundStyle(.tertiary)
        }
    }
}

/// Artist name next to the track; shows the remote device too when playback is elsewhere.
private struct ArtistLink: View {
    let name: String
    let device: String?
    /// With several credited artists, clicking asks which one to open.
    let artists: [ArtistRef]
    let pick: (String) -> Void
    let action: () -> Void
    @State private var hover = false
    @State private var choosing = false

    var body: some View {
        HStack(spacing: 10) {
            Capsule().fill(.white.opacity(0.15)).frame(width: 1, height: 26)
            VStack(alignment: .leading, spacing: 2) {
                Button { artists.count > 1 ? (choosing = true) : action() } label: {
                    Text(name)
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundStyle(.white.opacity(hover ? 1 : 0.75))
                        .underline(hover, color: .white.opacity(0.4))
                        .lineLimit(1)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { hover = $0 }
                .help(artists.count > 1 ? "Choose an artist" : "Go to \(name)")
                .popover(isPresented: $choosing, arrowEdge: .top) {
                    VStack(alignment: .leading, spacing: 2) {
                        Kicker(text: "Go to artist", size: 9).foregroundStyle(.secondary).padding(.horizontal, 8).padding(.bottom, 4)
                        ForEach(artists, id: \.id) { artist in
                            ArtistChoice(artist: artist) { choosing = false; pick(artist.id) }
                        }
                    }
                    .padding(10)
                    .frame(minWidth: 200, alignment: .leading)
                }
                if let device {
                    Label(device.uppercased(), systemImage: "hifispeaker.2.fill")
                        .font(.kicker(8))
                        .tracking(1)
                        .foregroundStyle(.tint)
                        .lineLimit(1)
                }
            }
        }
    }
}

/// The current lyric line and the next, centred and never cut off; clicking grows it into the lyrics card.
private struct LyricPreview: View {
    @Environment(AppModel.self) private var model
    @Binding var showLyrics: Bool
    let lyricsSpace: Namespace.ID
    @State private var hover = false

    private struct Line: Hashable {
        let id: Int
        let text: String
    }

    private enum Content: Equatable {
        case status(String)
        case lines(current: Int, [Line])
    }

    var body: some View {
        Button { showLyrics.toggle() } label: {
            HStack(spacing: 12) {
                Capsule()
                    .fill(.tint)
                    .frame(width: 2.5, height: 38)
                    .opacity(hover || showLyrics ? 1 : 0.7)
                Group {
                    switch content {
                    case .status(let text):
                        Text(text)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(.white.opacity(0.4))
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    case .lines(let current, let lines):
                        scroller(current: current, lines: lines)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .padding(.leading, 10)
            .padding(.trailing, 12)
            .frame(height: 56)
            .background {
                RoundedRectangle(cornerRadius: 12).fill(.white.opacity(hover && !showLyrics ? 0.06 : 0))
                if !showLyrics {
                    Color.clear.matchedGeometryEffect(id: "lyrics", in: lyricsSpace)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opacity(showLyrics ? 0.55 : 1)
        .onHover { hover = $0 }
        .animation(.easeOut(duration: 0.15), value: hover)
        .help(showLyrics ? "Close lyrics" : "Open lyrics")
    }

    private func scroller(current: Int, lines: [Line]) -> some View {
        let now = lines.first?.text ?? ""
        let next = lines.dropFirst().first?.text
        return ZStack {
            // Both lines in full when they fit, else the current one alone, shrunk if it has to be.
            ViewThatFits(in: .vertical) {
                VStack(spacing: 3) {
                    line(now, active: true).fixedSize(horizontal: false, vertical: true)
                    if let next { line(next, active: false).fixedSize(horizontal: false, vertical: true) }
                }
                line(now, active: true).fixedSize(horizontal: false, vertical: true)
                line(now, active: true).minimumScaleFactor(0.5)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .id(current)
            .transition(.asymmetric(
                insertion: .opacity.combined(with: .offset(y: 12)),
                removal: .opacity.combined(with: .offset(y: -12))
            ))
        }
        .frame(height: 56)
        .animation(.smooth(duration: 0.45), value: current)
        .clipped()
    }

    private func line(_ text: String, active: Bool) -> some View {
        Text(text)
            .font(.display(15, weight: .semibold))
            .multilineTextAlignment(.center)
            .foregroundStyle(.white.opacity(active ? (hover ? 1 : 0.94) : 0.38))
            .frame(maxWidth: .infinity)
    }

    private var content: Content {
        guard let lyrics = model.lyrics else { return .status(model.lyricsLoading ? "Finding lyrics…" : "No lyrics") }
        let timed = lyrics.lines.filter { !$0.value.trimmingCharacters(in: .whitespaces).isEmpty }
        guard !timed.isEmpty else { return .status("Instrumental") }
        let window = { (from: Int) in (from..<min(from + 3, timed.count)).map { Line(id: $0, text: timed[$0].value) } }
        guard lyrics.synced else { return .lines(current: 0, [Line(id: 0, text: timed[0].value), Line(id: 1, text: "Open to read the lyrics")]) }
        let line = model.lyricLine
        guard line >= 0, line < lyrics.lines.count,
              let i = timed.lastIndex(where: { $0.start <= lyrics.lines[line].start }) else {
            return .lines(current: -1, [Line(id: -1, text: "♪")] + window(0).prefix(2))
        }
        return .lines(current: i, window(i))
    }
}

private struct TransportControls: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        HStack(spacing: 26) {
            Button(action: model.toggleShuffle) {
                Image(systemName: "shuffle").font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .secondary)
            }
            .help(model.now.shuffle ? "Shuffle on" : "Shuffle off")
            Button(action: model.previous) { Image(systemName: "backward.fill").font(.system(size: 15)) }
                .help("Previous")
            Button(action: model.toggle) {
                Image(systemName: model.now.playing ? "pause.fill" : "play.fill")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(.black)
                    .frame(width: 38, height: 38)
                    .background(Circle().fill(.white))
                    .shadow(color: model.palette.accentColor.opacity(0.5), radius: 10)
                    .contentShape(Circle())
            }
            .help(model.now.playing ? "Pause" : "Play")
            Button(action: model.next) { Image(systemName: "forward.fill").font(.system(size: 15)) }
                .help("Next")
            Button(action: model.cycleRepeat) {
                Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .secondary)
            }
            .help(model.now.repeat == RepeatMode.shared.ALL ? "Repeat all" : model.now.repeat == RepeatMode.shared.ONE ? "Repeat one" : "Repeat off")
        }
        .buttonStyle(.plain)
        .disabled(model.current == nil)
    }
}

private struct ProgressBar: View {
    @Environment(AppModel.self) private var model
    @State private var scrub: Double?
    @State private var hover = false

    var body: some View {
        let duration = Double(max(model.now.durationMs, 1))
        let value = scrub ?? Double(model.position)
        HStack(spacing: 10) {
            Text(formatTime(Int64(value))).frame(width: 38, alignment: .trailing)
            GeometryReader { geo in
                let fraction = min(max(value / duration, 0), 1)
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.18)).frame(height: 4)
                    Capsule().fill(hover || scrub != nil ? model.palette.accentColor : .white.opacity(0.85))
                        .frame(width: max(4, geo.size.width * fraction), height: 4)
                    if hover || scrub != nil {
                        Circle().fill(.white).frame(width: 11, height: 11)
                            .offset(x: geo.size.width * fraction - 5.5)
                    }
                }
                .frame(maxHeight: .infinity)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0)
                    .onChanged { scrub = min(max($0.location.x / geo.size.width, 0), 1) * duration }
                    .onEnded { _ in
                        if let s = scrub { model.seek(to: Int64(s)) }
                        scrub = nil
                    })
            }
            .frame(height: 14)
            .onHover { hover = $0 }
            Text(formatTime(model.now.durationMs)).frame(width: 38, alignment: .leading)
        }
        .font(.system(size: 10, weight: .medium).monospacedDigit())
        .foregroundStyle(.secondary)
        .disabled(model.current == nil)
    }
}

struct BarToggle: View {
    @Environment(AppModel.self) private var model
    let icon: String
    let help: String
    @Binding var isOn: Bool

    var body: some View {
        Button { isOn.toggle() } label: {
            Image(systemName: icon)
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(isOn ? model.palette.accentColor : .secondary)
                .frame(width: 28, height: 28)
                .background(Circle().fill(isOn ? model.palette.accentColor.opacity(0.18) : .clear))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .help(help)
    }
}

/// Speaker icon; hovering or clicking reveals a vertical slider floating above the bar.
struct VolumeControl: View {
    @Environment(AppModel.self) private var model
    @State private var open = false
    @State private var hoverIcon = false
    @State private var hoverPanel = false
    @State private var dragging = false

    private var icon: String {
        switch model.outputVolume {
        case 0: "speaker.slash.fill"
        case ..<0.34: "speaker.wave.1.fill"
        case ..<0.67: "speaker.wave.2.fill"
        default: "speaker.wave.3.fill"
        }
    }

    var body: some View {
        Button { withAnimation(.snappy(duration: 0.25)) { open.toggle() } } label: {
            Image(systemName: icon)
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(open || (model.isRemote && model.remoteVolume != nil) || (model.castTarget != nil && model.castVolume != nil) ? model.palette.accentColor : .secondary)
                .frame(width: 22, alignment: .leading)
                .frame(width: 28, height: 28)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { hoverIcon = $0; updateOpen() }
        .overlay(alignment: .bottom) {
            if open {
                VolumePanel(dragging: $dragging)
                    .onHover { hoverPanel = $0; updateOpen() }
                    .offset(y: -40)
                    .transition(.opacity.combined(with: .scale(scale: 0.9, anchor: .bottom)))
            }
        }
        .onChange(of: dragging) { updateOpen() }
        .disabled(!model.canControlOutputVolume)
        .help(model.isRemote
              ? (model.remoteVolume != nil ? "\(model.now.remoteDeviceName ?? "Remote") volume" : "Volume isn't controllable on the playing device")
              : model.castTarget.map { "\($0.name) volume" } ?? "")
    }

    private func updateOpen() {
        if hoverIcon || hoverPanel || dragging {
            withAnimation(.snappy(duration: 0.25)) { open = true }
            return
        }
        // Grace period so the pointer can travel from the icon to the panel.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
            guard !hoverIcon, !hoverPanel, !dragging else { return }
            withAnimation(.snappy(duration: 0.25)) { open = false }
        }
    }
}

private struct VolumePanel: View {
    @Environment(AppModel.self) private var model
    @Binding var dragging: Bool
    private let trackHeight: CGFloat = 110

    var body: some View {
        VStack(spacing: 10) {
            Text("\(Int((model.outputVolume * 100).rounded()))")
                .font(.system(size: 10, weight: .semibold).monospacedDigit())
                .foregroundStyle(.white.opacity(0.6))
            ZStack(alignment: .bottom) {
                Capsule().fill(.white.opacity(0.14))
                Capsule().fill(.white).frame(height: max(6, trackHeight * model.outputVolume))
            }
            .frame(width: 6, height: trackHeight)
            .padding(.horizontal, 12)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { g in
                    dragging = true
                    model.outputVolume = min(1, max(0, 1 - g.location.y / trackHeight))
                }
                .onEnded { _ in dragging = false })
        }
        .padding(.vertical, 12)
        .background {
            RoundedRectangle(cornerRadius: 16)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: 16).fill(.black.opacity(0.35)))
                .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(.white.opacity(0.12)))
                .shadow(color: .black.opacity(0.35), radius: 16, y: 6)
        }
    }
}

struct DevicePicker: View {
    @Environment(AppModel.self) private var model
    @State private var open = false

    var body: some View {
        Button {
            model.findSpeakersIfStale()
            model.refreshAudioOutputs()
            open.toggle()
        } label: {
            Image(systemName: model.castTarget != nil ? "hifispeaker.fill" : "airplayaudio")
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(model.isRemote || model.castTarget != nil ? model.palette.accentColor : .secondary)
                .frame(width: 24, height: 24)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { if $0 { model.findSpeakersIfStale() } }
        .help(model.castTarget.map { "Playing on \($0.name)" } ?? "Play on another device or speaker")
        .popover(isPresented: $open, arrowEdge: .top) {
            VStack(alignment: .leading, spacing: 14) {
                popoverSection("Play On") {
                    popoverRow("This Mac", symbol: "laptopcomputer", selected: model.playingHere) {
                        model.playHere()
                        open = false
                    }
                    ForEach(model.devices.filter { $0.id != model.deviceId }, id: \.id) { device in
                        popoverRow(device.name, symbol: icon(device.platform), selected: device.id == model.activeDeviceId && model.castTarget == nil) {
                            model.playOn(device)
                            open = false
                        }
                    }
                }

                popoverSection("Speakers") {
                    if model.castTargets.isEmpty {
                        Text(model.castSearching ? "Looking for speakers…" : "No speakers found")
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                    } else {
                        ForEach(model.castTargets, id: \.id) { target in
                            let active = target.id == model.castTarget?.id
                            popoverRow(
                                target.name,
                                symbol: target.kind == CastTarget.companion.KIND_DLNA ? "tv" : "hifispeaker",
                                selected: active
                            ) {
                                if active { model.playHere() } else { model.castTo(target) }
                                open = false
                            }
                        }
                    }
                }

                popoverSection("Audio Output & AirPlay") {
                    ForEach(model.macAudioOutputDevices) { dev in
                        popoverRow(
                            dev.name,
                            symbol: "hifispeaker",
                            selected: model.macActiveAudioOutputUID == dev.id
                        ) {
                            model.selectAudioOutput(uid: dev.id)
                            open = false
                        }
                    }
                    HStack(spacing: 8) {
                        Text("AirPlay")
                            .font(.system(size: 13))
                            .foregroundStyle(.white.opacity(0.9))
                        Spacer()
                        MacAirPlayPicker(player: model.engine.avPlayer)
                            .frame(width: 28, height: 24)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 5)
                    .background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .padding(14)
            .frame(width: 260)
            .preferredColorScheme(.dark)
        }
    }

    private func popoverSection<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title.uppercased())
                .font(.system(size: 10, weight: .bold))
                .tracking(0.8)
                .foregroundStyle(.secondary)
                .padding(.horizontal, 8)
            content()
        }
    }

    private func popoverRow(_ title: String, symbol: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: symbol)
                    .font(.system(size: 13))
                    .foregroundStyle(selected ? model.palette.accentColor : .white.opacity(0.8))
                    .frame(width: 18)
                Text(title)
                    .font(.system(size: 13, weight: selected ? .semibold : .regular))
                    .foregroundStyle(selected ? model.palette.accentColor : .white)
                    .lineLimit(1)
                Spacer()
                if selected {
                    Image(systemName: "checkmark")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(model.palette.accentColor)
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 6)
            .background(selected ? .white.opacity(0.09) : .clear, in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func icon(_ platform: String) -> String {
        switch platform {
        case "android": "smartphone"
        case "ios": "iphone"
        case "ipados": "ipad"
        case "macos": "laptopcomputer"
        default: "desktopcomputer"
        }
    }
}

struct SleepTimerControl: View {
    @Environment(AppModel.self) private var model
    @State private var hover = false

    var body: some View {
        let timer = model.sleepTimer
        Menu {
            if timer.active {
                Text("Sleep timer: \(timer.label)")
                Divider()
            }
            if timer.mode == .duration {
                Button("+10 minutes") { model.extendSleepTimer(minutes: 10) }
                Divider()
            }
            ForEach([15, 30, 45, 60], id: \.self) { mins in
                Button("\(mins) minutes") { model.startSleepTimer(minutes: mins) }
            }
            Button("End of track") { model.startSleepTimerEndOfTrack() }
            if timer.active {
                Divider()
                Button("Turn Off", role: .destructive) { model.cancelSleepTimer() }
            }
        } label: {
            if timer.active {
                HStack(spacing: 4) {
                    Image(systemName: "moon.zzz.fill")
                        .font(.system(size: 11, weight: .semibold))
                    Text(timer.shortLabel)
                        .font(.system(size: 11, weight: .semibold).monospacedDigit())
                }
                .foregroundStyle(model.palette.accentColor)
                .padding(.horizontal, 8)
                .frame(height: 26)
                .background(model.palette.accentColor.opacity(0.18), in: Capsule())
            } else {
                Image(systemName: "moon.zzz")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(hover ? .white : .secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .fixedSize()
        .onHover { hover = $0 }
        .help(timer.active ? "Sleep timer: \(timer.label)" : "Sleep timer")
    }
}

private struct MacAirPlayPicker: NSViewRepresentable {
    let player: AVPlayer

    func makeNSView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.player = player
        picker.isRoutePickerButtonBordered = false
        picker.setRoutePickerButtonColor(.white, for: .normal)
        picker.setRoutePickerButtonColor(.systemOrange, for: .active)
        return picker
    }

    func updateNSView(_ picker: AVRoutePickerView, context: Context) {
        if picker.player !== player { picker.player = player }
    }
}

private struct ArtistChoice: View {
    @Environment(AppModel.self) private var model
    let artist: ArtistRef
    let action: () -> Void
    @State private var hover = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                let artistSid = model.serverId(of: artist.id)
                let remoteId = model.core.resolve(id: artist.id)?.remoteId ?? artist.id
                CoverView(coverArt: "ar-\(remoteId)", size: 120, corner: 999, serverId: artistSid).frame(width: 30, height: 30)
                Text(artist.name).font(.system(size: 13, weight: .medium)).lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 5)
            .background(RoundedRectangle(cornerRadius: 8).fill(.white.opacity(hover ? 0.1 : 0)))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { hover = $0 }
    }
}

extension Array where Element == ArtistRef {
    /// Each artist once, in credit order.
    func uniqued() -> [ArtistRef] {
        reduce(into: []) { list, ref in if !list.contains(where: { $0.id == ref.id }) { list.append(ref) } }
    }
}
