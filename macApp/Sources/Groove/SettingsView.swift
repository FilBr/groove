import GrooveCore
import SwiftUI

/// Every Settings page in order, with its title and group; the same as Settings on Android and Windows.
enum SettingsPage: String, CaseIterable, Identifiable {
    case account, playback, storage, appearance, nowPlaying, layout, home, speakers, discover, devices, about

    var id: String { rawValue }

    var title: String {
        switch self {
        case .account: "Account"
        case .playback: "Playback"
        case .storage: "Downloads & storage"
        case .appearance: "Appearance"
        case .nowPlaying: "Now Playing"
        case .layout: "Layout"
        case .home: "Home network"
        case .speakers: "Speakers"
        case .discover: "Discover"
        case .devices: "Devices"
        case .about: "About"
        }
    }

    var symbol: String {
        switch self {
        case .account: "person.crop.circle.fill"
        case .playback: "play.circle.fill"
        case .storage: "arrow.down.circle.fill"
        case .appearance: "paintpalette.fill"
        case .nowPlaying: "waveform"
        case .layout: "square.grid.2x2.fill"
        case .home: "house.fill"
        case .speakers: "hifispeaker.fill"
        case .discover: "sparkle.magnifyingglass"
        case .devices: "laptopcomputer.and.iphone"
        case .about: "info.circle.fill"
        }
    }

    var group: String? {
        switch self {
        case .account, .about: nil
        case .playback, .storage: "Listening"
        case .appearance, .nowPlaying, .layout: "Look & feel"
        case .home, .speakers, .discover, .devices: "Connections"
        }
    }

    /// Consecutive pages sharing a group, in order; the account sits above them all.
    static let groups: [(title: String?, pages: [SettingsPage])] = allCases.dropFirst().reduce(into: []) { groups, page in
        if let last = groups.last, last.title == page.group { groups[groups.count - 1].pages.append(page) } else { groups.append((page.group, [page])) }
    }
}

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var page: SettingsPage? = .account
    /// The Discover service page pushed over the Discover list, if any.
    @State private var service: DiscoverService?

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
                                    .background(.secondary.opacity(0.5), in: RoundedRectangle(cornerRadius: 6))
                            }
                            .tag(p)
                        }
                    } header: {
                        if let title = group.title { Text(title) }
                    }
                }
            }
            .frame(width: 230)
            .navigationSplitViewColumnWidth(230)
            .toolbar(removing: .sidebarToggle)
        } detail: {
            Group {
                switch page ?? .account {
                case .account: AccountSettings()
                case .playback: PlaybackSettings()
                case .storage: StorageSettings()
                case .appearance: AppearanceSettings()
                case .nowPlaying: NowPlayingSettings()
                case .layout: LayoutSettings()
                case .home: HomeNetworkSettings()
                case .speakers: SpeakerSettings()
                case .discover: DiscoverSettings(service: $service)
                case .devices: DeviceSettings()
                case .about: AboutSettings()
                }
            }
            .id(model.syncRevision)
            .navigationTitle(service?.name ?? (page ?? .account).title)
            .toolbar { BackItem(service: $service) }
            .onChange(of: page) { service = nil }
        }
        .frame(width: 780, height: 560)
        .background(UnifiedToolbar())
    }
}

/// The signed-in account at the top of the sidebar, with how it's connected.
private struct AccountRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.client?.credentials
        HStack(spacing: 10) {
            Text(c?.username.prefix(1).uppercased() ?? "?")
                .font(.display(17, weight: .black))
                .foregroundStyle(.black)
                .frame(width: 34, height: 34)
                .background(.white, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(c?.username ?? "Not signed in").font(.headline).lineLimit(1)
                if let c {
                    Text(serverHost(c.serverUrl)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    Text(connection).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
            }
        }
        .padding(.vertical, 4)
    }

    private var connection: String {
        if model.offlineOnly { return "Offline mode" }
        if model.offline { return "Can't reach the server" }
        return model.usingLocal ? "Connected at home" : "Connected via public address"
    }
}

func serverHost(_ url: String) -> String { URL(string: url)?.host ?? url }

/// Signed in with an API key, or a field to switch to one.
private struct ApiKeyRows: View {
    @Environment(AppModel.self) private var model
    let usesKey: Bool
    @State private var key = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        LabeledContent("Signed in with", value: usesKey ? "API key" : "Password")
        if !usesKey {
            HStack {
                SettingsField("API key", text: $key, prompt: Credentials.companion.API_KEY_PREFIX + "…", secure: true)
                if busy { ProgressView().controlSize(.small) }
                Button("Switch to API key") {
                    busy = true
                    error = nil
                    Task {
                        do { try await model.core.useApiKey(key: key) } catch { self.error = error.localizedDescription }
                        busy = false
                    }
                }
                .disabled(key.isEmpty || busy)
            }
            if let error { StatusLine(status: .failed(error)) }
        }
    }
}

private struct AccountSettings: View {
    @Environment(AppModel.self) private var model
    @State private var confirmSignOut = false

    var body: some View {
        Form {
            if let c = model.client?.credentials {
                Section {
                    LabeledContent("Server", value: c.serverUrl)
                    LabeledContent("Username", value: c.username)
                    ApiKeyRows(usesKey: c.usesApiKey)
                } footer: {
                    if !c.usesApiKey {
                        Footer("A Navidrome API key (Navidrome → Players → this device) can be revoked on its own and has nothing to do with your password.")
                    }
                }
                Section {
                    HStack {
                        Spacer()
                        Button("Sign out…", role: .destructive) { confirmSignOut = true }
                    }
                }
            } else {
                Text("Not signed in").foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .confirmationDialog("Sign out of Navidrome?", isPresented: $confirmSignOut) {
            Button("Sign out", role: .destructive) { model.logout() }
        } message: {
            Text("This Mac forgets your sign-in. Downloads and settings stay.")
        }
    }
}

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
                Toggle("Autoplay similar songs from AudioMuse-AI when the queue ends", isOn: $model.autoplay)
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
            } header: {
                Text("Leave out of shuffle and autoplay")
            } footer: {
                Footer("Live recordings, demos, remixes and the like, recognised from the title, e.g. “Song (Live at Wembley)” or “Song - Acoustic”.")
            }
            Section {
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
                Text("Versions")
            } footer: {
                Footer("Albums made only of these versions, like live albums, always show everything.")
            }
            ResetSection(changed: doubleClick != nil || model.autoplay || !skipped.isEmpty || display != .show) {
                doubleClick = nil
                model.autoplay = false
                model.core.skippedVariants = []
                model.core.variantDisplay = .show
                variantsChanged()
            }
        }
        .formStyle(.grouped)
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

private struct AppearanceSettings: View {
    @AppStorage(UIKey.accent) private var accent: String?
    @AppStorage(UIKey.serifHeadings) private var serif = true
    @AppStorage(UIKey.compactRows) private var compact = false

    var body: some View {
        Form {
            Section {
                HStack(spacing: 4) {
                    AccentDot(fill: AngularGradient(colors: AccentSwatch.all.map { Color(nsColor: $0.color) } + [Color(nsColor: AccentSwatch.all[0].color)], center: .center),
                              selected: AccentSwatch.named(accent) == nil, help: "From album art") { accent = nil }
                    ForEach(AccentSwatch.all) { swatch in
                        AccentDot(fill: Color(nsColor: swatch.color), selected: accent == swatch.id, help: swatch.name) { accent = swatch.id }
                    }
                }
            } header: {
                Text("Accent colour · \(AccentSwatch.named(accent)?.name ?? "From album art")")
            } footer: {
                Footer("From album art follows the cover of what's playing. Backgrounds always take their colours from the artwork.")
            }
            Section {
                Toggle("Serif headings", isOn: $serif)
                Toggle("Compact track rows", isOn: $compact)
            } header: {
                Text("Text & density")
            } footer: {
                Footer("Compact rows make track lists and Up Next shorter, with smaller artwork.")
            }
            ResetSection(changed: accent != nil || !serif || compact) {
                accent = nil
                UserDefaults.standard.removeObject(forKey: UIKey.serifHeadings)
                UserDefaults.standard.removeObject(forKey: UIKey.compactRows)
            }
        }
        .formStyle(.grouped)
    }
}

private struct NowPlayingSettings: View {
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true

    var body: some View {
        Form {
            Section {
                Toggle("Lyrics in the player bar", isOn: $lyricsPreview)
            } header: {
                Text("Player")
            } footer: {
                Footer("The current and next line, when the song has synced lyrics. When it's off, a button in the player bar opens the lyrics.")
            }
            ResetSection(changed: !lyricsPreview) { UserDefaults.standard.removeObject(forKey: UIKey.lyricsPreview) }
        }
        .formStyle(.grouped)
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

private struct LayoutSettings: View {
    @AppStorage(UIKey.homeSections) private var homeSections: String?
    @AppStorage(UIKey.startPage) private var startPage: String?
    @AppStorage(UIKey.albumSort) private var albumSort: String?

    var body: some View {
        let shown = HomeSection.visible(homeSections)
        Form {
            Section {
                ReorderList(items: shown, onMove: save) { section in
                    Text(section.title)
                    Spacer()
                    Toggle(section.title, isOn: Binding(get: { true }, set: { _ in save(shown.filter { $0 != section }) }))
                        .labelsHidden()
                }
                ForEach(HomeSection.allCases.filter { !shown.contains($0) }) { section in
                    HStack {
                        Text(section.title).foregroundStyle(.secondary)
                        Spacer()
                        Toggle(section.title, isOn: Binding(get: { false }, set: { _ in save(shown + [section]) }))
                            .labelsHidden()
                    }
                }
            } header: {
                Text("Home")
            } footer: {
                Footer("What Home shows, top to bottom. Drag a row to move it. Made for You & New Releases needs SoulSync.")
            }
            Section("Library") {
                Picker("Open at launch", selection: $startPage) {
                    ForEach(StartPage.allCases) { page in
                        Text(page.title).tag(page == .home ? String?.none : page.rawValue)
                    }
                }
                Picker("Sort albums by", selection: $albumSort) {
                    ForEach(AlbumSort.allCases) { sort in
                        Text(sort.title).tag(sort == .alphabeticalByName ? String?.none : sort.rawValue)
                    }
                }
            }
            ResetSection(changed: homeSections != nil || startPage != nil || albumSort != nil) {
                homeSections = nil
                startPage = nil
                albumSort = nil
            }
        }
        .formStyle(.grouped)
    }

    private func save(_ sections: [HomeSection]) { homeSections = HomeSection.store(sections) }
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
                Footer("Songs you play, and the next ones up, are kept on this Mac so replays don't download again and still play offline. The least recently played go first when it's full.")
            }
        }
        .formStyle(.grouped)
    }
}

private struct HomeNetworkSettings: View {
    var body: some View {
        Form {
            Section {
                LocalServerConnection()
            } header: {
                Text("Navidrome")
            } footer: {
                Footer("At home, Groove streams straight from this address instead of the public one: faster, and it works when the internet is down.")
            }
            Section {
                HomeWifiRows()
            } header: {
                Text("Home Wi-Fi")
            } footer: {
                Footer("Local addresses are used only on these networks, public ones everywhere else. Leave empty to use them wherever they answer. macOS needs Location access to read the Wi-Fi name.")
            }
        }
        .formStyle(.grouped)
    }
}

private struct SpeakerSettings: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            Section {
                HomeAssistantConnection()
            } header: {
                Text("Home Assistant")
            } footer: {
                Footer("Adds Music Assistant speakers and plays on them away from home too. DLNA speakers at home work without it.")
            }
            Section {
                SpeakerRows()
            } header: {
                Text("Speakers")
            } footer: {
                Footer("Turn a speaker off to leave it out of Play On.")
            }
            Section {
                LeavingHomePicker()
            } footer: {
                Footer("When this Mac leaves your home Wi-Fi while playing on a DLNA speaker. Keep playing uses Music Assistant; speakers without it pause either way.")
            }
        }
        .formStyle(.grouped)
    }
}

/// The Discover sources as rows, each opening its own page.
private struct DiscoverSettings: View {
    @Environment(AppModel.self) private var model
    @Binding var service: DiscoverService?

    var body: some View {
        if let service {
            Form {
                Section {
                    DiscoverServiceRows(service: service)
                } footer: {
                    Footer(service.footer)
                }
            }
            .formStyle(.grouped)
            .id(service)
            .transition(.move(edge: .trailing))
        } else {
            Form {
                Section {
                    ForEach(DiscoverService.allCases) { s in
                        Button { withAnimation(.snappy) { service = s } } label: {
                            HStack {
                                Text(s.name)
                                Spacer()
                                StatusLine(status: s.status(model))
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                } footer: {
                    Footer("All optional. Each page's ⓘ button shows where to get its key.")
                }
            }
            .formStyle(.grouped)
            .transition(.move(edge: .leading))
        }
    }
}

private struct DeviceSettings: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""
    @State private var joining = false
    @State private var confirmLeave = false

    var body: some View {
        let state = model.sync
        Form {
            Section {
                DeviceNameField(name: $name)
                if model.hubEnabled {
                    LabeledContent("Devices online") {
                        StatusLine(status: model.hubConnected
                            ? .connected(model.devices.count <= 1 ? "no other devices" : "\(model.devices.count - 1) other device\(model.devices.count == 2 ? "" : "s")")
                            : .failed("Not connected" + (model.hubError.map { " — \($0)" } ?? "")))
                    }
                }
            } header: {
                Text("Groove Connect")
            } footer: {
                Footer(model.sidecarConnected
                    ? "Move playback between your devices and use one as a remote for another, at home and, through the Groove sidecar on your server, away."
                    : "Move playback between your devices and use one as a remote for another at home. Away from home this needs the Groove sidecar on your server.")
            }
            Section {
                PairingRows()
                if joining {
                    JoinCodeRow { joining = false }
                }
                HStack {
                    if state?.code != nil {
                        Button("Cancel") { model.core.sync.stopPairing() }
                    } else if !joining {
                        Button("Add another device") { model.core.sync.startPairing() }
                        Button("Join with a code") { joining = true }
                    }
                    Spacer()
                    if state?.paired == true, state?.code == nil {
                        Button("Sync now") { model.core.sync.syncNow() }
                        Button("Stop syncing…") { confirmLeave = true }
                    }
                }
            } header: {
                Text("Share settings")
            } footer: {
                Footer("Keeps the sign-in, home addresses, connections and speaker choices the same on your devices, swapped directly on the same network. Appearance and layout stay per device.")
            }
        }
        .formStyle(.grouped)
        .onAppear { name = model.hub.deviceName }
        .confirmationDialog("Stop syncing?", isPresented: $confirmLeave) {
            Button("Stop syncing", role: .destructive) { model.core.sync.leave() }
        } message: {
            Text("This Mac keeps its current settings but stops swapping changes with your other devices.")
        }
    }
}

/// Code field for joining another device's settings.
private struct JoinCodeRow: View {
    @Environment(AppModel.self) private var model
    let done: () -> Void
    @State private var code = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        SettingsField("Code shown on the other device", text: $code, prompt: "123 456")
        if let error { StatusLine(status: .failed(error)) }
        HStack {
            Spacer()
            if busy { ProgressView().controlSize(.small) }
            Button("Cancel", action: done).disabled(busy)
            Button("Join") {
                busy = true
                error = nil
                Task {
                    do { try await model.setUpFromDevice(code: code); done() }
                    catch { self.error = error.localizedDescription }
                    busy = false
                }
            }
            .keyboardShortcut(.defaultAction)
            .disabled(busy || code.filter(\.isNumber).count != 6)
        }
    }
}

private struct AboutSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openWindow) private var openWindow
    @State private var serverVersion: String?

    var body: some View {
        let info = Bundle.main.infoDictionary
        Form {
            Section {
                LabeledContent("Version", value: info?["CFBundleShortVersionString"] as? String ?? "–")
                LabeledContent("Build", value: info?["CFBundleVersion"] as? String ?? "–")
                if let c = model.client?.credentials {
                    let host = serverHost(c.serverUrl)
                    LabeledContent("Navidrome server", value: serverVersion.map { "\(host) · \($0)" } ?? host)
                }
                Link(destination: URL(string: "https://github.com/FilBr/groove")!) {
                    LabeledContent("Source code") { Image(systemName: "arrow.up.right.square") }
                }
                Link(destination: URL(string: "https://github.com/FilBr/groove/blob/main/LICENSE")!) {
                    LabeledContent("Licence") {
                        HStack(spacing: 6) {
                            Text("GNU GPL v3.0")
                            Image(systemName: "arrow.up.right.square")
                        }
                    }
                }
            } header: {
                Text("Groove")
            }
            Section {
                HStack {
                    Spacer()
                    Button("Run setup again") {
                        model.core.restartSetup()
                        NSApp.keyWindow?.close()
                        openWindow(id: "main")
                    }
                    .disabled(model.client == nil)
                }
            } footer: {
                Footer("Walks through home network, speakers, discover sources and devices again in the main window.")
            }
        }
        .formStyle(.grouped)
        .task { serverVersion = try? await model.core.serverVersion() }
    }
}

/// Gives the Settings window the unified toolbar, so the Discover back button sits beside the title as in System Settings.
private struct UnifiedToolbar: NSViewRepresentable {
    func makeNSView(context: Context) -> NSView { NSView() }

    func updateNSView(_ view: NSView, context: Context) {
        DispatchQueue.main.async { view.window?.toolbarStyle = .unified }
    }
}

/// The Discover back button; always present but invisible on other pages so the toolbar height never changes.
private struct BackItem: ToolbarContent {
    @Binding var service: DiscoverService?

    var body: some ToolbarContent {
        if #available(macOS 26, *) {
            item.sharedBackgroundVisibility(service == nil ? .hidden : .automatic)
        } else {
            item
        }
    }

    private var item: some ToolbarContent {
        ToolbarItem(placement: .navigation) {
            Button { withAnimation(.snappy) { service = nil } } label: {
                Image(systemName: "chevron.left")
            }
            .help("Back to Discover")
            .keyboardShortcut("[", modifiers: .command)
            .opacity(service == nil ? 0 : 1)
            .disabled(service == nil)
        }
    }
}
