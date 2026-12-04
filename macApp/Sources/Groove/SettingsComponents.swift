import GrooveCore
import SwiftUI

/// The one status a connection shows, as a dot and a line of text.
enum ConnectionStatus: Equatable {
    case notSetUp
    case checking
    case connected(String)
    case failed(String)
}

struct StatusLine: View {
    let status: ConnectionStatus

    var body: some View {
        HStack(spacing: 6) {
            if status == .checking {
                ProgressView().controlSize(.mini)
            } else {
                Circle().fill(color).frame(width: 8, height: 8)
            }
            Text(text)
                .font(.callout)
                .foregroundStyle(isFailed ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
                .lineLimit(2)
        }
    }

    private var isFailed: Bool { if case .failed = status { true } else { false } }

    private var color: Color {
        switch status {
        case .connected: .green
        case .failed: .red
        default: .secondary.opacity(0.6)
        }
    }

    private var text: String {
        switch status {
        case .notSetUp: "Not set up"
        case .checking: "Checking…"
        case .connected(let detail): detail.isEmpty ? "Connected" : "Connected · \(detail)"
        case .failed(let message): message
        }
    }
}

/// One service's connection: fields, a status line, then Connect (saves only after a passing test) and Remove….
struct ConnectionView: View {
    struct Field {
        let label: String
        let prompt: String
        var secure = false
    }

    let name: String
    let fields: [Field]
    /// The saved values, in the order of `fields`.
    let saved: [String]
    let configured: Bool
    /// Shown after "Connected" while the saved connection is untouched, e.g. "in use now".
    var savedDetail = ""
    var action = "Connect"
    var help: KeyHelp?
    /// Returns a detail line on success; throws the reason on failure.
    let test: ([String]) async throws -> String
    let save: ([String]) -> Void
    let remove: () -> Void

    @Environment(AppModel.self) private var model
    @State private var values: [String] = []
    @State private var phase: ConnectionStatus?
    @State private var confirmRemove = false

    var body: some View {
        Group {
            // Fixed slots instead of ForEach: Form rows mix up ForEach rows of sibling connections.
            if fields.count > 0 { field(0) }
            if fields.count > 1 { field(1) }
            HStack(spacing: 8) {
                StatusLine(status: status)
                Spacer()
                if let help { InfoButton(help: help) }
                if configured {
                    Button("Remove…") { confirmRemove = true }
                }
                Button(action, action: connect).disabled(!canConnect)
            }
            .onAppear { if values.count != fields.count { values = saved + Array(repeating: "", count: max(0, fields.count - saved.count)) } }
            .confirmationDialog("Remove \(name)?", isPresented: $confirmRemove) {
                Button("Remove", role: .destructive) {
                    remove()
                    values = Array(repeating: "", count: fields.count)
                    phase = nil
                    model.connectionsChanged()
                }
            } message: {
                Text("You can connect it again at any time.")
            }
        }
    }

    private func field(_ i: Int) -> some View {
        SettingsField(fields[i].label, text: binding(i), prompt: fields[i].prompt, secure: fields[i].secure)
    }

    private var status: ConnectionStatus { phase ?? (configured ? .connected(savedDetail) : .notSetUp) }

    private var trimmed: [String] { values.map { $0.trimmingCharacters(in: .whitespaces) } }

    private var canConnect: Bool {
        guard values.count == fields.count, phase != .checking, !trimmed.contains(where: \.isEmpty) else { return false }
        if case .failed = phase { return true }
        return !configured || trimmed != saved
    }

    private func binding(_ i: Int) -> Binding<String> {
        Binding(
            get: { values.indices.contains(i) ? values[i] : "" },
            set: { v in
                guard values.indices.contains(i) else { return }
                values[i] = v
                if case .failed = phase { phase = nil }
            }
        )
    }

    private func connect() {
        let entered = trimmed
        phase = .checking
        Task {
            do {
                let detail = try await test(entered)
                save(entered)
                phase = .connected(detail)
                model.connectionsChanged()
            } catch {
                phase = .failed(error.localizedDescription)
            }
        }
    }
}

/** Labelled settings field with its placeholder drawn trailing, where typed text goes (the system one sits leading while focused). */
struct SettingsField: View {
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

/// Group footer: one or two short sentences of help below the group.
struct Footer: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text).font(.footnote).foregroundStyle(.secondary)
    }
}

/// The one Reset to defaults button at the bottom of a preference page.
struct ResetSection: View {
    let changed: Bool
    let reset: () -> Void

    var body: some View {
        Section {
            HStack {
                Spacer()
                Button("Reset to defaults", action: reset).disabled(!changed)
            }
        }
    }
}

// MARK: - Connections

/// Navidrome's local address, used at home instead of the public one.
struct LocalServerConnection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        ConnectionView(
            name: "the local address",
            fields: [.init(label: "Local address", prompt: "http://192.168.1.10:4533")],
            saved: [model.localServer],
            configured: !model.localServer.isEmpty,
            savedDetail: model.usingLocal ? "in use now" : "used at home",
            action: "Save",
            test: { try await model.core.testLocalServer(url: $0[0]) },
            save: { model.core.saveLocalServer(url: $0[0]) },
            remove: { model.core.saveLocalServer(url: "") }
        )
    }
}

/// Home Assistant's public address and token, then its local address once connected.
struct HomeAssistantConnection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let ha = model.connections { $0.cast.homeAssistant }
        ConnectionView(
            name: "Home Assistant",
            fields: [
                .init(label: "Public address", prompt: "https://home.example.com"),
                .init(label: "Token", prompt: "Long-lived access token", secure: true),
            ],
            saved: [ha.url, ha.token],
            configured: ha.configured,
            help: .homeAssistant,
            test: { v in try await model.core.cast.testHomeAssistant(url: v[0], token: v[1]) },
            save: { v in model.core.cast.saveHomeAssistant(url: v[0], token: v[1]) },
            remove: { model.core.cast.saveHomeAssistant(url: "", token: "") }
        )
        if ha.configured {
            ConnectionView(
                name: "Home Assistant's local address",
                fields: [.init(label: "Local address", prompt: "http://192.168.1.20:8123")],
                saved: [ha.localUrl],
                configured: !ha.localUrl.isEmpty,
                savedDetail: model.haUsingLocal ? "in use now" : "used at home",
                action: "Save",
                test: { try await model.core.cast.testHomeAssistantLocal(url: $0[0]) },
                save: { model.core.cast.saveHomeAssistantLocal(url: $0[0]) },
                remove: { model.core.cast.saveHomeAssistantLocal(url: "") }
            )
        }
    }
}

struct SoulSyncConnection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let s = model.connections { $0.soulSyncSettings }
        ConnectionView(
            name: "SoulSync",
            fields: [
                .init(label: "Address", prompt: "https://soulsync.example.com"),
                .init(label: "API key", prompt: "Admin API key", secure: true),
            ],
            saved: [s.url, s.apiKey],
            configured: s.configured,
            help: .soulSync,
            test: { v in
                let version = try await model.core.testSoulSync(url: v[0], apiKey: v[1])
                return version.isEmpty ? "" : "SoulSync \(version)"
            },
            save: { v in model.core.saveSoulSync(url: v[0], apiKey: v[1]) },
            remove: { model.core.saveSoulSync(url: "", apiKey: "") }
        )
        if s.configured {
            ConnectionView(
                name: "SoulSync's local address",
                fields: [.init(label: "Local address", prompt: "http://192.168.1.30:8008")],
                saved: [s.localUrl],
                configured: !s.localUrl.isEmpty,
                savedDetail: model.soulSyncUsingLocal ? "in use now" : "used at home",
                action: "Save",
                test: { try await model.core.testSoulSyncLocal(url: $0[0]) },
                save: { model.core.saveSoulSyncLocal(url: $0[0]) },
                remove: { model.core.saveSoulSyncLocal(url: "") }
            )
        }
    }
}

struct SpotifyConnection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let (id, secret, configured) = model.connections { ($0.spotifyClientId, $0.spotifyClientSecret, $0.spotifyConfigured) }
        ConnectionView(
            name: "Spotify",
            fields: [
                .init(label: "Client ID", prompt: "From your Spotify app"),
                .init(label: "Client secret", prompt: "From your Spotify app", secure: true),
            ],
            saved: [id, secret],
            configured: configured,
            help: .spotify,
            test: { v in try await model.core.testSpotify(clientId: v[0], clientSecret: v[1]); return "" },
            save: { v in model.core.saveSpotify(clientId: v[0], clientSecret: v[1]) },
            remove: { model.core.saveSpotify(clientId: "", clientSecret: "") }
        )
    }
}

struct YouTubeConnection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let (key, configured) = model.connections { ($0.youTubeApiKey, $0.youTubeConfigured) }
        ConnectionView(
            name: "YouTube Music",
            fields: [.init(label: "API key", prompt: "YouTube Data API v3 key", secure: true)],
            saved: [key],
            configured: configured,
            help: .youTube,
            test: { v in try await model.core.testYouTube(apiKey: v[0]); return "" },
            save: { v in model.core.saveYouTube(apiKey: v[0]) },
            remove: { model.core.saveYouTube(apiKey: "") }
        )
    }
}

/// A Discover source, defined once for setup and Settings.
enum DiscoverService: CaseIterable, Hashable, Identifiable {
    case soulSync, spotify, youTube

    var id: Self { self }

    var name: String {
        switch self {
        case .soulSync: "SoulSync"
        case .spotify: "Spotify"
        case .youTube: "YouTube Music"
        }
    }

    /// One line under the name in setup.
    var summary: String {
        switch self {
        case .soulSync: "Find and request music you don't own yet"
        case .spotify: "Share songs and albums as Spotify links"
        case .youTube: "Share songs and albums as YouTube Music links"
        }
    }

    /// Help below the service's section in Settings.
    var footer: String {
        switch self {
        case .soulSync: "Shows releases you don't own yet on artist, album and search pages and lets you request them."
        case .spotify: "Share and open songs and albums as their own Spotify page instead of a Spotify search."
        case .youTube: "Share and open songs and albums as their own YouTube Music page instead of a search."
        }
    }

    @MainActor func status(_ model: AppModel) -> ConnectionStatus {
        switch self {
        case .soulSync:
            guard model.connections({ $0.soulSyncSettings.configured }) else { return .notSetUp }
            return model.soulSyncUnavailable ? .failed("Not reachable") : .connected("")
        case .spotify:
            return model.connections { $0.spotifyConfigured } ? .connected("") : .notSetUp
        case .youTube:
            return model.connections { $0.youTubeConfigured } ? .connected("") : .notSetUp
        }
    }
}

/// A Discover service's connection rows, for a Form section.
struct DiscoverServiceRows: View {
    let service: DiscoverService
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var model = model
        switch service {
        case .soulSync:
            SoulSyncConnection()
            Toggle("Show missing music", isOn: $model.showMissing).disabled(model.soulSync == nil)
        case .spotify:
            SpotifyConnection()
        case .youTube:
            YouTubeConnection()
        }
    }
}

/// Where to create a service's keys, shown from the ⓘ button.
struct KeyHelp {
    let title: String
    let steps: [String]
    var note: String?
    var link: String?
    var url: URL?

    static let homeAssistant = KeyHelp(
        title: "Home Assistant token",
        steps: [
            "Open Home Assistant and click your profile at the bottom of the sidebar.",
            "Open the Security tab, scroll to Long-lived access tokens and create one.",
            "Copy the token; Home Assistant shows it only once.",
        ],
        note: "Music Assistant speakers need the Music Assistant integration in Home Assistant.",
        link: "Home Assistant help",
        url: URL(string: "https://www.home-assistant.io/docs/authentication/#your-account-profile")
    )

    static let soulSync = KeyHelp(
        title: "SoulSync API key",
        steps: [
            "Open SoulSync and go to Settings → API.",
            "Create an API key with admin access; read-only keys can't add to the wishlist.",
            "Copy the key, and the address you open SoulSync at.",
        ]
    )

    static let spotify = KeyHelp(
        title: "Spotify keys",
        steps: [
            "Open the Spotify developer dashboard and log in. Your account needs Spotify Premium.",
            "Create an app with any name and description. Enter http://127.0.0.1:8888/callback as the redirect URI (Groove doesn't use it) and tick Web API.",
            "In the app's Settings, copy the Client ID, then View client secret and copy that too.",
        ],
        link: "Open Spotify Dashboard",
        url: URL(string: "https://developer.spotify.com/dashboard")
    )

    static let youTube = KeyHelp(
        title: "YouTube API key",
        steps: [
            "Open Google Cloud, log in, and create a project if you don't have one.",
            "Enable the YouTube Data API v3.",
            "Go to APIs & Services → Credentials → Create credentials → API key, and copy it. You can restrict the key to the YouTube Data API v3.",
        ],
        note: "The free quota covers about 100 lookups a day; Groove remembers each one until you quit.",
        link: "Open Google Cloud",
        url: URL(string: "https://console.cloud.google.com/apis/library/youtube.googleapis.com")
    )
}

struct InfoButton: View {
    let help: KeyHelp
    @State private var open = false

    var body: some View {
        Button { open.toggle() } label: { Image(systemName: "info.circle") }
            .buttonStyle(.borderless)
            .help("Where to get the key")
            .popover(isPresented: $open, arrowEdge: .bottom) {
                VStack(alignment: .leading, spacing: 10) {
                    Text(help.title).font(.headline)
                    ForEach(Array(help.steps.enumerated()), id: \.offset) { i, step in
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text("\(i + 1).").monospacedDigit().foregroundStyle(.secondary)
                            Text(step).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    if let note = help.note {
                        Text(note).font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    }
                    if let link = help.link, let url = help.url {
                        Link(destination: url) { Label(link, systemImage: "arrow.up.right.square") }
                    }
                }
                .padding(16)
                .frame(width: 340)
            }
    }
}

// MARK: - Shared rows (Settings and setup)

/// Home Wi-Fi networks, and the current one with a way to add it.
struct HomeWifiRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        ForEach(model.homeWifi, id: \.self) { name in
            HStack {
                Label(name, systemImage: "wifi")
                Spacer()
                Button("Remove") { model.saveHomeWifi(model.homeWifi.filter { $0 != name }) }
            }
        }
        if let name = model.wifiName {
            LabeledContent("Current Wi-Fi") {
                if name.isEmpty {
                    Text("Not on Wi-Fi")
                } else if model.homeWifi.contains(name) {
                    Label("\(name) · home", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                } else {
                    HStack {
                        Text(name)
                        Button("This is my home Wi-Fi") { model.saveHomeWifi(model.homeWifi + [name]) }
                    }
                }
            }
        } else if model.wifiDenied {
            LabeledContent("Current Wi-Fi") {
                Button("Allow Location access…") {
                    NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices")!)
                }
            }
        } else {
            LabeledContent("Current Wi-Fi") {
                Button("Read Wi-Fi name") { model.saveHomeWifi(model.homeWifi) }
            }
        }
    }
}

/// Every speaker found, each with a switch to leave it out of Play On.
struct SpeakerRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if model.allSpeakers.isEmpty {
            Text(model.castSearching ? "Looking for speakers…" : "No speakers found")
                .foregroundStyle(.secondary)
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
        HStack {
            Spacer()
            if model.castSearching { ProgressView().controlSize(.small) }
            Button("Look again") { model.findSpeakers() }.disabled(model.castSearching)
        }
    }
}

struct LeavingHomePicker: View {
    @Environment(AppModel.self) private var model
    @State private var choice = LeavingHome.pauseHere

    var body: some View {
        Picker("When leaving home", selection: Binding(
            get: { choice },
            set: { model.core.cast.leavingHome = $0; choice = $0 }
        )) {
            ForEach(LeavingHome.entries, id: \.name) { c in Text(c.label).tag(c) }
        }
        .onAppear { choice = model.core.cast.leavingHome }
    }
}

/// This device's name, saved with its own button or by the caller.
struct DeviceNameField: View {
    @Environment(AppModel.self) private var model
    @Binding var name: String
    var showSave = true

    var body: some View {
        HStack {
            SettingsField("This Mac's name", text: $name, prompt: Host.current().localizedName ?? "Mac")
            if showSave {
                Button("Save") { model.saveDeviceName(name.trimmingCharacters(in: .whitespaces)) }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || name == model.hub.deviceName)
            }
        }
    }
}

/// Settings sharing: the paired devices, or the code to add another one.
struct PairingRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let state = model.sync
        LabeledContent("Sharing settings") {
            HStack(spacing: 6) {
                Circle().fill(state?.paired == true ? Color.green : Color.secondary.opacity(0.6)).frame(width: 8, height: 8)
                Text(state?.paired == true ? (state?.peers.isEmpty == true ? "On" : "With \(state!.peers.count) device\(state!.peers.count == 1 ? "" : "s")") : "Off")
            }
        }
        ForEach(state?.peers ?? [], id: \.id) { peer in
            LabeledContent(peer.name, value: "Last synced " + syncedAgo(peer.lastSyncMs))
        }
        if let code = state?.code {
            VStack(alignment: .leading, spacing: 6) {
                Text(String(code.prefix(3)) + " " + String(code.dropFirst(3)))
                    .font(.display(40, weight: .black))
                    .textSelection(.enabled)
                CodeCountdown(expires: state?.codeExpiresMs ?? 0)
                Text("Enter this code on the other device: when signing in, under Set up with a code from another device, or in Settings → Devices → Join with a code. It works once, on the same network.")
                    .font(.callout).foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        if let message = state?.message {
            Text(message).font(.callout.weight(.medium)).foregroundStyle(.secondary)
        }
    }
}

struct CodeCountdown: View {
    let expires: Int64
    @State private var seconds = 0

    var body: some View {
        Text("Expires in \(seconds / 60):\(String(format: "%02d", seconds % 60))")
            .font(.callout.weight(.medium).monospacedDigit())
            .foregroundStyle(seconds < 30 ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
            .task(id: expires) {
                repeat {
                    let now = Int64(Date().timeIntervalSince1970 * 1000)
                    seconds = max(0, Int((expires - now) / 1000))
                    try? await Task.sleep(for: .milliseconds(1000 - Int(now % 1000)))
                } while seconds > 0 && !Task.isCancelled
            }
    }
}

func syncedAgo(_ ms: Int64) -> String {
    let minutes = Int64(Date().timeIntervalSince1970 * 1000 - Double(ms)) / 60_000
    switch minutes {
    case ..<1: return "just now"
    case ..<60: return "\(minutes) min ago"
    case ..<(48 * 60): return "\(minutes / 60) h ago"
    default: return "\(minutes / (24 * 60)) days ago"
    }
}
