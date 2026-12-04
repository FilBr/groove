import AppKit
import GrooveKit
import SwiftUI

/// Section heading with optional trailing controls and macOS Route navigation.
struct SectionHeader<Trailing: View>: View {
    let title: String
    var route: Route?
    @ViewBuilder var trailing: () -> Trailing
    @State private var hover = false

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 14) {
            if let route {
                NavigationLink(value: route) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(title).font(.display(28))
                        Image(systemName: "chevron.right")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.secondary)
                            .offset(x: hover ? 3 : 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { inside in withAnimation(.easeOut(duration: 0.15)) { hover = inside } }
                .help("See all")
            } else {
                Text(title).font(.display(28))
            }
            Spacer()
            trailing()
        }
    }
}

extension SectionHeader where Trailing == EmptyView {
    init(title: String) {
        self.init(title: title) { EmptyView() }
    }
}

extension AppModel {
    func installMacLifecycle() {
        for (name, active) in [(NSApplication.didBecomeActiveNotification, true), (NSApplication.didResignActiveNotification, false)] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.core.focused = active }
            }
        }
        NotificationCenter.default.addObserver(forName: NSApplication.didChangeOcclusionStateNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.core.foreground = NSApp.occlusionState.contains(.visible) }
        }
    }

    func newPlaylist(_ songs: [Song]) {
        let alert = NSAlert()
        alert.messageText = "New Playlist"
        alert.informativeText = songs.count == 1 ? "With “\(songs[0].title)”." : "With \(Self.tracks(songs.count))."
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 260, height: 24))
        field.placeholderString = "Playlist name"
        alert.accessoryView = field
        alert.addButton(withTitle: "Create")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = field
        guard alert.runModal() == .alertFirstButtonReturn else { return }
        createPlaylist(name: field.stringValue, songs: songs)
    }
}
