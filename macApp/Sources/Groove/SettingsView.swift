import GrooveCore
import SwiftUI

struct SettingsView: View {
    var body: some View {
        TabView {
            AccountSettings().tabItem { Label("Account", systemImage: "person.crop.circle") }
            PlaybackSettings().tabItem { Label("Playback", systemImage: "shuffle") }
            StorageSettings().tabItem { Label("Storage", systemImage: "internaldrive") }
            NetworkSettings().tabItem { Label("Home Network", systemImage: "house") }
            SpeakerSettings().tabItem { Label("Speakers", systemImage: "hifispeaker.2") }
            DeviceSettings().tabItem { Label("Devices", systemImage: "laptopcomputer.and.iphone") }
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
    @State private var display = VariantDisplay.show

    var body: some View {
        Form {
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
                Text("Skip when shuffling and in autoplay")
            } footer: {
                Text("Recognised from the title, e.g. “Song (Live at Wembley)” or “Song - Acoustic”.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                Picker("These versions", selection: Binding(
                    get: { display },
                    set: { d in
                        model.core.variantDisplay = d
                        model.variantsChanged()
                        display = d
                    }
                )) {
                    ForEach(VariantDisplay.entries, id: \.name) { d in Text(d.label).tag(d) }
                }
                .pickerStyle(.segmented)
            } header: {
                Text("On album pages and popular songs")
            } footer: {
                Text("Albums made only of these versions, like live albums, always show everything.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear(perform: load)
    }

    private func load() {
        skipped = Set(model.core.skippedVariants.map(\.name))
        display = model.core.variantDisplay
    }
}

private struct StorageSettings: View {
    var body: some View {
        Form {
            Section {
                DownloadsSettings()
            } footer: {
                Text("Downloaded albums and playlists play from this Mac, with or without a connection.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Section {
                SongCacheSettings()
            } footer: {
                Text("Songs you play, and the next ones up, are kept on this Mac so replays don't download again and still play offline. The least recently played go first when it's full.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct NetworkSettings: View {
    @Environment(AppModel.self) private var model
    @State private var haConfigured = false

    var body: some View {
        Form {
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
                Text(model.homeWifi.isEmpty
                     ? "Optional. Add your home network so the local addresses below are used only there; otherwise wherever they answer. macOS needs Location access to read the Wi-Fi name."
                     : "The local addresses below are used on these networks, the public ones everywhere else.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            LocalAddressSection(
                title: "Navidrome",
                prompt: "http://192.168.1.10:4533",
                note: "Streams straight from the server at home instead of through the public address.",
                saved: { model.localServer },
                inUse: model.usingLocal,
                save: { model.core.saveLocalServer(url: $0) },
                test: { (try? await model.core.testLocalServer(url: $0)) ?? "Failed" }
            )
            if haConfigured {
                LocalAddressSection(
                    title: "Home Assistant",
                    prompt: "http://192.168.0.40:8123",
                    note: "Controls Music Assistant speakers through Home Assistant on your network instead of its public address.",
                    saved: { model.core.cast.homeAssistant.localUrl },
                    inUse: model.haUsingLocal,
                    save: { model.core.cast.saveHomeAssistantLocal(url: $0) },
                    test: { (try? await model.core.cast.testHomeAssistantLocal(url: $0)) ?? "Failed" }
                )
            } else {
                Section("Home Assistant") {
                    Text("Set up Home Assistant in the Speakers tab to add its local address.").foregroundStyle(.secondary)
                }
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear { haConfigured = model.core.cast.homeAssistant.configured }
    }
}

/** One local address with its own Save / Test / Remove and which address is in use now. */
private struct LocalAddressSection: View {
    let title: String
    let prompt: String
    let note: String
    let saved: () -> String
    let inUse: Bool
    let save: (String) -> Void
    let test: (String) async -> String
    @State private var url = ""
    @State private var current = ""
    @State private var status: String?

    var body: some View {
        Section {
            TextField("Local address", text: $url, prompt: Text(prompt))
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
        } header: {
            Text(title)
        } footer: {
            Text(note).font(.footnote).foregroundStyle(.secondary)
        }
        .onAppear { current = saved(); url = current }
    }

    private var trimmed: String { url.trimmingCharacters(in: .whitespaces) }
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

private struct SpeakerSettings: View {
    @Environment(AppModel.self) private var model
    @State private var haUrl = ""
    @State private var haToken = ""
    @State private var haMessage: String?
    @State private var haSaved = false

    var body: some View {
        Form {
            Section {
                TextField("Public address", text: $haUrl, prompt: Text("https://home.example.com"))
                SecureField("Token", text: $haToken)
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
            } header: {
                Text("Music Assistant via Home Assistant")
            } footer: {
                Text("Optional. At home, speakers that support DLNA are played directly from Navidrome's local address. Music Assistant speakers can also be played through Home Assistant, which also works away from home. Create a long-lived token in Home Assistant under your profile → Security. Its local address is in the Home Network tab.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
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
                Text("Turn a speaker off to leave it out of Play On.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear {
            let ha = model.core.cast.homeAssistant
            haUrl = ha.url
            haToken = ha.token
            haSaved = ha.configured
        }
    }

    private func blank(_ a: String, _ b: String) -> Bool {
        a.trimmingCharacters(in: .whitespaces).isEmpty || b.trimmingCharacters(in: .whitespaces).isEmpty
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
