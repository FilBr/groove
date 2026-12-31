import AppKit
import GrooveKit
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

            MusicSourcesSection()

            Section {
                LabeledContent("Version", value: "\(version) (\(build))")
                MacUpdateSettingsRow()
                Toggle(isOn: Binding(
                    get: { model.includePreReleases },
                    set: { model.setIncludePreReleases($0) }
                )) {
                    Text("Include pre-releases")
                    Text("Notify about beta and release-candidate builds.")
                }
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

private struct MusicSourcesSection: View {
    @Environment(AppModel.self) private var model
    @State private var adding = false
    @State private var editing: ServerConfig?

    private var anySyncing: Bool {
        model.syncStatus.values.contains { $0 is SyncStatusSyncing }
    }

    var body: some View {
        Section {
            ForEach(model.servers, id: \.id) { server in
                ServerSourceRow(
                    server: server,
                    status: model.syncStatus[server.id],
                    onEdit: { editing = server }
                )
            }
            HStack(spacing: 10) {
                Button { adding = true } label: {
                    Label("Add server…", systemImage: "plus")
                }
                if model.servers.count > 1 {
                    Spacer(minLength: 8)
                    Button {
                        Task { try? await model.core.syncLibraries(serverId: nil) }
                    } label: {
                        Label(anySyncing ? "Syncing…" : "Sync all", systemImage: "arrow.triangle.2.circlepath")
                    }
                    .disabled(model.offline || anySyncing)
                }
            }
        } header: {
            FormSectionHeader(
                title: "Music sources",
                actionTitle: model.servers.count > 1 ? "Sync all" : nil,
                systemImage: model.servers.count > 1 ? "arrow.triangle.2.circlepath" : nil,
                busy: anySyncing,
                action: model.servers.count > 1 && !model.offline ? {
                    Task { try? await model.core.syncLibraries(serverId: nil) }
                } : nil
            )
        } footer: {
            Footer("Connect OpenSubsonic, Jellyfin, Emby, Plex, Lyrion (LMS), WebDAV, or local folders to browse and search them together in one library.")
        }
        .sheet(isPresented: $adding) { ServerEditorSheet(existing: nil) }
        .sheet(item: Binding(
            get: { editing.map(IdentifiableServer.init) },
            set: { editing = $0?.server }
        )) { wrapped in
            ServerEditorSheet(existing: wrapped.server)
        }
    }
}

private struct IdentifiableServer: Identifiable {
    let server: ServerConfig
    var id: String { server.id }
}

private struct ServerSourceRow: View {
    @Environment(AppModel.self) private var model
    let server: ServerConfig
    let status: (any SyncStatus)?
    let onEdit: () -> Void
    @State private var confirmRemove = false

    private var isSyncing: Bool { status is SyncStatusSyncing }

    private var connectionStatus: ConnectionStatus {
        switch status {
        case is SyncStatusSyncing:
            return .checking
        case is SyncStatusSynced:
            return .connected("Synced")
        case let f as SyncStatusFailed:
            return .failed(f.message)
        default:
            return .notSetUp
        }
    }

    private var statusText: String {
        switch status {
        case let s as SyncStatusSyncing:
            return s.total > 0 ? "Syncing \(s.fetched)/\(s.total)…" : "Syncing…"
        case is SyncStatusSynced:
            return "Synced"
        case let f as SyncStatusFailed:
            return f.message
        default:
            return server.enabled ? "Ready" : "Disabled"
        }
    }

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: server.type == .local ? "folder" : "server.rack")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 22, height: 22)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(server.name).lineLimit(1)
                    Text(model.core.providerLabel(type: server.type))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1)
                        .background(Capsule().fill(.white.opacity(0.08)))
                }
                Text(server.type == .local ? server.url : serverHost(server.url))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                StatusLine(status: connectionStatus, notSetUpText: statusText)
            }
            Spacer(minLength: 8)
            IconButton(
                title: "Sync \(server.name)",
                systemImage: "arrow.triangle.2.circlepath",
                enabled: server.enabled && (!model.offline || server.type == .local) && !isSyncing
            ) {
                Task { try? await model.core.syncLibraries(serverId: server.id) }
            }
            IconButton(title: "Edit \(server.name)", systemImage: "pencil", action: onEdit)
            if server.id != ServerManager.companion.PRIMARY_SERVER_ID {
                IconButton(title: "Remove \(server.name)", systemImage: "trash", role: .destructive) {
                    confirmRemove = true
                }
            }
            Toggle("", isOn: Binding(
                get: { server.enabled },
                set: { model.core.setServerEnabled(id: server.id, enabled: $0) }
            ))
            .labelsHidden()
            .controlSize(.small)
        }
        .confirmationDialog("Remove \(server.name)?", isPresented: $confirmRemove) {
            Button("Remove", role: .destructive) {
                model.core.removeServer(id: server.id)
                model.showToast("Removed \(server.name)")
            }
        } message: {
            Text("Its synced library index will be removed from this Mac.")
        }
    }
}

private struct ServerEditorSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let existing: ServerConfig?

    @State private var providerType: ProviderType = .opensubsonic
    @State private var useApiKey = false
    @State private var plexManual = false
    @State private var plexPin: PlexPin?
    @State private var plexResources: [PlexResource] = []
    @State private var plexPollTask: Task<Void, Never>?
    @State private var name = ""
    @State private var url = ""
    @State private var localUrl = ""
    @State private var username = ""
    @State private var secret = ""
    @State private var apiKey = ""
    @State private var headers = ""
    @State private var busy = false
    @State private var error: String?

    private static let supportedTypes: [ProviderType] = [.opensubsonic, .jellyfin, .emby, .plex, .lms, .webdav, .local]

    private var isOpenSubsonic: Bool { providerType == .opensubsonic }
    private var isJellyfinFamily: Bool { providerType == .jellyfin || providerType == .emby }
    private var isPlex: Bool { providerType == .plex }
    private var isLocal: Bool { providerType == .local }
    private var showPlexPinFlow: Bool { isPlex && !plexManual && existing == nil }

    private var subtitle: String {
        switch providerType {
        case .jellyfin: "Jellyfin media server"
        case .emby: "Emby media server"
        case .plex: "Plex Media Server"
        case .lms: "Lyrion Music Server (LMS)"
        case .webdav: "WebDAV folder"
        case .local: "Local audio folder on this Mac"
        default: "OpenSubsonic / Navidrome server"
        }
    }

    private var namePrompt: String {
        switch providerType {
        case .jellyfin: "Home Jellyfin"
        case .emby: "Home Emby"
        case .plex: "Home Plex"
        case .lms: "Home Lyrion"
        case .webdav: "Nextcloud Music"
        case .local: "Local Music"
        default: "Home Navidrome"
        }
    }

    private var urlLabel: String {
        switch providerType {
        case .local: "Folder path"
        case .webdav: "WebDAV URL"
        default: "Server URL"
        }
    }

    private var urlPrompt: String {
        switch providerType {
        case .plex: "https://plex.example.com:32400"
        case .lms: "http://192.168.1.10:9000"
        case .webdav: "https://cloud.example.com/dav/Music"
        case .local: "/Users/you/Music"
        default: "https://music.example.com"
        }
    }

    private var canSave: Bool {
        guard !busy, !url.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        if existing != nil { return true }
        if isLocal || providerType == .lms || providerType == .webdav { return true }
        if isJellyfinFamily || isOpenSubsonic {
            return useApiKey
                ? !apiKey.trimmingCharacters(in: .whitespaces).isEmpty
                : !username.trimmingCharacters(in: .whitespaces).isEmpty && !secret.isEmpty
        }
        return !secret.isEmpty
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(existing == nil ? "Add source" : "Edit source").font(.headline)
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }

            if existing == nil {
                Picker("Source type", selection: $providerType) {
                    ForEach(Self.supportedTypes, id: \.self) { type in
                        Text(model.core.providerLabel(type: type)).tag(type)
                    }
                }
                .pickerStyle(.menu)
                .disabled(busy)
                .onChange(of: providerType) { _, _ in
                    cancelPlexSignIn()
                    error = nil
                }
            }

            if isPlex && existing == nil {
                Picker("Sign-in method", selection: $plexManual) {
                    Text("Plex Sign-in").tag(false)
                    Text("Manual token").tag(true)
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .onChange(of: plexManual) { _, manual in
                    if manual { cancelPlexSignIn() }
                    error = nil
                }
            }

            if showPlexPinFlow {
                plexPinBody
            } else {
                manualFieldsBody
            }

            if busy {
                StatusLine(status: .checking)
            } else if let error {
                StatusLine(status: .failed(error))
            }

            HStack {
                Spacer()
                Button("Cancel") {
                    cancelPlexSignIn()
                    dismiss()
                }
                .keyboardShortcut(.cancelAction)
                .disabled(busy)
                if !showPlexPinFlow {
                    Button(existing == nil ? "Add source" : "Save") { save() }
                        .keyboardShortcut(.defaultAction)
                        .buttonStyle(.borderedProminent)
                        .disabled(!canSave)
                }
            }
        }
        .padding(20)
        .frame(width: 460)
        .onAppear {
            guard let existing else { return }
            providerType = existing.type
            plexManual = true
            name = existing.name
            url = existing.url
            localUrl = existing.localUrl
            username = existing.username
            headers = model.core.formatHeaders(headers: existing.headers)
        }
        .onDisappear { cancelPlexSignIn() }
    }

    @ViewBuilder
    private var plexPinBody: some View {
        if !plexResources.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("Choose a Plex server to connect:")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                ForEach(plexResources, id: \.clientIdentifier) { resource in
                    let urls = model.core.plexUrls(connections: resource.connections)
                    let remoteUrl = (urls.first as String?) ?? ""
                    let localCandidate = (urls.second as String?) ?? ""
                    Button {
                        connectPlexResource(resource, remoteUrl: remoteUrl, localUrl: localCandidate)
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "server.rack")
                                .foregroundStyle(.secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(resource.name).lineLimit(1)
                                Text(plexResourceSubtitle(remote: remoteUrl, local: localCandidate))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                        }
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 8).fill(.white.opacity(0.06)))
                        .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(.white.opacity(0.12)))
                    }
                    .buttonStyle(.plain)
                    .disabled(busy || remoteUrl.isEmpty)
                }
            }
        } else if let activePin = plexPin {
            VStack(alignment: .leading, spacing: 10) {
                Text("Authorize Groove in your browser using code \(activePin.code).")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                StatusLine(status: .checking, notSetUpText: "Waiting for Plex authorization…")
                HStack(spacing: 10) {
                    Button("Open plex.tv") {
                        if let link = URL(string: activePin.authUrl) { NSWorkspace.shared.open(link) }
                    }
                    .disabled(busy)
                    Button("Cancel sign-in") { cancelPlexSignIn() }
                        .disabled(busy)
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                Text("Sign in with plex.tv to discover your Plex Media Servers and LAN addresses automatically.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Button("Sign in with Plex") { startPlexSignIn() }
                    .buttonStyle(.borderedProminent)
                    .disabled(busy)
            }
        }
    }

    private var manualFieldsBody: some View {
        VStack(alignment: .leading, spacing: 10) {
            sheetField("Name (optional)", text: $name, prompt: namePrompt)
            if isLocal {
                VStack(alignment: .leading, spacing: 4) {
                    Text(urlLabel).font(.caption).foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        TextField(urlPrompt, text: $url)
                            .textFieldStyle(.roundedBorder)
                        Button("Choose…") { pickFolder() }
                    }
                }
            } else {
                sheetField(urlLabel, text: $url, prompt: urlPrompt)
                sheetField(
                    "Local URL (optional)",
                    text: $localUrl,
                    prompt: isJellyfinFamily ? "http://192.168.1.10:8096" : (isPlex ? "http://192.168.1.10:32400" : (providerType == .lms ? "http://192.168.1.10:9000" : "http://192.168.1.10:4533"))
                )
                if isJellyfinFamily || isOpenSubsonic {
                    Picker("Authentication", selection: $useApiKey) {
                        Text("Password").tag(false)
                        Text("API key").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .disabled(busy)
                    .onChange(of: useApiKey) { _, _ in error = nil }
                    if useApiKey {
                        sheetField(
                            "API key",
                            text: $apiKey,
                            prompt: existing != nil ? "Leave blank to keep current" : (isOpenSubsonic ? "Navidrome API key (\(Credentials.companion.API_KEY_PREFIX)…)" : "Server API key"),
                            secure: true
                        )
                        if isJellyfinFamily {
                            sheetField("Username (optional)", text: $username, prompt: "Matches a specific user if multiple exist")
                        }
                    } else {
                        sheetField("Username", text: $username, prompt: "Account username")
                        sheetField("Password", text: $secret, prompt: existing != nil ? "Leave blank to keep current" : "Account password", secure: true)
                    }
                } else {
                    if !isPlex {
                        sheetField(
                            "Username (optional)",
                            text: $username,
                            prompt: providerType == .webdav ? "Basic auth user (blank for bearer token)" : "Optional"
                        )
                    }
                    let secretLabel: String = switch providerType {
                    case .plex: "X-Plex-Token"
                    case .webdav: "Password or bearer token (optional)"
                    default: "Password (optional)"
                    }
                    let secretPrompt: String = if existing != nil {
                        "Leave blank to keep current"
                    } else if isPlex {
                        "Plex authentication token"
                    } else {
                        "Optional"
                    }
                    sheetField(secretLabel, text: $secret, prompt: secretPrompt, secure: true)
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("Custom headers (optional)").font(.caption).foregroundStyle(.secondary)
                    TextEditor(text: $headers)
                        .font(.system(size: 12, design: .monospaced))
                        .frame(height: 54)
                        .scrollContentBackground(.hidden)
                        .padding(6)
                        .background(RoundedRectangle(cornerRadius: 6).fill(.white.opacity(0.06)))
                        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(.white.opacity(0.14)))
                }
            }
        }
    }

    private func plexResourceSubtitle(remote: String, local: String) -> String {
        var parts: [String] = []
        if !remote.isEmpty { parts.append(serverHost(remote)) }
        if !local.isEmpty { parts.append("LAN: \(serverHost(local))") }
        return parts.isEmpty ? "No reachable URLs reported" : parts.joined(separator: " · ")
    }

    private func cancelPlexSignIn() {
        plexPollTask?.cancel()
        plexPollTask = nil
        plexPin = nil
    }

    private func startPlexSignIn() {
        busy = true
        error = nil
        Task {
            do {
                let pin = try await model.core.startPlexPin()
                plexPin = pin
                if let link = URL(string: pin.authUrl) { NSWorkspace.shared.open(link) }
                plexPollTask?.cancel()
                plexPollTask = Task {
                    for _ in 0..<150 {
                        try? await Task.sleep(for: .seconds(2))
                        if Task.isCancelled { return }
                        do {
                            if let token = try await model.core.pollPlexPin(pin: pin) {
                                busy = true
                                let found = try await model.core.plexResources(token: token)
                                plexPin = nil
                                if found.isEmpty {
                                    error = "No Plex Media Servers found on this account."
                                } else {
                                    plexResources = found
                                }
                                busy = false
                                return
                            }
                        } catch {
                            if !Task.isCancelled {
                                self.error = error.localizedDescription
                                plexPin = nil
                                busy = false
                            }
                            return
                        }
                    }
                    plexPin = nil
                    error = "Plex sign-in timed out. Try again."
                }
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }

    private func connectPlexResource(_ resource: PlexResource, remoteUrl: String, localUrl: String) {
        busy = true
        error = nil
        Task {
            do {
                let saved = try await model.core.connectPlexServer(
                    name: resource.name,
                    url: remoteUrl,
                    localUrl: localUrl,
                    token: resource.accessToken,
                    clientId: model.core.deviceId
                )
                Task { try? await model.core.syncLibraries(serverId: saved.id) }
                model.showToast("Added \(saved.name)")
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }

    private func pickFolder() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        if !url.isEmpty { panel.directoryURL = URL(fileURLWithPath: url) }
        if panel.runModal() == .OK, let selected = panel.url {
            url = selected.path
        }
    }

    private func sheetField(_ label: String, text: Binding<String>, prompt: String, secure: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.caption).foregroundStyle(.secondary)
            Group {
                if secure {
                    SecureField(prompt, text: text)
                } else {
                    TextField(prompt, text: text)
                }
            }
            .textFieldStyle(.roundedBorder)
        }
    }

    private func save() {
        busy = true
        error = nil
        let isLocal = providerType == .local
        let fullUrl = model.core.normalizeServerUrl(type: providerType, rawUrl: url)
        let rawLocal = localUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let fullLocal = (isLocal || rawLocal.isEmpty)
            ? ""
            : (rawLocal.contains("://") ? rawLocal : "http://\(rawLocal)").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let user = isLocal ? "" : username.trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = isLocal ? "" : secret
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let displayName = trimmedName.isEmpty
            ? model.core.serverDisplayName(url: fullUrl, type: providerType)
            : trimmedName
        let parsedHeaders = isLocal ? [:] : model.core.parseHeaders(raw: headers)
        let selectedType = existing?.type ?? providerType
        let jellyfinFamily = selectedType == .jellyfin || selectedType == .emby

        Task {
            do {
                let savedConfig: ServerConfig
                if isPlex && existing == nil && parsedHeaders.isEmpty {
                    savedConfig = try await model.core.connectPlexServer(
                        name: displayName,
                        url: fullUrl,
                        localUrl: fullLocal,
                        token: pass,
                        clientId: model.core.deviceId
                    )
                } else if jellyfinFamily {
                    let keepingAuth = existing != nil && (useApiKey ? key.isEmpty : pass.isEmpty)
                    if keepingAuth, let existing {
                        let config = ServerConfig(
                            id: existing.id,
                            name: displayName,
                            type: existing.type,
                            url: fullUrl,
                            localUrl: fullLocal,
                            enabled: existing.enabled,
                            username: user,
                            headers: parsedHeaders
                        )
                        let currentAuth = model.core.serverManager.auth(id: existing.id)
                        _ = try await model.core.testServer(config: config, auth: currentAuth)
                        model.core.updateServer(config: config, auth: nil)
                        savedConfig = config
                    } else {
                        let result = try await model.core.authenticateJellyfin(
                            type: selectedType,
                            serverUrl: fullUrl,
                            username: user,
                            password: useApiKey ? "" : pass,
                            apiKey: useApiKey ? key : "",
                            headers: parsedHeaders
                        )
                        guard let base = result.first, let auth = result.second else {
                            throw NSError(domain: "Groove", code: 1, userInfo: [NSLocalizedDescriptionKey: "Authentication failed"])
                        }
                        let config = ServerConfig(
                            id: existing?.id ?? base.id,
                            name: displayName,
                            type: base.type,
                            url: base.url,
                            localUrl: fullLocal,
                            enabled: existing?.enabled ?? true,
                            username: base.username,
                            headers: parsedHeaders
                        )
                        if existing == nil {
                            model.core.addServer(config: config, auth: auth)
                        } else {
                            model.core.updateServer(config: config, auth: auth)
                        }
                        savedConfig = config
                    }
                } else {
                    let serverId = existing?.id ?? UUID().uuidString.lowercased()
                    let effectiveUser = (selectedType == .opensubsonic && useApiKey) ? "" : user
                    let effectiveSecret = (selectedType == .opensubsonic && useApiKey) ? key : pass
                    let config = ServerConfig(
                        id: serverId,
                        name: displayName,
                        type: selectedType,
                        url: fullUrl,
                        localUrl: fullLocal,
                        enabled: existing?.enabled ?? true,
                        username: effectiveUser,
                        headers: parsedHeaders
                    )
                    let auth: any ServerAuth
                    if !isLocal, effectiveSecret.isEmpty, let existing {
                        auth = model.core.serverManager.auth(id: existing.id)
                    } else if isPlex {
                        let prevClient = (existing.flatMap { model.core.serverManager.auth(id: $0.id) as? ServerAuthAccessToken })?.clientId
                        let clientId = (prevClient?.isEmpty == false ? prevClient! : model.core.deviceId)
                        auth = model.core.plexAuth(token: effectiveSecret, clientId: clientId)
                    } else {
                        auth = model.core.serverAuth(type: selectedType, url: fullUrl, username: effectiveUser, secret: effectiveSecret)
                    }
                    _ = try await model.core.testServer(config: config, auth: auth)
                    if existing == nil {
                        model.core.addServer(config: config, auth: auth)
                    } else {
                        model.core.updateServer(config: config, auth: (!isLocal && effectiveSecret.isEmpty) ? nil : auth)
                    }
                    savedConfig = config
                }
                Task { try? await model.core.syncLibraries(serverId: savedConfig.id) }
                model.showToast(existing == nil ? "Added \(savedConfig.name)" : "Updated \(savedConfig.name)")
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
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
                    Text("Starts song radio").tag(String?.some("radio"))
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
                if !model.macAudioOutputDevices.isEmpty {
                    Picker("Audio output", selection: Binding(
                        get: { model.macActiveAudioOutputUID ?? model.macAudioOutputDevices.first?.id ?? "" },
                        set: { model.selectAudioOutput(uid: $0) }
                    )) {
                        ForEach(model.macAudioOutputDevices) { dev in
                            Text(dev.name).tag(dev.id)
                        }
                    }
                    .onAppear { model.refreshAudioOutputs() }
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
            ResetSettingsSection(changed: doubleClick != nil || model.autoplay || !model.scrobbling || model.crossfadeSeconds != 0 || !model.lrclibFallback || !skipped.isEmpty || display != .show) {
                doubleClick = nil
                model.autoplay = false
                model.core.setScrobbling(on: true)
                model.core.setCrossfadeSeconds(seconds: 0)
                model.setLrclibFallback(true)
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
                Footer("Drag a row to reorder Home sections, or pick a style per section here or directly on Home. Made for You and New Releases require Aurral or SoulSync.")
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
            ResetSettingsSection(changed: visualStyle != nil || sectionStyles != nil || accent != nil || compact || !lyricsPreview || homeSections != nil) {
                appearance.apply(preset: .editorial)
                accent = nil
                UserDefaults.standard.removeObject(forKey: UIKey.compactRows)
                UserDefaults.standard.removeObject(forKey: UIKey.lyricsPreview)
                homeSections = nil
            }
        }
        .formStyle(.grouped)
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
        let hasAurral = model.connections { $0.aurralSettings.configured }
        let hasSoulSync = model.connections { $0.soulSyncSettings.configured }
        let discoverConfigured = hasAurral || hasSoulSync
        Form {
            Section {
                AurralRow()
                SoulSyncRow()
                if hasAurral && hasSoulSync {
                    Picker("Discovery service", selection: Binding(
                        get: { model.soulSync?.backend ?? model.connections { $0.preferredAcquireBackend } },
                        set: {
                            model.core.saveAcquireBackend(backend: $0)
                            model.connectionsChanged()
                        }
                    )) {
                        ForEach(AcquireBackend.entries, id: \.name) { backend in
                            Text(backend.displayName).tag(backend)
                        }
                    }
                }
                if discoverConfigured {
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
