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

enum IPadSidebarItem: Hashable {
    case home, discover, albums, artists, playlists, search, settings
    case playlist(String)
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
                    .background(.ultraThinMaterial, in: Capsule())
                    .overlay(Capsule().strokeBorder(.white.opacity(0.15)))
                    .shadow(color: .black.opacity(0.35), radius: 12, y: 6)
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

    var body: some View {
        Group {
            if sizeClass == .regular {
                IPadSplitView(client: client, showNowPlaying: $showNowPlaying)
            } else {
                IPhoneTabShell(client: client, showNowPlaying: $showNowPlaying, showSettings: $showSettings)
            }
        }
        .sheet(isPresented: $showNowPlaying) {
            NowPlayingSheet()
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

// MARK: - iPhone Layout (Compact: TabView + Floating Mini-Player)

private struct IPhoneTabShell: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @Binding var showNowPlaying: Bool
    @Binding var showSettings: Bool
    @State private var tab: IOSTab = .home
    @State private var homePath = NavigationPath()
    @State private var discoverPath = NavigationPath()
    @State private var libraryPath = NavigationPath()
    @State private var searchPath = NavigationPath()

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView(selection: $tab) {
                NavigationStack(path: $homePath) {
                    IOSHomeView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
                .tabItem { Label(IOSTab.home.title, systemImage: IOSTab.home.symbol) }
                .tag(IOSTab.home)

                if model.discoverShown {
                    NavigationStack(path: $discoverPath) {
                        IOSDiscoverView(client: client)
                            .navigationDestinations(client: client)
                            .toolbar { settingsToolbarButton }
                    }
                    .tabItem { Label(IOSTab.discover.title, systemImage: IOSTab.discover.symbol) }
                    .tag(IOSTab.discover)
                }

                NavigationStack(path: $libraryPath) {
                    IOSLibraryView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
                .tabItem { Label(IOSTab.library.title, systemImage: IOSTab.library.symbol) }
                .tag(IOSTab.library)

                NavigationStack(path: $searchPath) {
                    IOSSearchView(client: client)
                        .navigationDestinations(client: client)
                        .toolbar { settingsToolbarButton }
                }
                .tabItem { Label(IOSTab.search.title, systemImage: IOSTab.search.symbol) }
                .tag(IOSTab.search)
            }

            if model.current != nil {
                MiniPlayerBar { showNowPlaying = true }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 58)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.snappy, value: model.current?.id)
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

// MARK: - iPadOS Layout (Regular: NavigationSplitView + Wide Grids + Bottom Player Bar + Slide-over Queue/Lyrics)

private struct IPadSplitView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @Binding var showNowPlaying: Bool
    @State private var selection: IPadSidebarItem? = .home
    @State private var path = NavigationPath()
    @State private var showQueue = false
    @State private var showLyrics = false
    @State private var visibility: NavigationSplitViewVisibility = .all

    var body: some View {
        NavigationSplitView(columnVisibility: $visibility) {
            List(selection: $selection) {
                Section("Browse") {
                    Label("Home", systemImage: "house.fill").tag(IPadSidebarItem.home)
                    if model.discoverShown {
                        Label("Discover", systemImage: "sparkles").tag(IPadSidebarItem.discover)
                    }
                    Label("Search", systemImage: "magnifyingglass").tag(IPadSidebarItem.search)
                }
                Section("Library") {
                    Label("Albums", systemImage: "square.stack.fill").tag(IPadSidebarItem.albums)
                    Label("Artists", systemImage: "music.mic").tag(IPadSidebarItem.artists)
                    Label("Playlists", systemImage: "music.note.list").tag(IPadSidebarItem.playlists)
                }
                if !model.playlists.isEmpty {
                    Section("Playlists") {
                        ForEach(model.playlists, id: \.id) { playlist in
                            Label(playlist.name, systemImage: "music.note").tag(IPadSidebarItem.playlist(playlist.id))
                        }
                    }
                }
                Section {
                    Label("Settings", systemImage: "gearshape.fill").tag(IPadSidebarItem.settings)
                }
            }
            .navigationTitle("Groove")
        } detail: {
            ZStack(alignment: .trailing) {
                NavigationStack(path: $path) {
                    detailContent
                        .navigationDestinations(client: client)
                }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if model.current != nil {
                        IPadPlayerBar(
                            openNowPlaying: { showNowPlaying = true },
                            showQueue: $showQueue,
                            showLyrics: $showLyrics
                        )
                    }
                }

                if showQueue || showLyrics {
                    IPadSidePanel(showQueue: $showQueue, showLyrics: $showLyrics)
                        .frame(width: 340)
                        .glassCard(radius: 20)
                        .padding(12)
                        .padding(.bottom, model.current != nil ? 84 : 12)
                        .transition(.move(edge: .trailing).combined(with: .opacity))
                }
            }
            .animation(.snappy, value: showQueue)
            .animation(.snappy, value: showLyrics)
        }
        .onChange(of: selection) { _, _ in
            path = NavigationPath()
        }
        .background {
            // Hardware keyboard shortcuts on iPadOS.
            Group {
                Button("Search") { selection = .search }.keyboardShortcut("f", modifiers: .command)
                Button("Back") { if !path.isEmpty { path.removeLast() } }.keyboardShortcut("[", modifiers: .command)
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
    private var detailContent: some View {
        switch selection ?? .home {
        case .home:
            IOSHomeView(client: client)
        case .discover:
            IOSDiscoverView(client: client)
        case .albums:
            IOSLibraryView(client: client, initialSection: .albums)
        case .artists:
            IOSLibraryView(client: client, initialSection: .artists)
        case .playlists:
            IOSLibraryView(client: client, initialSection: .playlists)
        case .playlist(let id):
            IOSPlaylistDetailView(client: client, id: id)
        case .search:
            IOSSearchView(client: client)
        case .settings:
            IOSSettingsRootView()
        }
    }
}

private struct IPadSidePanel: View {
    @Environment(AppModel.self) private var model
    @Binding var showQueue: Bool
    @Binding var showLyrics: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Picker("Panel", selection: Binding(
                    get: { showLyrics ? 1 : 0 },
                    set: { showLyrics = ($0 == 1); showQueue = ($0 == 0) }
                )) {
                    Text("Up Next").tag(0)
                    Text("Lyrics").tag(1)
                }
                .pickerStyle(.segmented)
                Button {
                    showQueue = false
                    showLyrics = false
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(14)

            Divider().opacity(0.2)

            if showLyrics {
                SyncedLyricsView()
            } else {
                QueueListView()
            }
        }
    }
}

private struct MiniPlayerBar: View {
    @Environment(AppModel.self) private var model
    let onTap: () -> Void

    var body: some View {
        if let song = model.current {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    CoverView(coverArt: song.coverArt, size: 120, corner: 8, serverId: model.serverId(of: song.id))
                        .frame(width: 44, height: 44)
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
                    Button { model.toggle() } label: {
                        Image(systemName: model.now.playing ? "pause.fill" : "play.fill")
                            .font(.title3)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                    Button { model.next() } label: {
                        Image(systemName: "forward.fill")
                            .font(.body)
                            .frame(width: 32, height: 32)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .contentShape(Rectangle())
                .onTapGesture(perform: onTap)

                GeometryReader { geo in
                    let frac = model.now.durationMs > 0 ? min(1, max(0, CGFloat(model.position) / CGFloat(model.now.durationMs))) : 0
                    Capsule()
                        .fill(model.palette.accentColor)
                        .frame(width: geo.size.width * frac, height: 2)
                }
                .frame(height: 2)
                .padding(.horizontal, 12)
            }
            .glassCard(radius: 16)
        }
    }
}

private struct IPadPlayerBar: View {
    @Environment(AppModel.self) private var model
    @AppStorage(UIKey.lyricsPreview) private var lyricsPreview = true
    let openNowPlaying: () -> Void
    @Binding var showQueue: Bool
    @Binding var showLyrics: Bool

    var body: some View {
        if let song = model.current {
            HStack(spacing: 16) {
                HStack(spacing: 12) {
                    CoverView(coverArt: song.coverArt, size: 140, corner: 8, serverId: model.serverId(of: song.id))
                        .frame(width: 48, height: 48)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(song.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                        Text(song.artist ?? "").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
                .frame(width: 240, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture(perform: openNowPlaying)

                Spacer()

                HStack(spacing: 20) {
                    Button { model.toggleShuffle() } label: {
                        Image(systemName: "shuffle")
                            .foregroundStyle(model.now.shuffle ? model.palette.accentColor : .secondary)
                    }
                    Button { model.previous() } label: { Image(systemName: "backward.fill").font(.title3) }
                    Button { model.toggle() } label: {
                        Image(systemName: model.now.playing ? "pause.circle.fill" : "play.circle.fill")
                            .font(.system(size: 36))
                    }
                    Button { model.next() } label: { Image(systemName: "forward.fill").font(.title3) }
                    Button { model.cycleRepeat() } label: {
                        Image(systemName: model.now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat")
                            .foregroundStyle(model.now.repeat != RepeatMode.shared.OFF ? model.palette.accentColor : .secondary)
                    }
                }
                .buttonStyle(.plain)

                Spacer()

                HStack(spacing: 14) {
                    if lyricsPreview, let lines = model.lyrics?.lines, model.lyricLine >= 0, model.lyricLine < lines.count {
                        Text(lines[model.lyricLine].value)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .frame(maxWidth: 160, alignment: .trailing)
                    }
                    AirPlayPickerView()
                        .frame(width: 28, height: 28)
                    Button {
                        showLyrics.toggle()
                        if showLyrics { showQueue = false }
                    } label: {
                        Image(systemName: "quote.bubble")
                            .foregroundStyle(showLyrics ? model.palette.accentColor : .primary)
                    }
                    Button {
                        showQueue.toggle()
                        if showQueue { showLyrics = false }
                    } label: {
                        Image(systemName: "list.bullet")
                            .foregroundStyle(showQueue ? model.palette.accentColor : .primary)
                    }
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 10)
            .glassCard(radius: 18)
            .padding(.horizontal, 12)
            .padding(.bottom, 8)
        }
    }
}

extension View {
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
