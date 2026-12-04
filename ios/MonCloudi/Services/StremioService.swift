import Foundation

struct StremioCatalog: Identifiable {
    var id: String { "\(type)|\(catalogId)" }
    let type: String
    let catalogId: String
    let name: String
    let searchable: Bool
    let searchRequired: Bool
}

struct StremioManifest {
    let id: String
    let name: String
    let description: String?
    let resources: [String]
    let types: [String]
    let catalogs: [StremioCatalog]
}

struct LoadedStremioAddon {
    let entry: StremioAddonEntry
    let baseUrl: String
    let manifest: StremioManifest

    var key: String { entry.manifestUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }

    func supports(_ resource: String, type: String? = nil) -> Bool {
        guard manifest.resources.contains(resource) else { return false }
        if let type, !manifest.types.isEmpty {
            return manifest.types.contains(type)
        }
        return true
    }
}

actor StremioService {
    static let shared = StremioService()
    private var loaded: [LoadedStremioAddon] = []

    nonisolated static func normalizeManifestUrl(_ input: String) -> String {
        var s = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.lowercased().hasPrefix("stremio://") {
            s = "https://" + s.dropFirst("stremio://".count)
        }
        if !s.hasSuffix("/manifest.json") {
            s = s.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/manifest.json"
        }
        return s
    }

    func fetchManifest(url raw: String) async throws -> StremioManifest {
        let normalized = Self.normalizeManifestUrl(raw)
        guard let url = URL(string: normalized) else { throw URLError(.badURL) }
        let (data, _) = try await URLSession.shared.data(from: url)
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw URLError(.cannotParseResponse)
        }
        let rawRes = json["resources"] as? [Any] ?? []
        let resources: [String] = rawRes.compactMap { item in
            if let str = item as? String { return str }
            if let dict = item as? [String: Any], let name = dict["name"] as? String { return name }
            return nil
        }
        let types = json["types"] as? [String] ?? []
        let rawCats = json["catalogs"] as? [[String: Any]] ?? []
        let catalogs: [StremioCatalog] = rawCats.compactMap { c in
            guard let type = c["type"] as? String, let cid = c["id"] as? String else { return nil }
            let extras = c["extra"] as? [[String: Any]] ?? []
            let searchExtra = extras.first(where: { ($0["name"] as? String) == "search" })
            let extraSupported = c["extraSupported"] as? [String] ?? []
            let extraRequired = c["extraRequired"] as? [String] ?? []
            let searchable = searchExtra != nil || extraSupported.contains("search")
            let searchRequired = (searchExtra?["isRequired"] as? Bool == true) || extraRequired.contains("search")
            let name = (c["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "\(type) · \(cid)"
            return StremioCatalog(type: type, catalogId: cid, name: name, searchable: searchable, searchRequired: searchRequired)
        }
        return StremioManifest(
            id: (json["id"] as? String) ?? "addon",
            name: (json["name"] as? String) ?? "Addon Stremio",
            description: json["description"] as? String,
            resources: resources,
            types: types,
            catalogs: catalogs
        )
    }

    func sync(entries: [StremioAddonEntry]) async {
        var next: [LoadedStremioAddon] = []
        for entry in entries where entry.enabled {
            let normalized = Self.normalizeManifestUrl(entry.manifestUrl)
            if let manifest = try? await fetchManifest(url: normalized) {
                let base = normalized.replacingOccurrences(of: "/manifest.json", with: "")
                next.append(LoadedStremioAddon(entry: entry, baseUrl: base, manifest: manifest))
            }
        }
        loaded = next
    }

    func currentAddons() -> [LoadedStremioAddon] { loaded }

    func homeRows() async -> [CatalogRow] {
        var rows: [CatalogRow] = []
        for addon in loaded {
            for cat in addon.manifest.catalogs.filter({ !$0.searchRequired }).prefix(5) {
                let items = await fetchCatalog(addon: addon, catalog: cat, query: nil)
                if !items.isEmpty {
                    rows.append(CatalogRow(id: "\(addon.key)|\(cat.id)", title: "\(cat.name) · \(addon.manifest.name)", items: Array(items.prefix(24))))
                }
            }
        }
        return rows
    }

    func search(query: String) async -> [MediaItem] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return [] }
        var out: [MediaItem] = []
        var seen = Set<String>()
        for addon in loaded {
            for cat in addon.manifest.catalogs.filter({ $0.searchable }).prefix(4) {
                let items = await fetchCatalog(addon: addon, catalog: cat, query: q)
                for it in items where seen.insert(it.id).inserted {
                    out.append(it)
                }
            }
        }
        return out
    }

    private func fetchCatalog(addon: LoadedStremioAddon, catalog: StremioCatalog, query: String?) async -> [MediaItem] {
        let path: String
        if let query, let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) {
            path = "\(addon.baseUrl)/catalog/\(catalog.type)/\(catalog.catalogId)/search=\(encoded).json"
        } else {
            path = "\(addon.baseUrl)/catalog/\(catalog.type)/\(catalog.catalogId).json"
        }
        guard let url = URL(string: path),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let metas = json["metas"] as? [[String: Any]] else { return [] }

        return metas.compactMap { m in
            guard let mid = m["id"] as? String, let title = m["name"] as? String else { return nil }
            let typeStr = (m["type"] as? String) ?? catalog.type
            let kind: MediaKind = (typeStr == "series" || typeStr == "anime") ? .series : .movie
            let year = ((m["releaseInfo"] as? String) ?? "\(m["year"] ?? "")").prefix(4)
            return MediaItem(
                sourceId: "stremio:\(addon.key)",
                sourceName: addon.manifest.name,
                itemId: "\(typeStr)|\(mid)",
                title: title,
                posterUrl: m["poster"] as? String,
                backgroundUrl: m["background"] as? String,
                kind: kind,
                year: Int(year),
                streamUrl: nil
            )
        }
    }

    func loadDetails(item: MediaItem) async -> MediaDetails? {
        let parts = item.itemId.split(separator: "|", maxSplits: 1).map { String($0) }
        guard parts.count == 2 else { return nil }
        let typeStr = parts[0]
        let rawId = parts[1]
        let addonKey = item.sourceId.replacingOccurrences(of: "stremio:", with: "")
        let primary = loaded.first(where: { $0.key == addonKey })
        let encodedId = rawId.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? rawId

        var meta: [String: Any]? = nil
        if let primary, primary.supports("meta", type: typeStr),
           let url = URL(string: "\(primary.baseUrl)/meta/\(typeStr)/\(encodedId).json"),
           let (data, _) = try? await URLSession.shared.data(from: url),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            meta = root["meta"] as? [String: Any]
        }
        if meta == nil, rawId.hasPrefix("tt"),
           let url = URL(string: "https://v3-cinemeta.strem.io/meta/\(typeStr)/\(encodedId).json"),
           let (data, _) = try? await URLSession.shared.data(from: url),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            meta = root["meta"] as? [String: Any]
        }

        let title = (meta?["name"] as? String) ?? item.title
        let poster = (meta?["poster"] as? String) ?? item.posterUrl
        let bg = (meta?["background"] as? String) ?? item.backgroundUrl ?? poster
        let plot = meta?["description"] as? String
        let year = Int(((meta?["releaseInfo"] as? String) ?? "").prefix(4)) ?? item.year
        let rating = Double((meta?["imdbRating"] as? String) ?? "")
        let genres = meta?["genres"] as? [String] ?? []
        let imdbId = (meta?["imdb_id"] as? String) ?? (rawId.hasPrefix("tt") ? rawId : nil)

        let rawVideos = meta?["videos"] as? [[String: Any]] ?? []
        let episodes: [EpisodeItem] = rawVideos.compactMap { v in
            guard let eid = v["id"] as? String else { return nil }
            let season = (v["season"] as? Int) ?? 1
            let epNum = (v["episode"] as? Int) ?? (v["number"] as? Int) ?? 0
            let streamId = (imdbId != nil && !eid.hasPrefix("tt") && epNum > 0) ? "\(imdbId!):\(season):\(epNum)" : eid
            let epTitle = (v["title"] as? String) ?? (v["name"] as? String) ?? "Épisode \(epNum)"
            return EpisodeItem(
                id: eid,
                title: epTitle,
                season: max(1, season),
                episode: epNum,
                thumbnailUrl: v["thumbnail"] as? String,
                overview: v["overview"] as? String,
                streamKey: "\(typeStr)|\(streamId)"
            )
        }.sorted { ($0.season, $0.episode) < ($1.season, $1.episode) }

        return MediaDetails(
            item: item,
            title: title,
            posterUrl: poster,
            backgroundUrl: bg,
            plot: plot,
            year: year,
            rating: rating,
            genres: genres,
            imdbId: imdbId,
            streamKey: "\(typeStr)|\(imdbId ?? rawId)",
            episodes: episodes
        )
    }

    func resolveStreams(sourceId: String, streamKey: String, preferredQuality: Int?) async -> ([PlayableStream], [SubtitleTrack]) {
        let parts = streamKey.split(separator: "|", maxSplits: 1).map { String($0) }
        guard parts.count == 2 else { return ([], []) }
        let typeStr = parts[0]
        let id = parts[1]
        let encodedId = id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id
        let primaryKey = sourceId.replacingOccurrences(of: "stremio:", with: "")
        let ordered = loaded.sorted { ($0.key == primaryKey ? 0 : 1) < ($1.key == primaryKey ? 0 : 1) }

        var streams: [PlayableStream] = []
        var subs: [SubtitleTrack] = []

        for addon in ordered where addon.supports("stream", type: typeStr) {
            guard let url = URL(string: "\(addon.baseUrl)/stream/\(typeStr)/\(encodedId).json"),
                  let (data, _) = try? await URLSession.shared.data(from: url),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let arr = root["streams"] as? [[String: Any]] else { continue }

            for s in arr {
                guard let urlStr = s["url"] as? String, urlStr.hasPrefix("http"), let streamUrl = URL(string: urlStr) else { continue }
                let labelParts = [s["name"] as? String, s["title"] as? String, s["description"] as? String]
                    .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty }
                let label = labelParts.joined(separator: " · ").replacingOccurrences(of: "\n", with: " ")
                let hints = s["behaviorHints"] as? [String: Any]
                let filename = (hints?["filename"] as? String) ?? ""
                let quality = Self.parseQuality("\(label) \(filename)")
                var headers: [String: String] = [:]
                if let proxy = hints?["proxyHeaders"] as? [String: Any],
                   let req = proxy["request"] as? [String: Any] {
                    for (k, v) in req {
                        if let str = v as? String { headers[k] = str }
                    }
                }
                streams.append(PlayableStream(label: label.isEmpty ? addon.manifest.name : label, url: streamUrl, quality: quality, headers: headers))

                if let subArr = s["subtitles"] as? [[String: Any]] {
                    for sub in subArr {
                        if let su = sub["url"] as? String, let u = URL(string: su) {
                            subs.append(SubtitleTrack(label: (sub["lang"] as? String) ?? "Sous-titre", url: u))
                        }
                    }
                }
            }
        }

        let sorted = streams.sorted { a, b in
            if let pref = preferredQuality {
                let aFit = a.quality > 0 && a.quality <= pref ? 1 : 0
                let bFit = b.quality > 0 && b.quality <= pref ? 1 : 0
                if aFit != bFit { return aFit > bFit }
            }
            return a.quality > b.quality
        }
        return (sorted, subs)
    }

    nonisolated static func parseQuality(_ text: String) -> Int {
        let up = text.uppercased()
        if up.contains("2160") || up.contains("4K") || up.contains("UHD") { return 2160 }
        if up.contains("1440") || up.contains("2K") { return 1440 }
        if up.contains("1080") || up.contains("FHD") { return 1080 }
        if up.contains("720") || up.contains("HD") { return 720 }
        if up.contains("480") || up.contains("SD") { return 480 }
        return 0
    }
}
