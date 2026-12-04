import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var store: AppStore
    let onOpenAddons: () -> Void
    let onSwitchProfile: () -> Void
    let onPlaySession: (PlaySession) -> Void

    @State private var rows: [CatalogRow] = []
    @State private var loading = false

    var body: some View {
        NavigationStack {
            Group {
                if store.settings.stremioAddons.filter({ $0.enabled }).isEmpty &&
                    store.settings.iptvAccounts.filter({ $0.enabled }).isEmpty {
                    VStack(spacing: 16) {
                        Image(systemName: "film.stack")
                            .font(.system(size: 54))
                            .foregroundStyle(Color.mcPrimarySoft)
                        Text("Bienvenue dans MonCloudi")
                            .font(.title2.weight(.bold))
                            .foregroundStyle(.white)
                        Text("Ajoutez vos addons Stremio (manifest.json) ou comptes IPTV (Xtream / M3U) dans l'onglet Addons pour remplir l'accueil.")
                            .font(.subheadline)
                            .foregroundStyle(Color.mcMuted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 32)
                        Button {
                            onOpenAddons()
                        } label: {
                            Text("Configurer mes addons")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 24)
                                .padding(.vertical, 12)
                                .background(Color.mcPrimary, in: Capsule())
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color.mcBackground)
                } else {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 24) {
                            // Hero carousel from top items
                            let heroItems = Array(rows.first?.items.prefix(6) ?? [])
                            if !heroItems.isEmpty {
                                TabView {
                                    ForEach(heroItems) { item in
                                        NavigationLink(value: item) {
                                            HeroSlideCard(item: item)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .frame(height: 390)
                                .tabViewStyle(.page(indexDisplayMode: .automatic))
                            }

                            // Continue watching
                            if !store.library.history.isEmpty {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text("Continuer à regarder")
                                        .font(.title3.weight(.bold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 16)
                                    ScrollView(.horizontal, showsIndicators: false) {
                                        LazyHStack(spacing: 12) {
                                            ForEach(store.library.history.prefix(15)) { entry in
                                                let item = MediaItem(
                                                    sourceId: entry.item.sourceId,
                                                    sourceName: entry.item.sourceName,
                                                    itemId: entry.item.itemId,
                                                    title: entry.item.title,
                                                    posterUrl: entry.item.posterUrl,
                                                    backgroundUrl: entry.item.posterUrl,
                                                    kind: entry.item.kind,
                                                    year: entry.item.year,
                                                    streamUrl: nil
                                                )
                                                let prog = entry.episodeKey.flatMap { store.progress(sourceId: entry.item.sourceId, episodeKey: $0) }
                                                NavigationLink(value: item) {
                                                    ContinueCardView(entry: entry, progress: prog)
                                                }
                                                .buttonStyle(.plain)
                                            }
                                        }
                                        .padding(.horizontal, 16)
                                    }
                                }
                            }

                            if loading && rows.isEmpty {
                                ProgressView()
                                    .tint(Color.mcPrimary)
                                    .frame(maxWidth: .infinity)
                                    .padding(40)
                            }

                            ForEach(rows) { row in
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(row.title)
                                        .font(.title3.weight(.bold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 16)
                                    ScrollView(.horizontal, showsIndicators: false) {
                                        LazyHStack(spacing: 12) {
                                            ForEach(row.items) { item in
                                                NavigationLink(value: item) {
                                                    PosterCardView(title: item.title, posterUrl: item.posterUrl, subtitle: item.year.map { String($0) })
                                                }
                                                .buttonStyle(.plain)
                                            }
                                        }
                                        .padding(.horizontal, 16)
                                    }
                                }
                            }
                        }
                        .padding(.bottom, 32)
                    }
                    .background(Color.mcBackground)
                    .refreshable { await reloadHome() }
                }
            }
            .navigationTitle("MonCloudi")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(action: onSwitchProfile) {
                        let p = store.currentProfile
                        ProfileAvatarView(avatarId: p.avatar, fallbackColor: p.colorHex, fallbackName: p.name, size: 30)
                    }
                }
            }
            .navigationDestination(for: MediaItem.self) { item in
                DetailsView(item: item, onPlaySession: onPlaySession)
            }
            .navigationDestination(for: ActorPerson.self) { person in
                ActorView(person: person, onPlaySession: onPlaySession)
            }
        }
        .task(id: "\(store.settings.stremioAddons.count)|\(store.settings.iptvAccounts.count)|\(store.currentProfile.id)") {
            await reloadHome()
        }
    }

    private func reloadHome() async {
        loading = true
        await StremioService.shared.sync(entries: store.settings.stremioAddons)
        async let stremioRows = StremioService.shared.homeRows()
        async let iptvRows = IptvService.shared.homeRows(
            accounts: store.settings.iptvAccounts,
            nsfwEnabled: store.settings.nsfw,
            kidsProfile: store.currentProfile.kids
        )
        let sRows = await stremioRows
        let iRows = await iptvRows
        rows = sRows + iRows
        loading = false
    }
}

private struct HeroSlideCard: View {
    let item: MediaItem

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            AsyncImage(url: item.backgroundUrl.flatMap { URL(string: $0) } ?? item.posterUrl.flatMap { URL(string: $0) }) { phase in
                if let img = phase.image {
                    img.resizable().scaledToFill()
                } else {
                    Color.mcSurface
                }
            }
            .frame(maxWidth: .infinity, maxHeight: 390)
            .clipped()

            LinearGradient(
                colors: [.clear, Color.mcBackground.opacity(0.65), Color.mcBackground],
                startPoint: .top,
                endPoint: .bottom
            )

            VStack(alignment: .leading, spacing: 8) {
                Text(item.sourceName.uppercased())
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Color.mcPrimarySoft)
                Text(item.title)
                    .font(.title.weight(.bold))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                HStack(spacing: 10) {
                    Label("Découvrir", systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.black)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 9)
                        .background(.white, in: Capsule())
                    if let y = item.year {
                        Text("\(y)")
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.85))
                    }
                }
            }
            .padding(20)
            .padding(.bottom, 22)
        }
    }
}

struct PosterCardView: View {
    let title: String
    let posterUrl: String?
    var subtitle: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            AsyncImage(url: posterUrl.flatMap { URL(string: $0) }) { phase in
                if let img = phase.image {
                    img.resizable().scaledToFill()
                } else {
                    ZStack {
                        Color.mcSurface
                        Image(systemName: "film").foregroundStyle(Color.mcMuted.opacity(0.5))
                    }
                }
            }
            .frame(width: 122, height: 182)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(Color.mcMuted)
                    .lineLimit(1)
            }
        }
        .frame(width: 122)
    }
}

private struct ContinueCardView: View {
    let entry: HistoryEntry
    let progress: WatchProgress?

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            AsyncImage(url: entry.item.posterUrl.flatMap { URL(string: $0) }) { phase in
                if let img = phase.image {
                    img.resizable().scaledToFill()
                } else {
                    Color.mcSurface
                }
            }
            .frame(width: 210, height: 120)
            .clipped()

            LinearGradient(colors: [.clear, .black.opacity(0.88)], startPoint: .center, endPoint: .bottom)

            VStack(alignment: .leading, spacing: 4) {
                Text(entry.item.title)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                if let ep = entry.episodeLabel {
                    Text(ep)
                        .font(.caption2)
                        .foregroundStyle(Color.mcMuted)
                        .lineLimit(1)
                }
                if let prog = progress {
                    ProgressView(value: prog.fraction)
                        .tint(Color.mcPrimary)
                }
            }
            .padding(10)
        }
        .frame(width: 210, height: 120)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}
