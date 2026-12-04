import Foundation

actor EnrichmentService {
    static let shared = EnrichmentService()
    private var castCache: [String: [ActorPerson]] = [:]
    private var personCache: [String: ActorDetails] = [:]
    private var headshotCache: [String: (String?, String?)] = [:]

    private func cleanTitle(_ raw: String) -> String {
        raw.replacingOccurrences(of: #"\s*[\(\[](VF|VOSTFR|VO|FR|HD|4K|\d{4})[^\)\]]*[\)\]]"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func getJSON(_ urlString: String, accept: String? = nil) async -> [String: Any]? {
        guard let url = URL(string: urlString) else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = 12
        req.setValue("MonCloudi-iOS/3.6 (https://github.com/Nikola17/MonCloudi)", forHTTPHeaderField: "User-Agent")
        if let accept { req.setValue(accept, forHTTPHeaderField: "Accept") }
        guard let (data, _) = try? await URLSession.shared.data(for: req),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return obj
    }

    func cast(for details: MediaDetails, tmdbKey: String) async -> [ActorPerson] {
        let key = "\(details.item.id)|\(tmdbKey.isEmpty ? "free" : "tmdb")"
        if let cached = castCache[key] { return cached }

        let keyTrim = tmdbKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !keyTrim.isEmpty {
            let tmdbCast = await fetchTmdbCast(details: details, apiKey: keyTrim)
            if !tmdbCast.isEmpty {
                castCache[key] = tmdbCast
                return tmdbCast
            }
        }

        let freeCast = await fetchZeroConfigCast(details: details)
        castCache[key] = freeCast
        return freeCast
    }

    private func fetchTmdbCast(details: MediaDetails, apiKey: String) async -> [ActorPerson] {
        let type = details.item.kind == .series ? "tv" : "movie"
        guard let q = cleanTitle(details.title).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let search = await getJSON("https://api.themoviedb.org/3/search/\(type)?api_key=\(apiKey)&language=fr-FR&query=\(q)"),
              let results = search["results"] as? [[String: Any]],
              let tmdbId = results.first?["id"] as? Int,
              let credits = await getJSON("https://api.themoviedb.org/3/\(type)/\(tmdbId)/credits?api_key=\(apiKey)&language=fr-FR"),
              let castArr = credits["cast"] as? [[String: Any]] else { return [] }

        return castArr.prefix(14).compactMap { c in
            guard let name = c["name"] as? String, !name.isEmpty else { return nil }
            let path = c["profile_path"] as? String
            return ActorPerson(
                name: name,
                role: c["character"] as? String,
                photoUrl: path.map { "https://image.tmdb.org/t/p/w342\($0)" },
                tmdbId: c["id"] as? Int,
                imdbId: nil
            )
        }
    }

    private func fetchZeroConfigCast(details: MediaDetails) async -> [ActorPerson] {
        var imdbId = details.imdbId
        var names: [String] = []
        let cType = details.item.kind == .series ? "series" : "movie"
        if imdbId == nil, let q = cleanTitle(details.title).addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
           let cat = await getJSON("https://v3-cinemeta.strem.io/catalog/\(cType)/top/search=\(q).json"),
           let metas = cat["metas"] as? [[String: Any]] {
            imdbId = metas.first?["id"] as? String
        }
        if let tt = imdbId, tt.hasPrefix("tt"),
           let root = await getJSON("https://v3-cinemeta.strem.io/meta/\(cType)/\(tt).json"),
           let meta = root["meta"] as? [String: Any],
           let cast = meta["cast"] as? [String] {
            names = cast
        }

        var merged: [ActorPerson] = []
        var seen = Set<String>()
        if let tt = imdbId, tt.hasPrefix("tt") {
            for p in await fetchWikidataCast(imdbId: tt) {
                if seen.insert(p.name.lowercased()).inserted { merged.append(p) }
            }
        }
        for n in names where seen.insert(n.lowercased()).inserted {
            merged.append(ActorPerson(name: n, role: nil, photoUrl: nil, tmdbId: nil, imdbId: nil))
        }

        var enriched: [ActorPerson] = []
        for p in merged.prefix(14) {
            let (nm, photo) = await imdbHeadshot(name: p.name)
            enriched.append(ActorPerson(
                name: p.name,
                role: p.role,
                photoUrl: p.photoUrl ?? photo,
                tmdbId: p.tmdbId,
                imdbId: p.imdbId ?? nm
            ))
        }
        return enriched
    }

    private func fetchWikidataCast(imdbId: String) async -> [ActorPerson] {
        let sparql = """
        SELECT DISTINCT ?actorLabel ?imdb WHERE {
          ?work wdt:P345 "\(imdbId)" .
          ?work wdt:P161 ?actor .
          OPTIONAL { ?actor wdt:P345 ?imdb . }
          SERVICE wikibase:label { bd:serviceParam wikibase:language "fr,en". }
        } LIMIT 14
        """
        guard let q = sparql.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let root = await getJSON("https://query.wikidata.org/sparql?format=json&query=\(q)", accept: "application/sparql-results+json"),
              let results = root["results"] as? [String: Any],
              let bindings = results["bindings"] as? [[String: Any]] else { return [] }

        return bindings.compactMap { b in
            guard let label = (b["actorLabel"] as? [String: Any])?["value"] as? String, !label.isEmpty, !label.hasPrefix("Q") else { return nil }
            let nm = (b["imdb"] as? [String: Any])?["value"] as? String
            return ActorPerson(name: label, role: nil, photoUrl: nil, tmdbId: nil, imdbId: nm)
        }
    }

    private func imdbHeadshot(name: String) async -> (String?, String?) {
        let key = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if let cached = headshotCache[key] { return cached }
        guard let slug = key.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
              let root = await getJSON("https://v3.sg.media-imdb.com/suggestion/x/\(slug).json"),
              let arr = root["d"] as? [[String: Any]],
              let match = arr.first(where: { (($0["id"] as? String) ?? "").hasPrefix("nm") }) else {
            headshotCache[key] = (nil, nil)
            return (nil, nil)
        }
        let nm = match["id"] as? String
        let rawImg = (match["i"] as? [String: Any])?["imageUrl"] as? String
        let resized = rawImg?.replacingOccurrences(of: #"\._V1_.*\.jpg$"#, with: "._V1_UX320_.jpg", options: [.regularExpression, .caseInsensitive])
        headshotCache[key] = (nm, resized)
        return (nm, resized)
    }

    func personDetails(for person: ActorPerson, tmdbKey: String) async -> ActorDetails {
        let key = "\(person.id)|\(tmdbKey.isEmpty ? "free" : "tmdb")"
        if let cached = personCache[key] { return cached }

        let keyTrim = tmdbKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !keyTrim.isEmpty, let tid = person.tmdbId,
           let root = await getJSON("https://api.themoviedb.org/3/person/\(tid)?api_key=\(keyTrim)&language=fr-FR&append_to_response=combined_credits") {
            let photo = (root["profile_path"] as? String).map { "https://image.tmdb.org/t/p/w342\($0)" } ?? person.photoUrl
            let castArr = ((root["combined_credits"] as? [String: Any])?["cast"] as? [[String: Any]]) ?? []
            let credits: [ActorCredit] = castArr.compactMap { c in
                let title = (c["title"] as? String) ?? (c["name"] as? String) ?? ""
                guard !title.isEmpty else { return nil }
                let date = (c["release_date"] as? String) ?? (c["first_air_date"] as? String) ?? ""
                let poster = (c["poster_path"] as? String).map { "https://image.tmdb.org/t/p/w342\($0)" }
                return ActorCredit(
                    title: title,
                    year: Int(date.prefix(4)),
                    posterUrl: poster,
                    isSeries: (c["media_type"] as? String) == "tv",
                    rating: c["vote_average"] as? Double,
                    role: c["character"] as? String,
                    imdbId: nil
                )
            }.sorted { ($0.year ?? 0) > ($1.year ?? 0) }
            let result = ActorDetails(name: person.name, photoUrl: photo, bio: root["biography"] as? String, credits: credits)
            personCache[key] = result
            return result
        }

        let (nmFound, photoFound) = await imdbHeadshot(name: person.name)
        let nm = person.imdbId ?? nmFound
        let (bio, wikiThumb) = await fetchWikipediaSummary(name: person.name)
        let credits = nm != nil ? await fetchWikidataFilmography(imdbPersonId: nm!) : []
        let result = ActorDetails(
            name: person.name,
            photoUrl: person.photoUrl ?? photoFound ?? wikiThumb,
            bio: bio,
            credits: credits
        )
        personCache[key] = result
        return result
    }

    private func fetchWikipediaSummary(name: String) async -> (String?, String?) {
        let slug = name.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? name
        guard let root = await getJSON("https://fr.wikipedia.org/api/rest_v1/page/summary/\(slug)") else { return (nil, nil) }
        let bio = root["extract"] as? String
        let thumb = (root["thumbnail"] as? [String: Any])?["source"] as? String
        return (bio, thumb)
    }

    private func fetchWikidataFilmography(imdbPersonId: String) async -> [ActorCredit] {
        let sparql = """
        SELECT DISTINCT ?workLabel ?imdb ?year ?isSeries WHERE {
          ?actor wdt:P345 "\(imdbPersonId)" .
          ?work wdt:P161 ?actor .
          ?work wdt:P345 ?imdb .
          OPTIONAL { ?work wdt:P577 ?pubDate . BIND(YEAR(?pubDate) AS ?year) }
          BIND(EXISTS { ?work wdt:P31/wdt:P279* wd:Q5398426 } AS ?isSeries)
          SERVICE wikibase:label { bd:serviceParam wikibase:language "fr,en". }
        } ORDER BY DESC(?year) LIMIT 45
        """
        guard let q = sparql.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let root = await getJSON("https://query.wikidata.org/sparql?format=json&query=\(q)", accept: "application/sparql-results+json"),
              let results = root["results"] as? [String: Any],
              let bindings = results["bindings"] as? [[String: Any]] else { return [] }

        var seen = Set<String>()
        return bindings.compactMap { b in
            guard let title = (b["workLabel"] as? [String: Any])?["value"] as? String, !title.isEmpty, !title.hasPrefix("Q"),
                  let tt = (b["imdb"] as? [String: Any])?["value"] as? String, tt.hasPrefix("tt"),
                  seen.insert(tt).inserted else { return nil }
            let yearStr = (b["year"] as? [String: Any])?["value"] as? String
            let isSeries = ((b["isSeries"] as? [String: Any])?["value"] as? String) == "true"
            return ActorCredit(
                title: title,
                year: yearStr.flatMap { Int($0) },
                posterUrl: "https://images.metahub.space/poster/medium/\(tt)/img",
                isSeries: isSeries,
                rating: nil,
                role: nil,
                imdbId: tt
            )
        }
    }
}
