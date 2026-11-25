import AppKit
import NaviCore
import SwiftUI

/// Floating glass navigation panel that collapses to a rail of icons and covers.
struct Sidebar: View {
    @Environment(AppModel.self) private var model
    let selection: SidebarItem
    let playlists: [Playlist]
    let compact: Bool
    let select: (SidebarItem) -> Void
    @AppStorage("playlistsExpanded") private var playlistsExpanded = true
    @State private var tip: (title: String, midY: CGFloat)?
    @State private var dock = DockPointer()

    private var magnifier: DockPointer? { compact ? dock : nil }

    static let fullWidth: CGFloat = 232
    static let compactWidth: CGFloat = 72

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 2) {
                    row("Home", icon: "square.grid.2x2", item: .home)

                    SidebarHeading(title: "Library", compact: compact).dockShift(magnifier)
                    row("Albums", icon: "square.stack", item: .albums)
                    row("Artists", icon: "music.mic", item: .artists)
                    row("Playlists", icon: "music.note.list", item: .playlists)
                    row("Downloads", icon: "arrow.down.circle", item: .downloads)

                    if !playlists.isEmpty {
                        Button { withAnimation(.snappy) { playlistsExpanded.toggle() } } label: {
                            HStack {
                                SidebarHeading(title: "Your playlists", compact: compact)
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 9, weight: .bold))
                                    .rotationEffect(.degrees(playlistsExpanded ? 90 : 0))
                                    .foregroundStyle(.white.opacity(0.45))
                                    .padding(.top, 18)
                                    .padding(.trailing, 10)
                                    .opacity(compact ? 0 : 1)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(!compact)
                        .dockShift(magnifier)

                        if playlistsExpanded {
                            ForEach(playlists, id: \.id) { p in
                                SidebarRow(title: p.name, coverArt: p.coverArt, selected: selection == .playlist(p.id), compact: compact, dock: magnifier, hoverChanged: hover) {
                                    select(.playlist(p.id))
                                }
                            }
                            .transition(.opacity)
                        }
                    }
                }
                .padding(.horizontal, 10)
                .padding(.top, 10)
                .padding(.bottom, 16)
            }
            .scrollIndicators(.never)
            .onContinuousHover(coordinateSpace: .named(Sidebar.space)) { phase in
                switch phase {
                case .active(let location):
                    if dock.y == nil {
                        withAnimation(.easeOut(duration: 0.18)) { dock.y = location.y }
                    } else {
                        dock.y = location.y
                    }
                case .ended:
                    withAnimation(.easeOut(duration: 0.25)) { dock.y = nil }
                }
            }
            .mask(VStack(spacing: 0) {
                LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: 12)
                Color.black
                LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: 12)
            })
        }
        .coordinateSpace(.named(Sidebar.space))
        .overlay(alignment: .topLeading) {
            if compact, let tip {
                SidebarTooltip(title: tip.title, midY: tip.midY, dock: dock)
                    .transition(.opacity)
                    .id(tip.title)
            }
        }
        .animation(.easeOut(duration: 0.12), value: tip?.title)
        .onChange(of: compact) { tip = nil }
    }

    static let space = "sidebar"

    private func hover(_ title: String, _ frame: CGRect?) {
        if let frame { tip = (title, frame.midY) } else if tip?.title == title { tip = nil }
    }

    private func row(_ title: String, icon: String, item: SidebarItem) -> some View {
        SidebarRow(title: title, icon: icon, selected: selection == item, compact: compact, dock: magnifier, hoverChanged: hover) { select(item) }
    }
}

/// Pointer height over the rail; kept out of the sidebar's own state so moves only redraw the rows.
@Observable final class DockPointer {
    var y: CGFloat?
}

/// Dock-style magnification: items near the pointer grow and push their neighbours apart.
enum DockMagnifier {
    static let amount: CGFloat = 0.55
    static let radius: CGFloat = 80
    // Beyond the radius the push eases back to zero, so the ends of the list stay put.
    static let fade: CGFloat = 110

    static func scale(_ y: CGFloat, _ pointer: CGFloat?) -> CGFloat {
        guard let pointer else { return 1 }
        let u = abs(y - pointer) / radius
        guard u < 1 else { return 1 }
        let c = cos(.pi * u / 2)
        return 1 + amount * c * c
    }

    static func offset(_ y: CGFloat, _ pointer: CGFloat?) -> CGFloat {
        guard let pointer else { return 0 }
        let d = y - pointer
        let u = abs(d) / radius
        let full = amount * radius / 2
        let shift = u < 1
            ? amount * radius * (u / 2 + sin(.pi * u) / (2 * .pi))
            : full * max(0, 1 - (abs(d) - radius) / fade)
        return d < 0 ? -shift : shift
    }
}

private struct DockShift: ViewModifier {
    let dock: DockPointer?
    @State private var midY: CGFloat = 0

    func body(content: Content) -> some View {
        content
            .onGeometryChange(for: CGFloat.self) { $0.frame(in: .named(Sidebar.space)).midY } action: { midY = $0 }
            .offset(y: DockMagnifier.offset(midY, dock?.y))
    }
}

private extension View {
    func dockShift(_ dock: DockPointer?) -> some View { modifier(DockShift(dock: dock)) }
}

/// Name label shown beside a hovered item in the compact rail.
private struct SidebarTooltip: View {
    static let height: CGFloat = 26
    let title: String
    let midY: CGFloat
    let dock: DockPointer

    var body: some View {
        Text(title)
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .fixedSize()
            .padding(.horizontal, 10)
            .frame(height: Self.height)
            .background {
                Capsule()
                    .fill(.ultraThinMaterial)
                    .overlay(Capsule().fill(.black.opacity(0.4)))
                    .overlay(Capsule().strokeBorder(.white.opacity(0.14)))
                    .shadow(color: .black.opacity(0.35), radius: 10, y: 4)
            }
            .environment(\.colorScheme, .dark)
            .allowsHitTesting(false)
            .offset(x: Sidebar.compactWidth + 6, y: midY + DockMagnifier.offset(midY, dock.y) - Self.height / 2)
    }
}

/// Section label; becomes a short divider in the compact rail.
private struct SidebarHeading: View {
    let title: String
    let compact: Bool

    var body: some View {
        ZStack(alignment: .leading) {
            Kicker(text: title, size: 8)
                .foregroundStyle(.white.opacity(0.45))
                .fixedSize()
                .padding(.leading, 10)
                .opacity(compact ? 0 : 1)
            Capsule()
                .fill(.white.opacity(0.15))
                .frame(width: 22, height: 1.5)
                .padding(.leading, 15)
                .opacity(compact ? 1 : 0)
        }
        .frame(minWidth: 0, maxWidth: .infinity, minHeight: 10, maxHeight: 10, alignment: .leading)
        .clipped()
        .padding(.top, 18)
        .padding(.bottom, 6)
    }
}

private struct SidebarRow: View {
    let title: String
    var icon: String? = nil
    var coverArt: String? = nil
    let selected: Bool
    let compact: Bool
    var dock: DockPointer? = nil
    let hoverChanged: (String, CGRect?) -> Void
    let action: () -> Void
    @State private var hover = false
    @State private var frame: CGRect = .zero

    private var glyphWidth: CGFloat { icon == nil ? 24 : 20 }
    // Text keeps its full-size width so it never re-truncates while the sidebar resizes.
    private var textWidth: CGFloat { Sidebar.fullWidth - 50 - glyphWidth }

    var body: some View {
        let pointer = dock?.y
        let scale = DockMagnifier.scale(frame.midY, pointer)
        Button(action: action) {
            HStack(spacing: 10) {
                Group {
                    if let icon {
                        Image(systemName: icon)
                            .font(.system(size: 13, weight: .medium))
                            .frame(width: glyphWidth)
                    } else {
                        CoverView(coverArt: coverArt, size: 120, corner: 5).frame(width: glyphWidth)
                    }
                }
                .scaleEffect(scale)
                Text(title)
                    .font(.system(size: 13, weight: selected ? .semibold : .medium))
                    .lineLimit(1)
                    .frame(width: textWidth, alignment: .leading)
                    .opacity(compact ? 0 : 1)
            }
            .foregroundStyle(selected ? Color.black : Color.white.opacity(hover ? 1 : 0.78))
            // Centres the icon or cover inside the 52pt-wide compact row.
            .padding(.leading, compact ? (Sidebar.compactWidth - 20 - glyphWidth) / 2 : 10)
            .padding(.trailing, compact ? 0 : 10)
            .frame(width: (compact ? Sidebar.compactWidth : Sidebar.fullWidth) - 20, height: icon == nil ? 34 : 32, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 10).fill(selected ? Color.white : Color.white.opacity(hover && !compact ? 0.07 : 0)))
            .clipShape(RoundedRectangle(cornerRadius: 10).inset(by: compact ? -20 : 0))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeOut(duration: 0.15), value: hover)
        .animation(.easeOut(duration: 0.2), value: selected)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Sidebar.space)) } action: {
            frame = $0
            if hover { hoverChanged(title, $0) }
        }
        .onHover {
            hover = $0
            hoverChanged(title, $0 ? frame : nil)
        }
        .offset(y: DockMagnifier.offset(frame.midY, pointer))
    }
}

/// Slim bar above the content: back button and search.
struct TopBar: View {
    var leadingInset: CGFloat = 0
    let canGoBack: Bool
    let back: () -> Void
    @Binding var query: String
    var focus: FocusState<Bool>.Binding

    var body: some View {
        ZStack {
            HStack {
                if canGoBack {
                    CircleIconButton(icon: "chevron.left", help: "Back", action: back)
                        .transition(.opacity.combined(with: .scale(scale: 0.8)))
                }
                Spacer()
            }
            SearchField(query: $query, focus: focus)
                .padding(.horizontal, 44)
        }
        .padding(.leading, leadingInset)
        .padding(.horizontal, 10)
        .frame(height: 38)
        .padding(.top, 8)
        .background(WindowDragArea())
        .animation(.snappy, value: canGoBack)
    }
}

private struct SearchField: View {
    @Binding var query: String
    var focus: FocusState<Bool>.Binding

    var body: some View {
        let focused = focus.wrappedValue
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.white.opacity(focused ? 0.9 : 0.5))
            TextField("", text: $query, prompt: Text("What do you want to play?").foregroundStyle(.white.opacity(0.4)))
                .textFieldStyle(.plain)
                .font(.system(size: 13))
                .focused(focus)
                .autocorrectionDisabled()
                .onExitCommand {
                    query = ""
                    focus.wrappedValue = false
                }
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill").font(.system(size: 12))
                }
                .buttonStyle(.plain)
                .foregroundStyle(.white.opacity(0.5))
            } else if !focused {
                Text("⌘F").font(.system(size: 10, weight: .semibold)).foregroundStyle(.white.opacity(0.3))
            }
        }
        .padding(.horizontal, 14)
        .frame(maxWidth: 440)
        .frame(height: 34)
        .background(Capsule().fill(.white.opacity(focused ? 0.14 : 0.08)))
        .overlay(Capsule().strokeBorder(.white.opacity(focused ? 0.45 : 0.12)))
        .animation(.easeOut(duration: 0.15), value: focused)
        .background {
            Button("") { focus.wrappedValue = true }
                .keyboardShortcut("f", modifiers: .command)
                .opacity(0)
                .allowsHitTesting(false)
        }
    }
}

struct CircleIconButton: View {
    let icon: String
    let help: String
    var size: CGFloat = 30
    let action: () -> Void
    @State private var hover = false

    var body: some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: size * 0.4, weight: .semibold))
                .foregroundStyle(.white.opacity(hover ? 1 : 0.75))
                .frame(width: size, height: size)
                .background(Circle().fill(.white.opacity(hover ? 0.14 : 0.08)))
                .overlay(Circle().strokeBorder(.white.opacity(0.14)))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .help(help)
        .onHover { hover = $0 }
    }
}

/// Empty space that moves the window when dragged and fills the screen when double-clicked.
struct WindowDragArea: View {
    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .gesture(WindowDragGesture())
            .simultaneousGesture(TapGesture(count: 2).onEnded { WindowZoom.toggle(NSApp.keyWindow) })
    }
}

/// Toggles a window between filling the screen's usable area and its previous frame.
@MainActor
enum WindowZoom {
    private static var restoreFrames: [ObjectIdentifier: NSRect] = [:]

    static func toggle(_ window: NSWindow?) {
        guard let window, let screen = window.screen, !window.styleMask.contains(.fullScreen) else { return }
        let key = ObjectIdentifier(window)
        let filled = window.frame.insetBy(dx: -2, dy: -2).contains(screen.visibleFrame)
        if filled, let previous = restoreFrames[key] {
            window.setFrame(previous, display: true, animate: true)
            restoreFrames[key] = nil
        } else if !filled {
            restoreFrames[key] = window.frame
            window.setFrame(screen.visibleFrame, display: true, animate: true)
        }
    }
}
