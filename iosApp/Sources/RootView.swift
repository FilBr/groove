import GrooveKit
import SwiftUI

enum IOSRoute: Hashable {
    case album(String)
    case artist(String)
    case playlist(String)
    case favourites
    case topRated
    case genres
    case genre(String)
    case years
    case decade(Int)
    case history
    case shelf(type: String, title: String)
    case discoverMix(key: String, name: String)
}

enum IOSTab: String, CaseIterable, Identifiable, Hashable {
    case home, discover, library, search
    var id: String { rawValue }

    var title: String {
        switch self {
        case .home: "Home"
        case .discover: "Discover"
        case .library: "Library"
        case .search: "Search"
        }
    }

    var symbol: String {
        switch self {
        case .home: "house.fill"
        case .discover: "sparkles"
        case .library: "music.note.list"
        case .search: "magnifyingglass"
        }
    }
}

struct GrooveIOSRootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Group {
            if let client = model.client {
                if model.setupDone {
                    AdaptiveMainView(client: client)
                } else {
                    IOSSetupView()
                }
            } else {
                IOSLoginView()
            }
        }
        .tint(model.palette.accentColor)
        .overlay(alignment: .top) {
            if let toast = model.toast {
                Text(toast)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .floatingGlass(in: Capsule(), interactive: false)
                    .padding(.top, 12)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.snappy, value: model.toast)
    }
}

struct AdaptiveMainView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    let client: SubsonicClient
    @State private var showNowPlaying = false
    @State private var openNowPlayingWithLyrics = false
    @State private var showSettings = false
    @State private var pendingRoute: IOSRoute?

    var body: some View {
        VStack(spacing: 0) {
            IOSUpdateHeader()
            Group {
                if sizeClass == .regular {
                    IPadFloatingDockShell(
                        client: client,
                        showNowPlaying: $showNowPlaying,
                        openNowPlayingWithLyrics: $openNowPlayingWithLyrics,
                        showSettings: $showSettings,
                        pendingRoute: $pendingRoute
                    )
                } else {
                    IPhoneNativeTabShell(
                        client: client,
                        showNowPlaying: $showNowPlaying,
                        showSettings: $showSettings,
                        pendingRoute: $pendingRoute
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(AmbientBackground(palette: model.ambientPalette, still: !model.now.playing).ignoresSafeArea())
        .animation(.snappy, value: model.hasUpdateHeader)
        .fullScreenCover(isPresented: $showNowPlaying, onDismiss: { openNowPlayingWithLyrics = false }) {
            NowPlayingSheet(startWithLyrics: openNowPlayingWithLyrics) { route in
                showNowPlaying = false
                pendingRoute = route
            }
                .environment(model)
                .preferredColorScheme(.dark)
        }
        .sheet(isPresented: $showSettings) {
            NavigationStack {
                IOSSettingsRootView()
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            Button("Done") { showSettings = false }
                        }
                    }
            }
            .environment(model)
            .preferredColorScheme(.dark)
        }
        .task(id: model.playlistsVersion) {
            await loadPlaylists()
        }
    }

    private func loadPlaylists() async {
        if model.offline {
            model.playlists = model.core.downloads.playlists()
            return
        }
        if model.useUnifiedLibrary {
            model.playlists = model.core.library.playlists(filter: model.sourceFilter)
        }
        if let remote = try? await client.playlists() {
            model.playlists = remote
        }
    }
}

private struct IOSUpdateHeader: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let avail = model.updateState as? UpdateState.Available, !avail.dismissed,
           let url = URL(string: avail.update.htmlUrl) {
            HStack(spacing: 10) {
                Image(systemName: "arrow.down.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(model.palette.accentColor)
                Text(avail.update.prerelease ? "Groove \(avail.update.version) (Pre-release) is available" : "Groove \(avail.update.version) is available")
                    .font(.footnote.weight(.semibold))
                    .lineLimit(1)
                Spacer(minLength: 8)
                Link("Download", destination: url)
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .background(model.palette.accentColor, in: Capsule())
                    .foregroundStyle(model.palette.onAccent)
                Button { model.dismissUpdate(avail.update.version) } label: {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 24, height: 24)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Dismiss update")
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(
                LinearGradient(
                    colors: [model.palette.accentColor.opacity(0.20), model.palette.accentColor.opacity(0.04)],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .glassCard(radius: 14)
            .padding(.horizontal, 12)
            .padding(.top, 4)
            .padding(.bottom, 6)
            .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

// MARK: - iPhone Layout (100% Native TabView + iOS 26 Liquid Glass Tab Bar & Bottom Accessory)

private struct IPhoneNativeTabShell: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @Binding var showNowPlaying: Bool
    @Binding var showSettings: Bool
    @Binding var pendingRoute: IOSRoute?
    @State private var tab: IOSTab = .home
    @State private var homePath = NavigationPath()
    @State private var discoverPath = NavigationPath()
    @State private var libraryPath = NavigationPath()
    @State private var searchPath = NavigationPath()

    var body: some View {
        if #available(iOS 26.1, *) {
            nativeTabView
                .tabBarMinimizeBehavior(.onScrollDown)
                .tabViewBottomAccessory(isEnabled: model.current != nil) {
                    NativeMiniPlayerAccessory { showNowPlaying = true }
                }
        } else if #available(iOS 26.0, *) {
            nativeTabView
                .tabBarMinimizeBehavior(.onScrollDown)
                .tabViewBottomAccessory {
                    if model.current != nil {
                        NativeMiniPlayerAccessory { showNowPlaying = true }
                    }
                }
        } else {
            ZStack(alignment: .bottom) {
                nativeTabView
                if model.current != nil {
                    FloatingMiniPlayer(
                        isRegular: false,
                        showQueue: .constant(false),
                        onTap: { showNowPlaying = true },
                        onOpenLyrics: { showNowPlaying = true }
                    )
                    .padding(.horizontal, 12)
                    .padding(.bottom, 56)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .animation(.snappy, value: model.current?.id)
        }
    }

    private var nativeTabView: some View {
        TabView(selection: $tab) {
            Tab(IOSTab.home.title, systemImage: IOSTab.home.symbol, value: IOSTab.home) {
                NavigationStack(path: $homePath) {
                    IOSHomeView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
            }

            if model.discoverShown {
                Tab(IOSTab.discover.title, systemImage: IOSTab.discover.symbol, value: IOSTab.discover) {
                    NavigationStack(path: $discoverPath) {
                        IOSDiscoverView(client: client)
                            .navigationDestinations(client: client)
                            .toolbar { settingsToolbarButton }
                    }
                }
            }

            Tab(IOSTab.library.title, systemImage: IOSTab.library.symbol, value: IOSTab.library) {
                NavigationStack(path: $libraryPath) {
                    IOSLibraryView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
            }

            Tab(IOSTab.search.title, systemImage: IOSTab.search.symbol, value: IOSTab.search, role: .search) {
                NavigationStack(path: $searchPath) {
                    IOSSearchView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
            }
        }
        .onChange(of: model.discoverShown) { _, shown in
            if !shown && tab == .discover { tab = .home }
        }
        .onChange(of: pendingRoute) { _, route in
            guard let route else { return }
            pendingRoute = nil
            tab = .library
            libraryPath.append(route)
        }
    }

    @ToolbarContentBuilder
    private var settingsToolbarButton: some ToolbarContent {
        ToolbarItem(placement: .topBarTrailing) {
            Button { showSettings = true } label: {
                Image(systemName: "gearshape")
            }
            .accessibilityLabel("Settings")
        }
    }
}

@available(iOS 26.0, *)
private struct NativeMiniPlayerAccessory: View {
    @Environment(AppModel.self) private var model
    @Environment(\.tabViewBottomAccessoryPlacement) private var placement
    let onTap: () -> Void

    var body: some View {
        if let song = model.current {
            let inline = placement == .inline
            HStack(spacing: 10) {
                CoverView(coverArt: song.coverArt, size: 120, corner: 7, serverId: model.serverId(of: song.id))
                    .frame(width: inline ? 30 : 38, height: inline ? 30 : 38)
                VStack(alignment: .leading, spacing: 1) {
                    Text(song.title)
                        .font(inline ? .footnote.weight(.semibold) : .subheadline.weight(.semibold))
                        .lineLimit(1)
                    if !inline {
                        Text(model.playingOn.map { "Playing on \($0)" } ?? (song.artist ?? ""))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
                Button { model.toggle() } label: {
                    Image(systemName: model.now.playing ? "pause.fill" : "play.fill")
                        .font(inline ? .body : .title3)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
                if !inline {
                    Button { model.next() } label: {
                        Image(systemName: "forward.fill")
                            .font(.body)
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .contentShape(Rectangle())
            .onTapGesture(perform: onTap)
        }
    }
}

// MARK: - iPadOS Layout (Bottom Floating Liquid Glass Menu Bar + Mini-Player Pill)

private struct IPadFloatingDockShell: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @Binding var showNowPlaying: Bool
    @Binding var openNowPlayingWithLyrics: Bool
    @Binding var showSettings: Bool
    @Binding var pendingRoute: IOSRoute?

    @State private var tab: IOSTab = .home
    @State private var homePath = NavigationPath()
    @State private var discoverPath = NavigationPath()
    @State private var libraryPath = NavigationPath()
    @State private var searchPath = NavigationPath()
    @State private var showQueue = false
    @State private var showDevices = false

    private var visibleTabs: [IOSTab] {
        model.discoverShown ? [.home, .discover, .library, .search] : [.home, .library, .search]
    }

    var body: some View {
        HStack(spacing: 0) {
            GeometryReader { paneGeo in
                activeTabView
                    .environment(\.hasRootAmbient, true)
                    .environment(\.trailingPagePadding, showQueue ? 10 : Metrics.pagePadding)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        IPadFloatingBottomChrome(
                            availableWidth: paneGeo.size.width,
                            tabs: visibleTabs,
                            selection: $tab,
                            showQueue: $showQueue,
                            onReselectTab: popToRoot,
                            onOpenNowPlaying: {
                                openNowPlayingWithLyrics = false
                                showNowPlaying = true
                            },
                            onOpenLyrics: {
                                openNowPlayingWithLyrics = true
                                showNowPlaying = true
                            },
                            onOpenDevices: {
                                model.findSpeakersIfStale()
                                showDevices = true
                            },
                            onOpenSettings: { showSettings = true }
                        )
                    }
            }

            if showQueue {
                IPadQueuePanel(showQueue: $showQueue)
                    .frame(width: 328)
                    .glassCard(radius: 20)
                    .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .padding(.top, 2)
                    .padding(.bottom, 8)
                    .padding(.trailing, 8)
                    .ignoresSafeArea(edges: .bottom)
                    .transition(.move(edge: .trailing).combined(with: .opacity))
            }
        }
        .animation(.snappy, value: model.current?.id)
        .animation(.snappy, value: showQueue)
        .sheet(isPresented: $showDevices) {
            DevicesSpeakersSheet()
                .environment(model)
                .preferredColorScheme(.dark)
                .presentationSizing(.fitted)
        }
        .onChange(of: model.discoverShown) { _, shown in
            if !shown && tab == .discover { tab = .home }
        }
        .onChange(of: pendingRoute) { _, route in
            guard let route else { return }
            pendingRoute = nil
            tab = .library
            libraryPath.append(route)
        }
        .background {
            Group {
                Button("Search") { tab = .search }.keyboardShortcut("f", modifiers: .command).accessibilityHidden(true)
                Button("Back") { popOne() }.keyboardShortcut("[", modifiers: .command).accessibilityHidden(true)
                Button("Settings") { showSettings = true }.keyboardShortcut(",", modifiers: .command).accessibilityHidden(true)
                Button("Play/Pause") { model.toggle() }.keyboardShortcut(.space, modifiers: []).accessibilityHidden(true)
                Button("Next") { model.next() }.keyboardShortcut(.rightArrow, modifiers: .command).accessibilityHidden(true)
                Button("Previous") { model.previous() }.keyboardShortcut(.leftArrow, modifiers: .command).accessibilityHidden(true)
                Button("Refresh") { model.refreshLibrary(clearImages: true) }.keyboardShortcut("r", modifiers: .command).accessibilityHidden(true)
            }
            .opacity(0)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }

    @ViewBuilder
    private var activeTabView: some View {
        switch tab {
        case .home:
            NavigationStack(path: $homePath) {
                IOSHomeView(client: client)
                    .navigationDestinations(client: client)
            }
        case .discover:
            NavigationStack(path: $discoverPath) {
                IOSDiscoverView(client: client)
                    .navigationDestinations(client: client)
            }
        case .library:
            NavigationStack(path: $libraryPath) {
                IOSLibraryView(client: client)
                    .navigationDestinations(client: client)
            }
        case .search:
            NavigationStack(path: $searchPath) {
                IOSSearchView(client: client)
                    .navigationDestinations(client: client)
            }
        }
    }

    private func popToRoot(_ tapped: IOSTab) {
        switch tapped {
        case .home: homePath = NavigationPath()
        case .discover: discoverPath = NavigationPath()
        case .library: libraryPath = NavigationPath()
        case .search: searchPath = NavigationPath()
        }
    }

    private func popOne() {
        switch tab {
        case .home: if !homePath.isEmpty { homePath.removeLast() }
        case .discover: if !discoverPath.isEmpty { discoverPath.removeLast() }
        case .library: if !libraryPath.isEmpty { libraryPath.removeLast() }
        case .search: if !searchPath.isEmpty { searchPath.removeLast() }
        }
    }
}

private struct IPadFloatingBottomChrome: View {
    @Environment(AppModel.self) private var model
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true
    let availableWidth: CGFloat
    let tabs: [IOSTab]
    @Binding var selection: IOSTab
    @Binding var showQueue: Bool
    let onReselectTab: (IOSTab) -> Void
    let onOpenNowPlaying: () -> Void
    let onOpenLyrics: () -> Void
    let onOpenDevices: () -> Void
    let onOpenSettings: () -> Void

    @Namespace private var glassNamespace

    private var primaryTabs: [IOSTab] { tabs.filter { $0 != .search } }
    private var showInlineLyrics: Bool { lyricsPreview && availableWidth >= 640 }
    private var tight: Bool { availableWidth < 520 }

    var body: some View {
        VStack(spacing: 8) {
            if model.current != nil {
                FloatingMiniPlayer(
                    isRegular: true,
                    showInlineLyrics: showInlineLyrics,
                    showQueue: $showQueue,
                    onTap: onOpenNowPlaying,
                    onOpenLyrics: onOpenLyrics,
                    onOpenDevices: onOpenDevices
                )
                .frame(maxWidth: showInlineLyrics ? min(660, max(0, availableWidth - 32)) : min(440, max(0, availableWidth - 32)))
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            dockRow
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 10)
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var dockRow: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) {
                dockContent
            }
        } else {
            dockContent
        }
    }

    private var dockContent: some View {
        let circleSize: CGFloat = tight ? 46 : 50
        let glassTint = Color.black.opacity(0.24)
        return HStack(spacing: tight ? 8 : 10) {
            HStack(spacing: 4) {
                ForEach(primaryTabs) { item in
                    let active = selection == item
                    Button {
                        if active {
                            onReselectTab(item)
                        } else {
                            withAnimation(.snappy(duration: 0.24)) {
                                selection = item
                            }
                        }
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: item.symbol)
                                .font(.system(size: 14, weight: .semibold))
                            Text(item.title)
                                .font(.subheadline.weight(active ? .semibold : .medium))
                        }
                        .foregroundStyle(active ? .white : .white.opacity(0.72))
                        .padding(.horizontal, tight ? 12 : 17)
                        .frame(height: tight ? 36 : 40)
                        .background {
                            if active {
                                Capsule()
                                    .fill(.white.opacity(0.18))
                                    .matchedGeometryEffect(id: "activeTabPill", in: glassNamespace)
                            }
                        }
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(item.title)
                }
            }
            .padding(5)
            .floatingGlass(in: Capsule(), interactive: true, tint: glassTint)

            let searchActive = selection == .search
            Button {
                if searchActive {
                    onReselectTab(.search)
                } else {
                    withAnimation(.snappy(duration: 0.24)) { selection = .search }
                }
            } label: {
                Image(systemName: IOSTab.search.symbol)
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(searchActive ? model.palette.accentColor : .white.opacity(0.88))
                    .frame(width: circleSize, height: circleSize)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .floatingGlass(in: Circle(), interactive: true, tint: glassTint)
            .accessibilityLabel("Search")

            Button(action: onOpenSettings) {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.88))
                    .frame(width: circleSize, height: circleSize)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .floatingGlass(in: Circle(), interactive: true, tint: glassTint)
            .accessibilityLabel("Settings")
            .accessibilityIdentifier("groove.dock.settings")
        }
    }
}

private struct FloatingMiniPlayer: View {
    @Environment(AppModel.self) private var model
    let isRegular: Bool
    var showInlineLyrics: Bool = false
    @Binding var showQueue: Bool
    let onTap: () -> Void
    let onOpenLyrics: () -> Void
    var onOpenDevices: (() -> Void)? = nil

    var body: some View {
        if let song = model.current {
            let barShape = RoundedRectangle(cornerRadius: isRegular ? 20 : 28, style: .continuous)
            HStack(spacing: isRegular ? 10 : 12) {
                HStack(spacing: 10) {
                    CoverView(coverArt: song.coverArt, size: 120, corner: 8, serverId: model.serverId(of: song.id))
                        .frame(width: isRegular ? 38 : 42, height: isRegular ? 38 : 42)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(song.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Text(model.playingOn.map { "Playing on \($0)" } ?? (song.artist ?? ""))
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.65))
                            .lineLimit(1)
                    }
                    .frame(minWidth: isRegular ? 96 : nil, maxWidth: isRegular ? (showInlineLyrics ? 168 : 176) : nil, alignment: .leading)
                    if !isRegular {
                        Spacer(minLength: 4)
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture(perform: onTap)

                if isRegular && showInlineLyrics {
                    IOSBarLyricPreview(onTap: onOpenLyrics)
                        .frame(minWidth: 150, maxWidth: .infinity)
                        .frame(height: 44)
                }

                HStack(spacing: isRegular ? 2 : 6) {
                    if isRegular {
                        Button { model.previous() } label: {
                            Image(systemName: "backward.fill")
                                .font(.subheadline)
                                .foregroundStyle(.white.opacity(0.92))
                                .frame(width: 28, height: 32)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    Button { model.toggle() } label: {
                        Image(systemName: model.now.playing ? "pause.fill" : "play.fill")
                            .font(isRegular ? .body.weight(.semibold) : .title3)
                            .foregroundStyle(.white)
                            .frame(width: isRegular ? 32 : 36, height: 34)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    Button { model.next() } label: {
                        Image(systemName: "forward.fill")
                            .font(isRegular ? .subheadline : .body)
                            .foregroundStyle(.white.opacity(0.92))
                            .frame(width: isRegular ? 28 : 32, height: 32)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }

                if isRegular {
                    Capsule()
                        .fill(.white.opacity(0.16))
                        .frame(width: 1, height: 20)

                    HStack(spacing: 4) {
                        Button {
                            onOpenDevices?()
                        } label: {
                            Image(systemName: model.playingOn != nil ? "hifispeaker.fill" : "hifispeaker.and.appletv")
                                .font(.subheadline)
                                .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .white.opacity(0.88))
                                .frame(width: 30, height: 32)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Play on other devices")

                        if !showInlineLyrics {
                            Button(action: onOpenLyrics) {
                                Image(systemName: "quote.bubble")
                                    .font(.subheadline)
                                    .foregroundStyle(.white.opacity(0.88))
                                    .frame(width: 30, height: 32)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Lyrics")
                        }

                        Button {
                            showQueue.toggle()
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.subheadline)
                                .foregroundStyle(showQueue ? model.palette.accentColor : .white.opacity(0.88))
                                .frame(width: 30, height: 32)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Up Next")
                    }
                }
            }
            .padding(.horizontal, isRegular ? 14 : 14)
            .frame(height: isRegular ? 58 : nil)
            .padding(.vertical, isRegular ? 0 : 9)
            .overlay(alignment: .bottom) {
                GeometryReader { geo in
                    let frac = model.now.durationMs > 0
                        ? min(1, max(0, CGFloat(model.position) / CGFloat(model.now.durationMs)))
                        : 0
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(.white.opacity(0.12))
                            .frame(height: 2)
                        Capsule()
                            .fill(model.palette.accentColor)
                            .frame(width: geo.size.width * frac, height: 2)
                    }
                }
                .frame(height: 2)
                .padding(.horizontal, isRegular ? 16 : 22)
                .padding(.bottom, 1)
            }
            .floatingGlass(in: barShape, interactive: true, tint: Color.black.opacity(0.32))
        }
    }
}

/// Live synced lyrics preview embedded inside the iPad Now Playing bar, mirroring desktop PlayerBar.
private struct IOSBarLyricPreview: View {
    @Environment(AppModel.self) private var model
    let onTap: () -> Void

    private struct Line: Hashable {
        let id: Int
        let text: String
    }

    private enum Content: Equatable {
        case status(String)
        case lines(current: Int, [Line])
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 10) {
                Capsule()
                    .fill(model.palette.accentColor)
                    .frame(width: 2.5, height: 28)

                Group {
                    switch content {
                    case .status(let text):
                        Text(text)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white.opacity(0.5))
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity, alignment: .center)
                    case .lines(let current, let lines):
                        let now = lines.first?.text ?? ""
                        let next = lines.dropFirst().first?.text
                        VStack(alignment: .center, spacing: 1) {
                            Text(now)
                                .font(.display(13.5, weight: .semibold))
                                .foregroundStyle(.white.opacity(0.95))
                                .multilineTextAlignment(.center)
                                .lineLimit(next == nil ? 2 : 1)
                            if let next {
                                Text(next)
                                    .font(.display(11.5, weight: .regular))
                                    .foregroundStyle(.white.opacity(0.52))
                                    .multilineTextAlignment(.center)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .center)
                        .id(current)
                        .transition(.asymmetric(
                            insertion: .opacity.combined(with: .offset(y: 10)),
                            removal: .opacity.combined(with: .offset(y: -10))
                        ))
                        .animation(.smooth(duration: 0.4), value: current)
                    }
                }
                .clipped()
            }
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Lyrics preview")
    }

    private var content: Content {
        guard let lyrics = model.lyrics else { return .status(model.lyricsLoading ? "Finding lyrics…" : "No lyrics") }
        let timed = lyrics.lines.filter { !$0.value.trimmingCharacters(in: .whitespaces).isEmpty }
        guard !timed.isEmpty else { return .status("Instrumental") }
        let window = { (from: Int) in (from..<min(from + 2, timed.count)).map { Line(id: $0, text: timed[$0].value) } }
        guard lyrics.synced else { return .lines(current: 0, [Line(id: 0, text: timed[0].value), Line(id: 1, text: "Tap to read lyrics")]) }
        let line = model.lyricLine
        guard line >= 0, line < lyrics.lines.count,
              let i = timed.lastIndex(where: { $0.start <= lyrics.lines[line].start }) else {
            return .lines(current: -1, [Line(id: -1, text: "♪")] + window(0).prefix(1))
        }
        return .lines(current: i, window(i))
    }
}

private struct IPadQueuePanel: View {
    @Binding var showQueue: Bool

    var body: some View {
        QueueListView(onClose: { showQueue = false })
    }
}

extension EnvironmentValues {
    @Entry var hasRootAmbient: Bool = false
    @Entry var trailingPagePadding: CGFloat = Metrics.pagePadding
}

private struct GrooveHorizontalPagePadding: ViewModifier {
    @Environment(\.trailingPagePadding) private var trailingPagePadding

    func body(content: Content) -> some View {
        content
            .padding(.leading, Metrics.pagePadding)
            .padding(.trailing, trailingPagePadding)
    }
}

private struct GroovePageBackground: ViewModifier {
    @Environment(AppModel.self) private var model
    @Environment(\.hasRootAmbient) private var hasRootAmbient

    func body(content: Content) -> some View {
        if hasRootAmbient {
            content.containerBackground(.clear, for: .navigation)
        } else {
            content
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(AmbientBackground(palette: model.ambientPalette, still: !model.now.playing).ignoresSafeArea())
        }
    }
}

extension View {
    func groovePageBackground() -> some View {
        modifier(GroovePageBackground())
    }

    func grooveHorizontalPagePadding() -> some View {
        modifier(GrooveHorizontalPagePadding())
    }

    /// Applies real Liquid Glass on iOS 26+ (with optional dark tint for legibility over bright artwork) and a frosted fallback on iOS 18.
    @ViewBuilder
    func floatingGlass<S: InsettableShape>(in shape: S, interactive: Bool = true, tint: Color? = nil) -> some View {
        if #available(iOS 26.0, *) {
            let base: Glass = tint.map { .regular.tint($0) } ?? .regular
            self.glassEffect(interactive ? base.interactive() : base, in: shape)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .background((tint ?? .black.opacity(0.22)), in: shape)
                .overlay(shape.strokeBorder(.white.opacity(0.16), lineWidth: 0.75))
                .shadow(color: .black.opacity(0.35), radius: 18, y: 8)
        }
    }

    func navigationDestinations(client: SubsonicClient) -> some View {
        navigationDestination(for: IOSRoute.self) { route in
            switch route {
            case .album(let id):
                IOSAlbumDetailView(client: client, id: id)
            case .artist(let id):
                IOSArtistDetailView(client: client, id: id)
            case .playlist(let id):
                IOSPlaylistDetailView(client: client, id: id)
            case .favourites:
                IOSFavouritesView(initialTopRated: false)
            case .topRated:
                IOSFavouritesView(initialTopRated: true)
            case .genres:
                IOSGenresView()
            case .genre(let name):
                IOSGenreDetailView(name: name)
            case .years:
                IOSYearsView()
            case .decade(let decade):
                IOSDecadeDetailView(decade: decade)
            case .history:
                IOSHistoryView()
            case .shelf(let type, let title):
                IOSShelfAllView(client: client, type: type, title: title)
            case .discoverMix(let key, let name):
                IOSDiscoverMixDetailView(key: key, name: name)
            }
        }
    }
}
