import GrooveCore
import SwiftUI

/// Every Settings page in order, matching settings-spec.json across macOS, Android and Windows.
enum SettingsPage: String, CaseIterable, Identifiable {
    case account, playback, storage, appearance, network, services, devices

    var id: String { rawValue }

    var title: String {
        switch self {
        case .account: "Account"
        case .playback: "Playback"
        case .storage: "Downloads & Storage"
        case .appearance: "Appearance"
        case .network: "Home & Speakers"
        case .services: "Services"
        case .devices: "Devices"
        }
    }

    var symbol: String {
        switch self {
        case .account: "person.crop.circle.fill"
        case .playback: "play.circle.fill"
        case .storage: "arrow.down.circle.fill"
        case .appearance: "paintpalette.fill"
        case .network: "house.fill"
        case .services: "sparkles"
        case .devices: "laptopcomputer.and.iphone"
        }
    }

    var group: String? {
        switch self {
        case .account: nil
        case .playback, .storage: "Listening"
        case .appearance: "Interface"
        case .network, .services, .devices: "Connections"
        }
    }

    /// Consecutive pages sharing a group, in order; Account sits above them all.
    static let groups: [(title: String?, pages: [SettingsPage])] = allCases.dropFirst().reduce(into: []) { groups, page in
        if let last = groups.last, last.title == page.group {
            groups[groups.count - 1].pages.append(page)
        } else {
            groups.append((page.group, [page]))
        }
    }
}

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var page: SettingsPage? = .account

    var body: some View {
        NavigationSplitView {
            List(selection: $page) {
                Section {
                    AccountRow().tag(SettingsPage.account)
                }
                ForEach(SettingsPage.groups, id: \.pages.first!.id) { group in
                    Section {
                        ForEach(group.pages) { p in
                            Label {
                                Text(p.title)
                            } icon: {
                                Image(systemName: p.symbol)
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .frame(width: 22, height: 22)
                                    .background(.secondary.opacity(0.45), in: RoundedRectangle(cornerRadius: 6))
                            }
                            .tag(p)
                        }
                    } header: {
                        if let title = group.title { Text(title) }
                    }
                }
            }
            .navigationSplitViewColumnWidth(min: 200, ideal: 210, max: 230)
            .toolbar(removing: .sidebarToggle)
        } detail: {
            Group {
                switch page ?? .account {
                case .account: AccountSettings()
                case .playback: PlaybackSettings()
                case .storage: StorageSettings()
                case .appearance: AppearanceSettings()
                case .network: NetworkSettings()
                case .services: ServicesSettings()
                case .devices: DeviceSettings()
                }
            }
            .id(model.syncRevision)
            .navigationTitle((page ?? .account).title)
        }
        .frame(minWidth: 640, idealWidth: 700, minHeight: 480, idealHeight: 560)
        .preferredColorScheme(.dark)
    }
}

/// The signed-in account at the top of the sidebar, with connection status.
private struct AccountRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.client?.credentials
        HStack(spacing: 10) {
            Text(c?.username.prefix(1).uppercased() ?? "?")
                .font(.display(14, weight: .black))
                .foregroundStyle(.black)
                .frame(width: 28, height: 28)
                .background(.white, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(c?.username ?? "Not signed in").font(.headline).lineLimit(1)
                if let c {
                    HStack(spacing: 5) {
                        Circle().fill(connectionColor).frame(width: 6, height: 6)
                        Text(serverHost(c.serverUrl)).lineLimit(1)
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .help(connectionSummary)
                }
            }
        }
        .padding(.vertical, 2)
    }

    private var connectionColor: Color {
        if model.offlineOnly || model.offline { return .secondary }
        return .green
    }

    private var connectionSummary: String {
        if model.offlineOnly { return "Offline mode" }
        if model.offline { return "Can't reach the server" }
        return model.usingLocal ? "Connected at home" : "Connected via public address"
    }
}

func serverHost(_ url: String) -> String { URL(string: url)?.host ?? url }

// MARK: - 1. Account (includes About Groove)

private struct AccountSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openWindow) private var openWindow
    @State private var showApiKeySheet = false
    @State private var confirmSignOut = false
    @State private var serverVersion: String?

    var body: some View {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "–"
        let build = info?["CFBundleVersion"] as? String ?? "–"
        Form {
            if let c = model.client?.credentials {
                Section("Sign-in") {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(model.offlineOnly || model.offline ? Color.secondary : Color.green)
                            .frame(width: 8, height: 8)
                        Text(activeConnectionLine(c.serverUrl))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    LabeledContent("Server", value: c.serverUrl)
                    LabeledContent("Username", value: c.username)
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Signed in with")
                            Text(c.usesApiKey ? "Revocable Navidrome API key" : "Password")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 8)
                        Button(c.usesApiKey ? "Change key" : "Use API key") { showApiKeySheet = true }
                            .controlSize(.small)
                    }
                    Button(role: .destructive) { confirmSignOut = true } label: {
                        Label("Sign out…", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                }
            } else {
                Section("Sign-in") {
                    Text("Not signed in").foregroundStyle(.secondary)
                }
            }

            Section {
                LabeledContent("Version", value: "\(version) (\(build))")
                if let c = model.client?.credentials {
                    let host = serverHost(c.serverUrl)
                    LabeledContent("Navidrome server", value: serverVersion.map { "\(host) · \($0)" } ?? host)
                }
                Button {
                    model.core.restartSetup()
                    NSApp.keyWindow?.close()
                    openWindow(id: "main")
                } label: {
                    Label("Run setup again", systemImage: "arrow.counterclockwise")
                }
                .disabled(model.client == nil)
                Link(destination: URL(string: "https://github.com/FilBr/groove")!) {
                    Label("Source code", systemImage: "arrow.up.right")
                }
                Link(destination: URL(string: "https://github.com/FilBr/groove/blob/main/LICENSE")!) {
                    LabeledContent("Licence", value: "GNU GPL v3.0")
                }
            } header: {
                Text("About Groove")
            } footer: {
                Footer("Run setup again walks through home Wi-Fi, speakers, optional services and devices in the main window.")
            }
        }
        .formStyle(.grouped)
        .task { serverVersion = try? await model.core.serverVersion() }
        .sheet(isPresented: $showApiKeySheet) { ApiKeySheet(replacing: model.client?.credentials.usesApiKey == true) }
        .confirmationDialog("Sign out of Navidrome?", isPresented: $confirmSignOut) {
            Button("Sign out", role: .destructive) { model.logout() }
        } message: {
            Text("This Mac forgets your sign-in. Downloads and settings stay.")
        }
    }

    private func activeConnectionLine(_ publicUrl: String) -> String {
        if model.offlineOnly { return "Offline mode · playing downloads only" }
        if model.offline { return "Can't reach \(serverHost(publicUrl))" }
        if model.usingLocal, !model.localServer.isEmpty {
            return "Connected at home · \(serverHost(model.localServer))"
        }
        return "Connected via public address · \(serverHost(publicUrl))"
    }
}

// MARK: - 2. Playback

private struct PlaybackSettings: View {
    @Environment(AppModel.self) private var model
    @State private var skipped: Set<String> = []
    @State private var display = VariantDisplay.show
    @AppStorage(UIKey.doubleClick) private var doubleClick: String?

    var body: some View {
        @Bindable var model = model
        Form {
            Section("Playing songs") {
                Picker("Double-clicking a song", selection: $doubleClick) {
                    Text("Plays the list from that song").tag(String?.none)
                    Text("Plays only that song").tag(String?.some("song"))
                }
                Toggle(isOn: $model.autoplay) {
                    Text("Autoplay similar songs")
                    Text("Uses AudioMuse-AI when the queue ends.")
                }
                Toggle(isOn: Binding(
                    get: { model.scrobbling },
                    set: { model.core.setScrobbling(on: $0) }
                )) {
                    Text("Scrobble plays")
                    Text("Reports what you listen to back to Navidrome.")
                }
            }
            Section {
                ForEach(TrackVariant.entries, id: \.name) { v in
                    Toggle(v.label, isOn: Binding(
                        get: { skipped.contains(v.name) },
                        set: { on in
                            model.core.setVariantSkipped(variant: v, skipped: on)
                            variantsChanged()
                        }
                    ))
                }
                Picker("On album pages and popular songs", selection: Binding(
                    get: { display },
                    set: { d in
                        model.core.variantDisplay = d
                        variantsChanged()
                    }
                )) {
                    ForEach(VariantDisplay.entries, id: \.name) { d in Text(d.label).tag(d) }
                }
            } header: {
                Text("Track versions")
            } footer: {
                Footer("Skipped in shuffle and autoplay based on track titles such as “Song (Live)” or “Song - Acoustic”. Live albums always show every track.")
            }
        }
        .formStyle(.grouped)
        .resetToolbar(changed: doubleClick != nil || model.autoplay || !model.scrobbling || !skipped.isEmpty || display != .show) {
            doubleClick = nil
            model.autoplay = false
            model.core.setScrobbling(on: true)
            model.core.skippedVariants = []
            model.core.variantDisplay = .show
            variantsChanged()
        }
        .onAppear(perform: load)
    }

    private func variantsChanged() {
        model.variantsChanged()
        load()
    }

    private func load() {
        skipped = Set(model.core.skippedVariants.map(\.name))
        display = model.core.variantDisplay
    }
}

// MARK: - 3. Downloads & Storage

private struct StorageSettings: View {
    var body: some View {
        Form {
            Section {
                DownloadsSettings()
            } header: {
                Text("Downloads")
            } footer: {
                Footer("Downloaded albums and playlists play from this Mac, with or without a connection.")
            }
            Section {
                SongCacheSettings()
            } header: {
                Text("Song cache")
            } footer: {
                Footer("Played and upcoming songs stay cached so replays work offline. Least recently played songs are evicted first when full.")
            }
        }
        .formStyle(.grouped)
    }
}

// MARK: - 4. Appearance (Look, Player, Home & Library)

private struct AppearanceSettings: View {
    @AppStorage(UIKey.visualStyle) private var visualStyle: String?
    @AppStorage(UIKey.sectionStyles) private var sectionStyles: String?
    @AppStorage(UIKey.accent) private var accent: String?
    @AppStorage(UIKey.compactRows) private var compact = false
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true
    @AppStorage(UIKey.homeSections) private var homeSections: String?

    var body: some View {
        let appearance = Appearance.shared
        let shown = HomeSection.visible(homeSections)
        let activePreset = appearance.activePreset
        Form {
            Section {
                Picker(selection: Binding(
                    get: { activePreset?.rawValue ?? "custom" },
                    set: { raw in
                        if let preset = LayoutPreset(rawValue: raw) { appearance.apply(preset: preset) }
                    }
                )) {
                    ForEach(LayoutPreset.allCases) { preset in
                        Text(preset.title).tag(preset.rawValue)
                    }
                    if activePreset == nil {
                        Divider()
                        Text("Custom").tag("custom")
                    }
                } label: {
                    Text("Layout preset")
                    Text(activePreset?.summary ?? "Custom mix of section styles. Pick a preset to apply one everywhere.")
                }
                Picker(selection: Binding(
                    get: { appearance.visualStyle },
                    set: { appearance.setVisualStyle($0) }
                )) {
                    ForEach(VisualStyle.allCases) { style in
                        Text(style.title).tag(style)
                    }
                } label: {
                    Text("Visual style")
                    Text(appearance.visualStyle.summary)
                }
            } header: {
                Text("Style & presets")
            }

            Section {
                HStack(spacing: 4) {
                    AccentDot(
                        fill: AngularGradient(
                            colors: AccentSwatch.all.map { Color(nsColor: $0.color) } + [Color(nsColor: AccentSwatch.all[0].color)],
                            center: .center
                        ),
                        selected: AccentSwatch.named(accent) == nil,
                        help: "From album art"
                    ) { accent = nil }
                    ForEach(AccentSwatch.all) { swatch in
                        AccentDot(fill: Color(nsColor: swatch.color), selected: accent == swatch.id, help: swatch.name) {
                            accent = swatch.id
                        }
                    }
                }
                Toggle(isOn: $compact) {
                    Text("Compact track rows")
                    Text("Makes track lists and Up Next tighter with smaller artwork.")
                }
                Toggle(isOn: $lyricsPreview) {
                    Text("Lyrics in the player bar")
                    Text("Shows current and next synced lines. When off, a button opens lyrics.")
                }
            } header: {
                Text("Look & player · \(AccentSwatch.named(accent)?.name ?? "From album art")")
            } footer: {
                Footer("From album art follows the cover of what's playing. Choose Minimal above for a plain dark backdrop.")
            }

            Section {
                ReorderList(items: shown, onMove: saveSections) { section in
                    Text(section.title)
                    Spacer()
                    SectionStyleInlineMenu(section: section)
                    Toggle(section.title, isOn: Binding(get: { true }, set: { _ in saveSections(shown.filter { $0 != section }) }))
                        .labelsHidden()
                }
                ForEach(HomeSection.allCases.filter { !shown.contains($0) }) { section in
                    HStack {
                        Text(section.title).foregroundStyle(.secondary)
                        Spacer()
                        Toggle(section.title, isOn: Binding(get: { false }, set: { _ in saveSections(shown + [section]) }))
                            .labelsHidden()
                    }
                }
            } header: {
                Text("Home sections")
            } footer: {
                Footer("Drag a row to reorder Home sections, or pick a style per section here or directly on Home. Made for You and New Releases require SoulSync.")
            }

            Section {
                ForEach(LibrarySectionKind.allCases) { kind in
                    Picker(kind.title, selection: Binding(
                        get: { appearance.libraryLayout(for: kind) },
                        set: { appearance.setLibraryLayout($0, for: kind) }
                    )) {
                        ForEach(LibraryLayout.allCases) { layout in
                            Text(layout.title).tag(layout)
                        }
                    }
                }
            } header: {
                Text("Library layouts")
            } footer: {
                Footer("You can also switch layout from the header button on each Library page.")
            }
        }
        .formStyle(.grouped)
        .resetToolbar(changed: visualStyle != nil || sectionStyles != nil || accent != nil || compact || !lyricsPreview || homeSections != nil) {
            appearance.apply(preset: .editorial)
            accent = nil
            UserDefaults.standard.removeObject(forKey: UIKey.compactRows)
            UserDefaults.standard.removeObject(forKey: UIKey.lyricsPreview)
            homeSections = nil
        }
    }

    private func saveSections(_ sections: [HomeSection]) { homeSections = HomeSection.store(sections) }
}

/// Compact per-section style menu shown inline on each Home section row in Settings.
private struct SectionStyleInlineMenu: View {
    let section: HomeSection

    var body: some View {
        let appearance = Appearance.shared
        if section == .featured {
            let current = appearance.featuredStyle
            Menu {
                ForEach(FeaturedStyle.allCases) { style in
                    Button { appearance.setFeaturedStyle(style) } label: {
                        if style == current { Label(style.title, systemImage: "checkmark") }
                        else { Label(style.title, systemImage: style.symbol) }
                    }
                }
            } label: {
                Text(current.title)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(.white.opacity(0.08)))
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
        } else {
            let current = appearance.shelfStyle(for: section)
            Menu {
                ForEach(ShelfStyle.allCases) { style in
                    Button { appearance.setShelfStyle(style, for: section) } label: {
                        if style == current { Label(style.title, systemImage: "checkmark") }
                        else { Label(style.title, systemImage: style.symbol) }
                    }
                }
            } label: {
                Text(current.title)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(.white.opacity(0.08)))
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
        }
    }
}

private struct AccentDot<Fill: ShapeStyle>: View {
    let fill: Fill
    let selected: Bool
    let help: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Circle().fill(fill)
                .frame(width: 22, height: 22)
                .padding(3)
                .overlay(Circle().strokeBorder(selected ? Color.primary : .clear, lineWidth: 2))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .help(help)
    }
}

/// Rows you drag by to reorder; the others slide aside to make room.
private struct ReorderList<Item: Hashable, Content: View>: View {
    let items: [Item]
    let onMove: ([Item]) -> Void
    @ViewBuilder let content: (Item) -> Content
    @State private var dragging: Item?
    @State private var offset: CGFloat = 0
    private let rowHeight: CGFloat = 34

    var body: some View {
        let from = dragging.flatMap { items.firstIndex(of: $0) }
        let to = from.map { target(from: $0) }
        VStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.element) { i, item in
                let lifted = dragging == item
                HStack(spacing: 8) {
                    Image(systemName: "line.3.horizontal").foregroundStyle(lifted ? .secondary : .tertiary)
                    content(item)
                }
                .padding(.horizontal, lifted ? 8 : 0)
                .frame(height: rowHeight)
                .background {
                    if lifted {
                        RoundedRectangle(cornerRadius: 8).fill(.background.secondary)
                            .shadow(color: .black.opacity(0.35), radius: 10, y: 4)
                            .padding(.horizontal, -2)
                    }
                }
                .overlay(alignment: .top) { if i > 0 && dragging == nil { Divider() } }
                .contentShape(Rectangle())
                .scaleEffect(lifted ? 1.02 : 1)
                .offset(y: lifted ? offset : shift(i, from: from, to: to))
                .animation(dragging == nil ? nil : .spring(duration: 0.28, bounce: 0.15), value: lifted ? nil : to)
                .zIndex(lifted ? 1 : 0)
                .gesture(
                    DragGesture(minimumDistance: 3)
                        .onChanged { value in
                            if dragging == nil {
                                withAnimation(.easeOut(duration: 0.12)) { dragging = item }
                            }
                            let start = CGFloat(items.firstIndex(of: item) ?? 0)
                            offset = min(max(value.translation.height, -start * rowHeight), (CGFloat(items.count - 1) - start) * rowHeight)
                        }
                        .onEnded { _ in
                            var list = items
                            if let start = items.firstIndex(of: item) {
                                let end = target(from: start)
                                if end != start { list.insert(list.remove(at: start), at: end) }
                            }
                            dragging = nil
                            offset = 0
                            if list != items { onMove(list) }
                        }
                )
            }
        }
    }

    private func target(from: Int) -> Int {
        min(max(from + Int((offset / rowHeight).rounded()), 0), items.count - 1)
    }

    private func shift(_ i: Int, from: Int?, to: Int?) -> CGFloat {
        guard let from, let to else { return 0 }
        if i > from && i <= to { return -rowHeight }
        if i >= to && i < from { return rowHeight }
        return 0
    }
}

// MARK: - 5. Home & Speakers

private struct NetworkSettings: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            Section {
                LocalServerRow()
                HomeWifiRows()
            } header: {
                Text("Home network")
            } footer: {
                Footer("Local addresses are used only on your saved Home Wi-Fi networks, and public addresses everywhere else. macOS needs Location access to read the Wi-Fi name.")
            }
            Section {
                SpeakerRows()
                LeavingHomePicker()
                RememberSpeakerVolumeToggle()
            } header: {
                FormSectionHeader(title: "Speakers", actionTitle: "Look again", systemImage: "arrow.clockwise", busy: model.castSearching) {
                    model.findSpeakers()
                }
            } footer: {
                Footer("Turn a speaker off to leave it out of Play On. Keep playing when leaving home uses Music Assistant.")
            }
            Section {
                HomeAssistantRow()
            } header: {
                Text("Home Assistant")
            } footer: {
                Footer("Adds Music Assistant speakers and away-from-home casting. DLNA speakers at home work without it.")
            }
        }
        .formStyle(.grouped)
    }
}

// MARK: - 6. Services

private struct ServicesSettings: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var model = model
        let soulSyncConfigured = model.connections { $0.soulSyncSettings.configured }
        Form {
            Section {
                SoulSyncRow()
                if soulSyncConfigured {
                    Toggle(isOn: $model.showMissing) {
                        Text("Show missing music")
                        Text("Shows releases you don't own yet on artist, album and Discover pages.")
                    }
                    .disabled(model.soulSync == nil)
                }
                SpotifyRow()
                YouTubeRow()
            } header: {
                Text("Optional services")
            } footer: {
                Footer("All optional. Click edit on any service to configure keys or view setup steps.")
            }
        }
        .formStyle(.grouped)
    }
}

// MARK: - 7. Devices

private struct DeviceSettings: View {
    @Environment(AppModel.self) private var model
    @State private var renaming = false

    var body: some View {
        Form {
            Section {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("This Mac's name")
                        Text(model.hub.deviceName)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    IconButton(title: "Rename this Mac", systemImage: "pencil") { renaming = true }
                }
                if model.hubEnabled {
                    LabeledContent("Groove Connect") {
                        StatusLine(status: model.hubConnected
                            ? .connected(connectSummary)
                            : .failed("Not connected" + (model.hubError.map { " — \($0)" } ?? "")))
                    }
                }
            } header: {
                Text("Groove Connect")
            } footer: {
                Footer(model.sidecarConnected
                    ? "Move playback between your devices and control one from another, at home and away via the Groove sidecar."
                    : "Move playback between your devices at home. Away from home requires the Groove sidecar on your server.")
            }

            DeviceSyncSection()
        }
        .formStyle(.grouped)
        .sheet(isPresented: $renaming) { RenameDeviceSheet() }
    }

    private var connectSummary: String {
        let others = max(0, model.devices.count - 1)
        let peers = others == 0 ? "No other devices" : "\(others) other device\(others == 1 ? "" : "s")"
        return model.sidecarConnected ? "\(peers) · Sidecar active" : peers
    }
}
