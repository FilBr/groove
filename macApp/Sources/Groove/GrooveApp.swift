import AppKit
import GrooveKit
import SwiftUI

@main
struct GrooveApp: App {
    @NSApplicationDelegateAdaptor private var delegate: AppDelegate
    @State private var model = AppModel(wifi: WifiName())

    init() {
        setvbuf(stdout, nil, _IOLBF, 0)
        // API replies are cached by the core; without this every Continuity poll is also written to disk.
        URLCache.shared = URLCache(memoryCapacity: 4 << 20, diskCapacity: 0)
        ScrollBench.startIfRequested()
    }

    var body: some Scene {
        Window("Groove", id: "main") {
            RootView()
                .environment(model)
                .frame(minWidth: 960, minHeight: 600)
                .tint(model.palette.accentColor)
                .preferredColorScheme(.dark)
                .onAppear {
                    model.installMacLifecycle()
                    model.onInstallUpdate = { [model] path in AppUpdateInstaller.install(dmgPath: path, model: model) }
                    installSpaceKey()
                    delegate.saveSession = { [model] in try? await model.core.saveSession() }
                    DispatchQueue.main.async { WindowButtons.inset() }
                }
        }
        .defaultSize(width: 1200, height: 800)
        .windowStyle(.hiddenTitleBar)
        .commands {
            CommandGroup(before: .sidebar) {
                Button("Refresh") { model.refreshLibrary(clearImages: true) }.keyboardShortcut("r")
                    .disabled(model.client == nil)
                Divider()
            }
            CommandMenu("Playback") {
                Button(model.now.playing ? "Pause" : "Play") { model.toggle() }
                    .disabled(model.current == nil)
                Button("Next") { model.next() }.keyboardShortcut(.rightArrow, modifiers: .command)
                Button("Previous") { model.previous() }.keyboardShortcut(.leftArrow, modifiers: .command)
                Divider()
                Toggle("Shuffle", isOn: Binding(get: { model.now.shuffle }, set: { _ in model.toggleShuffle() }))
                    .keyboardShortcut("s", modifiers: [.command, .control])
                Button(model.now.repeat == RepeatMode.shared.OFF ? "Repeat All" : model.now.repeat == RepeatMode.shared.ALL ? "Repeat One" : "Repeat Off") { model.cycleRepeat() }
                    .keyboardShortcut("r", modifiers: [.command, .control])
                Divider()
                Menu("Play On") {
                    Toggle("This Mac", isOn: Binding(get: { model.playingHere }, set: { _ in model.playHere() }))
                    ForEach(model.devices.filter { $0.id != model.deviceId }, id: \.id) { device in
                        Toggle(device.name, isOn: Binding(
                            get: { device.id == model.activeDeviceId && model.castTarget == nil },
                            set: { _ in model.playOn(device) }
                        ))
                    }
                    if !model.castTargets.isEmpty { Divider() }
                    ForEach(model.castTargets, id: \.id) { target in
                        Toggle(target.name, isOn: Binding(
                            get: { target.id == model.castTarget?.id },
                            set: { on in on ? model.castTo(target) : model.playHere() }
                        ))
                    }
                }
            }
        }

        Settings {
            SettingsView().environment(model)
        }
    }

    /// Space toggles playback unless a text field is being edited.
    private func installSpaceKey() {
        NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [model] event in
            let mods = event.modifierFlags.intersection(.deviceIndependentFlagsMask)
            guard event.keyCode == 49, mods.isEmpty, !(NSApp.keyWindow?.firstResponder is NSText) else { return event }
            MainActor.assumeIsolated { model.toggle() }
            return nil
        }
    }
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    var saveSession: (@MainActor () async -> Void)?

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { false }

    /// Holds the quit for up to ~2 s so the queue and position reach Navidrome.
    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        guard let saveSession else { return .terminateNow }
        Task { @MainActor in
            await saveSession()
            sender.reply(toApplicationShouldTerminate: true)
        }
        return .terminateLater
    }
}

/// Nudges the traffic lights down and in so they sit inside the floating sidebar card.
@MainActor
enum WindowButtons {
    static let offset = CGSize(width: 14, height: 12)
    private static var observed = Set<ObjectIdentifier>()
    private static var layouts: [ObjectIdentifier: (height: CGFloat, origins: [CGPoint])] = [:]

    static func inset() {
        for window in NSApp.windows where window.styleMask.contains(.titled) && !(window is NSPanel) {
            apply(window)
            let key = ObjectIdentifier(window)
            guard !observed.contains(key) else { continue }
            observed.insert(key)
            let names: [Notification.Name] = [
                NSWindow.didResizeNotification, NSWindow.didEndLiveResizeNotification,
                NSWindow.didExitFullScreenNotification, NSWindow.didBecomeKeyNotification,
                NSWindow.didResignKeyNotification, NSWindow.didChangeScreenNotification,
            ]
            for name in names {
                NotificationCenter.default.addObserver(forName: name, object: window, queue: .main) { note in
                    MainActor.assumeIsolated { if let w = note.object as? NSWindow { apply(w) } }
                }
            }
        }
    }

    private static func apply(_ window: NSWindow) {
        guard !window.styleMask.contains(.fullScreen) else { return }
        let buttons = [NSWindow.ButtonType.closeButton, .miniaturizeButton, .zoomButton].compactMap { window.standardWindowButton($0) }
        guard let container = buttons.first?.superview?.superview else { return }
        let key = ObjectIdentifier(window)
        // Remember AppKit's own layout once, then always place relative to it.
        if layouts[key] == nil { layouts[key] = (container.frame.height, buttons.map(\.frame.origin)) }
        let base = layouts[key]!
        let height = base.height + offset.height
        container.frame = NSRect(x: 0, y: window.frame.height - height, width: window.frame.width, height: height)
        buttons.first?.superview?.frame = container.bounds
        for (button, origin) in zip(buttons, base.origins) {
            button.setFrameOrigin(NSPoint(x: origin.x + offset.width, y: origin.y))
        }
    }
}
