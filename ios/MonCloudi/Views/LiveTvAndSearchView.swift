import SwiftUI

struct LiveTvView: View {
    @EnvironmentObject private var store: AppStore
    let onOpenAddons: () -> Void
    let onPlaySession: (PlaySession) -> Void

    @State private var channels: [IptvChannel] = []
    @State private var selectedGroup: String? = nil
    @State private var searchText = ""
    @State private var loading = false
    @State private var epgBanner: (String, [EpgItem])? = nil

    private let columns = [GridItem(.adaptive(minimum: 160), spacing: 12)]

    var body: some View {
        NavigationStack {
            Group {
                if store.settings.iptvAccounts.filter({ $0.enabled }).isEmpty {
                    VStack(spacing: 14) {
                        Image(systemName: "tv")
                            .font(.system(size: 48))
                            .foregroundStyle(Color.mcPrimarySoft)
                        Text("Aucun compte IPTV")
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.white)
                        Text("Ajoutez votre abonnement Xtream Codes ou playlist M3U dans l'onglet Addons.")
                            .font(.subheadline)
                            .foregroundStyle(Color.mcMuted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 32)
                        Button("Ajouter un compte IPTV", action: onOpenAddons)
                            .buttonStyle(.borderedProminent)
                            .tint(Color.mcPrimary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color.mcBackground)
                } else {
                    let groups = Array(NSOrderedSet(array: channels.map { $0.group })) as? [String] ?? []
                    let filtered = channels.filter { ch in
                        let groupOk = selectedGroup == nil || ch.group == selectedGroup
                        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                        let queryOk = q.isEmpty || ch.name.lowercased().contains(q)
                        return groupOk && queryOk
                    }

                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            if !groups.isEmpty {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        groupChip(title: "Toutes", active: selectedGroup == nil) { selectedGroup = nil }
                                        ForEach(groups, id: \.self) { g in
                                            groupChip(title: g, active: selectedGroup == g) { selectedGroup = g }
                                        }
                                    }
                                    .padding(.horizontal, 16)
                                }
                            }

                            if let (chName, list) = epgBanner, !list.isEmpty {
                                HStack(spacing: 8) {
                                    Text(chName)
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(Color.mcPrimarySoft)
                                    Text(list.map { $0.title }.joined(separator: " → "))
                                        .font(.caption)
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                }
                                .padding(10)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(Color.mcSurfaceHigh, in: RoundedRectangle(cornerRadius: 10))
                                .padding(.horizontal, 16)
                            }

                            if loading && channels.isEmpty {
                                ProgressView().tint(Color.mcPrimary).frame(maxWidth: .infinity).padding(40)
                            } else {
                                LazyVGrid(columns: columns, spacing: 12) {
                                    ForEach(filtered.prefix(250)) { ch in
                                        Button {
                                            Task { await playChannel(ch) }
                                        } label: {
                                            HStack(spacing: 10) {
                                                AsyncImage(url: ch.logoUrl.flatMap { URL(string: $0) }) { phase in
                                                    if let img = phase.image {
                                                        img.resizable().scaledToFit().padding(4)
                                                    } else {
                                                        Image(systemName: "tv").foregroundStyle(Color.mcMuted)
                                                    }
                                                }
                                                .frame(width: 44, height: 44)
                                                .background(.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 8))

                                                VStack(alignment: .leading, spacing: 3) {
                                                    Text(ch.name)
                                                        .font(.caption.weight(.semibold))
                                                        .foregroundStyle(.white)
                                                        .lineLimit(2)
                                                    Text(ch.group)
                                                        .font(.caption2)
                                                        .foregroundStyle(Color.mcMuted)
                                                        .lineLimit(1)
                                                }
                                                Spacer(minLength: 0)
                                            }
                                            .padding(10)
                                            .background(Color.mcSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }
                        .padding(.vertical, 12)
                    }
                    .background(Color.mcBackground)
                    .searchable(text: $searchText, prompt: "Filtrer une chaîne…")
                    .refreshable {
                        await IptvService.shared.invalidate()
                        await loadChannels()
                    }
                }
            }
            .navigationTitle("TV en direct")
        }
        .task(id: "\(store.settings.iptvAccounts.count)|\(store.currentProfile.id)|\(store.settings.nsfw)") {
            await loadChannels()
        }
    }

    private func groupChip(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(active ? Color.mcPrimary : Color.mcSurfaceHigh, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private func loadChannels() async {
        loading = true
        let all = await IptvService.shared.channels(
            for: store.settings.iptvAccounts,
            nsfwEnabled: store.settings.nsfw,
            kidsProfile: store.currentProfile.kids
        )
        channels = all.filter { $0.kind == .live }
        if selectedGroup == nil {
            selectedGroup = channels.first?.group
        }
        loading = false
    }

    private func playChannel(_ ch: IptvChannel) async {
        if let sid = ch.streamId, let acc = store.settings.iptvAccounts.first(where: { $0.id == ch.accountId }) {
            let epg = await IptvService.shared.shortEpg(account: acc, streamId: sid)
            if !epg.isEmpty { epgBanner = (ch.name, epg) }
        }
        var streams: [PlayableStream] = []
        if let u = URL(string: ch.streamUrl) {
            streams.append(PlayableStream(label: "\(ch.accountName) · HLS", url: u, quality: 0, headers: ch.headers))
        }
        if let ts = ch.fallbackTsUrl, let u = URL(string: ts) {
            streams.append(PlayableStream(label: "\(ch.accountName) · MPEG-TS", url: u, quality: 0, headers: ch.headers))
        }
        guard !streams.isEmpty else {
            store.showToast("Flux indisponible")
            return
        }
        onPlaySession(PlaySession(
            title: ch.name,
            subtitle: ch.group,
            sourceId: "iptv:\(ch.accountId)",
            episodeKey: ch.streamUrl,
            isLive: true,
            streams: streams,
            subtitles: [],
            resumeFromSec: 0
        ))
    }
}

struct SearchView: View {
    @EnvironmentObject private var store: AppStore
    let onPlaySession: (PlaySession) -> Void

    @State private var query = ""
    @State private var results: [MediaItem] = []
    @State private var searching = false

    private let columns = [GridItem(.adaptive(minimum: 112), spacing: 12)]

    var body: some View {
        NavigationStack {
            Group {
                if searching {
                    ProgressView("Recherche…")
                        .tint(Color.mcPrimary)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(Color.mcBackground)
                } else if results.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 42))
                            .foregroundStyle(Color.mcMuted)
                        Text(query.isEmpty ? "Recherchez un film, une série ou une chaîne" : "Aucun résultat sur vos sources actives")
                            .font(.subheadline)
                            .foregroundStyle(Color.mcMuted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 32)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color.mcBackground)
                } else {
                    ScrollView {
                        LazyVGrid(columns: columns, spacing: 16) {
                            ForEach(results) { item in
                                NavigationLink(value: item) {
                                    PosterCardView(title: item.title, posterUrl: item.posterUrl, subtitle: item.sourceName)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(16)
                    }
                    .background(Color.mcBackground)
                }
            }
            .navigationTitle("Recherche")
            .searchable(text: $query, prompt: "Film, série, animé, IPTV…")
            .onSubmit(of: .search) {
                Task { await runSearch() }
            }
            .navigationDestination(for: MediaItem.self) { item in
                DetailsView(item: item, onPlaySession: onPlaySession)
            }
            .navigationDestination(for: ActorPerson.self) { person in
                ActorView(person: person, onPlaySession: onPlaySession)
            }
        }
    }

    private func runSearch() async {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        searching = true
        await StremioService.shared.sync(entries: store.settings.stremioAddons)
        async let stremioFound = StremioService.shared.search(query: q)
        async let iptvAll = IptvService.shared.channels(
            for: store.settings.iptvAccounts,
            nsfwEnabled: store.settings.nsfw,
            kidsProfile: store.currentProfile.kids
        )
        let loadedIptv = await iptvAll
        let qLower = q.lowercased()
        let iptvFound = loadedIptv
            .filter { $0.name.lowercased().contains(qLower) || $0.group.lowercased().contains(qLower) }
            .prefix(50)
            .map { ch in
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
        let sFound = await stremioFound
        results = sFound + Array(iptvFound)
        searching = false
    }
}

struct LibraryView: View {
    @EnvironmentObject private var store: AppStore
    let onPlaySession: (PlaySession) -> Void

    @State private var segment = 0
    private let columns = [GridItem(.adaptive(minimum: 112), spacing: 12)]

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Picker("Section", selection: $segment) {
                    Text("Favoris (\(store.library.favorites.count))").tag(0)
                    Text("Historique (\(store.library.history.count))").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)

                let items: [SavedItem] = segment == 0 ? store.library.favorites : store.library.history.map { $0.item }
                if items.isEmpty {
                    Spacer()
                    Text(segment == 0 ? "Aucun favori dans le profil \(store.currentProfile.name)." : "Aucun titre regardé récemment.")
                        .font(.subheadline)
                        .foregroundStyle(Color.mcMuted)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVGrid(columns: columns, spacing: 16) {
                            ForEach(items) { s in
                                let m = MediaItem(
                                    sourceId: s.sourceId,
                                    sourceName: s.sourceName,
                                    itemId: s.itemId,
                                    title: s.title,
                                    posterUrl: s.posterUrl,
                                    backgroundUrl: s.posterUrl,
                                    kind: s.kind,
                                    year: s.year,
                                    streamUrl: nil
                                )
                                NavigationLink(value: m) {
                                    PosterCardView(title: s.title, posterUrl: s.posterUrl, subtitle: s.sourceName)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(16)
                    }
                }
            }
            .padding(.top, 8)
            .background(Color.mcBackground)
            .navigationTitle("Ma liste")
            .navigationDestination(for: MediaItem.self) { item in
                DetailsView(item: item, onPlaySession: onPlaySession)
            }
            .navigationDestination(for: ActorPerson.self) { person in
                ActorView(person: person, onPlaySession: onPlaySession)
            }
        }
    }
}
