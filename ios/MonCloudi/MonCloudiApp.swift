import SwiftUI

@main
struct MonCloudiApp: App {
    @StateObject private var store = AppStore()

    var body: some Scene {
        WindowGroup {
            RootContainerView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
        }
    }
}

private struct RootContainerView: View {
    @EnvironmentObject private var store: AppStore
    @State private var showProfiles = false
    @State private var initialized = false
    @State private var selectedTab = 0
    @State private var activeSession: PlaySession? = nil

    var body: some View {
        ZStack(alignment: .bottom) {
            if showProfiles {
                WhoIsWatchingView { profile in
                    store.switchProfile(to: profile.id)
                    showProfiles = false
                }
            } else {
                TabView(selection: $selectedTab) {
                    HomeView(
                        onOpenAddons: { selectedTab = 4 },
                        onSwitchProfile: { showProfiles = true },
                        onPlaySession: { activeSession = $0 }
                    )
                    .tabItem { Label("Accueil", systemImage: "house.fill") }
                    .tag(0)

                    SearchView(onPlaySession: { activeSession = $0 })
                        .tabItem { Label("Recherche", systemImage: "magnifyingglass") }
                        .tag(1)

                    LiveTvView(
                        onOpenAddons: { selectedTab = 4 },
                        onPlaySession: { activeSession = $0 }
                    )
                    .tabItem { Label("Direct", systemImage: "tv") }
                    .tag(2)

                    LibraryView(onPlaySession: { activeSession = $0 })
                        .tabItem { Label("Ma liste", systemImage: "bookmark.fill") }
                        .tag(3)

                    AddonsView()
                        .tabItem { Label("Addons", systemImage: "puzzlepiece.extension.fill") }
                        .tag(4)

                    SettingsView(onSwitchProfile: { showProfiles = true })
                        .tabItem { Label("Réglages", systemImage: "gearshape.fill") }
                        .tag(5)
                }
                .tint(Color.mcPrimarySoft)
            }

            if let toast = store.toastMessage {
                Text(toast)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color.mcSurfaceHigh.opacity(0.96), in: Capsule())
                    .padding(.bottom, 74)
                    .transition(.opacity)
            }
        }
        .onAppear {
            if !initialized {
                initialized = true
                showProfiles = store.settings.askProfileAtStartup && store.settings.profiles.count >= 2
            }
        }
        .fullScreenCover(item: $activeSession) { session in
            VideoPlayerView(session: session)
                .environmentObject(store)
        }
    }
}
