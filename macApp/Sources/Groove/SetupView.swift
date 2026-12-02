import GrooveCore
import SwiftUI

/// Where setup is: one of the core's steps, then the summary.
enum SetupScreen: Hashable {
    case step(SetupStep)
    case done

    static let all: [SetupScreen] = SetupStep.entries.map { .step($0) } + [.done]

    var index: Int { Self.all.firstIndex(of: self) ?? 0 }
    var next: SetupScreen? { Self.all.indices.contains(index + 1) ? Self.all[index + 1] : nil }
    var previous: SetupScreen? { index > 0 ? Self.all[index - 1] : nil }
}

/// The optional steps shown in the main window after signing in, until finished or put off.
struct SetupView: View {
    @Environment(AppModel.self) private var model
    @State private var screen = SetupScreen.all[0]
    @State private var deviceName = ""
    @State private var formHeight: CGFloat = 320

    var body: some View {
        ZStack {
            AuroraBackground().ignoresSafeArea()
            WindowDragArea().ignoresSafeArea()
            card
                .frame(maxWidth: 640)
                .padding(40)
        }
        .environment(\.colorScheme, .dark)
        .toolbar(removing: .title)
        .toolbarBackgroundVisibility(.hidden, for: .windowToolbar)
        .onAppear { deviceName = model.hub.deviceName }
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                LogoMark(size: 22)
                Kicker(text: "Groove setup", size: 10).foregroundStyle(.white.opacity(0.6))
                Spacer()
                progress
            }
            Text(title).font(.display(30)).padding(.top, 18)
            Text(summary)
                .font(.system(size: 14))
                .foregroundStyle(.white.opacity(0.7))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
            if case .step(let step) = screen, alreadySetUp(step) {
                Label("Already set up", systemImage: "checkmark.circle.fill")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(.green)
                    .padding(.top, 10)
            }
            content
                .padding(.top, 12)
                .padding(.horizontal, -20)
            footer
        }
        .padding(32)
        .glassCard()
        .animation(.snappy, value: screen)
    }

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

    private var progress: some View {
        let steps = SetupStep.entries.count
        let at = min(screen.index, steps)
        return HStack(spacing: 8) {
            Text(screen == .done ? "Done" : "\(at + 1) of \(steps)")
                .font(.system(size: 11, weight: .medium).monospacedDigit())
                .foregroundStyle(.white.opacity(0.6))
            HStack(spacing: 5) {
                ForEach(0..<steps, id: \.self) { i in
                    Circle().fill(.white.opacity(i <= at ? 0.95 : 0.25)).frame(width: 6, height: 6)
                }
            }
        }
    }

    private func alreadySetUp(_ step: SetupStep) -> Bool {
        _ = model.sync
        return model.connections { $0.isSetUp(step: step) }
    }

    @ViewBuilder private var content: some View {
        switch screen {
        case .step(let step):
            // Hugs its rows, and scrolls only when the window is too short for them.
            Form { stepContent(step) }
                .formStyle(.grouped)
                .scrollContentBackground(.hidden)
                .scrollBounceBehavior(.basedOnSize)
                .onScrollGeometryChange(for: CGFloat.self, of: { $0.contentSize.height }) { _, h in
                    withAnimation(.snappy) { formHeight = h }
                }
                .frame(minHeight: 160, idealHeight: formHeight, maxHeight: formHeight)
                .id(step)
        case .done:
            VStack(alignment: .leading, spacing: 14) {
                ForEach(SetupStep.entries, id: \.self) { step in
                    let done = alreadySetUp(step)
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Image(systemName: done ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(done ? Color.green : Color.white.opacity(0.4))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(step.title).font(.system(size: 15, weight: .semibold))
                            Text(done ? "Set up" : "Not set up – you can do this in Settings")
                                .font(.system(size: 12))
                                .foregroundStyle(.white.opacity(0.6))
                        }
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
        }
    }

    @ViewBuilder private func stepContent(_ step: SetupStep) -> some View {
        switch step {
        case .home: HomeStep()
        case .speakers: SpeakersStep()
        case .discover: DiscoverStep()
        default: DevicesStep(name: $deviceName)
        }
    }

    private var footer: some View {
        HStack(spacing: 14) {
            if let previous = screen.previous {
                Button { go(previous) } label: {
                    Label("Back", systemImage: "chevron.left").font(.system(size: 13, weight: .medium))
                }
                .buttonStyle(.plain)
                .foregroundStyle(.white.opacity(0.75))
            }
            if screen != .done {
                Button("Set up later") { model.core.finishSetup() }
                    .buttonStyle(.plain)
                    .font(.system(size: 12))
                    .foregroundStyle(.white.opacity(0.55))
            }
            Spacer()
            if screen == .done {
                PrimaryPill(title: "Start listening", width: 240) { model.core.finishSetup() }
                    .keyboardShortcut(.defaultAction)
            } else {
                Button { if let next = screen.next { go(next) } } label: {
                    Text("SKIP").font(.kicker(12)).tracking(1.4)
                        .foregroundStyle(.white.opacity(0.85))
                        .padding(.horizontal, 22)
                        .frame(height: 46)
                        .overlay(Capsule().strokeBorder(.white.opacity(0.3)))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                PrimaryPill(title: "Continue", width: 180) {
                    if screen == .step(.devices) { saveDeviceName() }
                    if let next = screen.next { go(next) }
                }
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(.top, 16)
    }

    private func go(_ next: SetupScreen) {
        if screen == .step(.devices), model.sync?.code != nil { model.core.sync.stopPairing() }
        screen = next
    }

    private func saveDeviceName() {
        let name = deviceName.trimmingCharacters(in: .whitespaces)
        if !name.isEmpty, name != model.hub.deviceName { model.saveDeviceName(name) }
    }
}

private struct HomeStep: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            HomeWifiRows()
        } header: {
            Text("Home Wi-Fi")
        } footer: {
            Footer("Groove uses local addresses only on your home Wi-Fi. macOS needs Location access to read the Wi-Fi name.")
        }
        Section {
            LocalServerConnection()
        } header: {
            Text("Navidrome at home")
        } footer: {
            Footer("Your server's address on the home network, e.g. http://192.168.1.10:4533. Faster, and music keeps playing when the internet is down.")
        }
        .onAppear {
            model.wifi.requestAccess()
            model.readWifi()
        }
    }
}

private struct SpeakersStep: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            SpeakerRows()
        } header: {
            Text("Speakers on your network")
        } footer: {
            Footer("Turn a speaker off to leave it out of Play On.")
        }
        .onAppear { model.findSpeakers() }
        Section {
            HomeAssistantConnection()
        } header: {
            Text("Home Assistant (optional)")
        } footer: {
            Footer("Adds Music Assistant speakers, and lets you keep playing on them away from home.")
        }
        if model.connections({ $0.cast.homeAssistant.configured }) {
            Section {
                LeavingHomePicker()
            } footer: {
                Footer("When this Mac leaves your home Wi-Fi while playing on a speaker.")
            }
        }
    }
}

private struct DiscoverStep: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var model = model
        let (soulSync, spotify, youTube) = model.connections { ($0.soulSyncSettings.configured, $0.spotifyConfigured, $0.youTubeConfigured) }
        Section {
            ServiceDisclosure(name: "SoulSync", detail: "Find and request music you don't own yet", configured: soulSync) {
                SoulSyncConnection()
                Toggle("Show missing music", isOn: $model.showMissing).disabled(model.soulSync == nil)
            }
        }
        Section {
            ServiceDisclosure(name: "Spotify", detail: "Share songs and albums as Spotify links", configured: spotify) {
                SpotifyConnection()
            }
        }
        Section {
            ServiceDisclosure(name: "YouTube Music", detail: "Share songs and albums as YouTube Music links", configured: youTube) {
                YouTubeConnection()
            }
        } footer: {
            Footer("All optional. The ⓘ button shows where to get each key.")
        }
    }
}

/// A collapsed service whose header row expands its connection rows into the same section.
private struct ServiceDisclosure<Content: View>: View {
    let name: String
    let detail: String
    let configured: Bool
    @ViewBuilder let content: Content
    @State private var expanded = false

    var body: some View {
        Group {
            HStack(spacing: 10) {
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .rotationEffect(.degrees(expanded ? 90 : 0))
                ServiceLabel(name: name, detail: detail, configured: configured, showStatus: !expanded)
            }
            .contentShape(Rectangle())
            .onTapGesture { withAnimation(.snappy) { expanded.toggle() } }
            if expanded { content }
        }
    }
}

private struct ServiceLabel: View {
    let name: String
    let detail: String
    let configured: Bool
    var showStatus = true

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if showStatus { StatusLine(status: configured ? .connected("") : .notSetUp) }
        }
    }
}

private struct DevicesStep: View {
    @Environment(AppModel.self) private var model
    @Binding var name: String

    var body: some View {
        Section {
            DeviceNameField(name: $name, showSave: false)
        } header: {
            Text("This device")
        } footer: {
            Footer("Groove Connect moves playback between your devices, and lets one be a remote for another.")
        }
        Section {
            PairingRows()
            HStack {
                Spacer()
                if model.sync?.code != nil {
                    Button("Cancel") { model.core.sync.stopPairing() }
                } else {
                    Button("Add another device") { model.core.sync.startPairing() }
                }
            }
        } header: {
            Text("Share settings with another device")
        } footer: {
            Footer("Your other devices get the sign-in, home addresses and connections from this one, directly over the same network.")
        }
    }
}
