import SwiftUI
import GrooveCore

struct LoginView: View {
    private enum AuthMode: String, CaseIterable {
        case password = "Password"
        case apiKey = "API key"
    }

    @Environment(AppModel.self) private var model
    @State private var server = ""
    @State private var authMode: AuthMode = .password
    @State private var username = ""
    @State private var password = ""
    @State private var apiKey = ""
    @State private var headers = ""
    @State private var showAdvanced = false
    @State private var error: String?
    @State private var busy = false
    @State private var fromDevice = false
    @State private var code = ""

    private var usingKey: Bool { authMode == .apiKey || password.trimmingCharacters(in: .whitespaces).hasPrefix(Credentials.companion.API_KEY_PREFIX) }
    private var canSubmit: Bool {
        guard !busy, !blank(server) else { return false }
        return authMode == .apiKey ? !blank(apiKey) : ((!blank(username) || usingKey) && !blank(password))
    }

    private func blank(_ s: String) -> Bool { s.trimmingCharacters(in: .whitespaces).isEmpty }

    var body: some View {
        ZStack {
            AuroraBackground().ignoresSafeArea()
            WindowDragArea().ignoresSafeArea()

            HStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 10) {
                        LogoMark(size: 30)
                        Kicker(text: "Groove", size: 11)
                    }
                    Spacer()
                    // Largest size that keeps each word whole in the column.
                    ViewThatFits(in: .horizontal) {
                        ForEach([76, 64, 54, 46, 38], id: \.self) { size in
                            Text("Your library,\neverywhere.")
                                .font(.display(CGFloat(size), weight: .black))
                                .lineSpacing(-10)
                                .fixedSize()
                        }
                    }
                    .shadow(color: .black.opacity(0.25), radius: 20, y: 6)
                    Rectangle().fill(.white).frame(width: 64, height: 4).padding(.top, 28)
                    Text("Stream your Navidrome collection and pass playback between your Mac, phone and PC without missing a beat.")
                        .font(.system(size: 16))
                        .foregroundStyle(.white.opacity(0.75))
                        .lineSpacing(3)
                        .frame(maxWidth: 420, alignment: .leading)
                        .padding(.top, 22)
                    Spacer()
                    Kicker(text: "Navidrome · OpenSubsonic", size: 9).foregroundStyle(.white.opacity(0.5))
                }
                .padding(.horizontal, 64)
                .padding(.vertical, 52)
                .frame(maxWidth: .infinity, alignment: .leading)

                form
                    .frame(width: 380)
                    .padding(.trailing, 64)
            }
        }
        .environment(\.colorScheme, .dark)
        .toolbar(removing: .title)
        .toolbarBackgroundVisibility(.hidden, for: .windowToolbar)
        .onAppear {
            guard server.isEmpty, let saved = model.core.savedServer else { return }
            server = saved.url
            username = saved.username
            headers = saved.headers
        }
    }

    private var form: some View {
        VStack(alignment: .leading, spacing: 0) {
            Kicker(text: "Sign in").foregroundStyle(.white.opacity(0.6))
            Text("Connect to Navidrome").font(.display(28)).padding(.top, 8)

            VStack(spacing: 14) {
                LoginField(label: "Server", icon: "globe", prompt: "https://music.example.com", text: $server)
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
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(selected ? .black : .white.opacity(0.75))
                                .frame(maxWidth: .infinity)
                                .frame(height: 30)
                                .background(RoundedRectangle(cornerRadius: 8).fill(selected ? Color.white : Color.clear))
                                .contentShape(RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(3)
                .background(RoundedRectangle(cornerRadius: 10).fill(.white.opacity(0.08)))
                .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(.white.opacity(0.12)))

                if authMode == .password {
                    LoginField(label: "Username", icon: "person", prompt: "you", text: $username)
                    LoginField(label: "Password", icon: "lock", prompt: "••••••••", text: $password, secure: true)
                } else {
                    LoginField(label: "API key", icon: "key", prompt: Credentials.companion.API_KEY_PREFIX + "…", text: $apiKey, secure: true)
                    Text("Create one in Navidrome → Players → this device. Safer than your password and revocable per device.")
                        .font(.system(size: 11))
                        .foregroundStyle(.white.opacity(0.6))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding(.top, 26)

            Button { withAnimation(.snappy) { showAdvanced.toggle() } } label: {
                HStack(spacing: 6) {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 9, weight: .bold))
                        .rotationEffect(.degrees(showAdvanced ? 90 : 0))
                    Text("Custom headers").font(.system(size: 12, weight: .medium))
                }
                .foregroundStyle(.white.opacity(0.6))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.top, 16)

            if showAdvanced {
                LoginField(label: "One per line", icon: "list.bullet", prompt: "Header-Name: value", text: $headers, multiline: true)
                    .padding(.top, 10)
                    .transition(.opacity.combined(with: .move(edge: .top)))
            }

            if let error {
                Label(error, systemImage: "exclamationmark.circle.fill")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(Color(red: 1, green: 0.55, blue: 0.5))
                    .padding(.top, 14)
            }

            PrimaryPill(title: busy ? "Connecting" : "Connect", busy: busy, enabled: canSubmit, action: connect)
                .keyboardShortcut(.defaultAction)
                .padding(.top, 24)

            if fromDevice {
                VStack(alignment: .leading, spacing: 10) {
                    Text("On a device that's already set up, open Settings → Devices → Pair a new device, then enter the code it shows. Both need to be on the same network.")
                        .font(.system(size: 12))
                        .foregroundStyle(.white.opacity(0.6))
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(alignment: .bottom, spacing: 10) {
                        LoginField(label: "Code", icon: "number", prompt: "123 456", text: $code)
                        Button("Join", action: join)
                            .buttonStyle(.plain)
                            .font(.kicker(11))
                            .foregroundStyle(.black)
                            .padding(.horizontal, 16)
                            .frame(height: 42)
                            .background(Capsule().fill(.white.opacity(code.filter(\.isNumber).count == 6 && !busy ? 1 : 0.4)))
                            .disabled(code.filter(\.isNumber).count != 6 || busy)
                    }
                }
                .padding(.top, 18)
                .transition(.opacity.combined(with: .move(edge: .top)))
            } else {
                Button { withAnimation(.snappy) { fromDevice = true } } label: {
                    Label("Set up with a code from another device", systemImage: "laptopcomputer.and.iphone")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(.white.opacity(0.7))
                        .frame(maxWidth: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.top, 16)
            }
        }
        .padding(32)
        .glassCard()
        .onSubmit { if canSubmit { connect() } }
    }

    private func join() {
        busy = true
        error = nil
        Task {
            do { try await model.setUpFromDevice(code: code) }
            catch { withAnimation { self.error = error.localizedDescription } }
            busy = false
        }
    }

    private func connect() {
        let trimmedKey = apiKey.trimmingCharacters(in: .whitespaces)
        if authMode == .apiKey, !trimmedKey.hasPrefix(Credentials.companion.API_KEY_PREFIX) {
            withAnimation { error = "Navidrome API keys start with \(Credentials.companion.API_KEY_PREFIX)" }
            return
        }
        busy = true
        error = nil
        let parsed = Dictionary(headers.split(separator: "\n").compactMap { line -> (String, String)? in
            guard let i = line.firstIndex(of: ":") else { return nil }
            return (line[..<i].trimmingCharacters(in: .whitespaces), line[line.index(after: i)...].trimmingCharacters(in: .whitespaces))
        }, uniquingKeysWith: { $1 })
        let loginUser = authMode == .apiKey ? "" : username
        let loginSecret = authMode == .apiKey ? trimmedKey : password
        Task {
            do { try await model.login(server: server, username: loginUser, password: loginSecret, headers: parsed) }
            catch { withAnimation { self.error = error.localizedDescription } }
            busy = false
        }
    }
}

extension View {
    /// The frosted card sign-in and setup sit on.
    func glassCard() -> some View {
        background {
            RoundedRectangle(cornerRadius: 24)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: 24).fill(.black.opacity(0.25)))
                .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(.white.opacity(0.12)))
                .shadow(color: .black.opacity(0.35), radius: 40, y: 20)
        }
    }
}

/// The white pill primary button of sign-in and setup.
struct PrimaryPill: View {
    let title: String
    var busy = false
    var enabled = true
    var arrow = true
    /// Fixed width; fills the available width when nil.
    var width: CGFloat?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            let active = enabled || busy
            HStack(spacing: 8) {
                if busy { ProgressView().controlSize(.small).tint(.black) }
                Text(title.uppercased()).font(.kicker(12)).tracking(1.4).lineLimit(1).fixedSize()
                if !busy && arrow { Image(systemName: "arrow.right").font(.system(size: 12, weight: .bold)) }
            }
            .foregroundStyle(active ? Color.black : Color.white.opacity(0.45))
            .padding(.horizontal, 22)
            .frame(minWidth: width, maxWidth: width ?? .infinity)
            .frame(height: 46)
            .background(Capsule().fill(active ? Color.white : Color.white.opacity(0.1)))
            .overlay(Capsule().strokeBorder(.white.opacity(active ? 0 : 0.15)))
            .contentShape(Capsule())
            .animation(.easeOut(duration: 0.2), value: active)
        }
        .buttonStyle(.plain)
        .disabled(!enabled || busy)
    }
}

private struct LoginField: View {
    let label: String
    let icon: String
    let prompt: String
    @Binding var text: String
    var secure = false
    var multiline = false
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Kicker(text: label, size: 8).foregroundStyle(.white.opacity(focused ? 0.9 : 0.5))
            HStack(alignment: multiline ? .top : .center, spacing: 10) {
                Image(systemName: icon)
                    .font(.system(size: 13))
                    .foregroundStyle(.white.opacity(focused ? 0.9 : 0.45))
                    .frame(width: 16)
                    .padding(.top, multiline ? 2 : 0)
                Group {
                    if secure {
                        SecureField("", text: $text, prompt: Text(prompt).foregroundStyle(.white.opacity(0.3)))
                    } else if multiline {
                        TextField("", text: $text, prompt: Text(prompt).foregroundStyle(.white.opacity(0.3)), axis: .vertical)
                            .lineLimit(2...4)
                    } else {
                        TextField("", text: $text, prompt: Text(prompt).foregroundStyle(.white.opacity(0.3)))
                    }
                }
                .textFieldStyle(.plain)
                .font(.system(size: 14))
                .focused($focused)
                .autocorrectionDisabled()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(RoundedRectangle(cornerRadius: 12).fill(.white.opacity(focused ? 0.12 : 0.07)))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(.white.opacity(focused ? 0.55 : 0.1), lineWidth: 1))
            .animation(.easeOut(duration: 0.15), value: focused)
        }
    }
}

/// Slowly drifting mesh gradient in deep, warm tones.
struct AuroraBackground: View {
    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 30)) { context in
            let t = Float(context.date.timeIntervalSince(animationClockStart))
            MeshGradient(
                width: 3, height: 3,
                points: [
                    [0, 0], [0.5 + 0.15 * sin(t * 0.21), 0], [1, 0],
                    [0, 0.5 + 0.2 * cos(t * 0.17)], [0.5 + 0.2 * sin(t * 0.13), 0.5 + 0.2 * cos(t * 0.19)], [1, 0.5 + 0.2 * sin(t * 0.23)],
                    [0, 1], [0.5 + 0.15 * cos(t * 0.15), 1], [1, 1],
                ],
                colors: [
                    Color(red: 0.07, green: 0.06, blue: 0.16), Color(red: 0.24, green: 0.08, blue: 0.30), Color(red: 0.10, green: 0.07, blue: 0.20),
                    Color(red: 0.42, green: 0.12, blue: 0.28), Color(red: 0.86, green: 0.36, blue: 0.22), Color(red: 0.20, green: 0.10, blue: 0.34),
                    Color(red: 0.05, green: 0.05, blue: 0.10), Color(red: 0.30, green: 0.10, blue: 0.22), Color(red: 0.06, green: 0.08, blue: 0.18),
                ]
            )
        }
        .overlay(LinearGradient(colors: [.black.opacity(0.35), .clear, .black.opacity(0.25)], startPoint: .leading, endPoint: .trailing))
    }
}

struct LogoMark: View {
    var size: CGFloat = 30

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.28).fill(.white)
            HStack(alignment: .bottom, spacing: size * 0.07) {
                ForEach([0.45, 0.8, 0.6, 1.0], id: \.self) { h in
                    Capsule().fill(.black).frame(width: size * 0.1, height: size * 0.55 * h)
                }
            }
        }
        .frame(width: size, height: size)
    }
}
