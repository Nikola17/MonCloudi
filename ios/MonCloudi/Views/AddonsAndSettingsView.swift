import SwiftUI

struct AddonsView: View {
    @EnvironmentObject private var store: AppStore

    @State private var showAddStremio = false
    @State private var stremioUrl = ""
    @State private var stremioBusy = false

    @State private var showAddIptv = false
    @State private var iptvType: IptvType = .xtream
    @State private var iptvName = ""
    @State private var iptvUrl = ""
    @State private var iptvUser = ""
    @State private var iptvPass = ""

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        stremioUrl = ""
                        showAddStremio = true
                    } label: {
                        Label("Ajouter un addon Stremio (manifest.json)", systemImage: "plus.circle.fill")
                            .foregroundStyle(Color.mcPrimarySoft)
                    }

                    ForEach(store.settings.stremioAddons) { entry in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(entry.name.isEmpty ? entry.manifestUrl : entry.name)
                                    .font(.headline)
                                    .foregroundStyle(.white)
                                Text(entry.manifestUrl)
                                    .font(.caption)
                                    .foregroundStyle(Color.mcMuted)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Toggle("", isOn: Binding(
                                get: { entry.enabled },
                                set: { val in
                                    store.updateSettings { s in
                                        if let i = s.stremioAddons.firstIndex(where: { $0.id == entry.id }) {
                                            s.stremioAddons[i].enabled = val
                                        }
                                    }
                                    Task { await StremioService.shared.sync(entries: store.settings.stremioAddons) }
                                }
                            ))
                            .labelsHidden()
                        }
                    }
                    .onDelete { offsets in
                        store.updateSettings { $0.stremioAddons.remove(atOffsets: offsets) }
                        Task { await StremioService.shared.sync(entries: store.settings.stremioAddons) }
                    }
                } header: {
                    Text("Addons Stremio")
                } footer: {
                    Text("Compatible avec tous les addons Stremio HTTP/HLS (ex. French Stream Stremio, Cinemeta, addons Debrid…).")
                }

                Section {
                    Button {
                        iptvName = ""
                        iptvUrl = ""
                        iptvUser = ""
                        iptvPass = ""
                        showAddIptv = true
                    } label: {
                        Label("Ajouter un compte IPTV (Xtream / M3U)", systemImage: "plus.circle.fill")
                            .foregroundStyle(Color.mcPrimarySoft)
                    }

                    ForEach(store.settings.iptvAccounts) { acc in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("\(acc.name) (\(acc.type.rawValue))")
                                    .font(.headline)
                                    .foregroundStyle(.white)
                                Text(acc.url)
                                    .font(.caption)
                                    .foregroundStyle(Color.mcMuted)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Toggle("", isOn: Binding(
                                get: { acc.enabled },
                                set: { val in
                                    store.updateSettings { s in
                                        if let i = s.iptvAccounts.firstIndex(where: { $0.id == acc.id }) {
                                            s.iptvAccounts[i].enabled = val
                                        }
                                    }
                                    Task { await IptvService.shared.invalidate() }
                                }
                            ))
                            .labelsHidden()
                        }
                    }
                    .onDelete { offsets in
                        store.updateSettings { $0.iptvAccounts.remove(atOffsets: offsets) }
                        Task { await IptvService.shared.invalidate() }
                    }
                } header: {
                    Text("Comptes IPTV")
                } footer: {
                    Text("Prend en charge les serveurs Xtream Codes (TV en direct + EPG + Films + Séries) et les playlists M3U.")
                }
            }
            .navigationTitle("Addons")
        }
        .sheet(isPresented: $showAddStremio) {
            NavigationStack {
                Form {
                    Section("Lien manifest.json") {
                        TextField("https://.../manifest.json ou stremio://...", text: $stremioUrl)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                            .keyboardType(.URL)
                    }
                }
                .navigationTitle("Addon Stremio")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Annuler") { showAddStremio = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(stremioBusy ? "Vérification…" : "Ajouter") {
                            Task { await addStremio() }
                        }
                        .disabled(stremioBusy || stremioUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
        .sheet(isPresented: $showAddIptv) {
            NavigationStack {
                Form {
                    Picker("Type", selection: $iptvType) {
                        Text("Xtream Codes").tag(IptvType.xtream)
                        Text("Playlist M3U").tag(IptvType.m3u)
                    }
                    .pickerStyle(.segmented)

                    TextField("Nom (ex: Mon IPTV)", text: $iptvName)
                    TextField(iptvType == .xtream ? "Serveur (http://serveur:port)" : "URL playlist .m3u", text: $iptvUrl)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                    if iptvType == .xtream {
                        TextField("Identifiant", text: $iptvUser)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                        SecureField("Mot de passe", text: $iptvPass)
                    }
                }
                .navigationTitle("Compte IPTV")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Annuler") { showAddIptv = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Enregistrer") {
                            let acc = IptvAccount(
                                name: iptvName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "IPTV" : iptvName.trimmingCharacters(in: .whitespacesAndNewlines),
                                type: iptvType,
                                url: iptvUrl.trimmingCharacters(in: .whitespacesAndNewlines),
                                username: iptvUser.trimmingCharacters(in: .whitespacesAndNewlines),
                                password: iptvPass.trimmingCharacters(in: .whitespacesAndNewlines),
                                enabled: true
                            )
                            store.updateSettings { $0.iptvAccounts.append(acc) }
                            Task { await IptvService.shared.invalidate() }
                            store.showToast("Compte \(acc.name) ajouté")
                            showAddIptv = false
                        }
                        .disabled(iptvUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
    }

    private func addStremio() async {
        stremioBusy = true
        defer { stremioBusy = false }
        let normalized = StremioService.normalizeManifestUrl(stremioUrl)
        guard let manifest = try? await StremioService.shared.fetchManifest(url: normalized) else {
            store.showToast("Impossible de lire manifest.json")
            return
        }
        store.updateSettings { s in
            s.stremioAddons.removeAll(where: { $0.manifestUrl.lowercased() == normalized.lowercased() })
            s.stremioAddons.append(StremioAddonEntry(manifestUrl: normalized, name: manifest.name, enabled: true))
        }
        await StremioService.shared.sync(entries: store.settings.stremioAddons)
        store.showToast("Addon \(manifest.name) ajouté")
        showAddStremio = false
    }
}

struct SettingsView: View {
    @EnvironmentObject private var store: AppStore
    let onSwitchProfile: () -> Void

    var body: some View {
        NavigationStack {
            Form {
                Section("Profil actif") {
                    Button(action: onSwitchProfile) {
                        HStack(spacing: 14) {
                            let p = store.currentProfile
                            ProfileAvatarView(avatarId: p.avatar, fallbackColor: p.colorHex, fallbackName: p.name, size: 52)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.name).font(.headline).foregroundStyle(.white)
                                Text("Changer ou gérer les profils (\(store.settings.profiles.count))")
                                    .font(.caption)
                                    .foregroundStyle(Color.mcMuted)
                            }
                        }
                    }
                    Toggle("Demander le profil au démarrage", isOn: Binding(
                        get: { store.settings.askProfileAtStartup },
                        set: { v in store.updateSettings { $0.askProfileAtStartup = v } }
                    ))
                }

                Section("Lecteur") {
                    Picker("Moteur vidéo", selection: Binding<Bool>(
                        get: { store.settings.useNativeAvPlayer },
                        set: { v in store.updateSettings { $0.useNativeAvPlayer = v } }
                    )) {
                        Text("VLCKit (Universel — MKV, TS, HLS, MP4, ASS)").tag(false)
                        Text("AVPlayer (Apple — AirPlay & PiP)").tag(true)
                    }
                    Picker("Qualité préférée", selection: Binding<Int>(
                        get: { store.settings.preferredQuality ?? 0 },
                        set: { v in store.updateSettings { $0.preferredQuality = v == 0 ? nil : v } }
                    )) {
                        Text("La meilleure").tag(0)
                        Text("4K (2160p)").tag(2160)
                        Text("1080p").tag(1080)
                        Text("720p").tag(720)
                    }
                    Toggle("Reprendre la lecture où vous étiez", isOn: Binding(
                        get: { store.settings.resumePlayback },
                        set: { v in store.updateSettings { $0.resumePlayback = v } }
                    ))
                }

                Section("Contenu & fiches") {
                    Toggle("Contenu NSFW (adulte)", isOn: Binding(
                        get: { store.settings.nsfw },
                        set: { v in store.updateSettings { $0.nsfw = v } }
                    ))
                    TextField("Clé API TMDB (facultative)", text: Binding(
                        get: { store.settings.tmdbApiKey },
                        set: { v in store.updateSettings { $0.tmdbApiKey = v.trimmingCharacters(in: .whitespacesAndNewlines) } }
                    ))
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                }

                Section("À propos") {
                    HStack {
                        Text("Version")
                        Spacer()
                        Text("MonCloudi iOS \(store.appVersion)")
                            .foregroundStyle(Color.mcMuted)
                    }
                }
            }
            .navigationTitle("Paramètres")
        }
    }
}
