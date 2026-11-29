import GrooveCore
import SwiftUI

/// The same sections and groups as Settings on Android.
enum SettingsPage: String, CaseIterable, Identifiable {
    case account, playback, storage, appearance, nowPlaying, layout, speakers, devices, integrations

    var id: String { rawValue }

    var title: String {
        switch self {
        case .account: "Account & server"
        case .playback: "Playback"
        case .storage: "Downloads & storage"
        case .appearance: "Appearance"
        case .nowPlaying: "Now Playing"
        case .layout: "Layout"
        case .speakers: "Speakers"
        case .devices: "Groove Connect"
        case .integrations: "Integrations"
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
        case .speakers: "hifispeaker.fill"
        case .devices: "laptopcomputer.and.iphone"
        case .integrations: "puzzlepiece.extension.fill"
        }
    }

    static let groups: [(String, [SettingsPage])] = [
        ("Listening", [.playback, .storage]),
        ("Look & feel", [.appearance, .nowPlaying, .layout]),
        ("Connections", [.speakers, .devices, .integrations]),
    ]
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
                ForEach(SettingsPage.groups, id: \.0) { group, pages in
                    Section(group) {
                        ForEach(pages) { p in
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
                    }
                }
            }
            .navigationSplitViewColumnWidth(210)
            .toolbar(removing: .sidebarToggle)
        } detail: {
            Group {
                switch page ?? .account {
                case .account: AccountSettings()
                case .playback: PlaybackSettings()
                case .storage: StorageSettings()
                case .appearance: AppearanceSettings()
                case .nowPlaying: NowPlayingSettings()
                case .layout: HomeLibrarySettings()
                case .speakers: SpeakerSettings()
                case .devices: DeviceSettings()
                case .integrations: IntegrationsSettings()
                }
            }
            .navigationTitle((page ?? .account).title)
        }
        .frame(width: 720, height: 540)
    }
}

/// The signed-in account at the top of the sidebar, like the Android account card.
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
                Text(SettingsPage.account.title).font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }
}

/// Signing in, Navidrome's local address and the home Wi-Fi networks.
private struct AccountSettings: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            Section {
                if let c = model.client?.credentials {
                    LabeledContent("Server", value: c.serverUrl)
                    LabeledContent("Username", value: c.username)
                    LocalAddressRows(
                        prompt: "http://192.168.1.10:4533",
                        saved: { model.localServer },
                        inUse: model.usingLocal,
                        save: { model.core.saveLocalServer(url: $0) },
                        test: { (try? await model.core.testLocalServer(url: $0)) ?? "Failed" }
                    )
                    HStack {
                        Spacer()
                        Button("Sign Out…", role: .destructive) { model.logout() }
                    }
                } else {
                    Text("Not signed in.").foregroundStyle(.secondary)
                }
            } header: {
                Text(model.client.map { "Signed in as \($0.credentials.username)" } ?? "Account")
            } footer: {
                if model.client != nil {
                    Text("The local address streams straight from Navidrome at home instead of through the public address.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            HomeWifiSection()
        }
        .formStyle(.grouped)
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
            Section {
                Picker("Double-clicking a song", selection: $doubleClick) {
                    Text("Plays the list from that song").tag(String?.none)
                    Text("Plays only that song").tag(String?.some("song"))
                }
                Toggle("Autoplay similar songs from AudioMuse-AI when the queue ends", isOn: $model.autoplay)
            } header: {
                ResetHeader(title: "Playing songs", show: doubleClick != nil) { doubleClick = nil }
            }
            Section {
                ForEach(TrackVariant.entries, id: \.name) { v in
                    Toggle(v.label, isOn: Binding(
                        get: { skipped.contains(v.name) },
                        set: { on in
                            model.core.setVariantSkipped(variant: v, skipped: on)
                            model.variantsChanged()
                            load()
                        }
                    ))
                }
            } header: {
                Text("Versions · leave out of shuffle and autoplay")
            } footer: {
                Text("Live recordings, demos, remixes and the like, recognised from the title, e.g. “Song (Live at Wembley)” or “Song - Acoustic”.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                Picker("On album pages and popular songs", selection: Binding(
                    get: { display },
                    set: { d in
                        model.core.variantDisplay = d
                        model.variantsChanged()
                        display = d
                    }
                )) {
                    ForEach(VariantDisplay.entries, id: \.name) { d in Text(d.label).tag(d) }
                }
            } footer: {
                Text("Albums made only of these versions, like live albums, always show everything.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .onAppear(perform: load)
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
                ResetHeader(title: "Accent colour · \(AccentSwatch.named(accent)?.name ?? "From album art")", show: accent != nil) { accent = nil }
            } footer: {
                Text("From album art follows the cover of what's playing. Backgrounds always take their colours from the artwork.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                Toggle("Serif headings", isOn: $serif)
                Toggle("Compact track rows", isOn: $compact)
            } header: {
                ResetHeader(title: "Text & density", show: !serif || compact) {
                    UserDefaults.standard.removeObject(forKey: UIKey.serifHeadings)
                    UserDefaults.standard.removeObject(forKey: UIKey.compactRows)
                }
            } footer: {
                Text("Compact rows make track lists and Up Next shorter, with smaller artwork.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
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
                ResetHeader(title: "Player", show: !lyricsPreview) { UserDefaults.standard.removeObject(forKey: UIKey.lyricsPreview) }
            } footer: {
                Text("The current and next line, when the song has synced lyrics. When it's off, a button in the player bar opens the lyrics.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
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

/// Section title with a Reset button while the section differs from the defaults.
private struct ResetHeader: View {
    let title: String
    let show: Bool
    let reset: () -> Void

    var body: some View {
        HStack {
            Text(title)
            Spacer()
            if show {
                Button("Reset", action: reset).buttonStyle(.borderless)
            }
        }
    }
}

private struct HomeLibrarySettings: View {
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
                ResetHeader(title: "Home", show: homeSections != nil) { homeSections = nil }
            } footer: {
                Text("What Home shows, top to bottom. Drag a row to move it. Made for You & New Releases needs SoulSync.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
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
            } header: {
                ResetHeader(title: "Library", show: startPage != nil || albumSort != nil) {
                    startPage = nil
                    albumSort = nil
                }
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
                Text("Downloaded albums and playlists play from this Mac, with or without a connection.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                SongCacheSettings()
            } header: {
                Text("Song cache")
            } footer: {
                Text("Songs you play, and the next ones up, are kept on this Mac so replays don't download again and still play offline. The least recently played go first when it's full.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
    }
}

private struct HomeWifiSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(model.homeWifi, id: \.self) { name in
                HStack {
                    Label(name, systemImage: "wifi")
                    Spacer()
                    Button("Remove") { model.saveHomeWifi(model.homeWifi.filter { $0 != name }) }
                }
            }
            if let name = model.wifiName, !name.isEmpty, !model.homeWifi.contains(name) {
                Button("Add “\(name)”") { model.saveHomeWifi(model.homeWifi + [name]) }
            } else if model.wifiName == nil {
                Button(model.wifiDenied ? "Allow Location in System Settings to read the Wi-Fi name" : "Add Current Wi-Fi…") {
                    if model.wifiDenied {
                        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices")!)
                    } else {
                        model.saveHomeWifi(model.homeWifi)
                    }
                }
            }
        } header: {
            Text("Home Wi-Fi")
        } footer: {
            Text("Local addresses (Navidrome above, Home Assistant and SoulSync under Integrations) are used only on these networks, public ones everywhere else. Leave empty to use them wherever they answer. macOS needs Location access to read the Wi-Fi name.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }
}

/** Labelled settings field with its placeholder drawn trailing, where typed text goes (the system one sits leading while focused). */
private struct SettingsField: View {
    let label: String
    @Binding var text: String
    let prompt: String
    var secure = false

    init(_ label: String, text: Binding<String>, prompt: String, secure: Bool = false) {
        self.label = label
        _text = text
        self.prompt = prompt
        self.secure = secure
    }

    var body: some View {
        LabeledContent(label) {
            Group {
                if secure { SecureField(label, text: $text) } else { TextField(label, text: $text) }
            }
            .labelsHidden()
            .multilineTextAlignment(.trailing)
            .overlay(alignment: .trailing) {
                if text.isEmpty {
                    Text(prompt).foregroundStyle(.tertiary).lineLimit(1).allowsHitTesting(false)
                }
            }
        }
    }
}

/** A service's local address inside its section, with Save / Test / Remove and which address is in use now. */
private struct LocalAddressRows: View {
    let prompt: String
    let saved: () -> String
    let inUse: Bool
    let save: (String) -> Void
    let test: (String) async -> String
    @State private var url: String
    @State private var current: String
    @State private var status: String?

    init(prompt: String, saved: @escaping () -> String, inUse: Bool, save: @escaping (String) -> Void, test: @escaping (String) async -> String) {
        (self.prompt, self.saved, self.inUse, self.save, self.test) = (prompt, saved, inUse, save, test)
        let value = saved()
        _url = State(initialValue: value)
        _current = State(initialValue: value)
    }

    var body: some View {
        Group {
            SettingsField("Local address", text: $url, prompt: prompt)
            HStack {
                if let status {
                    Text(status).font(.callout).foregroundStyle(.secondary).lineLimit(2)
                } else if !current.isEmpty {
                    Text(inUse ? "Now: local address" : "Now: public address").font(.callout).foregroundStyle(.secondary)
                }
                Spacer()
                if !current.isEmpty {
                    Button("Remove") {
                        save("")
                        url = ""
                        current = ""
                        status = "Local address removed"
                    }
                }
                Button("Test") {
                    status = "Testing…"
                    let u = url
                    Task { status = await test(u) }
                }
                .disabled(trimmed.isEmpty)
                Button("Save") {
                    save(url)
                    current = saved()
                    url = current
                    status = nil
                }
                .disabled(trimmed == current)
            }
        }
    }

    private var trimmed: String { url.trimmingCharacters(in: .whitespaces) }
}

private struct DeviceSettings: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""

    var body: some View {
        Form {
            Section {
                SettingsField("This Mac's name", text: $name, prompt: "")
            } header: {
                Text("This device")
            } footer: {
                Text("Devices signed in to the same server can hand playback to each other and act as remotes.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            HStack {
                status
                Spacer()
                Button("Save") { model.saveDeviceName(name.trimmingCharacters(in: .whitespaces)) }
                    .keyboardShortcut(.defaultAction)
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || name == model.hub.deviceName)
            }
        }
        .formStyle(.grouped)
        .onAppear { name = model.hub.deviceName }
    }

    @ViewBuilder private var status: some View {
        if model.hubEnabled {
            HStack(spacing: 6) {
                Circle().fill(model.hubConnected ? .green : .red).frame(width: 8, height: 8)
                Text(model.hubConnected
                     ? (model.devices.count <= 1 ? "No other devices online" : "\(model.devices.count - 1) other device\(model.devices.count == 2 ? "" : "s") online")
                     : "Not connected" + (model.hubError.map { " — \($0)" } ?? ""))
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
        }
    }
}

private struct SpeakerSettings: View {
    @Environment(AppModel.self) private var model
    @State private var haSaved = false

    var body: some View {
        Form {
            Section {
                if model.allSpeakers.isEmpty {
                    Text(model.castSearching ? "Looking for speakers…" : "No speakers found. DLNA speakers show up on the home network; others need Home Assistant.").foregroundStyle(.secondary)
                }
                ForEach(model.allSpeakers, id: \.id) { target in
                    Toggle(isOn: Binding(
                        get: { !model.hiddenSpeakers.contains(target.id) },
                        set: { model.core.cast.setHidden(target: target, hidden: !$0) }
                    )) {
                        Text(target.name)
                        Text(target.detail)
                    }
                }
            } header: {
                HStack {
                    Text("Speakers")
                    Spacer()
                    if model.castSearching {
                        ProgressView().controlSize(.small)
                    } else {
                        Button { model.findSpeakers() } label: { Image(systemName: "arrow.clockwise") }
                            .buttonStyle(.borderless)
                            .help("Look for speakers again")
                    }
                }
            } footer: {
                Text(haSaved ? "Turn a speaker off to leave it out of Play On." : "Turn a speaker off to leave it out of Play On. Music Assistant speakers show up here once Home Assistant is set up under Integrations.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .onAppear { haSaved = model.core.cast.homeAssistant.configured }
    }
}

private struct IntegrationsSettings: View {
    @Environment(AppModel.self) private var model
    @State private var url = ""
    @State private var key = ""
    @State private var message: String?
    @State private var ok = false
    @State private var testing = false
    @State private var haUrl = ""
    @State private var haToken = ""
    @State private var haMessage: String?
    @State private var haSaved = false

    var body: some View {
        @Bindable var model = model
        Form {
            Section {
                SettingsField("SoulSync URL", text: $url, prompt: "https://soulsync.example.com")
                SettingsField("API key", text: $key, prompt: "Admin API key", secure: true)
                Toggle("Show missing music", isOn: $model.showMissing)
                    .disabled(model.soulSync == nil)
                HStack {
                    if testing {
                        ProgressView().controlSize(.small)
                    } else if let message {
                        HStack(spacing: 6) {
                            Circle().fill(ok ? .green : .red).frame(width: 8, height: 8)
                            Text(message).font(.callout).foregroundStyle(.secondary).lineLimit(2)
                        }
                    }
                    Spacer()
                    if model.soulSync != nil {
                        Button("Remove") {
                            model.core.saveSoulSync(url: "", apiKey: "")
                            url = ""
                            key = ""
                            message = nil
                        }
                    }
                    Button("Test & Save", action: save)
                        .disabled(url.trimmingCharacters(in: .whitespaces).isEmpty || key.trimmingCharacters(in: .whitespaces).isEmpty || testing)
                }
                if model.soulSync != nil {
                    LocalAddressRows(
                        prompt: "http://192.168.1.30:8008",
                        saved: { model.core.soulSyncSettings.localUrl },
                        inUse: model.soulSyncUsingLocal,
                        save: { model.core.saveSoulSyncLocal(url: $0) },
                        test: { (try? await model.core.testSoulSyncLocal(url: $0)) ?? "Failed" }
                    )
                }
            } header: {
                Text("SoulSync")
            } footer: {
                Text("Shows releases you don't own yet on artist, album and search pages and lets you request them. Create an admin API key in SoulSync under Settings → API; read-only keys can't add to the wishlist. The local address is used instead of the public one on your home Wi-Fi.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                SettingsField("Public address", text: $haUrl, prompt: "https://home.example.com")
                SettingsField("Token", text: $haToken, prompt: "Long-lived access token", secure: true)
                HStack {
                    if let haMessage { Text(haMessage).font(.callout).foregroundStyle(.secondary).lineLimit(2) }
                    Spacer()
                    if haSaved {
                        Button("Remove") {
                            model.core.cast.saveHomeAssistant(url: "", token: "")
                            haUrl = ""
                            haToken = ""
                            haSaved = false
                            haMessage = "Home Assistant removed"
                        }
                    }
                    Button("Test & Save") {
                        haMessage = "Testing…"
                        Task {
                            haMessage = (try? await model.core.cast.testHomeAssistant(url: haUrl, token: haToken)) ?? "Failed"
                            model.core.cast.saveHomeAssistant(url: haUrl, token: haToken)
                            haSaved = true
                        }
                    }
                    .disabled(blank(haUrl, haToken))
                }
                if haSaved {
                    LocalAddressRows(
                        prompt: "http://192.168.1.20:8123",
                        saved: { model.core.cast.homeAssistant.localUrl },
                        inUse: model.haUsingLocal,
                        save: { model.core.cast.saveHomeAssistantLocal(url: $0) },
                        test: { (try? await model.core.cast.testHomeAssistantLocal(url: $0)) ?? "Failed" }
                    )
                }
            } header: {
                Text("Home Assistant")
            } footer: {
                Text("Plays Music Assistant speakers, also away from home. DLNA speakers at home work without it. Create a long-lived token under your Home Assistant profile → Security. The local address is used instead of the public one on your home Wi-Fi.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .task {
            let saved = model.core.soulSyncSettings
            url = saved.url
            key = saved.apiKey
            if model.soulSync != nil { (ok, message) = (true, "Connected") }
            let ha = model.core.cast.homeAssistant
            haUrl = ha.url
            haToken = ha.token
            haSaved = ha.configured
        }
    }

    private func blank(_ a: String, _ b: String) -> Bool {
        a.trimmingCharacters(in: .whitespaces).isEmpty || b.trimmingCharacters(in: .whitespaces).isEmpty
    }

    private func save() {
        testing = true
        Task {
            do {
                let version = try await model.core.testSoulSync(url: url, apiKey: key)
                model.core.saveSoulSync(url: url, apiKey: key)
                (ok, message) = (true, version.isEmpty ? "Connected" : "Connected · SoulSync \(version)")
            } catch {
                (ok, message) = (false, error.localizedDescription)
            }
            testing = false
        }
    }
}
