import GrooveKit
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
    var notSetUpText = "Not set up"
    /// Dot only; the words stay in the tooltip.
    var symbolOnly = false

    var body: some View {
        HStack(spacing: 6) {
            if status == .checking {
                ProgressView().controlSize(.mini)
            } else {
                Circle().fill(color).frame(width: 7, height: 7)
            }
            if !symbolOnly {
                Text(text)
                    .font(.caption)
                    .foregroundStyle(isFailed ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
                    .lineLimit(2)
            }
        }
        .modifier(StatusAccess(symbolOnly: symbolOnly, text: text))
    }

    private var isFailed: Bool { if case .failed = status { true } else { false } }

    private var color: Color {
        switch status {
        case .connected: .green
        case .failed: .red
        default: .secondary.opacity(0.55)
        }
    }

    private struct StatusAccess: ViewModifier {
        let symbolOnly: Bool
        let text: String

        func body(content: Content) -> some View {
            if symbolOnly {
                content.help(text).accessibilityLabel(text)
            } else {
                content.accessibilityElement(children: .combine)
            }
        }
    }

    private var text: String {
        switch status {
        case .notSetUp: notSetUpText
        case .checking: "Checking…"
        case .connected(let detail): detail.isEmpty ? "Connected" : detail
        case .failed(let message): message
        }
    }
}

/// Labelled inline field used in Setup.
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

/// Icon-only button. The title is the tooltip and the accessibility label.
struct IconButton: View {
    let title: String
    let systemImage: String
    var role: ButtonRole?
    var enabled = true
    let action: () -> Void

    var body: some View {
        Group {
            if let role {
                Button(role: role, action: action) { Label(title, systemImage: systemImage) }
            } else {
                Button(action: action) { Label(title, systemImage: systemImage) }
            }
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.borderless)
        .foregroundStyle(role == .destructive ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
        .controlSize(.small)
        .disabled(!enabled)
        .help(title)
    }
}

/// A form-section title with an optional icon action, so refresh doesn't take its own row.
struct FormSectionHeader: View {
    let title: String
    var actionTitle: String?
    var systemImage: String?
    var busy = false
    var action: (() -> Void)?

    var body: some View {
        HStack(spacing: 8) {
            Text(title)
            Spacer(minLength: 8)
            if busy {
                ProgressView().controlSize(.mini)
            } else if let action, let actionTitle, let systemImage {
                IconButton(title: actionTitle, systemImage: systemImage, action: action)
                    .textCase(nil)
                    .font(.body)
            }
        }
    }
}

/// Inline reset button shown at the bottom of a Settings form once any option differs from its default.
struct ResetSettingsSection: View {
    let changed: Bool
    let reset: () -> Void

    var body: some View {
        if changed {
            Section {
                Button(role: .destructive, action: reset) {
                    Label("Reset to defaults", systemImage: "arrow.counterclockwise")
                }
            }
        }
    }
}

// MARK: - Summary Row + Modal Editor Sheet (Immich-style)

/// Compact resting row for a connection or optional service: icon, name, status dot + host/detail, edit & remove icons.
struct ServiceSummaryRow: View {
    let title: String
    let systemImage: String
    let status: ConnectionStatus
    var subtitle: String?
    let configured: Bool
    let onEdit: () -> Void
    var onRemove: (() -> Void)?

    @State private var confirmRemove = false

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: systemImage)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 22, height: 22)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let subtitle, !configured {
                    Text(subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                } else {
                    StatusLine(status: status)
                }
            }
            Spacer(minLength: 8)
            IconButton(
                title: configured ? "Edit \(title)" : "Set up \(title)",
                systemImage: configured ? "pencil" : "plus",
                action: onEdit
            )
            if configured, onRemove != nil {
                IconButton(title: "Remove \(title)", systemImage: "trash", role: .destructive) {
                    confirmRemove = true
                }
            }
        }
        .contentShape(Rectangle())
        .confirmationDialog("Remove \(title)?", isPresented: $confirmRemove) {
            Button("Remove", role: .destructive) { onRemove?() }
        } message: {
            Text("You can set it up again at any time.")
        }
    }
}

struct SheetFieldSpec {
    let label: String
    let prompt: String
    var secure = false
}

/// Modal editor sheet for connections and service credentials, with full-width fields, optional local URL, and inline help.
struct ConnectionSheet: View {
    let title: String
    var subtitle: String?
    let fields: [SheetFieldSpec]
    let initialValues: [String]
    var localField: SheetFieldSpec?
    var initialLocal = ""
    var help: KeyHelp?
    var actionLabel = "Connect"
    /// Validates and persists `(primaryValues, localUrl)`. Throws a localized error message on failure.
    let save: ([String], String) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var values: [String] = []
    @State private var localValue = ""
    @State private var busy = false
    @State private var error: String?
    @State private var showHelp = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline)
                if let subtitle {
                    Text(subtitle).font(.subheadline).foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            VStack(alignment: .leading, spacing: 12) {
                ForEach(fields.indices, id: \.self) { i in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(fields[i].label).font(.subheadline.weight(.medium))
                        fieldControl(fields[i], binding: binding(i))
                    }
                }
                if let localField {
                    Divider().padding(.vertical, 2)
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(localField.label).font(.subheadline.weight(.medium))
                            Text("Optional").font(.caption).foregroundStyle(.tertiary)
                        }
                        fieldControl(localField, binding: $localValue)
                        Text("Used automatically when connected to your Home Wi-Fi.")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }

            if let help {
                DisclosureGroup(isExpanded: $showHelp) {
                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(Array(help.steps.enumerated()), id: \.offset) { i, step in
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text("\(i + 1).").monospacedDigit().foregroundStyle(.secondary)
                                Text(step).font(.callout).fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        if let note = help.note {
                            Text(note).font(.caption).foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if let link = help.link, let url = help.url {
                            Link(destination: url) { Label(link, systemImage: "arrow.up.right.square") }
                                .font(.callout)
                        }
                    }
                    .padding(.top, 6)
                } label: {
                    Label(help.title, systemImage: "info.circle").font(.subheadline)
                }
            }

            if busy {
                StatusLine(status: .checking)
            } else if let error {
                StatusLine(status: .failed(error))
            }

            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                    .disabled(busy)
                Button(actionLabel, action: submit)
                    .buttonStyle(.borderedProminent)
                    .keyboardShortcut(.defaultAction)
                    .disabled(!canSubmit)
            }
        }
        .padding(20)
        .frame(width: 440)
        .onAppear {
            if values.count != fields.count {
                values = initialValues + Array(repeating: "", count: max(0, fields.count - initialValues.count))
            }
            localValue = initialLocal
        }
    }

    @ViewBuilder
    private func fieldControl(_ spec: SheetFieldSpec, binding: Binding<String>) -> some View {
        Group {
            if spec.secure {
                SecureField(spec.prompt, text: binding)
            } else {
                TextField(spec.prompt, text: binding)
            }
        }
        .textFieldStyle(.roundedBorder)
        .autocorrectionDisabled()
    }

    private var trimmedPrimary: [String] { values.map { $0.trimmingCharacters(in: .whitespaces) } }
    private var trimmedLocal: String { localValue.trimmingCharacters(in: .whitespaces) }

    private var canSubmit: Bool {
        values.count == fields.count && !busy && !trimmedPrimary.contains(where: \.isEmpty)
    }

    private func binding(_ i: Int) -> Binding<String> {
        Binding(
            get: { values.indices.contains(i) ? values[i] : "" },
            set: { v in
                guard values.indices.contains(i) else { return }
                values[i] = v
                error = nil
            }
        )
    }

    private func submit() {
        let primary = trimmedPrimary
        let local = trimmedLocal
        busy = true
        error = nil
        Task {
            do {
                try await save(primary, local)
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

// MARK: - Specific Connection Rows

struct LocalServerRow: View {
    @Environment(AppModel.self) private var model
    @State private var editing = false

    var body: some View {
        let configured = !model.localServer.isEmpty
        let status: ConnectionStatus = configured
            ? .connected("\(model.usingLocal ? "In use now" : "Used at home") · \(serverHost(model.localServer))")
            : .notSetUp
        ServiceSummaryRow(
            title: "Navidrome local address",
            systemImage: "server.rack",
            status: status,
            configured: configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.saveLocalServer(url: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "Navidrome local address",
                subtitle: "Stream straight from your server on your home Wi-Fi.",
                fields: [.init(label: "Local address", prompt: "http://192.168.1.10:4533")],
                initialValues: [model.localServer],
                actionLabel: "Save"
            ) { values, _ in
                _ = try await model.core.testLocalServer(url: values[0])
                model.core.saveLocalServer(url: values[0])
                model.connectionsChanged()
            }
        }
    }
}

struct HomeAssistantRow: View {
    @Environment(AppModel.self) private var model
    @State private var editing = false

    var body: some View {
        let ha = model.connections { $0.cast.homeAssistant }
        let detail: String = {
            let host = serverHost(ha.url)
            if ha.localUrl.isEmpty { return host }
            return model.haUsingLocal ? "\(host) · using local" : "\(host) · local set"
        }()
        ServiceSummaryRow(
            title: "Home Assistant",
            systemImage: "house.and.flag",
            status: ha.configured ? .connected(detail) : .notSetUp,
            configured: ha.configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.cast.saveHomeAssistant(url: "", token: "")
                model.core.cast.saveHomeAssistantLocal(url: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "Home Assistant",
                subtitle: "Adds Music Assistant speakers and lets you cast away from home.",
                fields: [
                    .init(label: "Public address", prompt: "https://home.example.com"),
                    .init(label: "Long-lived access token", prompt: "Paste token", secure: true),
                ],
                initialValues: [ha.url, ha.token],
                localField: .init(label: "Local address", prompt: "http://192.168.1.20:8123"),
                initialLocal: ha.localUrl,
                help: .homeAssistant,
                actionLabel: "Connect"
            ) { values, local in
                _ = try await model.core.cast.testHomeAssistant(url: values[0], token: values[1])
                model.core.cast.saveHomeAssistant(url: values[0], token: values[1])
                if !local.isEmpty {
                    _ = try await model.core.cast.testHomeAssistantLocal(url: local)
                }
                model.core.cast.saveHomeAssistantLocal(url: local)
                model.connectionsChanged()
            }
        }
    }
}

struct AurralRow: View {
    @Environment(AppModel.self) private var model
    var showSubtitle = false
    @State private var editing = false

    var body: some View {
        let s = model.connections { $0.aurralSettings }
        let bothConfigured = model.connections { $0.soulSyncSettings.configured && $0.aurralSettings.configured }
        let isActive = model.soulSync?.backend == .aurral
        let status: ConnectionStatus = {
            guard s.configured else { return .notSetUp }
            let host = serverHost(s.url)
            if isActive && model.soulSyncUnavailable { return .failed("Not reachable · \(host)") }
            var parts = [host]
            if !s.localUrl.isEmpty { parts.append(model.aurralUsingLocal ? "using local" : "local set") }
            if bothConfigured { parts.append(isActive ? "active" : "standby") }
            return .connected(parts.joined(separator: " · "))
        }()
        ServiceSummaryRow(
            title: "Aurral",
            systemImage: "safari",
            status: status,
            subtitle: showSubtitle ? "Discover and download music you don't own yet" : nil,
            configured: s.configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.saveAurral(url: "", apiKey: "")
                model.core.saveAurralLocal(url: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "Aurral",
                subtitle: "Shows releases you don't own yet on artist, album and search pages and lets you download them.",
                fields: [
                    .init(label: "Address", prompt: "https://aurral.example.com"),
                    .init(label: "API key", prompt: "API key", secure: true),
                ],
                initialValues: [s.url, s.apiKey],
                localField: .init(label: "Local address", prompt: "http://192.168.1.30:3001"),
                initialLocal: s.localUrl,
                help: .aurral,
                actionLabel: "Connect"
            ) { values, local in
                _ = try await model.core.testAurral(url: values[0], apiKey: values[1])
                model.core.saveAurral(url: values[0], apiKey: values[1])
                // Save the optional local address without blocking setup when away from home; recheckDiscover probes it automatically.
                model.core.saveAurralLocal(url: local)
                model.connectionsChanged()
            }
        }
    }
}

struct SoulSyncRow: View {
    @Environment(AppModel.self) private var model
    var showSubtitle = false
    @State private var editing = false

    var body: some View {
        let s = model.connections { $0.soulSyncSettings }
        let bothConfigured = model.connections { $0.soulSyncSettings.configured && $0.aurralSettings.configured }
        let isActive = model.soulSync?.backend == .soulsync
        let status: ConnectionStatus = {
            guard s.configured else { return .notSetUp }
            let host = serverHost(s.url)
            if isActive && model.soulSyncUnavailable { return .failed("Not reachable · \(host)") }
            var parts = [host]
            if !s.localUrl.isEmpty { parts.append(model.soulSyncUsingLocal ? "using local" : "local set") }
            if bothConfigured { parts.append(isActive ? "active" : "standby") }
            return .connected(parts.joined(separator: " · "))
        }()
        ServiceSummaryRow(
            title: "SoulSync",
            systemImage: "sparkles",
            status: status,
            subtitle: showSubtitle ? "Find and request music you don't own yet" : nil,
            configured: s.configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.saveSoulSync(url: "", apiKey: "")
                model.core.saveSoulSyncLocal(url: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "SoulSync",
                subtitle: "Shows releases you don't own yet on artist, album and search pages and lets you request them.",
                fields: [
                    .init(label: "Address", prompt: "https://soulsync.example.com"),
                    .init(label: "Admin API key", prompt: "Admin API key", secure: true),
                ],
                initialValues: [s.url, s.apiKey],
                localField: .init(label: "Local address", prompt: "http://192.168.1.30:8008"),
                initialLocal: s.localUrl,
                help: .soulSync,
                actionLabel: "Connect"
            ) { values, local in
                _ = try await model.core.testSoulSync(url: values[0], apiKey: values[1])
                model.core.saveSoulSync(url: values[0], apiKey: values[1])
                // Save the optional local address without blocking setup when away from home; recheckDiscover probes it automatically.
                model.core.saveSoulSyncLocal(url: local)
                model.connectionsChanged()
            }
        }
    }
}

struct SpotifyRow: View {
    @Environment(AppModel.self) private var model
    var showSubtitle = false
    @State private var editing = false

    var body: some View {
        let (id, secret, configured) = model.connections { ($0.spotifyClientId, $0.spotifyClientSecret, $0.spotifyConfigured) }
        ServiceSummaryRow(
            title: "Spotify",
            systemImage: "dot.radiowaves.left.and.right",
            status: configured ? .connected("Connected") : .notSetUp,
            subtitle: showSubtitle ? "Share songs and albums as Spotify links" : nil,
            configured: configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.saveSpotify(clientId: "", clientSecret: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "Spotify",
                subtitle: "Share and open songs and albums as their own Spotify page instead of a search.",
                fields: [
                    .init(label: "Client ID", prompt: "From your Spotify app"),
                    .init(label: "Client secret", prompt: "From your Spotify app", secure: true),
                ],
                initialValues: [id, secret],
                help: .spotify,
                actionLabel: "Connect"
            ) { values, _ in
                try await model.core.testSpotify(clientId: values[0], clientSecret: values[1])
                model.core.saveSpotify(clientId: values[0], clientSecret: values[1])
                model.connectionsChanged()
            }
        }
    }
}

struct YouTubeRow: View {
    @Environment(AppModel.self) private var model
    var showSubtitle = false
    @State private var editing = false

    var body: some View {
        let (key, configured) = model.connections { ($0.youTubeApiKey, $0.youTubeConfigured) }
        ServiceSummaryRow(
            title: "YouTube Music",
            systemImage: "play.rectangle",
            status: configured ? .connected("Connected") : .notSetUp,
            subtitle: showSubtitle ? "Share songs and albums as YouTube Music links" : nil,
            configured: configured,
            onEdit: { editing = true },
            onRemove: {
                model.core.saveYouTube(apiKey: "")
                model.connectionsChanged()
            }
        )
        .sheet(isPresented: $editing) {
            ConnectionSheet(
                title: "YouTube Music",
                subtitle: "Share and open songs and albums as their own YouTube Music page instead of a search.",
                fields: [.init(label: "API key", prompt: "YouTube Data API v3 key", secure: true)],
                initialValues: [key],
                help: .youTube,
                actionLabel: "Connect"
            ) { values, _ in
                try await model.core.testYouTube(apiKey: values[0])
                model.core.saveYouTube(apiKey: values[0])
                model.connectionsChanged()
            }
        }
    }
}

// MARK: - Account & Device Sheets

struct ApiKeySheet: View {
    var replacing = false
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var key = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(replacing ? "Change API key" : "Switch to API key").font(.headline)
                Text("A Navidrome API key (Navidrome → Players → this device) can be revoked on its own and lets each device keep its own key.")
                    .font(.subheadline).foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            VStack(alignment: .leading, spacing: 4) {
                Text("API key").font(.subheadline.weight(.medium))
                SecureField(Credentials.companion.API_KEY_PREFIX + "…", text: $key)
                    .textFieldStyle(.roundedBorder)
                    .autocorrectionDisabled()
                    .onChange(of: key) { error = nil }
            }
            if busy {
                StatusLine(status: .checking)
            } else if let error {
                StatusLine(status: .failed(error))
            }
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                    .disabled(busy)
                Button(replacing ? "Save" : "Switch") {
                    busy = true
                    error = nil
                    Task {
                        do {
                            try await model.core.useApiKey(key: key.trimmingCharacters(in: .whitespaces))
                            dismiss()
                        } catch {
                            self.error = error.localizedDescription
                        }
                        busy = false
                    }
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
                .disabled(busy || key.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
        .padding(20)
        .frame(width: 400)
    }
}

struct JoinCodeSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var busy = false
    @State private var error: String?

    private var ready: Bool { !busy && code.filter(\.isNumber).count == 6 }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Sync from another device").font(.headline)
                Text("On a device that's already set up, open Settings → Devices → Pair a new device, then enter the 6-digit code here. Both devices need to be on the same network.")
                    .font(.subheadline).foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            VStack(alignment: .leading, spacing: 4) {
                Text("6-digit code").font(.subheadline.weight(.medium))
                TextField("123 456", text: $code)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 16, weight: .semibold).monospacedDigit())
                    .onChange(of: code) { error = nil }
            }
            if busy {
                StatusLine(status: .checking)
            } else if let error {
                StatusLine(status: .failed(error))
            }
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                    .disabled(busy)
                Button("Sync") {
                    busy = true
                    error = nil
                    Task {
                        do {
                            try await model.setUpFromDevice(code: code)
                            dismiss()
                        } catch {
                            self.error = error.localizedDescription
                        }
                        busy = false
                    }
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
                .disabled(!ready)
            }
        }
        .padding(20)
        .frame(width: 400)
    }
}

struct RenameDeviceSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""

    private var trimmed: String { name.trimmingCharacters(in: .whitespaces) }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Rename this device").font(.headline)
            VStack(alignment: .leading, spacing: 4) {
                Text("Device name").font(.subheadline.weight(.medium))
                TextField(Host.current().localizedName ?? "Mac", text: $name)
                    .textFieldStyle(.roundedBorder)
            }
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Save") {
                    model.saveDeviceName(trimmed)
                    dismiss()
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
                .disabled(trimmed.isEmpty || trimmed == model.hub.deviceName)
            }
        }
        .padding(20)
        .frame(width: 360)
        .onAppear { name = model.hub.deviceName }
    }
}

// MARK: - Key Help

struct KeyHelp {
    let title: String
    let steps: [String]
    var note: String?
    var link: String?
    var url: URL?

    static let homeAssistant = KeyHelp(
        title: "Where to get a Home Assistant token",
        steps: [
            "Open Home Assistant and click your profile at the bottom of the sidebar.",
            "Open the Security tab, scroll to Long-lived access tokens and create one.",
            "Copy the token; Home Assistant shows it only once.",
        ],
        note: "Music Assistant speakers need the Music Assistant integration in Home Assistant.",
        link: "Home Assistant help",
        url: URL(string: "https://www.home-assistant.io/docs/authentication/#your-account-profile")
    )

    static let aurral = KeyHelp(
        title: "Where to get an Aurral API key",
        steps: [
            "Open Aurral and go to Settings → Profile (personal API key) or Settings → System (admin API key).",
            "Reveal and copy the API key, along with the address you open Aurral at.",
        ]
    )

    static let soulSync = KeyHelp(
        title: "Where to get a SoulSync API key",
        steps: [
            "Open SoulSync and go to Settings → API.",
            "Create an API key with admin access; read-only keys can't add to the wishlist.",
            "Copy the key, and the address you open SoulSync at.",
        ]
    )

    static let spotify = KeyHelp(
        title: "Where to get Spotify keys",
        steps: [
            "Open the Spotify developer dashboard and log in. Your account needs Spotify Premium.",
            "Create an app with any name and description. Enter http://127.0.0.1:8888/callback as the redirect URI (Groove doesn't use it) and tick Web API.",
            "In the app's Settings, copy the Client ID, then View client secret and copy that too.",
        ],
        link: "Open Spotify Dashboard",
        url: URL(string: "https://developer.spotify.com/dashboard")
    )

    static let youTube = KeyHelp(
        title: "Where to get a YouTube API key",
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

// MARK: - Shared Rows (Settings & Setup)

/// Saved home networks (Immich pattern): each SSID renders once, marked when active; unsaved current Wi-Fi gets one add row.
struct HomeWifiRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let current = model.wifiName
        ForEach(model.homeWifi, id: \.self) { name in
            HStack(spacing: 10) {
                Image(systemName: "wifi")
                    .foregroundStyle(name == current ? .green : .secondary)
                    .frame(width: 20)
                VStack(alignment: .leading, spacing: 1) {
                    Text(name)
                    if name == current {
                        Label("Connected now", systemImage: "checkmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.green)
                    }
                }
                Spacer(minLength: 8)
                IconButton(title: "Remove \(name)", systemImage: "trash", role: .destructive) {
                    model.saveHomeWifi(model.homeWifi.filter { $0 != name })
                }
            }
        }
        if let name = current {
            if name.isEmpty {
                Label("Not connected to Wi-Fi", systemImage: "wifi.slash")
                    .foregroundStyle(.secondary)
            } else if !model.homeWifi.contains(name) {
                Button { model.saveHomeWifi(model.homeWifi + [name]) } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "plus.circle.fill")
                            .foregroundStyle(Color.accentColor)
                            .frame(width: 20)
                        VStack(alignment: .leading, spacing: 1) {
                            Text("Use current Wi-Fi")
                            Text(name).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } else if model.wifiDenied {
            HStack(spacing: 10) {
                Image(systemName: "location.slash").foregroundStyle(.secondary).frame(width: 20)
                Text("Allow Wi-Fi name access")
                Spacer(minLength: 8)
                IconButton(title: "Open Location settings", systemImage: "arrow.up.right") {
                    NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices")!)
                }
            }
        } else {
            Button {
                model.wifiProvider?.requestAccess()
                model.readWifi()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "location").foregroundStyle(Color.accentColor).frame(width: 20)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Allow Wi-Fi name access")
                        Text("Needed to detect your home Wi-Fi automatically.").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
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

struct RememberSpeakerVolumeToggle: View {
    @Environment(AppModel.self) private var model
    @State private var on = true

    var body: some View {
        Toggle(isOn: Binding(
            get: { on },
            set: { model.core.cast.rememberVolume = $0; on = $0 }
        )) {
            Text("Remember speaker volume")
            Text("Caps a speaker to your last Groove level when casting starts.")
        }
        .onAppear { on = model.core.cast.rememberVolume }
    }
}

/// Crisp white-framed QR code rendered directly from the shared pure-Kotlin QR matrix.
struct PairingQRCodeView: View {
    let payload: String
    var size: CGFloat = 140

    var body: some View {
        let matrix = QrCode.shared.encode(text: payload)
        Canvas { context, canvasSize in
            let n = Int(matrix.size)
            let quiet = 4
            let total = Double(n + quiet * 2)
            let side = min(canvasSize.width, canvasSize.height)
            let cell = side / total
            let ox = (canvasSize.width - side) / 2.0
            let oy = (canvasSize.height - side) / 2.0

            var path = Path()
            for y in 0..<n {
                let y0 = oy + (Double(y + quiet) * cell).rounded()
                let y1 = oy + (Double(y + quiet + 1) * cell).rounded()
                let h = max(1.0, y1 - y0)
                for x in 0..<n {
                    guard matrix.module(x: Int32(x), y: Int32(y)) else { continue }
                    let x0 = ox + (Double(x + quiet) * cell).rounded()
                    let x1 = ox + (Double(x + quiet + 1) * cell).rounded()
                    path.addRect(CGRect(x: x0, y: y0, width: max(1.0, x1 - x0), height: h))
                }
            }
            context.fill(path, with: .color(.black))
        }
        .frame(width: size, height: size)
        .background(Color.white)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

/// Rotating 6-digit OTP pairing code and live QR code.
struct PairingCodeView: View {
    let code: String
    let expiresMs: Int64
    var qrPayload: String? = nil
    let onCancel: () -> Void

    var body: some View {
        let payload = qrPayload ?? PairingQr(code: code, host: nil, port: nil).encode()
        HStack(alignment: .center, spacing: 18) {
            PairingQRCodeView(payload: payload, size: 140)
            VStack(alignment: .leading, spacing: 8) {
                Text("Pairing code")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .textCase(.uppercase)
                Text(String(code.prefix(3)) + " " + String(code.dropFirst(3)))
                    .font(.system(size: 32, weight: .bold).monospacedDigit())
                    .textSelection(.enabled)
                CodeCountdown(expires: expiresMs)
                Text("Scan this QR code with Groove on iOS or Android, or enter the 6-digit code under Set up with a code or Settings → Devices. Both devices need to be on the same network.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Stop pairing", action: onCancel)
                    .controlSize(.small)
                    .padding(.top, 2)
            }
        }
        .padding(.vertical, 6)
    }
}

/// State-driven Settings Sync section for Devices settings.
struct DeviceSyncSection: View {
    @Environment(AppModel.self) private var model
    @State private var showJoinSheet = false
    @State private var confirmLeave = false

    var body: some View {
        let state = model.sync
        let isPaired = state?.paired == true
        let activeCode = state?.code

        Section {
            if let code = activeCode {
                PairingCodeView(code: code, expiresMs: state?.codeExpiresMs ?? 0, qrPayload: state?.qrPayload) {
                    model.core.sync.stopPairing()
                }
            } else if isPaired {
                let peers = state?.peers ?? []
                if peers.isEmpty {
                    Text("No other devices have synced yet.")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(peers, id: \.id) { peer in
                        HStack(spacing: 10) {
                            Image(systemName: "laptopcomputer.and.iphone")
                                .foregroundStyle(.secondary)
                                .frame(width: 20)
                            Text(peer.name)
                            Spacer(minLength: 8)
                            Text("Synced \(syncedAgo(peer.lastSyncMs))")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                Button {
                    model.core.sync.startPairing()
                } label: {
                    Label("Pair another device", systemImage: "qrcode")
                }
                Button(role: .destructive) {
                    confirmLeave = true
                } label: {
                    Label("Stop syncing…", systemImage: "xmark.circle")
                }
            } else {
                StatusLine(status: .notSetUp, notSetUpText: "Not syncing settings with other devices")
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Pair a new device")
                        Text("Show a 6-digit code to copy this Mac's settings")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    Button("Show code") { model.core.sync.startPairing() }
                        .controlSize(.small)
                }
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Sync from another device")
                        Text("Enter a code shown on a device already set up")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    Button("Enter code") { showJoinSheet = true }
                        .controlSize(.small)
                }
            }
            if let message = state?.message {
                Text(message).font(.callout.weight(.medium)).foregroundStyle(.secondary)
            }
        } header: {
            if isPaired && activeCode == nil {
                FormSectionHeader(title: "Settings sync", actionTitle: "Sync now", systemImage: "arrow.clockwise") {
                    model.core.sync.syncNow()
                }
            } else {
                Text("Settings sync")
            }
        } footer: {
            Footer("Keeps sign-in, home addresses, services, speakers and track version filters in sync over your local network. Appearance stays per device.")
        }
        .sheet(isPresented: $showJoinSheet) {
            JoinCodeSheet()
        }
        .confirmationDialog("Stop syncing?", isPresented: $confirmLeave) {
            Button("Stop syncing", role: .destructive) { model.core.sync.leave() }
        } message: {
            Text("This Mac keeps its current settings but stops swapping changes with your other devices.")
        }
    }
}

struct CodeCountdown: View {
    let expires: Int64
    @State private var remainingMs: Int64 = 0

    var body: some View {
        let totalMs = Double(SettingsSync.companion.OTP_WINDOW_MS)
        let seconds = Int((remainingMs + 999) / 1000)
        let fraction = max(0.0, min(1.0, Double(remainingMs) / totalMs))
        VStack(alignment: .leading, spacing: 4) {
            Text("Refreshes in \(seconds / 60):\(String(format: "%02d", seconds % 60))")
                .font(.callout.weight(.medium).monospacedDigit())
                .foregroundStyle(.secondary)
            ProgressView(value: fraction)
                .progressViewStyle(.linear)
                .frame(maxWidth: 180)
        }
        .task(id: expires) {
            repeat {
                let now = Int64(Date().timeIntervalSince1970 * 1000)
                remainingMs = max(0, expires - now)
                try? await Task.sleep(for: .milliseconds(250))
            } while remainingMs > 0 && !Task.isCancelled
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
