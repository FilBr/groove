import CarPlay
import GrooveKit
import UIKit

/// CarPlay scene delegate backed directly by `GrooveCore.carLibrary`.
@MainActor
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate, CPNowPlayingTemplateObserver, CPSearchTemplateDelegate {
    private var interfaceController: CPInterfaceController?
    private var watches: [Watch] = []
    private var model: AppModel { AppContainer.shared.model }
    private var carLibrary: CarLibrary { model.core.carLibrary }
    private var tabBar: CPTabBarTemplate?

    nonisolated func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController
    ) {
        Task { @MainActor in
            self.connect(interfaceController)
        }
    }

    nonisolated func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnectInterfaceController interfaceController: CPInterfaceController
    ) {
        Task { @MainActor in
            self.disconnect()
        }
    }

    private func connect(_ controller: CPInterfaceController) {
        interfaceController = controller
        let nowPlaying = CPNowPlayingTemplate.shared
        nowPlaying.add(self)
        nowPlaying.isUpNextButtonEnabled = true
        nowPlaying.isAlbumArtistButtonEnabled = true
        updateNowPlayingButtons()

        startObservers()
        Task { await buildRootTabs() }
    }

    private func disconnect() {
        CPNowPlayingTemplate.shared.remove(self)
        watches.forEach { $0.cancel() }
        watches = []
        interfaceController = nil
        tabBar = nil
    }

    private func startObservers() {
        watches.forEach { $0.cancel() }
        watches = [
            ObserveKt.observe(flow: model.core.nowPlaying, observer: CarFlowObserver { [weak self] _ in
                Task { @MainActor in self?.updateNowPlayingButtons() }
            }),
            ObserveKt.observe(flow: carLibrary.starredOverrides, observer: CarFlowObserver { [weak self] _ in
                Task { @MainActor in self?.updateNowPlayingButtons() }
            }),
            ObserveKt.observe(flow: model.core.offline, observer: CarFlowObserver { [weak self] _ in
                Task { @MainActor in await self?.buildRootTabs() }
            }),
        ]
    }

    // MARK: - Root Tab Bar

    private func buildRootTabs() async {
        guard let controller = interfaceController else { return }
        let maxTabs = min(CPTabBarTemplate.maximumTabCount, 4)
        let rootNodes = (try? await carLibrary.children(parent: CarNodeIdRoot.shared, page: 0, pageSize: Int32(maxTabs))) ?? []

        var templates: [CPTemplate] = []
        let searchButton: CPBarButton? = UIImage(systemName: "magnifyingglass").map { icon in
            CPBarButton(image: icon) { [weak self] _ in
                Task { @MainActor in self?.pushSearch() }
            }
        }
        for item in rootNodes.prefix(max(1, maxTabs)) {
            let list = CPListTemplate(title: item.title, sections: [])
            list.tabTitle = item.title
            list.tabImage = tabIcon(for: item.id)
            list.emptyViewTitleVariants = ["Empty"]
            list.emptyViewSubtitleVariants = [model.offline ? "Download music on iPhone to listen offline." : "No items available."]
            // CPTabBarTemplate rejects CPSearchTemplate as a tab; present search from the nav bar instead.
            if let searchButton {
                list.trailingNavigationBarButtons = [searchButton]
            }
            templates.append(list)
            Task { await populate(listTemplate: list, parent: item.id, includePlayAll: false) }
        }

        let bar = CPTabBarTemplate(templates: templates)
        self.tabBar = bar
        _ = try? await controller.setRootTemplate(bar, animated: false)
    }

    private func pushSearch() {
        guard let controller = interfaceController else { return }
        let search = CPSearchTemplate()
        search.delegate = self
        controller.pushTemplate(search, animated: true, completion: nil)
    }

    private func tabIcon(for nodeId: any CarNodeId) -> UIImage? {
        switch nodeId {
        case is CarNodeIdHomeTab: UIImage(systemName: "house.fill")
        case is CarNodeIdPlaylists: UIImage(systemName: "music.note.list")
        case is CarNodeIdLibraryTab: UIImage(systemName: "square.stack.fill")
        case is CarNodeIdDownloadsTab: UIImage(systemName: "arrow.down.circle.fill")
        default: UIImage(systemName: "music.note")
        }
    }

    // MARK: - Browse & Playback

    private func populate(listTemplate: CPListTemplate, parent: any CarNodeId, includePlayAll: Bool) async {
        let maxItems = max(1, CPListTemplate.maximumItemCount)
        let children = (try? await carLibrary.children(parent: parent, page: 0, pageSize: Int32(maxItems))) ?? []
        let maxSections = max(1, CPListTemplate.maximumSectionCount)

        if !includePlayAll && children.contains(where: { $0.groupTitle != nil }) {
            var order: [String] = []
            var grouped: [String: [CPListItem]] = [:]
            var count = 0
            for item in children {
                if count >= maxItems { break }
                let header = item.groupTitle ?? ""
                if grouped[header] == nil { order.append(header) }
                grouped[header, default: []].append(makeListItem(for: item))
                count += 1
            }
            let sections = order.prefix(maxSections).map { header in
                CPListSection(items: grouped[header] ?? [], header: header.isEmpty ? nil : header, sectionIndexTitle: nil)
            }
            listTemplate.updateSections(Array(sections))
            return
        }

        var rows: [CPListItem] = []
        if includePlayAll && !children.isEmpty {
            let playAll = CPListItem(text: "Play All", detailText: "\(children.count) tracks", image: UIImage(systemName: "play.fill"))
            playAll.handler = { [weak self] _, completion in
                Task { @MainActor in
                    guard let self else { completion(); return }
                    let played = (try? await self.carLibrary.play(id: parent))?.boolValue ?? false
                    completion()
                    if played { self.pushNowPlaying() }
                }
            }
            rows.append(playAll)
        }

        let remaining = max(0, maxItems - rows.count)
        for item in children.prefix(remaining) {
            rows.append(makeListItem(for: item))
        }

        let section = CPListSection(items: rows)
        listTemplate.updateSections(Array([section].prefix(maxSections)))
    }

    private func makeListItem(for item: CarItem) -> CPListItem {
        let placeholder = placeholderImage(for: item)
        let row = CPListItem(text: item.title, detailText: item.subtitle, image: placeholder)
        row.accessoryType = item.browsable ? .disclosureIndicator : .none

        if let song = item.song, model.current?.id == song.id {
            row.isPlaying = true
        }

        if let coverArt = item.coverArt {
            let sid = model.serverId(of: item.song?.id ?? coverArt)
            Task { [weak self, weak row] in
                guard let self, let row else { return }
                if let image = await self.loadCarArtwork(coverArt: coverArt, serverId: sid) {
                    row.setImage(image)
                }
            }
        }

        row.handler = { [weak self] _, completion in
            Task { @MainActor in
                guard let self else { completion(); return }
                if item.browsable {
                    await self.pushBrowseTemplate(for: item)
                    completion()
                } else if item.playable {
                    let played = (try? await self.carLibrary.play(id: item.id))?.boolValue ?? false
                    completion()
                    if played { self.pushNowPlaying() }
                } else {
                    completion()
                }
            }
        }
        return row
    }

    private func pushBrowseTemplate(for item: CarItem) async {
        guard let controller = interfaceController else { return }
        let list = CPListTemplate(title: item.title, sections: [])
        let canPlayWhole = item.playable && (item.id is CarNodeIdAlbum || item.id is CarNodeIdPlaylist || item.id is CarNodeIdArtist || item.id is CarNodeIdDiscoverMix)
        _ = try? await controller.pushTemplate(list, animated: true)
        await populate(listTemplate: list, parent: item.id, includePlayAll: canPlayWhole)
    }

    private func pushNowPlaying() {
        guard let controller = interfaceController else { return }
        if controller.topTemplate === CPNowPlayingTemplate.shared { return }
        controller.pushTemplate(CPNowPlayingTemplate.shared, animated: true, completion: nil)
    }

    private func placeholderImage(for item: CarItem) -> UIImage? {
        if item.id is CarNodeIdShuffleAll { return UIImage(systemName: "shuffle") }
        switch item.mediaType {
        case .album: return UIImage(systemName: "opticaldisc")
        case .artist: return UIImage(systemName: "music.mic")
        case .playlist: return UIImage(systemName: "music.note.list")
        case .music: return UIImage(systemName: "music.note")
        default: return UIImage(systemName: "folder")
        }
    }

    private func loadCarArtwork(coverArt: String, serverId: String?) async -> UIImage? {
        let saved = model.core.downloads.coverPath(coverArt: coverArt, serverId: serverId).map { URL(fileURLWithPath: $0) }
        guard let url = saved ?? model.coverURL(coverArt, size: 200, serverId: serverId) else { return nil }
        let headers = model.coverHeaders(coverArt: coverArt, serverId: serverId)
        let diskKey = "cover:\(model.coverCacheKey(coverArt, serverId: serverId)):200"
        return await ImageLoader.shared.image(url, headers: headers, diskKey: diskKey, maxPixelSize: 200)
    }

    // MARK: - CPNowPlayingTemplate Custom Buttons & Observer

    private func updateNowPlayingButtons() {
        let now = model.now
        let isStarred = now.current.map { carLibrary.isStarred(song: $0) } ?? false

        let shuffleImage = UIImage(systemName: "shuffle") ?? UIImage()
        let shuffleButton = CPNowPlayingImageButton(image: shuffleImage) { [weak self] _ in
            Task { @MainActor in self?.model.toggleShuffle() }
        }
        shuffleButton.isSelected = now.shuffle

        let repeatSymbol = now.repeat == RepeatMode.shared.ONE ? "repeat.1" : "repeat"
        let repeatImage = UIImage(systemName: repeatSymbol) ?? UIImage()
        let repeatButton = CPNowPlayingImageButton(image: repeatImage) { [weak self] _ in
            Task { @MainActor in self?.model.cycleRepeat() }
        }
        repeatButton.isSelected = now.repeat != RepeatMode.shared.OFF

        let starSymbol = isStarred ? "heart.fill" : "heart"
        let starImage = UIImage(systemName: starSymbol) ?? UIImage()
        let starButton = CPNowPlayingImageButton(image: starImage) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                _ = try? await self.carLibrary.toggleStarCurrent()
                self.updateNowPlayingButtons()
            }
        }
        starButton.isSelected = isStarred

        CPNowPlayingTemplate.shared.updateNowPlayingButtons([shuffleButton, repeatButton, starButton])
    }

    nonisolated func nowPlayingTemplateUpNextButtonTapped(_ nowPlayingTemplate: CPNowPlayingTemplate) {
        Task { @MainActor in self.presentUpNextQueue() }
    }

    nonisolated func nowPlayingTemplateAlbumArtistButtonTapped(_ nowPlayingTemplate: CPNowPlayingTemplate) {
        Task { @MainActor in
            guard let albumId = self.model.current?.albumId, !albumId.isEmpty else { return }
            let node = CarNodeIdAlbum(id: albumId)
            if let item = try? await self.carLibrary.item(id: node) {
                await self.pushBrowseTemplate(for: item)
            }
        }
    }

    private func presentUpNextQueue() {
        guard let controller = interfaceController else { return }
        let queue = model.now.queue
        let currentIndex = Int(model.now.index)
        let maxItems = max(1, CPListTemplate.maximumItemCount)
        let start = max(0, currentIndex)
        let slice = Array(queue.enumerated().dropFirst(start).prefix(maxItems))

        let items: [CPListItem] = slice.map { idx, song in
            let row = CPListItem(text: song.title, detailText: song.artist)
            row.isPlaying = idx == currentIndex
            row.handler = { [weak self] _, completion in
                Task { @MainActor in
                    self?.model.skip(to: idx)
                    completion()
                    controller.popTemplate(animated: true, completion: nil)
                }
            }
            return row
        }
        let template = CPListTemplate(title: "Up Next", sections: [CPListSection(items: items)])
        controller.pushTemplate(template, animated: true, completion: nil)
    }

    // MARK: - CPSearchTemplateDelegate

    nonisolated func searchTemplate(
        _ searchTemplate: CPSearchTemplate,
        updatedSearchText searchText: String,
        completionHandler: @escaping ([CPListItem]) -> Void
    ) {
        Task { @MainActor in
            let results = (try? await self.carLibrary.search(query: searchText, limit: 20)) ?? []
            let listItems = results.prefix(CPListTemplate.maximumItemCount).map { item -> CPListItem in
                let row = CPListItem(text: item.title, detailText: item.subtitle, image: self.placeholderImage(for: item))
                row.userInfo = item
                return row
            }
            completionHandler(Array(listItems))
        }
    }

    nonisolated func searchTemplate(
        _ searchTemplate: CPSearchTemplate,
        selectedResult item: CPListItem,
        completionHandler: @escaping () -> Void
    ) {
        Task { @MainActor in
            guard let carItem = item.userInfo as? CarItem else { completionHandler(); return }
            if carItem.playable && !carItem.browsable {
                let ok = (try? await self.carLibrary.play(id: carItem.id))?.boolValue ?? false
                completionHandler()
                if ok { self.pushNowPlaying() }
            } else if carItem.browsable {
                await self.pushBrowseTemplate(for: carItem)
                completionHandler()
            } else {
                completionHandler()
            }
        }
    }
}

private final class CarFlowObserver: NSObject, StateObserver {
    let block: (Any?) -> Void
    init(_ block: @escaping (Any?) -> Void) { self.block = block }
    func onChange(value: Any?) { block(value) }
}
