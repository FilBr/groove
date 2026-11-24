import NaviCore
import SwiftUI

struct SettingsView: View {
    var body: some View {
        TabView {
            AccountSettings().tabItem { Label("Account", systemImage: "person.crop.circle") }
            PlaybackSettings().tabItem { Label("Playback", systemImage: "shuffle") }
            NetworkSettings().tabItem { Label("Network", systemImage: "wifi") }
            DeviceSettings().tabItem { Label("Devices", systemImage: "hifispeaker.2") }
            SoulSyncSettingsTab().tabItem { Label("SoulSync", systemImage: "arrow.down.circle") }
        }
        .frame(width: 480)
    }
}

private struct AccountSettings: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            if let c = model.client?.credentials {
                LabeledContent("Server", value: c.serverUrl)
                LabeledContent("Username", value: c.username)
                HStack {
                    Spacer()
                    Button("Sign Out…", role: .destructive) { model.logout() }
                }
            } else {
                Text("Not signed in.").foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct PlaybackSettings: View {
    @Environment(AppModel.self) private var model
    @State private var skipped: Set<String> = []

    var body: some View {
        Form {
            Section {
                ForEach(TrackVariant.entries, id: \.name) { v in
                    Toggle(v.label, isOn: Binding(
                        get: { skipped.contains(v.name) },
                        set: { on in
                            model.core.setVariantSkipped(variant: v, skipped: on)
                            load()
                        }
                    ))
                }
            } header: {
                Text("Skip when shuffling and in autoplay")
            } footer: {
                Text("Recognised from the title, e.g. “Song (Live at Wembley)” or “Song - Acoustic”.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear(perform: load)
    }

    private func load() { skipped = Set(model.core.skippedVariants.map(\.name)) }
}

private struct NetworkSettings: View {
    @Environment(AppModel.self) private var model
    @State private var url = ""
    @State private var status: String?

    var body: some View {
        Form {
            Section {
                TextField("Local address", text: $url, prompt: Text("http://192.168.1.10:4533"))
            } footer: {
                Text("Used instead of the public address whenever it answers, e.g. at home. Checked again when the network changes.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            HStack {
                if let status {
                    Text(status).font(.callout).foregroundStyle(.secondary)
                } else if !model.localServer.isEmpty {
                    Text(model.usingLocal ? "Connected through the local address" : "Using the public address")
                        .font(.callout).foregroundStyle(.secondary)
                }
                Spacer()
                Button("Test") {
                    status = "Testing…"
                    Task { status = (try? await model.core.testLocalServer(url: url)) ?? "Failed" }
                }
                .disabled(url.trimmingCharacters(in: .whitespaces).isEmpty)
                Button("Save") {
                    model.core.saveLocalServer(url: url)
                    status = nil
                }
                .keyboardShortcut(.defaultAction)
                .disabled(url.trimmingCharacters(in: .whitespaces) == model.localServer)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear { url = model.localServer }
    }
}

private struct DeviceSettings: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""

    var body: some View {
        Form {
            Section {
                TextField("This Mac's name", text: $name)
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
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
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

private struct SoulSyncSettingsTab: View {
    @Environment(AppModel.self) private var model
    @State private var url = ""
    @State private var key = ""
    @State private var message: String?
    @State private var ok = false
    @State private var testing = false

    var body: some View {
        @Bindable var model = model
        Form {
            Section {
                TextField("SoulSync URL", text: $url, prompt: Text("https://soulsync.example.com"))
                SecureField("API key", text: $key)
            } footer: {
                Text("Create an admin API key in SoulSync under Settings → API. Read-only keys can't add to the wishlist.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                Toggle("Show music missing from my library", isOn: $model.showMissing)
            } footer: {
                Text("Artist, album and search pages list releases SoulSync knows about that you don't have yet, and let you request them.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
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
                    Button("Disconnect") {
                        model.core.saveSoulSync(url: "", apiKey: "")
                        url = ""
                        key = ""
                        message = nil
                    }
                }
                Button("Test & Save", action: save)
                    .keyboardShortcut(.defaultAction)
                    .disabled(url.trimmingCharacters(in: .whitespaces).isEmpty || key.trimmingCharacters(in: .whitespaces).isEmpty || testing)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear {
            let saved = model.core.soulSyncSettings
            url = saved.url
            key = saved.apiKey
            if model.soulSync != nil { (ok, message) = (true, "Connected") }
        }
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
