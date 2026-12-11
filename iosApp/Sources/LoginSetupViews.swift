import GrooveKit
import SwiftUI

struct IOSLoginView: View {
    private enum AuthMode: String, CaseIterable {
        case password = "Password"
        case apiKey = "API key"
    }

    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var server = ""
    @State private var authMode: AuthMode = .password
    @State private var username = ""
    @State private var password = ""
    @State private var apiKey = ""
    @State private var headersRaw = ""
    @State private var showHeaders = false
    @State private var showPairSheet = false
    @State private var busy = false
    @State private var error: String?

    private var canSubmit: Bool {
        guard !busy, !server.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        if authMode == .apiKey {
            return !apiKey.trimmingCharacters(in: .whitespaces).isEmpty
        }
        return !username.trimmingCharacters(in: .whitespaces).isEmpty && !password.isEmpty
    }

    var body: some View {
        ZStack {
            AmbientBackground(palette: .fallback, still: false).ignoresSafeArea()

            GeometryReader { geo in
                ScrollView {
                    Group {
                        if sizeClass == .regular && geo.size.width >= 760 {
                            HStack(alignment: .center, spacing: 52) {
                                VStack(alignment: .leading, spacing: 0) {
                                    HStack(spacing: 10) {
                                        Image(systemName: "waveform.circle.fill")
                                            .font(.system(size: 30))
                                            .foregroundStyle(.white)
                                        Text("GROOVE")
                                            .font(.caption.weight(.bold))
                                            .tracking(1.6)
                                            .foregroundStyle(.white.opacity(0.65))
                                    }
                                    Text("Your library,\neverywhere.")
                                        .font(.display(54))
                                        .lineSpacing(-4)
                                        .padding(.top, 28)
                                    Rectangle()
                                        .fill(.white)
                                        .frame(width: 56, height: 4)
                                        .padding(.top, 22)
                                    Text("Stream your music collection across Navidrome, Jellyfin, Plex, and local sources, and pass playback between your devices without missing a beat.")
                                        .font(.body)
                                        .foregroundStyle(.white.opacity(0.75))
                                        .lineSpacing(3)
                                        .frame(maxWidth: 380, alignment: .leading)
                                        .padding(.top, 18)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)

                                loginCard
                                    .frame(width: 420)
                            }
                            .frame(maxWidth: 960)
                            .padding(.horizontal, 48)
                        } else {
                            VStack(spacing: 24) {
                                VStack(spacing: 8) {
                                    Image(systemName: "waveform.circle.fill")
                                        .font(.system(size: 56))
                                        .foregroundStyle(.white)
                                    Text("Groove")
                                        .font(.display(36))
                                    Text("Sign in to your OpenSubsonic or Navidrome server.")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .multilineTextAlignment(.center)
                                }

                                loginCard
                                    .frame(maxWidth: 440)
                            }
                            .padding(.horizontal, 24)
                            .padding(.vertical, 28)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
        .sheet(isPresented: $showPairSheet) {
            DeviceCodeSheet()
                .environment(model)
                .preferredColorScheme(.dark)
        }
        .onAppear {
            guard server.isEmpty, let saved = model.core.savedServer else { return }
            server = saved.url
            username = saved.username
            headersRaw = saved.headers
        }
    }

    private var loginCard: some View {
        VStack(spacing: 14) {
            if sizeClass == .regular {
                VStack(alignment: .leading, spacing: 4) {
                    Text("SIGN IN")
                        .font(.caption2.weight(.bold))
                        .tracking(1.4)
                        .foregroundStyle(.white.opacity(0.55))
                    Text("Connect your server")
                        .font(.display(26))
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.bottom, 4)
            }

            TextField(text: $server, prompt: Text(verbatim: "Server URL (https://music.example.com)")) {
                Text("Server URL")
            }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .padding(12)
                .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

            HStack(spacing: 4) {
                ForEach(AuthMode.allCases, id: \.self) { mode in
                    let selected = authMode == mode
                    Button {
                        withAnimation(.snappy) {
                            authMode = mode
                            error = nil
                        }
                    } label: {
                        Text(mode.rawValue)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(selected ? .black : .white.opacity(0.75))
                            .frame(maxWidth: .infinity)
                            .frame(height: 34)
                            .background(RoundedRectangle(cornerRadius: 9).fill(selected ? Color.white : Color.clear))
                            .contentShape(RoundedRectangle(cornerRadius: 9))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .background(RoundedRectangle(cornerRadius: 12).fill(.white.opacity(0.08)))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(.white.opacity(0.12)))

            if authMode == .password {
                TextField(text: $username, prompt: Text(verbatim: "Username")) {
                    Text("Username")
                }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(12)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

                SecureField(text: $password, prompt: Text(verbatim: "Password")) {
                    Text("Password")
                }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(12)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
            } else {
                SecureField(text: $apiKey, prompt: Text(verbatim: "Navidrome API key (\(Credentials.companion.API_KEY_PREFIX)…)")) {
                    Text("API key")
                }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(12)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

                Text("Create one in Navidrome → Players → this device. No username needed.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            DisclosureGroup("Custom HTTP Headers", isExpanded: $showHeaders) {
                TextEditor(text: $headersRaw)
                    .font(.system(.caption, design: .monospaced))
                    .frame(height: 68)
                    .scrollContentBackground(.hidden)
                    .padding(8)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 10))
            }
            .font(.caption)
            .foregroundStyle(.secondary)

            if let error {
                Text(error)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            Button {
                signIn()
            } label: {
                Group {
                    if busy {
                        ProgressView().tint(.black)
                    } else {
                        Text("Sign In").font(.headline)
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: 46)
                .foregroundStyle(.black)
                .background(Capsule().fill(.white))
            }
            .buttonStyle(.plain)
            .disabled(!canSubmit)

            Button("Set up from another device…") {
                showPairSheet = true
            }
            .font(.subheadline.weight(.medium))
            .padding(.top, 4)
        }
        .padding(24)
        .glassCard(radius: 22)
    }

    private func signIn() {
        busy = true
        error = nil
        let parsedHeaders = model.core.parseHeaders(raw: headersRaw)
        let activeUser = authMode == .apiKey ? "" : username
        let activeSecret = authMode == .apiKey ? apiKey.trimmingCharacters(in: .whitespaces) : password
        Task {
            do {
                try await model.login(server: server, username: activeUser, password: activeSecret, headers: parsedHeaders)
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

private struct DeviceCodeSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var busy = false
    @State private var error: String?
    @State private var showScanner = false

    private func connect(with raw: String) {
        busy = true
        error = nil
        Task {
            do {
                try await model.setUpFromDevice(code: raw.trimmingCharacters(in: .whitespacesAndNewlines))
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Button {
                        showScanner = true
                    } label: {
                        Label("Scan QR Code", systemImage: "qrcode.viewfinder")
                            .frame(maxWidth: .infinity)
                    }
                    .disabled(busy)
                } footer: {
                    Text("Scan the QR code shown on another Groove device, or enter the 6-digit code below.")
                }

                Section {
                    TextField("6-digit code", text: $code)
                        .keyboardType(.numberPad)
                        .font(.title2.monospacedDigit())
                } header: {
                    Text("Setup Code")
                } footer: {
                    Text("Open Settings → Devices → Pair a new device on another Groove device on the same Wi-Fi network.")
                }

                if let error {
                    Section {
                        Text(error).foregroundStyle(.red)
                    }
                }

                Section {
                    Button {
                        connect(with: code)
                    } label: {
                        HStack {
                            Spacer()
                            if busy { ProgressView() } else { Text("Connect & Copy Settings").bold() }
                            Spacer()
                        }
                    }
                    .disabled(busy || code.filter(\.isNumber).count < 6)
                }
            }
            .navigationTitle("Set Up from Device")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .sheet(isPresented: $showScanner) {
                QRScannerSheet { scanned in
                    connect(with: scanned)
                }
            }
        }
    }
}

private enum IOSSetupScreen: Hashable {
    case step(SetupStep)
    case done

    static let all: [IOSSetupScreen] = SetupStep.entries.map { .step($0) } + [.done]
    var index: Int { Self.all.firstIndex(of: self) ?? 0 }
    var next: IOSSetupScreen? { Self.all.indices.contains(index + 1) ? Self.all[index + 1] : nil }
    var previous: IOSSetupScreen? { index > 0 ? Self.all[index - 1] : nil }
}

struct IOSSetupView: View {
    @Environment(AppModel.self) private var model
    @State private var screen: IOSSetupScreen = .all[0]
    @State private var localServer = ""
    @State private var homeWifiText = ""
    @State private var soulSyncUrl = ""
    @State private var soulSyncKey = ""
    @State private var deviceName = ""

    private var title: String {
        switch screen {
        case .step(let step): step.title
        case .done: "You're all set"
        }
    }

    private var summary: String {
        switch screen {
        case .step(let step): step.summary
        case .done: "Everything here can be changed later in Settings."
        }
    }

    private func alreadySetUp(_ step: SetupStep) -> Bool {
        _ = model.sync
        return model.connections { $0.isSetUp(step: step) }
    }

    var body: some View {
        ZStack {
            AmbientBackground(palette: .fallback, still: false).ignoresSafeArea()

            GeometryReader { geo in
                ScrollView {
                    VStack {
                        Spacer(minLength: 16)
                        card
                            .frame(maxWidth: 560)
                            .padding(.horizontal, 20)
                        Spacer(minLength: 16)
                    }
                    .frame(minHeight: geo.size.height)
                    .frame(maxWidth: .infinity)
                }
            }
        }
        .onAppear {
            localServer = model.localServer
            homeWifiText = model.homeWifi.joined(separator: ", ")
            let ss = model.core.soulSyncSettings
            soulSyncUrl = ss.url
            soulSyncKey = ss.apiKey
            deviceName = model.hub.deviceName
            // If paired from another device and settings arrived, jump straight to the summary check.
            if model.sync?.paired == true && SetupStep.entries.anySatisfy({ model.core.isSetUp(step: $0) }) {
                screen = .done
            }
        }
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 10) {
                Image(systemName: "waveform.circle.fill")
                    .font(.system(size: 22))
                    .foregroundStyle(.white)
                Text("GROOVE SETUP")
                    .font(.caption.weight(.bold))
                    .tracking(1.4)
                    .foregroundStyle(.white.opacity(0.65))
                Spacer()
                progressView
            }

            VStack(alignment: .leading, spacing: 6) {
                Text(title)
                    .font(.display(30))
                Text(summary)
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.72))
                    .fixedSize(horizontal: false, vertical: true)

                if case .step(let step) = screen, alreadySetUp(step) {
                    Label("Already set up", systemImage: "checkmark.circle.fill")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.green)
                        .padding(.top, 4)
                }
            }

            Divider().overlay(.white.opacity(0.12))

            stepBody

            Divider().overlay(.white.opacity(0.12))

            footer
        }
        .padding(28)
        .glassCard(radius: 24)
        .animation(.snappy, value: screen)
    }

    private var progressView: some View {
        let steps = SetupStep.entries.count
        let at = min(screen.index, steps)
        return HStack(spacing: 8) {
            Text(screen == .done ? "Done" : "\(at + 1) of \(steps)")
                .font(.caption.weight(.medium).monospacedDigit())
                .foregroundStyle(.white.opacity(0.65))
            HStack(spacing: 5) {
                ForEach(0..<steps, id: \.self) { i in
                    Circle()
                        .fill(.white.opacity(i <= at ? 0.95 : 0.25))
                        .frame(width: 6, height: 6)
                }
            }
        }
    }

    @ViewBuilder
    private var stepBody: some View {
        switch screen {
        case .step(let step):
            switch step {
            case .home:
                VStack(alignment: .leading, spacing: 12) {
                    setupField("Local server URL (optional)", prompt: "http://192.168.1.10:4533", text: $localServer, url: true)
                    setupField("Home Wi-Fi names (comma-separated)", prompt: "MyHomeWiFi", text: $homeWifiText)
                    Button {
                        model.wifiProvider?.requestAccess()
                        model.readWifi()
                    } label: {
                        Label(
                            model.wifiName.flatMap { $0.isEmpty ? nil : "Connected to \($0)" } ?? "Allow Wi-Fi Name Access",
                            systemImage: "wifi"
                        )
                        .font(.subheadline.weight(.medium))
                    }
                    .buttonStyle(.bordered)
                    .tint(.white)
                }
            case .speakers:
                VStack(alignment: .leading, spacing: 12) {
                    if model.castTargets.isEmpty {
                        Text(model.castSearching ? "Searching for speakers on your network…" : "No local speakers found yet.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    } else {
                        VStack(alignment: .leading, spacing: 8) {
                            ForEach(model.castTargets, id: \.id) { target in
                                HStack(spacing: 10) {
                                    Image(systemName: "hifispeaker.fill")
                                        .foregroundStyle(.white.opacity(0.85))
                                    Text(target.name)
                                        .font(.subheadline.weight(.medium))
                                    Spacer()
                                    Image(systemName: "checkmark.circle.fill")
                                        .foregroundStyle(.green)
                                }
                                .padding(12)
                                .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 12))
                            }
                        }
                    }
                    Button {
                        model.findSpeakers()
                    } label: {
                        Label(model.castSearching ? "Scanning…" : "Scan Local Speakers", systemImage: "antenna.radiowaves.left.and.right")
                            .font(.subheadline.weight(.medium))
                    }
                    .buttonStyle(.bordered)
                    .tint(.white)
                    .disabled(model.castSearching)
                }
            case .discover:
                VStack(alignment: .leading, spacing: 12) {
                    setupField("SoulSync URL (optional)", prompt: "https://soulsync.example.com", text: $soulSyncUrl, url: true)
                    setupField("SoulSync API Key", prompt: "Paste API key", text: $soulSyncKey, secure: true)
                }
            default:
                VStack(alignment: .leading, spacing: 12) {
                    setupField("This device's name", prompt: "My iPad", text: $deviceName)
                    if model.sync?.paired == true {
                        Label("Paired with your other Groove devices", systemImage: "checkmark.circle.fill")
                            .font(.subheadline)
                            .foregroundStyle(.green)
                    } else {
                        Text("You can pair additional devices anytime in Settings → Devices.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        case .done:
            VStack(alignment: .leading, spacing: 12) {
                if model.sync?.paired == true {
                    HStack(spacing: 10) {
                        Image(systemName: "checkmark.seal.fill")
                            .foregroundStyle(.green)
                        Text("Settings synced from your other Groove device.")
                            .font(.subheadline.weight(.medium))
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.green.opacity(0.14), in: RoundedRectangle(cornerRadius: 12))
                }
                ForEach(SetupStep.entries, id: \.self) { step in
                    let done = alreadySetUp(step)
                    HStack(spacing: 12) {
                        Image(systemName: done ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(done ? Color.green : Color.white.opacity(0.35))
                            .font(.title3)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(step.title)
                                .font(.subheadline.weight(.semibold))
                            Text(done ? "Set up" : "Not set up — you can configure this in Settings")
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.6))
                        }
                        Spacer()
                        Button(done ? "Edit" : "Set up") {
                            screen = .step(step)
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.bordered)
                        .tint(.white)
                    }
                    .padding(12)
                    .background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
                }
            }
        }
    }

    private var footer: some View {
        HStack(spacing: 12) {
            if let previous = screen.previous {
                Button {
                    screen = previous
                } label: {
                    Label("Back", systemImage: "chevron.left")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.plain)
                .foregroundStyle(.white.opacity(0.8))
            }

            if screen != .done {
                Button("Set up later") {
                    saveCurrentFields()
                    model.core.finishSetup()
                }
                .buttonStyle(.plain)
                .font(.footnote)
                .foregroundStyle(.white.opacity(0.55))
            }

            Spacer()

            if screen == .done {
                Button {
                    saveCurrentFields()
                    model.core.finishSetup()
                } label: {
                    Text("Start Listening")
                        .font(.headline)
                        .foregroundStyle(.black)
                        .padding(.horizontal, 28)
                        .frame(height: 46)
                        .background(Capsule().fill(.white))
                }
                .buttonStyle(.plain)
            } else {
                Button {
                    if let next = screen.next { screen = next }
                } label: {
                    Text("Skip")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.85))
                        .padding(.horizontal, 18)
                        .frame(height: 42)
                        .overlay(Capsule().strokeBorder(.white.opacity(0.28)))
                }
                .buttonStyle(.plain)

                Button {
                    saveCurrentFields()
                    if let next = screen.next { screen = next }
                } label: {
                    Text("Continue")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.black)
                        .padding(.horizontal, 22)
                        .frame(height: 42)
                        .background(Capsule().fill(.white))
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func setupField(_ label: String, prompt: String, text: Binding<String>, url: Bool = false, secure: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(.caption.weight(.medium))
                .foregroundStyle(.white.opacity(0.65))
            Group {
                if secure {
                    SecureField(text: text, prompt: Text(verbatim: prompt)) { Text(label) }
                } else {
                    TextField(text: text, prompt: Text(verbatim: prompt)) { Text(label) }
                }
            }
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .keyboardType(url ? .URL : .default)
            .padding(12)
            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
        }
    }

    private func saveCurrentFields() {
        let trimmedLocal = localServer.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedLocal.isEmpty && trimmedLocal != model.localServer {
            model.core.saveLocalServer(url: trimmedLocal)
        }
        let wifis = homeWifiText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if !wifis.isEmpty && wifis != model.homeWifi {
            model.saveHomeWifi(wifis)
        }
        let ssUrl = soulSyncUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let currentSS = model.core.soulSyncSettings
        if !ssUrl.isEmpty && !soulSyncKey.isEmpty && (ssUrl != currentSS.url || soulSyncKey != currentSS.apiKey) {
            model.core.saveSoulSync(url: ssUrl, apiKey: soulSyncKey)
        }
        let trimmedDevice = deviceName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedDevice.isEmpty && trimmedDevice != model.hub.deviceName {
            model.saveDeviceName(trimmedDevice)
        }
    }
}

private extension Sequence {
    func anySatisfy(_ predicate: (Element) -> Bool) -> Bool {
        contains(where: predicate)
    }
}
