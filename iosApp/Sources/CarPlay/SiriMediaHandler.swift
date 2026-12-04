import GrooveKit
import Intents

/// Handles SiriKit "Play <music> on Groove" voice commands via `GrooveCore.carLibrary`.
final class SiriMediaHandler: NSObject, INPlayMediaIntentHandling {
    func resolveMediaItems(
        for intent: INPlayMediaIntent,
        with completion: @escaping ([INPlayMediaMediaItemResolutionResult]) -> Void
    ) {
        let query = Self.searchQuery(from: intent.mediaSearch)
        guard !query.isEmpty else {
            completion(INPlayMediaMediaItemResolutionResult.successes(with: []))
            return
        }
        Task { @MainActor in
            let car = AppContainer.shared.model.core.carLibrary
            let matches = (try? await car.search(query: query, limit: 8)) ?? []
            let mediaItems = matches.map(Self.toMediaItem)
            if mediaItems.isEmpty {
                completion([.unsupported(forReason: .serviceUnavailable)])
            } else {
                completion(INPlayMediaMediaItemResolutionResult.successes(with: mediaItems))
            }
        }
    }

    func handle(
        intent: INPlayMediaIntent,
        completion: @escaping (INPlayMediaIntentResponse) -> Void
    ) {
        Task { @MainActor in
            let car = AppContainer.shared.model.core.carLibrary
            var played = false

            if let identifier = intent.mediaItems?.first?.identifier,
               let node = CarNodeIdCompanion.shared.parse(raw: identifier) {
                played = (try? await car.play(id: node))?.boolValue ?? false
            }

            if !played {
                let query = Self.searchQuery(from: intent.mediaSearch)
                if !query.isEmpty {
                    let results = (try? await car.search(query: query, limit: 10)) ?? []
                    if let first = results.first(where: \.playable) {
                        played = (try? await car.play(id: first.id))?.boolValue ?? false
                    }
                }
            }

            if !played {
                if intent.playShuffled == true {
                    played = (try? await car.play(id: CarNodeIdShuffleAll.shared))?.boolValue ?? false
                } else if let recent = car.recentItem() {
                    played = (try? await car.play(id: recent.id))?.boolValue ?? false
                } else {
                    played = (try? await car.play(id: CarNodeIdShuffleAll.shared))?.boolValue ?? false
                }
            }

            let response = INPlayMediaIntentResponse(code: played ? .success : .failure, userActivity: nil)
            completion(response)
        }
    }

    private static func searchQuery(from search: INMediaSearch?) -> String {
        guard let search else { return "" }
        return [search.mediaName, search.artistName, search.albumName]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    private static func toMediaItem(_ item: CarItem) -> INMediaItem {
        let type: INMediaItemType = switch item.mediaType {
        case .music: .song
        case .album: .album
        case .artist: .artist
        case .playlist: .playlist
        default: .unknown
        }
        return INMediaItem(
            identifier: item.id.encode(),
            title: item.title,
            type: type,
            artwork: nil,
            artist: item.subtitle
        )
    }
}
