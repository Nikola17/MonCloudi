import SwiftUI

struct DetailsView: View {
    let item: MediaItem
    let onPlaySession: (PlaySession) -> Void
    @EnvironmentObject private var store: AppStore

    @State private var details: MediaDetails? = nil
    @State private var cast: [ActorPerson] = []
    @State private var selectedSeason = 1
    @State private var loading = true
    @State private var resolving = false

    var body: some View {
        ScrollView {
            if loading {
                ProgressView()
                    .tint(Color.mcPrimary)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 120)
            } else if let d = details {
                VStack(alignment: .leading, spacing: 20) {
                    // Backdrop header
                    ZStack(alignment: .bottomLeading) {
                        AsyncImage(url: (d.backgroundUrl ?? d.posterUrl).flatMap { URL(string: $0) }) { phase in
                            if let img = phase.image {
                                img.resizable().scaledToFill()
                            } else {
                                Color.mcSurface
                            }
                        }
                        .frame(height: 290)
                        .frame(maxWidth: .infinity)
                        .clipped()

                        LinearGradient(colors: [.clear, Color.mcBackground], startPoint: .top, endPoint: .bottom)

                        VStack(alignment: .leading, spacing: 6) {
                            Text(d.title)
                                .font(.title.weight(.bold))
                                .foregroundStyle(.white)
                            HStack(spacing: 12) {
                                if let rating = d.rating {
                                    Label(String(format: "%.1f", rating), systemImage: "star.fill")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.yellow)
                                }
                                if let y = d.year {
                                    Text("\(y)").foregroundStyle(Color.mcMuted)
                                }
                                Text(item.sourceName).foregroundStyle(Color.mcPrimarySoft).font(.subheadline.weight(.semibold))
                            }
                        }
                        .padding(16)
                    }

                    // Primary actions
                    HStack(spacing: 12) {
                        Button {
                            Task { await playMain(d) }
                        } label: {
                            HStack {
                                if resolving {
                                    ProgressView().tint(.white)
                                } else {
                                    Image(systemName: "play.fill")
                                }
                                Text(resolving ? "Sources…" : "Lecture")
                                    .fontWeight(.semibold)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(Color.mcPrimary, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .foregroundStyle(.white)
                        }
                        .disabled(resolving)

                        let fav = store.isFavorite(item.toSaved)
                        Button {
                            store.toggleFavorite(item.toSaved)
                        } label: {
                            Image(systemName: fav ? "checkmark" : "plus")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .frame(width: 48, height: 46)
                                .background(Color.mcSurfaceHigh, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                    }
                    .padding(.horizontal, 16)

                    if !d.genres.isEmpty {
                        Text(d.genres.prefix(4).joined(separator: "  •  "))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(Color.mcMuted)
                            .padding(.horizontal, 16)
                    }

                    if let plot = d.plot, !plot.isEmpty {
                        Text(plot)
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.9))
                            .padding(.horizontal, 16)
                    }

                    // Series seasons & episodes
                    if !d.episodes.isEmpty {
                        let seasons = Array(Set(d.episodes.map { $0.season })).sorted()
                        if seasons.count > 1 {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 8) {
                                    ForEach(seasons, id: \.self) { s in
                                        Button {
                                            selectedSeason = s
                                        } label: {
                                            Text("Saison \(s)")
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.white)
                                                .padding(.horizontal, 14)
                                                .padding(.vertical, 7)
                                                .background(selectedSeason == s ? Color.mcPrimary : Color.mcSurfaceHigh, in: Capsule())
                                        }
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }

                        let seasonEps = d.episodes.filter { $0.season == selectedSeason }
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Épisodes (\(seasonEps.count))")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 16)

                            ForEach(seasonEps) { ep in
                                Button {
                                    Task { await playEpisode(d, ep: ep) }
                                } label: {
                                    HStack(spacing: 12) {
                                        AsyncImage(url: (ep.thumbnailUrl ?? d.backgroundUrl ?? d.posterUrl).flatMap { URL(string: $0) }) { phase in
                                            if let img = phase.image {
                                                img.resizable().scaledToFill()
                                            } else {
                                                Color.mcSurfaceHigh
                                            }
                                        }
                                        .frame(width: 112, height: 64)
                                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                                        VStack(alignment: .leading, spacing: 4) {
                                            Text("E\(ep.episode) · \(ep.title)")
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.white)
                                                .lineLimit(1)
                                            if let ov = ep.overview, !ov.isEmpty {
                                                Text(ov)
                                                    .font(.caption)
                                                    .foregroundStyle(Color.mcMuted)
                                                    .lineLimit(2)
                                            }
                                            if let prog = store.progress(sourceId: item.sourceId, episodeKey: ep.streamKey) {
                                                ProgressView(value: prog.fraction).tint(Color.mcPrimary)
                                            }
                                        }
                                        Spacer()
                                        Image(systemName: "play.circle.fill")
                                            .font(.title2)
                                            .foregroundStyle(Color.mcPrimarySoft)
                                    }
                                    .padding(10)
                                    .background(Color.mcSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                .padding(.horizontal, 16)
                            }
                        }
                    }

                    // Cast with circular top-cropped face photos -> ActorView
                    if !cast.isEmpty {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("Acteurs et distribution")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 16)

                            ScrollView(.horizontal, showsIndicators: false) {
                                LazyHStack(spacing: 14) {
                                    ForEach(cast) { person in
                                        NavigationLink(value: person) {
                                            VStack(spacing: 6) {
                                                AsyncImage(url: person.photoUrl.flatMap { URL(string: $0) }) { phase in
                                                    if let img = phase.image {
                                                        img.resizable().scaledToFill()
                                                    } else {
                                                        ZStack {
                                                            Color.mcSurfaceHigh
                                                            Text(String(person.name.prefix(2)).uppercased())
                                                                .font(.headline.weight(.bold))
                                                                .foregroundStyle(.white)
                                                        }
                                                    }
                                                }
                                                .frame(width: 78, height: 78, alignment: .top)
                                                .clipShape(Circle())
                                                Text(person.name)
                                                    .font(.caption.weight(.semibold))
                                                    .foregroundStyle(.white)
                                                    .lineLimit(1)
                                                if let role = person.role {
                                                    Text(role)
                                                        .font(.caption2)
                                                        .foregroundStyle(Color.mcMuted)
                                                        .lineLimit(1)
                                                }
                                            }
                                            .frame(width: 86)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }
                    }
                }
                .padding(.bottom, 36)
            }
        }
        .background(Color.mcBackground)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: item.id) {
            await loadDetails()
        }
    }

    private func loadDetails() async {
        loading = true
        let loaded: MediaDetails?
        if item.sourceId.hasPrefix("stremio:") {
            loaded = await StremioService.shared.loadDetails(item: item)
        } else if item.sourceId.hasPrefix("iptv:") {
            let accId = item.sourceId.replacingOccurrences(of: "iptv:", with: "")
            if let acc = store.settings.iptvAccounts.first(where: { $0.id == accId }) {
                loaded = await IptvService.shared.loadDetails(item: item, account: acc)
            } else {
                loaded = nil
            }
        } else {
            loaded = nil
        }
        details = loaded
        if let firstSeason = loaded?.episodes.map({ $0.season }).min() {
            selectedSeason = firstSeason
        }
        loading = false
        if let loaded, item.kind != .live {
            cast = await EnrichmentService.shared.cast(for: loaded, tmdbKey: store.settings.tmdbApiKey)
        }
    }

    private func playMain(_ d: MediaDetails) async {
        if let ep = d.episodes.first {
            await playEpisode(d, ep: ep)
            return
        }
        guard let key = d.streamKey else {
            store.showToast("Aucune source trouvée")
            return
        }
        await launchStream(details: d, streamKey: key, episodeLabel: nil)
    }

    private func playEpisode(_ d: MediaDetails, ep: EpisodeItem) async {
        let label = "S\(ep.season)·E\(ep.episode) — \(ep.title)"
        await launchStream(details: d, streamKey: ep.streamKey, episodeLabel: label)
    }

    private func launchStream(details d: MediaDetails, streamKey: String, episodeLabel: String?) async {
        resolving = true
        defer { resolving = false }

        let streams: [PlayableStream]
        let subs: [SubtitleTrack]
        if item.sourceId.hasPrefix("stremio:") {
            (streams, subs) = await StremioService.shared.resolveStreams(
                sourceId: item.sourceId,
                streamKey: streamKey,
                preferredQuality: store.settings.preferredQuality
            )
        } else if let direct = URL(string: streamKey), streamKey.hasPrefix("http") {
            let accId = item.sourceId.replacingOccurrences(of: "iptv:", with: "")
            let ua = store.settings.iptvAccounts.first(where: { $0.id == accId })?.userAgent ?? ""
            let headers = ua.isEmpty ? [:] : ["User-Agent": ua]
            streams = [PlayableStream(label: "\(item.sourceName) · Direct", url: direct, quality: 0, headers: headers)]
            subs = []
        } else {
            streams = []
            subs = []
        }

        guard !streams.isEmpty else {
            store.showToast("Aucune source jouable trouvée")
            return
        }
        store.recordHistory(item: item.toSaved, episodeLabel: episodeLabel, episodeKey: streamKey)
        let resume = store.settings.resumePlayback
            ? (store.progress(sourceId: item.sourceId, episodeKey: streamKey).flatMap { $0.finished ? nil : $0.positionSec } ?? 0)
            : 0
        onPlaySession(PlaySession(
            title: d.title,
            subtitle: episodeLabel,
            sourceId: item.sourceId,
            episodeKey: streamKey,
            isLive: item.kind == .live,
            streams: streams,
            subtitles: subs,
            resumeFromSec: resume
        ))
    }
}

struct ActorView: View {
    let person: ActorPerson
    let onPlaySession: (PlaySession) -> Void
    @EnvironmentObject private var store: AppStore

    @State private var details: ActorDetails? = nil
    @State private var filterKind: Int = 0 // 0=Tout, 1=Films, 2=Séries
    @State private var sortRating = false
    @State private var searchResults: [MediaItem]? = nil
    @State private var searchingTitle: String? = nil

    private let columns = [GridItem(.adaptive(minimum: 112), spacing: 12)]

    var body: some View {
        ScrollView {
            if let d = details {
                VStack(alignment: .leading, spacing: 20) {
                    HStack(spacing: 16) {
                        AsyncImage(url: d.photoUrl.flatMap { URL(string: $0) }) { phase in
                            if let img = phase.image {
                                img.resizable().scaledToFill()
                            } else {
                                Color.mcSurfaceHigh
                            }
                        }
                        .frame(width: 96, height: 96, alignment: .top)
                        .clipShape(Circle())

                        VStack(alignment: .leading, spacing: 6) {
                            Text(d.name)
                                .font(.title2.weight(.bold))
                                .foregroundStyle(.white)
                            if let bio = d.bio, !bio.isEmpty {
                                Text(bio)
                                    .font(.caption)
                                    .foregroundStyle(Color.mcMuted)
                                    .lineLimit(4)
                            }
                        }
                    }
                    .padding(.horizontal, 16)

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Derniers films et séries")
                            .font(.headline)
                            .foregroundStyle(.white)
                        Picker("Type", selection: $filterKind) {
                            Text("Tout").tag(0)
                            Text("Films").tag(1)
                            Text("Séries").tag(2)
                        }
                        .pickerStyle(.segmented)
                        Picker("Tri", selection: $sortRating) {
                            Text("Plus récents").tag(false)
                            Text("Mieux notés").tag(true)
                        }
                        .pickerStyle(.segmented)
                    }
                    .padding(.horizontal, 16)

                    let list = d.credits
                        .filter { filterKind == 0 || (filterKind == 1 && !$0.isSeries) || (filterKind == 2 && $0.isSeries) }
                        .sorted { a, b in
                            sortRating ? ((a.rating ?? 0) > (b.rating ?? 0)) : ((a.year ?? 0) > (b.year ?? 0))
                        }

                    LazyVGrid(columns: columns, spacing: 16) {
                        ForEach(list) { credit in
                            Button {
                                Task { await searchCredit(credit.title) }
                            } label: {
                                PosterCardView(
                                    title: credit.title,
                                    posterUrl: credit.posterUrl,
                                    subtitle: [credit.year.map { String($0) }, credit.isSeries ? "Série" : "Film"].compactMap { $0 }.joined(separator: " · ")
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .padding(.vertical, 16)
            } else {
                ProgressView()
                    .tint(Color.mcPrimary)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 120)
            }
        }
        .background(Color.mcBackground)
        .navigationTitle(person.name)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: person.id) {
            details = await EnrichmentService.shared.personDetails(for: person, tmdbKey: store.settings.tmdbApiKey)
        }
        .sheet(isPresented: Binding(get: { searchResults != nil }, set: { if !$0 { searchResults = nil } })) {
            NavigationStack {
                List(searchResults ?? []) { item in
                    NavigationLink(destination: DetailsView(item: item, onPlaySession: onPlaySession)) {
                        HStack(spacing: 12) {
                            AsyncImage(url: item.posterUrl.flatMap { URL(string: $0) }) { p in
                                if let i = p.image { i.resizable().scaledToFill() } else { Color.mcSurfaceHigh }
                            }
                            .frame(width: 44, height: 64)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            VStack(alignment: .leading) {
                                Text(item.title).foregroundStyle(.white)
                                Text(item.sourceName).font(.caption).foregroundStyle(Color.mcMuted)
                            }
                        }
                    }
                }
                .navigationTitle(searchingTitle ?? "Résultats")
                .navigationDestination(for: ActorPerson.self) { p in
                    ActorView(person: p, onPlaySession: onPlaySession)
                }
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Fermer") { searchResults = nil }
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
    }

    private func searchCredit(_ title: String) async {
        searchingTitle = title
        let found = await StremioService.shared.search(query: title)
        if found.isEmpty {
            store.showToast("Aucun résultat trouvé dans vos addons pour « \(title) »")
        } else {
            searchResults = found
        }
    }
}
