import Foundation

enum MediaKind: String, Codable, Hashable {
    case movie
    case series
    case live
}

struct Profile: Identifiable, Codable, Hashable {
    var id: String = "default"
    var name: String = "Défaut"
    var colorHex: UInt64 = 0xFF3D50FA
    var avatar: String = "classic_smile"
    var pin: String? = nil
    var kids: Bool = false
    var maxAge: Int = 12
}

enum IptvType: String, Codable, CaseIterable, Hashable {
    case xtream = "XTREAM"
    case m3u = "M3U"
}

struct IptvAccount: Identifiable, Codable, Hashable {
    var id: String = UUID().uuidString.prefix(8).description
    var name: String = ""
    var type: IptvType = .xtream
    var url: String = ""
    var username: String = ""
    var password: String = ""
    var enabled: Bool = true
    var userAgent: String = ""
    var showLive: Bool = true
    var showMovies: Bool = true
    var showSeries: Bool = true
    var hiddenKeywords: String = ""

    var hiddenKeywordList: [String] {
        hiddenKeywords
            .components(separatedBy: CharacterSet(charactersIn: ",;"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
            .filter { !$0.isEmpty }
    }
}

struct StremioAddonEntry: Identifiable, Codable, Hashable {
    var id: String { manifestUrl.lowercased() }
    var manifestUrl: String
    var name: String
    var enabled: Bool = true
}

struct AppSettings: Codable {
    var stremioAddons: [StremioAddonEntry] = []
    var iptvAccounts: [IptvAccount] = []
    var preferredQuality: Int? = nil
    var useNativeAvPlayer: Bool = false
    var resumePlayback: Bool = true
    var autoPlayNextEpisode: Bool = true
    var tmdbApiKey: String = ""
    var nsfw: Bool = false
    var profiles: [Profile] = [Profile()]
    var currentProfile: String = "default"
    var askProfileAtStartup: Bool = true
}

struct SavedItem: Identifiable, Codable, Hashable {
    var id: String { "\(sourceId)|\(itemId)" }
    var sourceId: String
    var sourceName: String
    var itemId: String
    var title: String
    var posterUrl: String?
    var kind: MediaKind
    var year: Int?
}

struct HistoryEntry: Identifiable, Codable, Hashable {
    var id: String { item.id }
    var item: SavedItem
    var episodeLabel: String?
    var episodeKey: String?
    var watchedAt: TimeInterval = Date().timeIntervalSince1970
}

struct WatchProgress: Codable, Hashable {
    var positionSec: Double
    var durationSec: Double
    var updatedAt: TimeInterval = Date().timeIntervalSince1970

    var fraction: Double {
        guard durationSec > 0 else { return 0 }
        return min(max(positionSec / durationSec, 0), 1)
    }

    var finished: Bool {
        durationSec > 0 && (positionSec / durationSec) >= 0.90
    }
}

struct LibraryData: Codable {
    var favorites: [SavedItem] = []
    var history: [HistoryEntry] = []
    var progress: [String: WatchProgress] = [:]
}

struct MediaItem: Identifiable, Hashable {
    var id: String { "\(sourceId)|\(itemId)" }
    let sourceId: String
    let sourceName: String
    let itemId: String
    let title: String
    let posterUrl: String?
    let backgroundUrl: String?
    let kind: MediaKind
    let year: Int?
    let streamUrl: String?

    var toSaved: SavedItem {
        SavedItem(sourceId: sourceId, sourceName: sourceName, itemId: itemId, title: title, posterUrl: posterUrl, kind: kind, year: year)
    }
}

struct CatalogRow: Identifiable {
    let id: String
    let title: String
    let items: [MediaItem]
}

struct EpisodeItem: Identifiable, Hashable {
    let id: String
    let title: String
    let season: Int
    let episode: Int
    let thumbnailUrl: String?
    let overview: String?
    let streamKey: String
}

struct MediaDetails {
    let item: MediaItem
    let title: String
    let posterUrl: String?
    let backgroundUrl: String?
    let plot: String?
    let year: Int?
    let rating: Double?
    let genres: [String]
    let imdbId: String?
    let streamKey: String?
    let episodes: [EpisodeItem]
}

struct PlayableStream: Identifiable, Hashable {
    let id = UUID()
    let label: String
    let url: URL
    let quality: Int
    let headers: [String: String]
}

struct SubtitleTrack: Identifiable, Hashable {
    let id = UUID()
    let label: String
    let url: URL
}

struct PlaySession: Identifiable {
    let id = UUID()
    let title: String
    let subtitle: String?
    let sourceId: String
    let episodeKey: String
    let isLive: Bool
    let streams: [PlayableStream]
    let subtitles: [SubtitleTrack]
    let resumeFromSec: Double
}

struct ActorPerson: Identifiable, Hashable {
    var id: String { "\(imdbId ?? "")|\(tmdbId ?? 0)|\(name.lowercased())" }
    let name: String
    let role: String?
    let photoUrl: String?
    let tmdbId: Int?
    let imdbId: String?
}

struct ActorCredit: Identifiable, Hashable {
    var id: String { "\(imdbId ?? title)|\(year ?? 0)" }
    let title: String
    let year: Int?
    let posterUrl: String?
    let isSeries: Bool
    let rating: Double?
    let role: String?
    let imdbId: String?
}

struct ActorDetails {
    let name: String
    let photoUrl: String?
    let bio: String?
    let credits: [ActorCredit]
}

struct IptvChannel: Identifiable, Hashable {
    let id: String
    let accountId: String
    let accountName: String
    let name: String
    let group: String
    let logoUrl: String?
    let streamUrl: String
    let fallbackTsUrl: String?
    let kind: MediaKind
    let streamId: String?
    let headers: [String: String]
}

struct EpgItem: Identifiable, Hashable {
    let id = UUID()
    let title: String
    let description: String?
    let start: String?
    let end: String?
}
