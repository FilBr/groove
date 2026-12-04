import GrooveKit
import SwiftUI

enum IOSRoute: Hashable {
    case album(String)
    case artist(String)
    case playlist(String)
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
    @State private var showSettings = false
    @State private var pendingRoute: IOSRoute?

    var body: some View {
        Group {
            if sizeClass == .regular {
                IPadFloatingDockShell(
                    client: client,
                    showNowPlaying: $showNowPlaying,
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
        .fullScreenCover(isPresented: $showNowPlaying) {
            NowPlayingSheet { route in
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
                        showLyrics: .constant(false),
                        onTap: { showNowPlaying = true }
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
    @Binding var showSettings: Bool
    @Binding var pendingRoute: IOSRoute?

    @State private var tab: IOSTab = .home
    @State private var homePath = NavigationPath()
    @State private var discoverPath = NavigationPath()
    @State private var libraryPath = NavigationPath()
    @State private var searchPath = NavigationPath()
    @State private var showQueue = false
    @State private var showLyrics = false
    @State private var showDevices = false

    private var visibleTabs: [IOSTab] {
        model.discoverShown ? [.home, .discover, .library, .search] : [.home, .library, .search]
    }

    var body: some View {
        ZStack(alignment: .trailing) {
            activeTabView
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    IPadFloatingBottomChrome(
                        tabs: visibleTabs,
                        selection: $tab,
                        showQueue: $showQueue,
                        showLyrics: $showLyrics,
                        onReselectTab: popToRoot,
                        onOpenNowPlaying: { showNowPlaying = true },
                        onOpenDevices: {
                            model.findSpeakersIfStale()
                            showDevices = true
                        },
                        onOpenSettings: { showSettings = true }
                    )
                }

            if showQueue {
                IPadQueuePanel(showQueue: $showQueue)
                    .frame(width: 350)
                    .background(
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .fill(Color(red: 0.09, green: 0.09, blue: 0.11).opacity(0.95))
                            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(.white.opacity(0.12), lineWidth: 0.75))
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .padding(12)
                    .padding(.bottom, model.current != nil ? 148 : 80)
                    .transition(.move(edge: .trailing).combined(with: .opacity))
            }
        }
        .animation(.snappy, value: model.current?.id)
        .animation(.snappy, value: showQueue)
        .fullScreenCover(isPresented: $showLyrics) {
            IOSLyricsView { showLyrics = false }
                .environment(model)
                .preferredColorScheme(.dark)
        }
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
                Button("Search") { tab = .search }.keyboardShortcut("f", modifiers: .command)
                Button("Back") { popOne() }.keyboardShortcut("[", modifiers: .command)
                Button("Settings") { showSettings = true }.keyboardShortcut(",", modifiers: .command)
                Button("Play/Pause") { model.toggle() }.keyboardShortcut(.space, modifiers: [])
                Button("Next") { model.next() }.keyboardShortcut(.rightArrow, modifiers: .command)
                Button("Previous") { model.previous() }.keyboardShortcut(.leftArrow, modifiers: .command)
                Button("Refresh") { model.refreshLibrary() }.keyboardShortcut("r", modifiers: .command)
            }
            .opacity(0)
            .allowsHitTesting(false)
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
    let tabs: [IOSTab]
    @Binding var selection: IOSTab
    @Binding var showQueue: Bool
    @Binding var showLyrics: Bool
    let onReselectTab: (IOSTab) -> Void
    let onOpenNowPlaying: () -> Void
    let onOpenDevices: () -> Void
    let onOpenSettings: () -> Void

    @Namespace private var glassNamespace

    private var primaryTabs: [IOSTab] { tabs.filter { $0 != .search } }

    var body: some View {
        VStack(spacing: 10) {
            if model.current != nil {
                FloatingMiniPlayer(
                    isRegular: true,
                    showQueue: $showQueue,
                    showLyrics: $showLyrics,
                    onTap: onOpenNowPlaying,
                    onOpenDevices: onOpenDevices
                )
                .frame(maxWidth: 640)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            dockRow
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 12)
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
        HStack(spacing: 10) {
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
                        HStack(spacing: 7) {
                            Image(systemName: item.symbol)
                                .font(.system(size: 15, weight: .semibold))
                            Text(item.title)
                                .font(.subheadline.weight(active ? .semibold : .medium))
                        }
                        .foregroundStyle(active ? .white : .white.opacity(0.68))
                        .padding(.horizontal, 18)
                        .frame(height: 44)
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
            .floatingGlass(in: Capsule(), interactive: true)

            let searchActive = selection == .search
            Button {
                if searchActive {
                    onReselectTab(.search)
                } else {
                    withAnimation(.snappy(duration: 0.24)) { selection = .search }
                }
            } label: {
                Image(systemName: IOSTab.search.symbol)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(searchActive ? model.palette.accentColor : .white.opacity(0.88))
                    .frame(width: 54, height: 54)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .floatingGlass(in: Circle(), interactive: true)
            .accessibilityLabel("Search")

            Button(action: onOpenSettings) {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.88))
                    .frame(width: 54, height: 54)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .floatingGlass(in: Circle(), interactive: true)
            .accessibilityLabel("Settings")
        }
    }
}

private struct FloatingMiniPlayer: View {
    @Environment(AppModel.self) private var model
    let isRegular: Bool
    @Binding var showQueue: Bool
    @Binding var showLyrics: Bool
    let onTap: () -> Void
    var onOpenDevices: (() -> Void)? = nil

    var body: some View {
        if let song = model.current {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    HStack(spacing: 12) {
                        CoverView(coverArt: song.coverArt, size: 120, corner: 8, serverId: model.serverId(of: song.id))
                            .frame(width: 42, height: 42)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(song.title)
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                            Text(model.playingOn.map { "Playing on \($0)" } ?? (song.artist ?? ""))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 4)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onTap)

                    if isRegular {
                        Button { model.previous() } label: {
                            Image(systemName: "backward.fill")
                                .font(.body)
                                .frame(width: 32, height: 32)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    Button { model.toggle() } label: {
                        Image(systemName: model.now.playing ? "pause.fill" : "play.fill")
                            .font(.title3)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    Button { model.next() } label: {
                        Image(systemName: "forward.fill")
                            .font(.body)
                            .frame(width: 32, height: 32)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    if isRegular {
                        Button {
                            onOpenDevices?()
                        } label: {
                            Image(systemName: model.playingOn != nil ? "hifispeaker.fill" : "hifispeaker.and.appletv")
                                .foregroundStyle(model.playingOn != nil ? model.palette.accentColor : .white.opacity(0.88))
                                .frame(width: 34, height: 34)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Play on other devices")

                        Button {
                            showLyrics = true
                        } label: {
                            Image(systemName: "quote.bubble")
                                .foregroundStyle(showLyrics ? model.palette.accentColor : .white.opacity(0.88))
                                .frame(width: 34, height: 34)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Lyrics")

                        Button {
                            showQueue.toggle()
                        } label: {
                            Image(systemName: "list.bullet")
                                .foregroundStyle(showQueue ? model.palette.accentColor : .white.opacity(0.88))
                                .frame(width: 34, height: 34)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Up Next")
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 9)

                GeometryReader { geo in
                    let frac = model.now.durationMs > 0
                        ? min(1, max(0, CGFloat(model.position) / CGFloat(model.now.durationMs)))
                        : 0
                    Capsule()
                        .fill(model.palette.accentColor)
                        .frame(width: geo.size.width * frac, height: 2)
                }
                .frame(height: 2)
                .padding(.horizontal, 22)
            }
            .floatingGlass(in: Capsule(), interactive: true)
        }
    }
}

private struct IPadQueuePanel: View {
    @Binding var showQueue: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Up Next")
                    .font(.headline)
                Spacer()
                Button {
                    showQueue = false
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)

            Divider().overlay(.white.opacity(0.12))

            QueueListView()
        }
    }
}

extension View {
    /// Applies real Liquid Glass on iOS 26+ and a frosted translucent pill fallback on iOS 18.
    @ViewBuilder
    func floatingGlass<S: InsettableShape>(in shape: S, interactive: Bool = true) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .overlay(shape.strokeBorder(.white.opacity(0.18), lineWidth: 0.75))
                .shadow(color: .black.opacity(0.38), radius: 18, y: 8)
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
            case .shelf(let type, let title):
                IOSShelfAllView(client: client, type: type, title: title)
            case .discoverMix(let key, let name):
                IOSDiscoverMixDetailView(key: key, name: name)
            }
        }
    }
}
