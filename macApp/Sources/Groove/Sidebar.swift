import AppKit
import GrooveKit
import SwiftUI

/// Floating glass navigation panel that collapses to a rail of icons and covers.
struct Sidebar: View {
    @Environment(AppModel.self) private var model
    let selection: SidebarItem
    let playlists: [Playlist]
    let compact: Bool
    let select: (SidebarItem) -> Void
    /// Told when a playlist is held for reordering and when it's dropped.
    var reordering: (Bool) -> Void = { _ in }
    @AppStorage("playlistsExpanded") private var playlistsExpanded = true
    /// Playlist ids in the order dragged by hand, newline-separated; empty keeps the server's order.
    @AppStorage("sidebarPlaylistOrder") private var playlistOrder = ""
    @State private var tip: (title: String, midY: CGFloat)?

    static let fullWidth: CGFloat = 232
    static let compactWidth: CGFloat = 72

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 2) {
                    row("Home", icon: "square.grid.2x2", item: .home)
                    if model.discoverShown { row("Discover", icon: "sparkles", item: .discover) }

                    SidebarHeading(title: "Library", compact: compact)
                    row("Albums", icon: "square.stack", item: .albums)
                    row("Artists", icon: "music.mic", item: .artists)
                    row("Playlists", icon: "music.note.list", item: .playlists)
                    row("Favourites", icon: "heart", item: .favourites)
                    row("Genres", icon: "guitars", item: .genres)
                    row("Years", icon: "calendar", item: .years)
                    row("History", icon: "clock.arrow.circlepath", item: .history)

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
                        .contextMenu {
                            if !playlistOrder.isEmpty { Button("Reset Order") { withAnimation(.snappy) { playlistOrder = "" } } }
                        }

                        if playlistsExpanded {
                            SidebarPlaylists(playlists: playlists, selection: selection, compact: compact, order: $playlistOrder, hoverChanged: hover, select: select, reordering: reordering)
                                .transition(.opacity)
                        }
                    }
                }
                .padding(.horizontal, 10)
                .padding(.top, 10)
                .padding(.bottom, 16)
            }
            .scrollIndicators(.never)
            .mask(VStack(spacing: 0) {
                LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: 12)
                Color.black
                LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: 12)
            })
            if model.offline {
                OfflineBadge(compact: compact) { select(.albums) }
                    .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.2), value: model.offline)
        .coordinateSpace(.named(Sidebar.space))
        .overlay(alignment: .topLeading) {
            if compact, let tip {
                SidebarTooltip(title: tip.title, midY: tip.midY)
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
        SidebarRow(title: title, icon: icon, selected: selection == item, compact: compact, hoverChanged: hover) { select(item) }
    }
}

/// "Your playlists" rows: hold one, then drag it to a new place. Rows only move visually until it's dropped.
private struct SidebarPlaylists: View {
    @Environment(AppModel.self) private var model
    let playlists: [Playlist]
    let selection: SidebarItem
    let compact: Bool
    @Binding var order: String
    let hoverChanged: (String, CGRect?) -> Void
    let select: (SidebarItem) -> Void
    let reordering: (Bool) -> Void
    @State private var held: Int?
    @State private var holding = false
    @State private var shift: CGFloat = 0
    /// Set from the moment a row is held so letting go doesn't also open the playlist.
    @State private var suppressTap = false
    @State private var pointed: Int?

    /// Row height plus spacing; playlist rows are all the same height.
    private static let step: CGFloat = 36

    /// Hand-ordered playlists in that order; ones it doesn't know yet (new ones) go on top.
    private var ordered: [Playlist] {
        let byId = Dictionary(playlists.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let ids = order.split(separator: "\n").map(String.init)
        let known = Set(ids)
        return playlists.filter { !known.contains($0.id) } + ids.compactMap { byId[$0] }
    }

    private var target: Int? {
        guard let held else { return nil }
        return min(max(held + Int((shift / Self.step).rounded()), 0), ordered.count - 1)
    }

    var body: some View {
        let rows = ordered
        VStack(alignment: .leading, spacing: 2) {
            ForEach(Array(rows.enumerated()), id: \.element.id) { i, p in
                SidebarRow(title: p.name, coverArt: p.coverArt, serverId: model.serverId(of: p.id), selected: selection == .playlist(p.id), compact: compact,
                           frozen: held != nil, hoverChanged: hoverChanged) {
                    if holding { holding = false; reordering(false) }
                    if !suppressTap { select(.playlist(p.id)) }
                }
                .scaleEffect(held == i ? 1.04 : 1)
                .shadow(color: .black.opacity(held == i ? 0.4 : 0), radius: 10, y: 4)
                .offset(y: offset(of: i))
                .zIndex(held == i ? 1 : 0)
                .onHover { inside in
                    if held == nil { pointed = inside ? i : (pointed == i ? nil : pointed) }
                }
            }
        }
        .animation(.snappy(duration: 0.2), value: target)
        .animation(.easeOut(duration: 0.15), value: held)
        .simultaneousGesture(reorder(rows.count))
    }

    /// The held row follows the pointer; rows between it and its new place slide by one.
    private func offset(of i: Int) -> CGFloat {
        guard let held, let target else { return 0 }
        if i == held { return shift }
        if held < target, i > held, i <= target { return -Self.step }
        if held > target, i >= target, i < held { return Self.step }
        return 0
    }

    private func reorder(_ count: Int) -> some Gesture {
        LongPressGesture(minimumDuration: 0.3)
            .sequenced(before: DragGesture(minimumDistance: 0))
            .onChanged { value in
                guard case .second(true, let drag) = value else { return }
                if !holding { holding = true; reordering(true) }
                guard let drag else { return }
                if held == nil {
                    let i = pointed ?? Int(drag.startLocation.y / Self.step)
                    guard (0..<count).contains(i) else { return }
                    held = i
                    suppressTap = true
                }
                var t = Transaction()
                t.disablesAnimations = true
                withTransaction(t) { shift = drag.translation.height }
            }
            .onEnded { _ in drop() }
    }

    private func drop() {
        if let held, let target, held != target {
            var ids = ordered.map(\.id)
            ids.insert(ids.remove(at: held), at: target)
            var t = Transaction()
            t.disablesAnimations = true
            withTransaction(t) {
                order = ids.joined(separator: "\n")
                self.held = nil
                shift = 0
            }
        } else {
            withAnimation(.snappy(duration: 0.2)) {
                self.held = nil
                shift = 0
            }
        }
        if holding { holding = false; reordering(false) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { suppressTap = false }
    }
}

/// Name label shown beside a hovered item in the compact rail.
private struct SidebarTooltip: View {
    static let height: CGFloat = 26
    let title: String
    let midY: CGFloat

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
            .offset(x: Sidebar.compactWidth + 6, y: midY - Self.height / 2)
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
    var serverId: String? = nil
    let selected: Bool
    let compact: Bool
    /// While playlists are being reordered: no hover growth, so every row keeps its height.
    var frozen = false
    let hoverChanged: (String, CGRect?) -> Void
    let action: () -> Void
    @State private var hover = false
    @State private var frame: CGRect = .zero

    private var glyphWidth: CGFloat { icon == nil ? 24 : 20 }
    // Text keeps its full-size width so it never re-truncates while the sidebar resizes.
    private var textWidth: CGFloat { Sidebar.fullWidth - 50 - glyphWidth }

    var body: some View {
        // In the rail the hovered item grows and takes real space, so only the rows below move.
        let grow = compact && hover && !frozen
        Button(action: action) {
            HStack(spacing: 10) {
                Group {
                    if let icon {
                        Image(systemName: icon)
                            .font(.system(size: 13, weight: .medium))
                            .frame(width: glyphWidth)
                    } else {
                        CoverView(coverArt: coverArt, size: 120, corner: 5, serverId: serverId).frame(width: glyphWidth)
                    }
                }
                .scaleEffect(grow ? 1.5 : 1)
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
            .padding(.vertical, grow ? 8 : 0)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeOut(duration: 0.15), value: hover)
        .animation(.spring(duration: 0.25, bounce: 0.2), value: grow)
        .animation(.easeOut(duration: 0.2), value: selected)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Sidebar.space)) } action: {
            frame = $0
            if hover { hoverChanged(title, $0) }
        }
        .onHover {
            hover = $0
            hoverChanged(title, $0 ? frame : nil)
        }
    }
}

/// Slim bar above the content: back button and search.
struct TopBar: View {
    var leadingInset: CGFloat = 0
    let canGoBack: Bool
    let back: () -> Void
    @Binding var query: String
    var focus: FocusState<Bool>.Binding
    var cancel: () -> Void = {}
    var submit: () -> Void = {}
    var move: (Int) -> Void = { _ in }

    var body: some View {
        ZStack {
            HStack {
                if canGoBack {
                    CircleIconButton(icon: "chevron.left", help: "Back", action: back)
                        .transition(.opacity.combined(with: .scale(scale: 0.8)))
                }
                Spacer()
            }
            SearchField(query: $query, focus: focus, cancel: cancel, submit: submit, move: move)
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
    let cancel: () -> Void
    let submit: () -> Void
    let move: (Int) -> Void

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
                .onSubmit(submit)
                .onKeyPress(.downArrow) { move(1); return .handled }
                .onKeyPress(.upArrow) { move(-1); return .handled }
                .onExitCommand(perform: cancel)
            if !query.isEmpty {
                Button { query = ""; focus.wrappedValue = true } label: {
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
