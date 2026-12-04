import Foundation

actor IptvService {
    static let shared = IptvService()
    private var cache: [String: [IptvChannel]] = [:]
    private let nsfwWords = ["xxx", "adult", "18+", "+18", "porn", "erotic", "hentai", "for adults"]

    func invalidate() {
        cache.removeAll()
    }

    private func isHidden(_ text: String, account: IptvAccount, nsfwEnabled: Bool, kidsProfile: Bool) -> Bool {
        let lower = text.lowercased()
        if account.hiddenKeywordList.contains(where: { lower.contains($0) }) { return true }
        if !nsfwEnabled || kidsProfile {
            if nsfwWords.contains(where: { lower.contains($0) }) { return true }
        }
        return false
    }

    func channels(for accounts: [IptvAccount], nsfwEnabled: Bool, kidsProfile: Bool) async -> [IptvChannel] {
        var out: [IptvChannel] = []
        for acc in accounts where acc.enabled && !acc.url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let list: [IptvChannel]
            if let cached = cache[acc.id] {
                list = cached
            } else {
                list = await loadAccount(acc)
                cache[acc.id] = list
            }
            out.append(contentsOf: list.filter { !isHidden("\($0.group) \($0.name)", account: acc, nsfwEnabled: nsfwEnabled, kidsProfile: kidsProfile) })
        }
        return out
    }

    func homeRows(accounts: [IptvAccount], nsfwEnabled: Bool, kidsProfile: Bool) async -> [CatalogRow] {
        let all = await channels(for: accounts, nsfwEnabled: nsfwEnabled, kidsProfile: kidsProfile)
        let vod = all.filter { $0.kind != .live }
        let grouped = Dictionary(grouping: vod, by: { "\($0.group) · \($0.accountName)" })
        return grouped.keys.sorted().prefix(8).map { key in
            let items = (grouped[key] ?? []).prefix(24).map { ch in
                MediaItem(
                    sourceId: "iptv:\(ch.accountId)",
                    sourceName: ch.accountName,
                    itemId: ch.id,
                    title: ch.name,
                    posterUrl: ch.logoUrl,
                    backgroundUrl: ch.logoUrl,
                    kind: ch.kind,
                    year: nil,
                    streamUrl: ch.streamUrl
                )
            }
            return CatalogRow(id: "iptv|\(key)", title: key, items: Array(items))
        }
    }

    func loadDetails(item: MediaItem, account: IptvAccount) async -> MediaDetails {
        if item.kind == .series, account.type == .xtream {
            let seriesId = item.itemId.replacingOccurrences(of: "series:", with: "")
            let (plot, bg, episodes) = await fetchXtreamSeries(account: account, seriesId: seriesId)
            return MediaDetails(
                item: item,
                title: item.title,
                posterUrl: item.posterUrl,
                backgroundUrl: bg ?? item.posterUrl,
                plot: plot,
                year: nil,
                rating: nil,
                genres: [],
                imdbId: nil,
                streamKey: item.streamUrl,
                episodes: episodes
            )
        }
        return MediaDetails(
            item: item,
            title: item.title,
            posterUrl: item.posterUrl,
            backgroundUrl: item.backgroundUrl ?? item.posterUrl,
            plot: nil,
            year: nil,
            rating: nil,
            genres: [],
            imdbId: nil,
            streamKey: item.streamUrl,
            episodes: []
        )
    }

    func shortEpg(account: IptvAccount, streamId: String) async -> [EpgItem] {
        guard account.type == .xtream else { return [] }
        let base = account.url.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let u = account.username.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? account.username
        let p = account.password.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? account.password
        guard let url = URL(string: "\(base)/player_api.php?username=\(u)&password=\(p)&action=get_short_epg&stream_id=\(streamId)&limit=2"),
              let (data, _) = try? await request(url: url, userAgent: account.userAgent),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["epg_listings"] as? [[String: Any]] else { return [] }

        return list.compactMap { row in
            let title = decodeB64((row["title"] as? String) ?? "")
            guard !title.isEmpty else { return nil }
            let desc = decodeB64((row["description"] as? String) ?? "")
            return EpgItem(title: title, description: desc.isEmpty ? nil : desc, start: row["start"] as? String, end: row["end"] as? String)
        }
    }

    private func decodeB64(_ raw: String) -> String {
        guard !raw.isEmpty, let d = Data(base64Encoded: raw), let s = String(data: d, encoding: .utf8) else {
            return raw.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func request(url: URL, userAgent: String) async throws -> (Data, URLResponse) {
        var req = URLRequest(url: url)
        req.timeoutInterval = 30
        if !userAgent.isEmpty {
            req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        }
        return try await URLSession.shared.data(for: req)
    }

    private func loadAccount(_ acc: IptvAccount) async -> [IptvChannel] {
        acc.type == .xtream ? await loadXtream(acc) : await loadM3u(acc)
    }

    private func loadXtream(_ acc: IptvAccount) async -> [IptvChannel] {
        let base = acc.url.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let u = acc.username.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? acc.username
        let p = acc.password.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? acc.password
        let headers = acc.userAgent.isEmpty ? [:] : ["User-Agent": acc.userAgent]
        var result: [IptvChannel] = []

        func fetchArray(_ action: String) async -> [[String: Any]] {
            guard let url = URL(string: "\(base)/player_api.php?username=\(u)&password=\(p)&action=\(action)"),
                  let (data, resp) = try? await request(url: url, userAgent: acc.userAgent),
                  (resp as? HTTPURLResponse)?.statusCode ?? 500 < 400,
                  let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
            return arr
        }

        if acc.showLive {
            let cats = Dictionary(uniqueKeysWithValues: await fetchArray("get_live_categories").compactMap { c -> (String, String)? in
                guard let id = c["category_id"] else { return nil }
                return ("\(id)", (c["category_name"] as? String) ?? "TV en direct")
            })
            for row in await fetchArray("get_live_streams") {
                guard let sid = row["stream_id"], let title = row["name"] as? String else { continue }
                let idStr = "\(sid)"
                let catId = "\(row["category_id"] ?? "")"
                result.append(IptvChannel(
                    id: "live:\(idStr)",
                    accountId: acc.id,
                    accountName: acc.name,
                    name: title,
                    group: cats[catId] ?? "TV en direct",
                    logoUrl: (row["stream_icon"] as? String).flatMap { $0.hasPrefix("http") ? $0 : nil },
                    streamUrl: "\(base)/live/\(u)/\(p)/\(idStr).m3u8",
                    fallbackTsUrl: "\(base)/live/\(u)/\(p)/\(idStr).ts",
                    kind: .live,
                    streamId: idStr,
                    headers: headers
                ))
            }
        }

        if acc.showMovies {
            let cats = Dictionary(uniqueKeysWithValues: await fetchArray("get_vod_categories").compactMap { c -> (String, String)? in
                guard let id = c["category_id"] else { return nil }
                return ("\(id)", (c["category_name"] as? String) ?? "Films")
            })
            for row in await fetchArray("get_vod_streams") {
                guard let sid = row["stream_id"], let title = row["name"] as? String else { continue }
                let idStr = "\(sid)"
                let ext = ((row["container_extension"] as? String) ?? "mp4").isEmpty ? "mp4" : ((row["container_extension"] as? String) ?? "mp4")
                let catId = "\(row["category_id"] ?? "")"
                result.append(IptvChannel(
                    id: "movie:\(idStr)",
                    accountId: acc.id,
                    accountName: acc.name,
                    name: title,
                    group: cats[catId] ?? "Films",
                    logoUrl: (row["stream_icon"] as? String).flatMap { $0.hasPrefix("http") ? $0 : nil },
                    streamUrl: "\(base)/movie/\(u)/\(p)/\(idStr).\(ext)",
                    fallbackTsUrl: nil,
                    kind: .movie,
                    streamId: idStr,
                    headers: headers
                ))
            }
        }

        if acc.showSeries {
            let cats = Dictionary(uniqueKeysWithValues: await fetchArray("get_series_categories").compactMap { c -> (String, String)? in
                guard let id = c["category_id"] else { return nil }
                return ("\(id)", (c["category_name"] as? String) ?? "Séries")
            })
            for row in await fetchArray("get_series") {
                guard let sid = row["series_id"], let title = row["name"] as? String else { continue }
                let idStr = "\(sid)"
                let catId = "\(row["category_id"] ?? "")"
                result.append(IptvChannel(
                    id: "series:\(idStr)",
                    accountId: acc.id,
                    accountName: acc.name,
                    name: title,
                    group: cats[catId] ?? "Séries",
                    logoUrl: (row["cover"] as? String).flatMap { $0.hasPrefix("http") ? $0 : nil },
                    streamUrl: "xtream-series:\(idStr)",
                    fallbackTsUrl: nil,
                    kind: .series,
                    streamId: idStr,
                    headers: headers
                ))
            }
        }
        return result
    }

    private func fetchXtreamSeries(account: IptvAccount, seriesId: String) async -> (String?, String?, [EpisodeItem]) {
        let base = account.url.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let u = account.username.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? account.username
        let p = account.password.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? account.password
        guard let url = URL(string: "\(base)/player_api.php?username=\(u)&password=\(p)&action=get_series_info&series_id=\(seriesId)"),
              let (data, _) = try? await request(url: url, userAgent: account.userAgent),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return (nil, nil, []) }

        let info = root["info"] as? [String: Any]
        let plot = info?["plot"] as? String
        let bg: String?
        if let arr = info?["backdrop_path"] as? [String] {
            bg = arr.first(where: { $0.hasPrefix("http") })
        } else {
            bg = info?["backdrop_path"] as? String
        }

        var episodes: [EpisodeItem] = []
        func parseList(_ arr: [[String: Any]], defaultSeason: Int) {
            for ep in arr {
                guard let epId = ep["id"] else { continue }
                let ext = ((ep["container_extension"] as? String) ?? "mp4").isEmpty ? "mp4" : ((ep["container_extension"] as? String) ?? "mp4")
                let season = (ep["season"] as? Int) ?? Int("\(ep["season"] ?? "")") ?? defaultSeason
                let num = (ep["episode_num"] as? Int) ?? Int("\(ep["episode_num"] ?? "")") ?? 0
                let epInfo = ep["info"] as? [String: Any]
                episodes.append(EpisodeItem(
                    id: "\(epId)",
                    title: (ep["title"] as? String) ?? "Épisode \(num)",
                    season: max(1, season),
                    episode: num,
                    thumbnailUrl: epInfo?["movie_image"] as? String,
                    overview: epInfo?["plot"] as? String,
                    streamKey: "\(base)/series/\(u)/\(p)/\(epId).\(ext)"
                ))
            }
        }

        if let dict = root["episodes"] as? [String: [[String: Any]]] {
            for (k, arr) in dict { parseList(arr, defaultSeason: Int(k) ?? 1) }
        } else if let nested = root["episodes"] as? [[[String: Any]]] {
            for (idx, arr) in nested.enumerated() { parseList(arr, defaultSeason: idx + 1) }
        }
        return (plot, bg, episodes.sorted { ($0.season, $0.episode) < ($1.season, $1.episode) })
    }

    private func loadM3u(_ acc: IptvAccount) async -> [IptvChannel] {
        guard let url = URL(string: acc.url),
              let (data, _) = try? await request(url: url, userAgent: acc.userAgent),
              let text = String(data: data, encoding: .utf8) else { return [] }
        let headers = acc.userAgent.isEmpty ? [:] : ["User-Agent": acc.userAgent]
        var result: [IptvChannel] = []
        var curName = ""
        var curGroup = "TV en direct"
        var curLogo: String? = nil
        var idx = 0

        for rawLine in text.split(whereSeparator: \.isNewline) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.hasPrefix("#EXTINF") {
                curLogo = extractAttr("tvg-logo", from: line)
                curGroup = extractAttr("group-title", from: line) ?? "TV en direct"
                curName = line.components(separatedBy: ",").last?.trimmingCharacters(in: .whitespaces) ?? ""
            } else if line.hasPrefix("http") {
                let kind: MediaKind = line.lowercased().contains("/movie/") ? .movie : (line.lowercased().contains("/series/") ? .series : .live)
                if (kind == .live && acc.showLive) || (kind == .movie && acc.showMovies) || (kind == .series && acc.showSeries) {
                    idx += 1
                    result.append(IptvChannel(
                        id: "m3u:\(idx)",
                        accountId: acc.id,
                        accountName: acc.name,
                        name: curName.isEmpty ? "Chaîne \(idx)" : curName,
                        group: curGroup,
                        logoUrl: curLogo,
                        streamUrl: line,
                        fallbackTsUrl: nil,
                        kind: kind,
                        streamId: nil,
                        headers: headers
                    ))
                }
                curName = ""
            }
        }
        return result
    }

    private func extractAttr(_ key: String, from line: String) -> String? {
        guard let range = line.range(of: "\(key)=\"") else { return nil }
        let tail = line[range.upperBound...]
        guard let end = tail.firstIndex(of: "\"") else { return nil }
        let val = String(tail[..<end])
        return val.isEmpty ? nil : val
    }
}
