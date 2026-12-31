import GrooveKit
import SwiftUI

/// Every Settings page in order, matching settings-spec.json across all platforms.
enum IOSSettingsPage: String, CaseIterable, Identifiable {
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

    static let groups: [(title: String?, pages: [IOSSettingsPage])] = allCases.dropFirst().reduce(into: []) { groups, page in
        if let last = groups.last, last.title == page.group {
            groups[groups.count - 1].pages.append(page)
        } else {
            groups.append((page.group, [page]))
        }
    }
}

struct IOSSettingsRootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        List {
            Section {
                NavigationLink(value: IOSSettingsPage.account) {
                    IOSAccountRow()
                }
            }
            ForEach(IOSSettingsPage.groups, id: \.pages.first!.id) { group in
                Section {
                    ForEach(group.pages) { page in
                        NavigationLink(value: page) {
                            Label(page.title, systemImage: page.symbol)
                        }
                    }
                } header: {
                    if let title = group.title { Text(title) }
                }
            }
        }
        .navigationTitle("Settings")
        .navigationDestination(for: IOSSettingsPage.self) { page in
            Group {
                switch page {
                case .account: IOSAccountSettings()
                case .playback: IOSPlaybackSettings()
                case .storage: IOSStorageSettings()
                case .appearance: IOSAppearanceSettings()
                case .network: IOSNetworkSettings()
                case .services: IOSServicesSettings()
                case .devices: IOSDevicesSettings()
                }
            }
            .id(model.syncRevision)
            .navigationTitle(page.title)
        }
    }
}

private struct IOSAccountRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.client?.credentials
        HStack(spacing: 12) {
            Text(c?.username.prefix(1).uppercased() ?? "?")
                .font(.display(16, weight: .black))
                .foregroundStyle(.black)
                .frame(width: 34, height: 34)
                .background(.white, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(c?.username ?? "Not signed in").font(.headline)
                if let c {
                    HStack(spacing: 5) {
                        Circle()
                            .fill(model.offlineOnly || model.offline ? Color.secondary : Color.green)
                            .frame(width: 7, height: 7)
                        Text(serverHost(c.serverUrl)).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .padding(.vertical, 2)
    }
}

// MARK: - 1. Account

private struct IOSAccountSettings: View {
    @Environment(AppModel.self) private var model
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
                    LabeledContent("Server", value: c.serverUrl)
                    LabeledContent("Username", value: c.username)
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Signed in with")
                            Text(c.usesApiKey ? "Revocable Navidrome API key" : "Password")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button(c.usesApiKey ? "Change key" : "Use API key") { showApiKeySheet = true }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                    }
                    Button(role: .destructive) { confirmSignOut = true } label: {
                        Label("Sign out", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                }
            }

            IOSMusicSourcesSection()

            Section("About Groove") {
                LabeledContent("Version", value: "\(version) (\(build))")
                IOSUpdateSettingsRow()
                Toggle("Include pre-releases", isOn: Binding(
                    get: { model.includePreReleases },
                    set: { model.setIncludePreReleases($0) }
                ))
                if let c = model.client?.credentials {
                    let host = serverHost(c.serverUrl)
                    LabeledContent("Navidrome server", value: serverVersion.map { "\(host) · \($0)" } ?? host)
                }
                Button("Run setup again") {
                    model.core.restartSetup()
                }
            }
        }
        .sheet(isPresented: $showApiKeySheet) {
            IOSApiKeySheet().environment(model)
        }
        .confirmationDialog("Sign out of Groove?", isPresented: $confirmSignOut) {
            Button("Sign out", role: .destructive) { model.logout() }
        }
        .task {
            serverVersion = try? await model.core.serverVersion()
        }
    }
}

private struct IOSApiKeySheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var apiKey = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField("\(Credentials.companion.API_KEY_PREFIX)…", text: $apiKey)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                } header: {
                    Text("Navidrome API Key")
                } footer: {
                    Text("Upgrade from password sign-in to a revocable API key.")
                }
                if let error {
                    Section { Text(error).foregroundStyle(.red) }
                }
            }
            .navigationTitle("API Key")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        busy = true
                        error = nil
                        Task {
                            do {
                                try await model.useApiKey(apiKey)
                                dismiss()
                            } catch {
                                self.error = error.localizedDescription
                            }
                            busy = false
                        }
                    }
                    .disabled(busy || apiKey.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}

private struct IOSMusicSourcesSection: View {
    @Environment(AppModel.self) private var model
    @State private var showAdd = false

    var body: some View {
        Section {
            ForEach(model.servers, id: \.id) { server in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(server.name).font(.body)
                        Text(serverHost(server.url)).font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { server.enabled },
                        set: { model.core.setServerEnabled(id: server.id, enabled: $0) }
                    ))
                    .labelsHidden()
                }
                .swipeActions {
                    if server.id != ServerManager.companion.PRIMARY_SERVER_ID {
                        Button("Remove", role: .destructive) {
                            model.core.removeServer(id: server.id)
                        }
                    }
                }
            }
            Button { showAdd = true } label: {
                Label("Add server…", systemImage: "plus")
            }
            if model.servers.count > 1 {
                Button {
                    Task { try? await model.core.syncLibraries(serverId: nil) }
                } label: {
                    Label("Sync all sources", systemImage: "arrow.triangle.2.circlepath")
                }
                .disabled(model.offline)
            }
        } header: {
            Text("Music sources")
        } footer: {
            Text("Connect additional OpenSubsonic servers to browse and search them in one unified library.")
        }
        .sheet(isPresented: $showAdd) {
            IOSAddServerSheet().environment(model)
        }
    }
}

private struct IOSAddServerSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var providerType: ProviderType = .opensubsonic
    @State private var useApiKey = false
    @State private var name = ""
    @State private var url = ""
    @State private var localUrl = ""
    @State private var username = ""
    @State private var secret = ""
    @State private var apiKey = ""
    @State private var busy = false
    @State private var error: String?

    private static let supportedTypes: [ProviderType] = [.opensubsonic, .jellyfin, .emby, .plex, .lms, .webdav, .local]
    private var isJellyfinFamily: Bool { providerType == .jellyfin || providerType == .emby }
    private var isPlex: Bool { providerType == .plex }
    private var isLocal: Bool { providerType == .local }

    private var isOpenSubsonic: Bool { providerType == .opensubsonic }

    private var canSave: Bool {
        guard !busy, !url.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        if isLocal || providerType == .lms || providerType == .webdav { return true }
        if isJellyfinFamily || isOpenSubsonic {
            return useApiKey
                ? !apiKey.trimmingCharacters(in: .whitespaces).isEmpty
                : !username.trimmingCharacters(in: .whitespaces).isEmpty && !secret.isEmpty
        }
        return !secret.isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Source") {
                    Picker("Type", selection: $providerType) {
                        ForEach(Self.supportedTypes, id: \.self) { type in
                            Text(model.core.providerLabel(type: type)).tag(type)
                        }
                    }
                    TextField("Name (optional)", text: $name)
                    TextField(isLocal ? "Folder path" : (providerType == .webdav ? "WebDAV URL" : "Server URL"), text: $url)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(isLocal ? .default : .URL)
                    if !isLocal {
                        TextField("Local URL (optional)", text: $localUrl)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                }
                if !isLocal {
                    Section("Credentials") {
                        if isJellyfinFamily || isOpenSubsonic {
                            Picker("Authentication", selection: $useApiKey) {
                                Text("Password").tag(false)
                                Text("API key").tag(true)
                            }
                            .pickerStyle(.segmented)
                            if useApiKey {
                                SecureField(
                                    isOpenSubsonic ? "Navidrome API key (\(Credentials.companion.API_KEY_PREFIX)…)" : "Server API key",
                                    text: $apiKey
                                )
                                if isJellyfinFamily {
                                    TextField("Username (optional)", text: $username)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                }
                            } else {
                                TextField("Username", text: $username)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                SecureField("Password", text: $secret)
                            }
                        } else {
                            if !isPlex {
                                TextField("Username (optional)", text: $username)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                            }
                            SecureField(
                                isPlex ? "X-Plex-Token" : "Password or token (optional)",
                                text: $secret
                            )
                        }
                    }
                }
                if let error {
                    Section { Text(error).foregroundStyle(.red) }
                }
            }
            .navigationTitle("Add Source")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") { save() }
                        .disabled(!canSave)
                }
            }
        }
    }

    private func save() {
        busy = true
        error = nil
        let fullUrl = model.core.normalizeServerUrl(type: providerType, rawUrl: url)
        let rawLocal = localUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let fullLocal = (isLocal || rawLocal.isEmpty) ? "" : (rawLocal.contains("://") ? rawLocal : "http://\(rawLocal)").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let user = isLocal ? "" : username.trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = isLocal ? "" : secret
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let displayName = trimmedName.isEmpty ? model.core.serverDisplayName(url: fullUrl, type: providerType) : trimmedName

        Task {
            do {
                let savedConfig: ServerConfig
                if isPlex {
                    savedConfig = try await model.core.connectPlexServer(
                        name: displayName,
                        url: fullUrl,
                        localUrl: fullLocal,
                        token: pass,
                        clientId: model.core.deviceId
                    )
                } else if isJellyfinFamily {
                    let result = try await model.core.authenticateJellyfin(
                        type: providerType,
                        serverUrl: fullUrl,
                        username: user,
                        password: useApiKey ? "" : pass,
                        apiKey: useApiKey ? key : "",
                        headers: [:]
                    )
                    guard let base = result.first, let auth = result.second else {
                        throw NSError(domain: "Groove", code: 1, userInfo: [NSLocalizedDescriptionKey: "Authentication failed"])
                    }
                    let config = ServerConfig(
                        id: base.id,
                        name: displayName,
                        type: base.type,
                        url: base.url,
                        localUrl: fullLocal,
                        enabled: true,
                        username: base.username,
                        headers: [:]
                    )
                    model.core.addServer(config: config, auth: auth)
                    savedConfig = config
                } else {
                    let effectiveUser = (isOpenSubsonic && useApiKey) ? "" : user
                    let effectiveSecret = (isOpenSubsonic && useApiKey) ? key : pass
                    let config = ServerConfig(
                        id: UUID().uuidString.lowercased(),
                        name: displayName,
                        type: providerType,
                        url: fullUrl,
                        localUrl: fullLocal,
                        enabled: true,
                        username: effectiveUser,
                        headers: [:]
                    )
                    let auth = model.core.serverAuth(type: providerType, url: fullUrl, username: effectiveUser, secret: effectiveSecret)
                    _ = try await model.core.testServer(config: config, auth: auth)
                    model.core.addServer(config: config, auth: auth)
                    savedConfig = config
                }
                Task { try? await model.core.syncLibraries(serverId: savedConfig.id) }
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

// MARK: - 2. Playback

private struct IOSPlaybackSettings: View {
    @Environment(AppModel.self) private var model
    @AppStorage(UIKey.doubleClick) private var doubleClick: String?
    @AppStorage(UIKey.swipeLeft) private var swipeLeft = SwipeAction.addToQueue.rawValue
    @AppStorage(UIKey.swipeRight) private var swipeRight = SwipeAction.playNext.rawValue
    @State private var skipped: Set<String> = []
    @State private var display = VariantDisplay.show

    var body: some View {
        @Bindable var model = model
        Form {
            Section("Playing songs") {
                Picker("Tapping a song", selection: $doubleClick) {
                    Text("Plays the list from that song").tag(String?.none)
                    Text("Plays only that song").tag(String?.some("song"))
                    Text("Starts song radio").tag(String?.some("radio"))
                }
                Toggle("Autoplay similar songs", isOn: $model.autoplay)
                Toggle("Scrobble plays", isOn: Binding(
                    get: { model.scrobbling },
                    set: { model.core.setScrobbling(on: $0) }
                ))
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("Crossfade")
                        Spacer()
                        Text(model.crossfadeSeconds == 0 ? "Off" : "\(model.crossfadeSeconds)s")
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }
                    Slider(
                        value: Binding(
                            get: { Double(model.crossfadeSeconds) },
                            set: { model.core.setCrossfadeSeconds(seconds: Int32($0.rounded())) }
                        ),
                        in: 0...12,
                        step: 1
                    )
                    .tint(model.palette.accentColor)
                    Text("Smoothly blends consecutive tracks together.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Toggle(isOn: Binding(
                    get: { model.lrclibFallback },
                    set: { model.setLrclibFallback($0) }
                )) {
                    Text("LRCLIB lyrics fallback")
                    Text("Fetches synced lyrics from LRCLIB when your server has none.")
                }
            }

            Section {
                Picker("Cellular streaming quality", selection: Binding(
                    get: { model.mobileQuality },
                    set: { model.core.setMobileQuality(quality: $0) }
                )) {
                    ForEach(StreamQuality.entries, id: \.name) { q in
                        Text(q.label).tag(q)
                    }
                }
            } header: {
                Text("Streaming quality")
            } footer: {
                Text("Wi-Fi always streams original quality. Cellular uses this cap when mobile data is active.")
            }

            Section("Track swipe actions") {
                Picker("Swipe left", selection: $swipeLeft) {
                    ForEach(SwipeAction.allCases) { a in Text(a.title).tag(a.rawValue) }
                }
                Picker("Swipe right", selection: $swipeRight) {
                    ForEach(SwipeAction.allCases) { a in Text(a.title).tag(a.rawValue) }
                }
            }

            Section {
                ForEach(TrackVariant.entries, id: \.name) { v in
                    Toggle(v.label, isOn: Binding(
                        get: { skipped.contains(v.name) },
                        set: { on in
                            model.core.setVariantSkipped(variant: v, skipped: on)
                            model.variantsChanged()
                            loadVariants()
                        }
                    ))
                }
                Picker("On album pages", selection: Binding(
                    get: { display },
                    set: { d in
                        model.core.variantDisplay = d
                        model.variantsChanged()
                        loadVariants()
                    }
                )) {
                    ForEach(VariantDisplay.entries, id: \.name) { d in
                        Text(d.label).tag(d)
                    }
                }
            } header: {
                Text("Track versions")
            }
        }
        .onAppear(perform: loadVariants)
    }

    private func loadVariants() {
        skipped = Set(model.core.skippedVariants.map(\.name))
        display = model.core.variantDisplay
    }
}

// MARK: - 3. Downloads & Storage

private struct IOSStorageSettings: View {
    @Environment(AppModel.self) private var model
    @State private var confirmRemoveDownloads = false
    @State private var confirmClearCache = false
    private static let gb: Int64 = 1024 * 1024 * 1024
    private static let cacheSizes: [Int64] = [0, 1, 2, 5, 10, 20].map { $0 * gb }
    @State private var cacheLimitBytes: Int64 = 2 * 1024 * 1024 * 1024

    var body: some View {
        let state = model.downloads
        Form {
            Section("Offline & Downloads") {
                Toggle("Offline mode", isOn: Binding(
                    get: { model.offlineOnly },
                    set: { model.core.setOfflineOnly(on: $0) }
                ))
                Toggle("Download on Wi-Fi only", isOn: Binding(
                    get: { model.downloadsWifiOnly },
                    set: { model.core.setDownloadsWifiOnly(on: $0) }
                ))
                LabeledContent(
                    "Saved downloads",
                    value: state.collections.isEmpty ? "None" : "\(state.collections.count) saved · \(ByteCountFormatter.string(fromByteCount: state.bytes, countStyle: .file))"
                )
                if !state.collections.isEmpty {
                    Button("Remove all downloads", role: .destructive) {
                        confirmRemoveDownloads = true
                    }
                }
            }

            Section("Song cache") {
                Picker("Cache limit", selection: $cacheLimitBytes) {
                    ForEach(Self.cacheSizes, id: \.self) { bytes in
                        Text(bytes == 0 ? "Off" : ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file))
                            .tag(bytes)
                    }
                }
                .onChange(of: cacheLimitBytes) { _, newValue in
                    model.core.setSongCacheLimit(bytes: newValue)
                }
                LabeledContent(
                    "Cached songs",
                    value: state.cached.isEmpty ? "Nothing cached" : "\(state.cached.count) songs · \(ByteCountFormatter.string(fromByteCount: state.cacheBytes, countStyle: .file))"
                )
                if !state.cached.isEmpty {
                    Button("Clear song cache", role: .destructive) {
                        confirmClearCache = true
                    }
                }
            }
        }
        .onAppear {
            if let current = (model.core.songCacheLimit.value as? KotlinLong)?.int64Value {
                cacheLimitBytes = Self.cacheSizes.min(by: { abs($0 - current) < abs($1 - current) }) ?? (2 * Self.gb)
            }
        }
        .confirmationDialog("Remove all downloads?", isPresented: $confirmRemoveDownloads) {
            Button("Remove all", role: .destructive) { model.core.downloads.removeAll() }
        }
        .confirmationDialog("Clear song cache?", isPresented: $confirmClearCache) {
            Button("Clear cache", role: .destructive) { model.core.downloads.clearCache() }
        }
    }
}

// MARK: - 4. Appearance

private struct IOSAppearanceSettings: View {
    @AppStorage(UIKey.visualStyle) private var visualStyle: String?
    @AppStorage(UIKey.sectionStyles) private var sectionStyles: String?
    @AppStorage(UIKey.accent) private var accent: String?
    @AppStorage(UIKey.compactRows) private var compact = false
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true
    @AppStorage(UIKey.waveformSeekBar) private var waveformSeekBar = true
    @AppStorage(UIKey.homeSections) private var homeSections: String?

    var body: some View {
        let appearance = Appearance.shared
        let shown = HomeSection.visible(homeSections)
        let activePreset = appearance.activePreset

        Form {
            Section("Style & presets") {
                Picker("Layout preset", selection: Binding(
                    get: { activePreset?.rawValue ?? "custom" },
                    set: { raw in if let p = LayoutPreset(rawValue: raw) { appearance.apply(preset: p) } }
                )) {
                    ForEach(LayoutPreset.allCases) { p in Text(p.title).tag(p.rawValue) }
                    if activePreset == nil { Text("Custom").tag("custom") }
                }
                Picker("Visual style", selection: Binding(
                    get: { appearance.visualStyle },
                    set: { appearance.setVisualStyle($0) }
                )) {
                    ForEach(VisualStyle.allCases) { s in Text(s.title).tag(s) }
                }
            }

            Section("Accent colour") {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 12) {
                        Button { accent = nil } label: {
                            Circle()
                                .fill(AngularGradient(colors: AccentSwatch.all.map { Color(platformColor: $0.color) }, center: .center))
                                .frame(width: 28, height: 28)
                                .overlay(Circle().stroke(.white, lineWidth: AccentSwatch.named(accent) == nil ? 2.5 : 0))
                        }
                        .buttonStyle(.plain)
                        ForEach(AccentSwatch.all) { swatch in
                            Button { accent = swatch.id } label: {
                                Circle()
                                    .fill(Color(platformColor: swatch.color))
                                    .frame(width: 28, height: 28)
                                    .overlay(Circle().stroke(.white, lineWidth: accent == swatch.id ? 2.5 : 0))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }

            Section("Player & rows") {
                Toggle("Compact track rows", isOn: $compact)
                Toggle("Lyrics preview in player bar", isOn: $lyricsPreview)
                Toggle("Waveform seek bar", isOn: $waveformSeekBar)
            }

            Section("Section styles") {
                Picker("Featured banner", selection: Binding(
                    get: { appearance.featuredStyle },
                    set: { appearance.setFeaturedStyle($0) }
                )) {
                    ForEach(FeaturedStyle.allCases) { s in Text(s.title).tag(s) }
                }
                ForEach(HomeSection.shelfSections) { section in
                    Picker(section.title, selection: Binding(
                        get: { appearance.shelfStyle(for: section) },
                        set: { appearance.setShelfStyle($0, for: section) }
                    )) {
                        ForEach(ShelfStyle.allCases) { s in Text(s.title).tag(s) }
                    }
                }
            }

            Section("Home sections") {
                ForEach(HomeSection.allCases) { section in
                    Toggle(section.title, isOn: Binding(
                        get: { shown.contains(section) },
                        set: { on in
                            var next = shown
                            if on {
                                if !next.contains(section) { next.append(section) }
                            } else {
                                next.removeAll { $0 == section }
                            }
                            homeSections = HomeSection.store(next)
                        }
                    ))
                }
            }
        }
    }
}

// MARK: - 5. Home & Speakers

private struct IOSNetworkSettings: View {
    @Environment(AppModel.self) private var model
    @State private var localServer = ""
    @State private var wifiInput = ""
    @State private var haUrl = ""
    @State private var haToken = ""

    var body: some View {
        Form {
            Section {
                if let currentWifi = model.wifiName, !currentWifi.isEmpty {
                    LabeledContent("Current Wi-Fi", value: currentWifi)
                } else {
                    Button {
                        model.wifiProvider?.requestAccess()
                        model.readWifi()
                    } label: {
                        Label("Allow Wi-Fi Name Access", systemImage: "location")
                    }
                }
                TextField("Home Wi-Fi names (comma-separated)", text: $wifiInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button("Save Home Wi-Fi") {
                    let list = wifiInput.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
                    model.saveHomeWifi(list)
                }
                TextField("Local server URL", text: $localServer)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                Button("Save Local Server") {
                    model.core.saveLocalServer(url: localServer.trimmingCharacters(in: .whitespacesAndNewlines))
                    model.showToast("Saved local server")
                }
            } header: {
                Text("Home Wi-Fi & Local Server")
            }

            Section {
                if model.allSpeakers.isEmpty {
                    Text(model.castSearching ? "Searching for speakers…" : "No speakers discovered yet.")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(model.allSpeakers, id: \.id) { speaker in
                        let hidden = model.hiddenSpeakers.contains(speaker.id)
                        Toggle(speaker.name, isOn: Binding(
                            get: { !hidden },
                            set: { visible in model.core.cast.setHidden(target: speaker, hidden: !visible) }
                        ))
                    }
                }
                Button("Scan for Speakers") { model.findSpeakers() }
            } header: {
                Text("Speakers")
            }

            Section("Home Assistant") {
                TextField("Home Assistant URL", text: $haUrl)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                SecureField("Long-lived access token", text: $haToken)
                Button("Save Home Assistant") {
                    model.core.cast.saveHomeAssistant(url: haUrl.trimmingCharacters(in: .whitespacesAndNewlines), token: haToken)
                    model.connectionsChanged()
                    model.showToast("Saved Home Assistant")
                }
            }

            Section("Casting behaviour") {
                Picker("When leaving home", selection: Binding(
                    get: { model.connections { $0.cast.leavingHome } },
                    set: {
                        model.core.cast.leavingHome = $0
                        model.connectionsChanged()
                    }
                )) {
                    Text("Pause on this device").tag(LeavingHome.pauseHere)
                    Text("Keep playing on speaker").tag(LeavingHome.keepPlaying)
                }
                Toggle("Remember speaker volume", isOn: Binding(
                    get: { model.connections { $0.cast.rememberVolume } },
                    set: {
                        model.core.cast.rememberVolume = $0
                        model.connectionsChanged()
                    }
                ))
            }
        }
        .onAppear {
            localServer = model.localServer
            wifiInput = model.homeWifi.joined(separator: ", ")
            let ha = model.core.cast.homeAssistant
            haUrl = ha.url
            haToken = ha.token
        }
    }
}

// MARK: - 6. Services

private struct IOSServicesSettings: View {
    @Environment(AppModel.self) private var model
    @State private var aurralUrl = ""
    @State private var aurralKey = ""
    @State private var aurralLocalUrl = ""
    @State private var soulSyncUrl = ""
    @State private var soulSyncKey = ""
    @State private var soulSyncLocalUrl = ""
    @State private var spotifyId = ""
    @State private var spotifySecret = ""
    @State private var youtubeKey = ""

    var body: some View {
        @Bindable var model = model
        let hasAurral = model.connections { $0.aurralSettings.configured }
        let hasSoulSync = model.connections { $0.soulSyncSettings.configured }
        Form {
            Section("Aurral") {
                TextField("Aurral URL", text: $aurralUrl)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                SecureField("API key", text: $aurralKey)
                TextField("Local address (optional)", text: $aurralLocalUrl)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                Button("Save Aurral") {
                    model.core.saveAurral(url: aurralUrl.trimmingCharacters(in: .whitespacesAndNewlines), apiKey: aurralKey)
                    model.core.saveAurralLocal(url: aurralLocalUrl.trimmingCharacters(in: .whitespacesAndNewlines))
                    model.connectionsChanged()
                    model.showToast("Saved Aurral")
                }
            }

            Section("SoulSync") {
                TextField("SoulSync URL", text: $soulSyncUrl)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                SecureField("API key", text: $soulSyncKey)
                TextField("Local address (optional)", text: $soulSyncLocalUrl)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                Button("Save SoulSync") {
                    model.core.saveSoulSync(url: soulSyncUrl.trimmingCharacters(in: .whitespacesAndNewlines), apiKey: soulSyncKey)
                    model.core.saveSoulSyncLocal(url: soulSyncLocalUrl.trimmingCharacters(in: .whitespacesAndNewlines))
                    model.connectionsChanged()
                    model.showToast("Saved SoulSync")
                }
            }

            Section("Discovery") {
                if hasAurral && hasSoulSync {
                    Picker("Active backend", selection: Binding(
                        get: { model.soulSync?.backend ?? model.connections { $0.preferredAcquireBackend } },
                        set: {
                            model.core.saveAcquireBackend(backend: $0)
                            model.connectionsChanged()
                        }
                    )) {
                        Text("Aurral").tag(AcquireBackend.aurral)
                        Text("SoulSync").tag(AcquireBackend.soulsync)
                    }
                }
                Toggle("Show missing music in library", isOn: $model.showMissing)
            }

            Section("Share links — Spotify") {
                TextField("Spotify Client ID", text: $spotifyId)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                SecureField("Spotify Client Secret", text: $spotifySecret)
                Button("Save Spotify") {
                    model.core.saveSpotify(clientId: spotifyId, clientSecret: spotifySecret)
                    model.connectionsChanged()
                    model.showToast("Saved Spotify credentials")
                }
            }

            Section("Share links — YouTube") {
                SecureField("YouTube API Key", text: $youtubeKey)
                Button("Save YouTube") {
                    model.core.saveYouTube(apiKey: youtubeKey)
                    model.connectionsChanged()
                    model.showToast("Saved YouTube key")
                }
            }
        }
        .onAppear {
            let au = model.core.aurralSettings
            aurralUrl = au.url
            aurralKey = au.apiKey
            aurralLocalUrl = au.localUrl
            let ss = model.core.soulSyncSettings
            soulSyncUrl = ss.url
            soulSyncKey = ss.apiKey
            soulSyncLocalUrl = ss.localUrl
            spotifyId = model.core.spotifyClientId
            spotifySecret = model.core.spotifyClientSecret
            youtubeKey = model.core.youTubeApiKey
        }
    }
}

// MARK: - 7. Devices

private struct IOSDevicesSettings: View {
    @Environment(AppModel.self) private var model
    @State private var deviceName = ""
    @State private var joinCode = ""
    @State private var joining = false
    @State private var joinError: String?
    @State private var showScanner = false

    private func join(with raw: String) {
        joining = true
        joinError = nil
        Task {
            do {
                try await model.setUpFromDevice(code: raw.trimmingCharacters(in: .whitespacesAndNewlines))
                joinCode = ""
                model.showToast("Synced settings")
            } catch {
                joinError = error.localizedDescription
            }
            joining = false
        }
    }

    var body: some View {
        let syncState = model.sync
        Form {
            Section("This device") {
                TextField("Device name", text: $deviceName)
                Button("Save Device Name") {
                    model.saveDeviceName(deviceName.trimmingCharacters(in: .whitespacesAndNewlines))
                    model.showToast("Saved device name")
                }
            }

            Section("Groove Connect") {
                LabeledContent("Status", value: model.hubConnected ? "Connected" : model.hubEnabled ? "Connecting…" : "Local Continuity")
                LabeledContent("Online devices", value: "\(model.devices.count)")
            }

            Section("Settings sync") {
                if let code = syncState?.code {
                    let payload = syncState?.qrPayload ?? PairingQr(code: code, host: nil, port: nil).encode()
                    VStack(spacing: 12) {
                        PairingQRCodeView(payload: payload, size: 184)
                        Text(String(code.prefix(3)) + " " + String(code.dropFirst(3)))
                            .font(.system(size: 32, weight: .bold).monospacedDigit())
                            .textSelection(.enabled)
                        PairingCodeCountdown(expiresMs: syncState?.codeExpiresMs ?? 0)
                        Text("Scan this QR code or enter the 6-digit code on another Groove device on the same Wi-Fi network.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)

                    Button("Stop pairing") { model.core.sync.stopPairing() }
                } else {
                    Button {
                        model.core.sync.startPairing()
                    } label: {
                        Label("Show pairing code", systemImage: "qrcode")
                    }
                }

                if let message = syncState?.message {
                    Text(message)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                if syncState?.paired == true {
                    Button("Sync now") { model.core.sync.syncNow() }
                    Button("Stop syncing", role: .destructive) { model.core.sync.leave() }
                } else {
                    Button {
                        showScanner = true
                    } label: {
                        Label("Scan QR Code", systemImage: "qrcode.viewfinder")
                    }
                    .disabled(joining)

                    HStack {
                        TextField("Enter 6-digit code", text: $joinCode)
                            .keyboardType(.numberPad)
                        Button("Join") {
                            join(with: joinCode)
                        }
                        .disabled(joining || joinCode.filter(\.isNumber).count < 6)
                    }
                    if let joinError {
                        Text(joinError).font(.caption).foregroundStyle(.red)
                    }
                }
            }
        }
        .sheet(isPresented: $showScanner) {
            QRScannerSheet { scanned in
                join(with: scanned)
            }
        }
        .onAppear {
            deviceName = model.hub.deviceName
        }
    }
}

private struct IOSUpdateSettingsRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        switch model.updateState {
        case is UpdateState.Checking:
            LabeledContent("Updates") {
                HStack(spacing: 8) {
                    ProgressView()
                    Text("Checking…").foregroundStyle(.secondary)
                }
            }
        case is UpdateState.UpToDate:
            Button { model.checkForUpdates(manual: true) } label: {
                LabeledContent("Check for updates", value: "Up to date")
            }
        case let avail as UpdateState.Available:
            if let url = URL(string: avail.update.htmlUrl) {
                Link(destination: url) {
                    LabeledContent("Update available", value: "v\(avail.update.version)")
                }
            }
        case let failed as UpdateState.Failed:
            Button { model.checkForUpdates(manual: true) } label: {
                LabeledContent("Check for updates", value: failed.message)
            }
        default:
            Button("Check for updates") {
                model.checkForUpdates(manual: true)
            }
        }
    }
}
