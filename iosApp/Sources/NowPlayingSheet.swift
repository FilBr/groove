import AVKit
import GrooveKit
import SwiftUI

struct NowPlayingSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @AppStorage(UIKey.waveformSeekBar) private var waveformSeekBar = true

    enum Panel: String, CaseIterable {
        case artwork = "Playing"
        case lyrics = "Lyrics"
        case queue = "Up Next"
    }

    @State private var panel: Panel = .artwork
    @State private var scrubbing = false
    @State private var scrubMs: Double = 0
    @State private var showDevices = false

    var body: some View {
        ZStack {
            AmbientBackground(palette: model.palette, still: !model.now.playing)
                .ignoresSafeArea()

            VStack(spacing: 18) {
                topBar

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
                        artworkView
                    case .lyrics:
                        SyncedLyricsView()
                            .padding(.horizontal, 12)
                    case .queue:
                        QueueListView()
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                if let song = model.current {
                    transportControls(song: song)
                }
            }
            .padding(.top, 12)
            .padding(.bottom, 24)
        }
        .sheet(isPresented: $showDevices) {
            DevicesSpeakersSheet()
                .environment(model)
                .preferredColorScheme(.dark)
                .presentationDetents([.medium, .large])
        }
    }

    private var topBar: some View {
        HStack {
            Button { dismiss() } label: {
                Image(systemName: "chevron.down")
                    .font(.title3.weight(.semibold))
                    .frame(width: 36, height: 36)
            }
            .buttonStyle(.plain)

            Spacer()

            VStack(spacing: 2) {
                Kicker(model.playingOn.map { "Playing on \($0)" } ?? "Now Playing", size: 9)
                    .foregroundStyle(.secondary)
                if let album = model.current?.album, !album.isEmpty {
                    Text(album)
                        .font(.caption.weight(.medium))
                        .lineLimit(1)
                }
            }

            Spacer()

            Button {
                model.findSpeakersIfStale()
                showDevices = true
            } label: {
                Image(systemName: model.castTarget != nil ? "hifispeaker.fill" : "hifispeaker")
                    .font(.title3)
                    .foregroundStyle(model.castTarget != nil ? model.palette.accentColor : .primary)
                    .frame(width: 36, height: 36)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Speakers & Devices")
        }
        .padding(.horizontal, 20)
    }

    @ViewBuilder
    private var artworkView: some View {
        if let song = model.current {
            VStack(spacing: 20) {
                Spacer(minLength: 8)
                CoverView(coverArt: song.coverArt, size: 800, corner: 20, serverId: model.serverId(of: song.id))
                    .frame(maxWidth: 340, maxHeight: 340)
                    .shadow(color: .black.opacity(0.45), radius: 28, y: 14)
                    .scaleEffect(model.now.playing ? 1 : 0.94)
                    .animation(.spring(response: 0.45, dampingFraction: 0.78), value: model.now.playing)
                Spacer(minLength: 8)
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(song.title)
                            .font(.display(22))
                            .lineLimit(1)
                        Text(song.artist ?? "")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 12)
                    Button { model.toggleStar(song) } label: {
                        Image(systemName: model.isStarred(song) ? "heart.fill" : "heart")
                            .font(.title2)
                            .foregroundStyle(model.isStarred(song) ? model.palette.accentColor : .white)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 28)
            }
        } else {
            ContentUnavailableView("Nothing Playing", systemImage: "music.note")
        }
    }

    @ViewBuilder
    private func transportControls(song: Song) -> some View {
        let duration = max(1, Double(model.now.durationMs))
        let shownMs = scrubbing ? scrubMs : Double(model.position)

        VStack(spacing: 14) {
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
                    .frame(height: 36)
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
            .padding(.horizontal, 28)

            HStack(spacing: 28) {
                Button { model.toggleShuffle() } label: {
                    Image(systemName: "shuffle")
                        .font(.title3)
                        .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .secondary)
                }
                Button { model.previous() } label: {
                    Image(systemName: "backward.fill").font(.title)
                }
                Button { model.toggle() } label: {
                    Image(systemName: model.now.playing ? "pause.circle.fill" : "play.circle.fill")
                        .font(.system(size: 62))
                }
                Button { model.next() } label: {
                    Image(systemName: "forward.fill").font(.title)
                }
                Button { model.cycleRepeat() } label: {
                    Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                        .font(.title3)
                        .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .secondary)
                }
            }
            .buttonStyle(.plain)

            HStack {
                AirPlayPickerView()
                    .frame(width: 32, height: 32)
                Spacer()
                Button {
                    model.findSpeakersIfStale()
                    showDevices = true
                } label: {
                    Label(model.playingOn ?? "Speakers & Devices", systemImage: "hifispeaker.and.appletv")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                Spacer()
                Button {
                    panel = panel == .lyrics ? .artwork : .lyrics
                } label: {
                    Image(systemName: "quote.bubble")
                        .font(.title3)
                        .foregroundStyle(panel == .lyrics ? model.palette.accentColor : .secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 32)
        }
    }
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

struct SyncedLyricsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if model.lyricsLoading {
            ProgressView("Loading lyrics…")
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let lyrics = model.lyrics, !lyrics.lines.isEmpty {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 18) {
                        ForEach(Array(lyrics.lines.enumerated()), id: \.offset) { idx, line in
                            let active = lyrics.synced && idx == model.lyricLine
                            Text(line.value.isEmpty ? "♪" : line.value)
                                .font(.display(active ? 24 : 20, weight: active ? .bold : .semibold))
                                .foregroundStyle(active ? .white : .white.opacity(0.42))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .id(idx)
                                .onTapGesture {
                                    if lyrics.synced { model.seek(to: line.start) }
                                }
                        }
                    }
                    .padding(24)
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

    var body: some View {
        let queue = model.now.queue
        if queue.isEmpty {
            ContentUnavailableView("Queue Empty", systemImage: "list.bullet")
        } else {
            List {
                ForEach(Array(queue.enumerated()), id: \.offset) { idx, song in
                    let isCurrent = idx == Int(model.now.index)
                    Button {
                        model.skip(to: idx)
                    } label: {
                        HStack(spacing: 12) {
                            CoverView(coverArt: song.coverArt, size: 100, corner: 6, serverId: model.serverId(of: song.id))
                                .frame(width: 40, height: 40)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(song.title)
                                    .font(.subheadline.weight(isCurrent ? .bold : .medium))
                                    .foregroundStyle(isCurrent ? model.palette.accentColor : .primary)
                                    .lineLimit(1)
                                Text(song.artist ?? "")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            if isCurrent {
                                EqualizerIcon(playing: model.now.playing, color: model.palette.accent)
                                    .frame(width: 14, height: 12)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .listRowBackground(Color.clear)
                }
                .onMove { from, to in
                    if let source = from.first {
                        let dest = to > source ? to - 1 : to
                        model.moveInQueue(from: source, to: dest)
                    }
                }
                .onDelete { offsets in
                    for idx in offsets.sorted(by: >) {
                        model.removeFromQueue(idx)
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
        }
    }
}

/// Native AirPlay route picker button.
struct AirPlayPickerView: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = .white
        picker.activeTintColor = .systemOrange
        picker.prioritizesVideoDevices = false
        return picker
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

struct DevicesSpeakersSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section("This Device & Groove Connect") {
                    Button {
                        if model.castTarget != nil { model.stopCasting() }
                        model.playHere()
                    } label: {
                        HStack {
                            Label(UIDevice.current.name, systemImage: UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone")
                            Spacer()
                            if model.playingHere {
                                Image(systemName: "checkmark").foregroundStyle(model.palette.accentColor)
                            }
                        }
                    }
                    ForEach(model.devices.filter { $0.id != model.deviceId }, id: \.id) { device in
                        Button {
                            model.playOn(device)
                        } label: {
                            HStack {
                                Label(device.name, systemImage: "laptopcomputer.and.iphone")
                                Spacer()
                                if device.id == model.activeDeviceId && model.castTarget == nil {
                                    Image(systemName: "checkmark").foregroundStyle(model.palette.accentColor)
                                }
                            }
                        }
                    }
                }

                Section {
                    if model.castTargets.isEmpty {
                        Text(model.castSearching ? "Searching for speakers…" : "No network speakers found.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(model.castTargets, id: \.id) { target in
                            let active = target.id == model.castTarget?.id
                            Button {
                                if active { model.stopCasting() } else { model.castTo(target) }
                            } label: {
                                HStack {
                                    Label(target.name, systemImage: "hifispeaker.fill")
                                    Spacer()
                                    if active {
                                        Image(systemName: "checkmark").foregroundStyle(model.palette.accentColor)
                                    }
                                }
                            }
                        }
                    }
                    if model.castTarget != nil {
                        VStack(alignment: .leading) {
                            Text("Speaker Volume").font(.caption).foregroundStyle(.secondary)
                            Slider(value: Binding(
                                get: { model.outputVolume },
                                set: { model.outputVolume = $0 }
                            ), in: 0...1)
                        }
                    }
                } header: {
                    HStack {
                        Text("Network Speakers")
                        Spacer()
                        Button("Refresh") { model.findSpeakers() }.font(.caption)
                    }
                }

                Section("AirPlay") {
                    HStack {
                        Text("AirPlay & Bluetooth Audio")
                        Spacer()
                        AirPlayPickerView().frame(width: 32, height: 32)
                    }
                }
            }
            .navigationTitle("Speakers & Devices")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
