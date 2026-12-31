import GrooveKit
import SwiftUI

/// Where the main window is: a sidebar section, search results, and the pages opened on top.
struct Place: Equatable {
    var selection: SidebarItem
    var searched: String?
    var path: [Route]
}

enum SidebarItem: Hashable {
    case home, discover, albums, artists, playlists, favourites, genres, years, history
    case playlist(String)
}

enum Route: Hashable {
    case album(String)
    case artist(String)
    case playlist(String)
    case genre(String)
    case decade(Int)
    case remoteArtist(RemoteArtist)
    case remoteAlbum(RemoteAlbum)
    case shelf(type: String, title: String)
    case discover
    case discoverMix(key: String, name: String)
    case discoverPlaylist(DiscoverPlaylist)
}

struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        // Launching with `-GrooveShowLogin YES` shows sign-in without signing out, for screenshots.
        if let client = model.client, !UserDefaults.standard.bool(forKey: "GrooveShowLogin") {
            if model.setupDone { MainView(client: client) } else { SetupView() }
        } else {
            LoginView()
        }
    }
}

struct MainView: View {
    @Environment(AppModel.self) private var model
    let client: SubsonicClient
    @State private var selection: SidebarItem = .home
    @AppStorage(UIKey.albumSort) private var albumSort = AlbumSort.alphabeticalByName.rawValue
    @State private var path: [Route] = []
    /// Browser-style history: places behind (⌘[) and ahead (⌘]), most recent last.
    @State private var history: [Place] = []
    @State private var forward: [Place] = []
    /// The page stack as history last saw it; anything else pushed it (a NavigationLink).
    @State private var knownPath: [Route] = []
    @State private var router = Router()
    @State private var query = ""
    private var playlists: [Playlist] { model.playlists }
    @State private var showQueue = false
    /// The page makes room for the queue only once it has slid in, so the page re-lays out once instead of every frame.
    @State private var queueSpace = false
    @State private var showLyrics = false
    @AppStorage("sidebarCompact") private var storedCompact = false
    @State private var compactSidebar = UserDefaults.standard.bool(forKey: "sidebarCompact")
    /// The collapsed sidebar opens over the page while a playlist is being reordered.
    @State private var reorderPeek = false
    @FocusState private var searchFocused: Bool
    /// The query of the full results page, set by pressing Enter.
    @State private var searched: String?
    @State private var dropdownOpen = false
    @State private var suggestions = SearchSuggestions()
    @State private var appearedAt = Date()
    @State private var closedAt = Date.distantPast
    private var albumType: String { (AlbumSort(rawValue: albumSort) ?? .alphabeticalByName).rawValue }
    private var trimmedQuery: String { query.trimmingCharacters(in: .whitespaces) }
    private var onResultsPage: Bool { searched != nil && path.isEmpty }
    /// On the results page, typing updates the page itself; the dropdown only offers recent searches there.
    private var showsDropdown: Bool { dropdownOpen && !showLyrics && !(onResultsPage && !trimmedQuery.isEmpty) }
    @Namespace private var lyricsSpace

    var body: some View {
        HStack(spacing: 8) {
            VStack(spacing: 0) {
                WindowDragArea().frame(height: Self.topStrip)
                Sidebar(selection: selection, playlists: playlists, compact: compactSidebar && !reorderPeek, select: select) { on in
                    guard compactSidebar || !on else { return }
                    withAnimation(.smooth(duration: 0.3)) { reorderPeek = on }
                }
                .glassCard(radius: 18)
            }
            .frame(width: compactSidebar && !reorderPeek ? Sidebar.compactWidth : Sidebar.fullWidth)
            // Keeps the page laid out for the collapsed width, so the peek floats over it.
            .frame(width: compactSidebar ? Sidebar.compactWidth : Sidebar.fullWidth, alignment: .leading)
            .zIndex(1)

            let showUpdate = model.hasUpdateHeader && !showLyrics
            ZStack(alignment: .top) {
                VStack(spacing: 0) {
                    if showUpdate {
                        MacUpdateHeader()
                            .padding(.top, Self.topStrip)
                            .padding(.horizontal, 12)
                            .padding(.bottom, 6)
                            .transition(.move(edge: .top).combined(with: .opacity))
                    }
                    NavigationStack(path: $path) {
                        content
                            .navigationDestination(for: Route.self) { route in
                                Group {
                                    switch route {
                                    case .album(let id): AlbumView(client: client, id: id)
                                    case .artist(let id): ArtistView(client: client, id: id)
                                    case .playlist(let id): PlaylistView(client: client, id: id)
                                    case .genre(let name): GenreDetailView(name: name)
                                    case .decade(let decade): DecadeDetailView(decade: decade)
                                    case .remoteArtist(let artist): RemoteArtistView(client: client, artist: artist)
                                    case .remoteAlbum(let album): RemoteAlbumView(client: client, album: album)
                                    case .shelf(let type, let title): AlbumsView(client: client, type: type, kicker: "Home", title: title)
                                    case .discover: DiscoverView()
                                    case .discoverMix(let key, let name): DiscoverMixView(key: key, name: name)
                                    case .discoverPlaylist(let playlist): DiscoverPlaylistView(playlist: playlist)
                                    }
                                }
                                .navigationBarBackButtonHidden(true)
                            }
                    }
                    .environment(\.router, router)
                    .onAppear { router.open = { open($0) } }
                    .safeAreaPadding(.top, showUpdate ? 8 : 50)
                    .mask(VStack(spacing: 0) {
                        if showUpdate {
                            LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: 12)
                            Color.black
                        } else {
                            Color.clear.frame(height: 42)
                            LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: 24)
                            Color.black
                        }
                    })
                }
                .animation(.snappy, value: showUpdate)

                if showsDropdown {
                    Color.black.opacity(0.001)
                        .onTapGesture { closeDropdown() }
                }

                TopBar(
                    leadingInset: compactSidebar ? Self.toggleX + 26 + 8 - (16 + Sidebar.compactWidth) : 0,
                    canGoBack: !history.isEmpty || dropdownOpen,
                    back: back,
                    query: $query,
                    focus: $searchFocused,
                    cancel: closeDropdown,
                    submit: submitSearch,
                    move: { suggestions.move($0) }
                )
                .opacity(showLyrics ? 0 : 1)
                .allowsHitTesting(!showLyrics)
                .background {
                    Group {
                        Button("Back") { back() }.keyboardShortcut("[", modifiers: .command)
                        Button("Forward") { goForward() }.keyboardShortcut("]", modifiers: .command)
                    }
                    .opacity(0)
                    .allowsHitTesting(false)
                }

                if showsDropdown {
                    SearchDropdown(
                        client: client, query: query, playlists: playlists, suggestions: suggestions,
                        open: { open($0) }, showAll: showAllResults, done: closeDropdown
                    )
                    .frame(maxWidth: 480)
                    .padding(.top, 50)
                    .padding(.leading, compactSidebar ? Self.toggleX + 26 + 8 - (16 + Sidebar.compactWidth) : 0)
                    // Animation scoped to the dropdown: a window-wide one also animated the page push when picking a result, leaving pages stacked.
                    .transition(.opacity.combined(with: .offset(y: -6)).animation(.easeOut(duration: 0.15)))
                    .zIndex(2)
                }
            }

            if queueSpace && !showLyrics { Color.clear.frame(width: 320) }
        }
        .padding(.horizontal, 8)
        .overlay(alignment: .trailing) {
            if showQueue && !showLyrics {
                QueueView().environment(\.router, router)
                    .frame(width: 320)
                    .glassCard()
                    .padding(.top, 8)
                    .padding(.trailing, 8)
                    .transition(.move(edge: .trailing).combined(with: .opacity).animation(.snappy))
            }
        }
        .overlay(alignment: .topLeading) {
            if !showLyrics {
                CircleIconButton(icon: "sidebar.left", help: compactSidebar ? "Expand Sidebar" : "Collapse Sidebar", size: 26, action: toggleSidebar)
                    .padding(.leading, Self.toggleX)
                    .padding(.top, 14)
            }
        }
        .ignoresSafeArea(.container, edges: .top)
        .task(id: showQueue) {
            // Opening: the queue slides over the page, then the page settles; closing: the page widens under it at once.
            if showQueue { try? await Task.sleep(for: .milliseconds(320)) }
            if !Task.isCancelled { queueSpace = showQueue }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if !showLyrics {
                PlayerBar(
                    showQueue: $showQueue,
                    showLyrics: Binding(get: { showLyrics }, set: { setLyrics($0) }),
                    lyricsSpace: lyricsSpace,
                    openAlbum: { song in song.albumId.map { open(.album($0)) } },
                    openArtist: openArtist,
                    openArtistId: { open(.artist($0)) }
                )
                .padding(8)
            }
        }
        .overlay {
            if showLyrics {
                LyricsView(
                    showQueue: $showQueue,
                    openAlbum: { song in song.albumId.map { open(.album($0)) } },
                    openArtist: openArtist,
                    openArtistId: { open(.artist($0)) },
                    close: { setLyrics(false) }
                )
                .environment(\.router, router)
                .transition(.opacity.animation(.easeInOut(duration: 0.22)))
                .zIndex(10)
            }
        }
        .overlay(alignment: .bottom) { ToastView().padding(.bottom, 120) }
        .background(AmbientBackground(palette: model.ambientPalette, still: !model.now.playing).ignoresSafeArea())
        .onChange(of: path) {
            guard path != knownPath else { return }
            history.append(Place(selection: selection, searched: searched, path: knownPath))
            forward = []
            knownPath = path
        }
        .onChange(of: model.discoverShown) { if !model.discoverShown, selection == .discover { selection = .home; path = []; knownPath = [] } }
        .onReceive(NotificationCenter.default.publisher(for: .grooveBenchPage)) { note in
            switch note.object as? String {
            case "albums": select(.albums)
            case "artists": select(.artists)
            case "playlist":
                select(.home)
                if let id = model.playlists.max(by: { $0.songCount < $1.songCount })?.id { open(.playlist(id)) }
            case "album":
                select(.home)
                if let id = model.current?.albumId { open(.album(id)) }
            case "queue":
                select(.home)
                Task {
                    let name = ProcessInfo.processInfo.environment["GROOVE_ARTIST"] ?? "Oliver Tree"
                    if let artist = try? await client.search(query: name).artist.first { open(.artist(artist.id)) }
                }
            default: select(.home)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .grooveBenchQueue)) { _ in showQueue.toggle() }
        .onChange(of: query) {
            suggestions.highlight = nil
            if searchFocused && onResultsPage && !trimmedQuery.isEmpty { searched = trimmedQuery }
            if searchFocused && !dropdownOpen && Date().timeIntervalSince(closedAt) > 0.3 { openDropdown() }
        }
        .onChange(of: searchFocused) {
            guard searchFocused else { return }
            // macOS focuses the first text field when the window opens or reopens; only a click or typing should.
            let event = NSApp.currentEvent?.type
            if Date().timeIntervalSince(appearedAt) < 1 && event != .leftMouseDown && event != .keyDown {
                searchFocused = false
                return
            }
            if Date().timeIntervalSince(closedAt) > 0.3 { openDropdown() }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didBecomeKeyNotification)) { _ in appearedAt = Date() }
        .task(id: "\(client.credentials.serverUrl)|\(model.playlistsVersion)|\(model.useUnifiedLibrary)|\(model.libraryRevision)|\(model.sourceFilterKey)") {
            if model.useUnifiedLibrary {
                model.playlists = model.core.libraryPlaylists(filter: model.sourceFilter)
                return
            }
            if model.playlists.isEmpty { model.playlists = client.cachedPlaylists() ?? [] }
            if let fresh = try? await client.playlists() { model.playlists = fresh }
        }
        #if DEBUG
        .task { await debugOpen() }
        #endif
    }

    private func select(_ item: SidebarItem) {
        closeDropdown()
        setLyrics(false)
        go {
            searched = nil
            query = ""
            selection = item
            path = []
        }
    }

    /// Pushes onto the current page, the results page included, so Back returns to it.
    private func open(_ route: Route) {
        setLyrics(false)
        closeDropdown()
        go { path.append(route) }
    }

    private func openDropdown() {
        suggestions.highlight = nil
        dropdownOpen = true
        setLyrics(false)
    }

    /// Hides the dropdown and puts the field back to the results page's query.
    private func closeDropdown() {
        guard dropdownOpen || searchFocused else { return }
        dropdownOpen = false
        closedAt = Date()
        searchFocused = false
        query = searched ?? ""
    }

    /// Enter: the highlighted row, or the full results page.
    private func submitSearch() {
        if showsDropdown && suggestions.activate() { return }
        showAllResults()
    }

    private func showAllResults() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return }
        go {
            searched = q
            path = []
        }
        closeDropdown()
    }

    private func back() {
        if dropdownOpen {
            closeDropdown()
        } else if let previous = history.popLast() {
            forward.append(here)
            restore(previous)
        }
    }

    private func goForward() {
        guard let next = forward.popLast() else { return }
        history.append(here)
        restore(next)
    }

    private var here: Place { Place(selection: selection, searched: searched, path: path) }

    /// Applies a navigation and records where it came from, dropping anything ahead.
    private func go(_ change: () -> Void) {
        let before = here
        change()
        knownPath = path
        guard here != before else { return }
        history.append(before)
        if history.count > 200 { history.removeFirst() }
        forward = []
    }

    private func restore(_ place: Place) {
        setLyrics(false)
        closeDropdown()
        selection = place.selection
        searched = place.searched
        query = place.searched ?? ""
        path = place.path
        knownPath = place.path
    }

    private func openArtist(of song: Song) {
        if let id = song.artistId { return open(.artist(id)) }
        guard let albumId = song.albumId else { return }
        Task {
            let album = try? await model.core.loadAlbum(id: albumId)
            if let id = album?.artistId { open(.artist(id)) }
        }
    }

    /// Room above the sidebar for the window buttons and the collapse button.
    private static let topStrip: CGFloat = 50
    /// Collapse button position, just right of the window buttons.
    private static let toggleX: CGFloat = 92

    private func toggleSidebar() {
        withAnimation(.smooth(duration: 0.45)) { compactSidebar.toggle() }
        storedCompact = compactSidebar
    }

    private func setLyrics(_ on: Bool) {
        guard on != showLyrics else { return }
        withAnimation(.spring(duration: 0.55, bounce: 0.12)) { showLyrics = on }
    }

    #if DEBUG
    /// Screenshot helper: GROOVE_DEBUG=album|lyrics|artists|queue opens a page with the newest album loaded paused.
    private func debugOpen() async {
        guard let mode = ProcessInfo.processInfo.environment["GROOVE_DEBUG"],
              let album = try? await client.albumList(type: "newest", size: 1, offset: 0).first,
              let detail = try? await client.album(id: album.id) else { return }
        let position = Int64(ProcessInfo.processInfo.environment["GROOVE_POS"] ?? "") ?? 42_000
        let play = ProcessInfo.processInfo.environment["GROOVE_PLAY"] != nil
        if play { model.engine.volume = 0 }
        if !mode.contains("hop") { model.core.player.load(songs: detail.song, startIndex: 1, positionMs: position, play: play, original: nil) }
        if mode.contains("album") { path.append(Route.album(album.id)) }
        if mode.contains("artists") { selection = .artists }
        if mode.contains("remoteartist"), let sc = model.soulSync,
           let artist = try? await sc.findArtist(name: ProcessInfo.processInfo.environment["GROOVE_ARTIST"] ?? "Bastille") {
            path.append(Route.remoteArtist(artist))
        }
        if mode.contains("remotealbum"), let sc = model.soulSync,
           let found = try? await sc.search(query: ProcessInfo.processInfo.environment["GROOVE_ARTIST"] ?? "bastille wild world") {
            if let album = found.albums.first(where: { $0.albumType == "album" }) { path.append(Route.remoteAlbum(album)) }
        }
        if mode.contains("artistpage"), let artistId = album.artistId { path.append(Route.artist(artistId)) }
        if mode.contains("playlist"), let first = playlists.first { selection = .playlist(first.id) }
        if mode.contains("hop") {
            let names = (ProcessInfo.processInfo.environment["GROOVE_HOP"] ?? "Dire Straits|Oliver Tree").split(separator: "|").map(String.init)
            for name in names {
                guard let artist = try? await client.search(query: name).artist.first else { continue }
                query = name
                if ProcessInfo.processInfo.environment["GROOVE_NODROP"] == nil { openDropdown() }
                try? await Task.sleep(for: .seconds(1))
                open(.artist(artist.id))
                try? await Task.sleep(for: .seconds(3))
            }
        }
        if mode.contains("queue") { showQueue = true }
        if mode.contains("compact") { compactSidebar = true }
        if let q = ProcessInfo.processInfo.environment["GROOVE_QUERY"] { query = q; searched = q }
        if mode.contains("lyrics") {
            try? await Task.sleep(for: .seconds(1.5))
            setLyrics(true)
        }
    }
    #endif

    @ViewBuilder private var content: some View {
        if let searched {
            SearchView(client: client, query: searched, playlists: playlists)
        } else {
            switch selection {
            case .home: HomeView(client: client)
            case .discover: DiscoverView()
            case .albums: if model.showDownloaded { DownloadedLibrary(kind: .albums) } else { AlbumsView(client: client, type: albumType).id(albumType) }
            case .artists: if model.showDownloaded { DownloadedLibrary(kind: .artists) } else { ArtistsView(client: client) }
            case .playlists: if model.showDownloaded { DownloadedLibrary(kind: .playlists) } else { PlaylistsView(client: client) }
            case .favourites: FavouritesView()
            case .genres: GenresView()
            case .years: YearsView()
            case .history: HistoryView()
            case .playlist(let id): PlaylistView(client: client, id: id).id(id)
            }
        }
    }
}

extension View {
    /// Screenshot helper: GROOVE_BOTTOM pins scroll views to their end.
    @ViewBuilder func debugBottom() -> some View {
        #if DEBUG
        if ProcessInfo.processInfo.environment["GROOVE_BOTTOM"] != nil {
            defaultScrollAnchor(.bottom).defaultScrollAnchor(.bottom, for: .sizeChanges)
        } else { self }
        #else
        self
        #endif
    }
}

/// Runs an async load keyed on `id` and shows a spinner or error until it finishes.
struct OfflineError: LocalizedError {
    var errorDescription: String? { "You're offline. What you've downloaded is on Home and in the Library." }
}

struct Loading<T, Content: View>: View {
    @Environment(AppModel.self) private var model
    let id: String
    var cached: () -> T? = { nil }
    let load: () async throws -> T
    @ViewBuilder let content: (T) -> Content
    @State private var result: Result<T, Error>?
    @State private var loadedId: String?

    var body: some View {
        Group {
            switch result {
            case nil: ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
            case .failure(let error as OfflineError):
                ContentUnavailableView("Not Downloaded", systemImage: "icloud.slash", description: Text(error.localizedDescription))
            case .failure(let error):
                ContentUnavailableView("Couldn't Load", systemImage: "exclamationmark.triangle",
                                       description: Text(error.localizedDescription))
            case .success(let value): content(value)
            }
        }
        .task(id: "\(id)|\(model.libraryVersion)|\(model.offline)") {
            // Offline, only saved copies show; going back online loads again.
            if model.offline {
                if let stale = cached() { result = .success(stale) } else if case .success = result {} else { result = .failure(OfflineError()) }
                return
            }
            if loadedId == id, case .success = result {
                if let fresh = try? await load(), !Task.isCancelled { result = .success(fresh) }
                return
            }
            let stale = cached()
            result = stale.map { .success($0) }
            do { result = .success(try await load()) } catch { if stale == nil { result = .failure(error) } }
            loadedId = id
        }
    }
}

