import SwiftUI

struct SettingsView: View {
    var body: some View {
        TabView {
            AccountSettings().tabItem { Label("Account", systemImage: "person.crop.circle") }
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
