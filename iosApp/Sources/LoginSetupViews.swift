import GrooveKit
import SwiftUI

struct IOSLoginView: View {
    @Environment(AppModel.self) private var model
    @State private var server = ""
    @State private var username = ""
    @State private var password = ""
    @State private var headersRaw = ""
    @State private var showHeaders = false
    @State private var showPairSheet = false
    @State private var busy = false
    @State private var error: String?

    private var looksLikeApiKey: Bool {
        password.trimmingCharacters(in: .whitespaces).hasPrefix(Credentials.companion.API_KEY_PREFIX)
    }

    var body: some View {
        ZStack {
            AmbientBackground(palette: .fallback, still: false).ignoresSafeArea()

            ScrollView {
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
                    .padding(.top, 36)

                    VStack(spacing: 14) {
                        TextField("Server URL (https://music.example.com)", text: $server)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .padding(12)
                            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

                        TextField(looksLikeApiKey ? "Username (optional with API key)" : "Username", text: $username)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(12)
                            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

                        SecureField("Password or Navidrome API key", text: $password)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(12)
                            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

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
                        .disabled(busy || server.trimmingCharacters(in: .whitespaces).isEmpty || password.isEmpty)

                        Button("Set up from another device…") {
                            showPairSheet = true
                        }
                        .font(.subheadline.weight(.medium))
                        .padding(.top, 4)
                    }
                    .padding(22)
                    .glassCard(radius: 22)
                    .frame(maxWidth: 440)
                }
                .padding(.horizontal, 24)
            }
        }
        .sheet(isPresented: $showPairSheet) {
            DeviceCodeSheet()
                .environment(model)
                .preferredColorScheme(.dark)
        }
    }

    private func signIn() {
        busy = true
        error = nil
        let parsedHeaders = model.core.parseHeaders(raw: headersRaw)
        Task {
            do {
                try await model.login(server: server, username: username, password: password, headers: parsedHeaders)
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

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("6-digit code", text: $code)
                        .keyboardType(.numberPad)
                        .font(.title2.monospacedDigit())
                } header: {
                    Text("Setup Code")
                } footer: {
                    Text("Open Settings -> Devices -> Pair a new device on another Groove device on the same Wi-Fi network.")
                }

                if let error {
                    Section {
                        Text(error).foregroundStyle(.red)
                    }
                }

                Section {
                    Button {
                        busy = true
                        error = nil
                        Task {
                            do {
                                try await model.setUpFromDevice(code: code.trimmingCharacters(in: .whitespacesAndNewlines))
                                dismiss()
                            } catch {
                                self.error = error.localizedDescription
                            }
                            busy = false
                        }
                    } label: {
                        HStack {
                            Spacer()
                            if busy { ProgressView() } else { Text("Connect & Copy Settings").bold() }
                            Spacer()
                        }
                    }
                    .disabled(busy || code.trimmingCharacters(in: .whitespacesAndNewlines).count < 6)
                }
            }
            .navigationTitle("Set Up from Device")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }
}

struct IOSSetupView: View {
    @Environment(AppModel.self) private var model
    @State private var localServer = ""
    @State private var homeWifiText = ""
    @State private var soulSyncUrl = ""
    @State private var soulSyncKey = ""

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Local server URL (optional)", text: $localServer)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("Home Wi-Fi name (optional)", text: $homeWifiText)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("Request Wi-Fi Name Access") {
                        model.wifiProvider?.requestAccess()
                        model.readWifi()
                    }
                } header: {
                    Text("Home Network")
                } footer: {
                    Text("When on your home Wi-Fi, Groove switches automatically to your local server address.")
                }

                Section {
                    if model.castTargets.isEmpty {
                        Text(model.castSearching ? "Searching for speakers…" : "No speakers found yet.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(model.castTargets, id: \.id) { target in
                            Label(target.name, systemImage: "hifispeaker.fill")
                        }
                    }
                    Button("Scan Local Speakers") { model.findSpeakers() }
                } header: {
                    Text("Speakers")
                }

                Section {
                    TextField("SoulSync URL (optional)", text: $soulSyncUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("SoulSync API Key", text: $soulSyncKey)
                } header: {
                    Text("Discovery (SoulSync)")
                }

                Section {
                    Button {
                        applyAndFinish()
                    } label: {
                        HStack {
                            Spacer()
                            Text("Start Listening").bold()
                            Spacer()
                        }
                    }
                }
            }
            .navigationTitle("Welcome to Groove")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Skip") { model.core.finishSetup() }
                }
            }
            .onAppear {
                localServer = model.localServer
                homeWifiText = model.homeWifi.joined(separator: ", ")
                let ss = model.core.soulSyncSettings
                soulSyncUrl = ss.url
                soulSyncKey = ss.apiKey
            }
        }
    }

    private func applyAndFinish() {
        let trimmedLocal = localServer.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedLocal.isEmpty { model.core.saveLocalServer(url: trimmedLocal) }
        let wifis = homeWifiText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if !wifis.isEmpty { model.saveHomeWifi(wifis) }
        let ssUrl = soulSyncUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        if !ssUrl.isEmpty && !soulSyncKey.isEmpty {
            model.core.saveSoulSync(url: ssUrl, apiKey: soulSyncKey)
        }
        model.core.finishSetup()
    }
}
