import SwiftUI

struct WhoIsWatchingView: View {
    @EnvironmentObject private var store: AppStore
    let onSelected: (Profile) -> Void

    @State private var managing = false
    @State private var editingProfile: Profile? = nil
    @State private var pinProfile: Profile? = nil
    @State private var pinInput = ""
    @State private var pinError = false

    private let columns = [GridItem(.adaptive(minimum: 112), spacing: 20)]

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(argb: 0xFF121426), Color.mcBackground], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()

            VStack(spacing: 28) {
                Spacer()
                Text(managing ? "Gérer les profils" : "Qui regarde ?")
                    .font(.largeTitle.weight(.bold))
                    .foregroundStyle(.white)

                ScrollView {
                    LazyVGrid(columns: columns, spacing: 24) {
                        ForEach(store.settings.profiles) { profile in
                            Button {
                                if managing {
                                    editingProfile = profile
                                } else if let pin = profile.pin, !pin.isEmpty {
                                    pinInput = ""
                                    pinError = false
                                    pinProfile = profile
                                } else {
                                    onSelected(profile)
                                }
                            } label: {
                                VStack(spacing: 8) {
                                    ZStack {
                                        ProfileAvatarView(avatarId: profile.avatar, fallbackColor: profile.colorHex, fallbackName: profile.name, size: 102)
                                        if managing {
                                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                                .fill(.black.opacity(0.55))
                                                .frame(width: 102, height: 102)
                                            Image(systemName: "pencil")
                                                .font(.title2.weight(.bold))
                                                .foregroundStyle(.white)
                                        } else if let pin = profile.pin, !pin.isEmpty {
                                            Image(systemName: "lock.fill")
                                                .font(.caption)
                                                .foregroundStyle(.white)
                                                .padding(6)
                                                .background(.black.opacity(0.6), in: Circle())
                                                .frame(maxWidth: 102, maxHeight: 102, alignment: .bottomTrailing)
                                                .padding(4)
                                        }
                                    }
                                    Text(profile.name)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                    if profile.kids {
                                        Text("ENFANT")
                                            .font(.caption2.weight(.bold))
                                            .foregroundStyle(.green)
                                    }
                                }
                            }
                            .buttonStyle(.plain)
                        }

                        Button {
                            let next = ProfileAvatars.pickUnused(existing: store.settings.profiles)
                            editingProfile = Profile(
                                id: String(UUID().uuidString.prefix(8)),
                                name: "",
                                colorHex: next.bgTop,
                                avatar: next.id
                            )
                        } label: {
                            VStack(spacing: 8) {
                                RoundedRectangle(cornerRadius: 20, style: .continuous)
                                    .fill(Color.mcSurface)
                                    .frame(width: 102, height: 102)
                                    .overlay(
                                        Image(systemName: "plus")
                                            .font(.largeTitle.weight(.light))
                                            .foregroundStyle(.white)
                                    )
                                Text("Ajouter")
                                    .font(.subheadline)
                                    .foregroundStyle(Color.mcMuted)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 24)
                }
                .frame(maxHeight: 420)

                Button {
                    managing.toggle()
                } label: {
                    Text(managing ? "Terminé" : "Gérer les profils")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 10)
                        .background(managing ? Color.mcPrimary : Color.mcSurfaceHigh, in: Capsule())
                }
                Spacer()
            }
            .padding()
        }
        .sheet(item: $editingProfile) { prof in
            ProfileEditorSheet(
                initial: prof,
                canDelete: store.settings.profiles.count > 1 && store.settings.profiles.contains(where: { $0.id == prof.id }),
                onSave: { saved in
                    store.saveProfile(saved)
                    editingProfile = nil
                },
                onDelete: {
                    store.deleteProfile(id: prof.id)
                    editingProfile = nil
                }
            )
        }
        .alert("Code PIN — \(pinProfile?.name ?? "")", isPresented: Binding(
            get: { pinProfile != nil },
            set: { if !$0 { pinProfile = nil } }
        )) {
            SecureField("Code PIN", text: $pinInput)
                .keyboardType(.numberPad)
            Button("Valider") {
                if let target = pinProfile, pinInput == target.pin {
                    pinProfile = nil
                    onSelected(target)
                } else {
                    pinError = true
                }
            }
            Button("Annuler", role: .cancel) { pinProfile = nil }
        } message: {
            Text(pinError ? "Code incorrect, réessayez." : "Entrez le code PIN du profil.")
        }
    }
}

struct ProfileEditorSheet: View {
    let initial: Profile
    let canDelete: Bool
    let onSave: (Profile) -> Void
    let onDelete: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var avatar: String
    @State private var kids: Bool
    @State private var pin: String
    @State private var selectedCategory: AvatarCategory = .classics

    init(initial: Profile, canDelete: Bool, onSave: @escaping (Profile) -> Void, onDelete: @escaping () -> Void) {
        self.initial = initial
        self.canDelete = canDelete
        self.onSave = onSave
        self.onDelete = onDelete
        _name = State(initialValue: initial.name)
        _avatar = State(initialValue: initial.avatar)
        _kids = State(initialValue: initial.kids)
        _pin = State(initialValue: initial.pin ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 16) {
                        ProfileAvatarView(avatarId: avatar, fallbackColor: initial.colorHex, fallbackName: name.isEmpty ? "?" : name, size: 68)
                        TextField("Nom du profil", text: $name)
                            .font(.headline)
                    }
                    .padding(.vertical, 4)
                }

                Section("Choisir un avatar (32 icônes)") {
                    Picker("Catégorie", selection: $selectedCategory) {
                        ForEach(AvatarCategory.allCases) { cat in
                            Text(cat.rawValue).tag(cat)
                        }
                    }
                    .pickerStyle(.segmented)

                    let avatars = ProfileAvatars.all.filter { $0.category == selectedCategory }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4), spacing: 12) {
                        ForEach(avatars) { av in
                            Button {
                                avatar = av.id
                            } label: {
                                ProfileAvatarView(avatarId: av.id, fallbackColor: av.bgTop, fallbackName: av.label, size: 60)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .stroke(avatar == av.id ? Color.white : .clear, lineWidth: 3)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 6)
                }

                Section("Contrôle & sécurité") {
                    Toggle("Profil enfant (masque le contenu adulte)", isOn: $kids)
                    SecureField("Code PIN optionnel (vide = aucun)", text: $pin)
                        .keyboardType(.numberPad)
                }

                if canDelete {
                    Section {
                        Button("Supprimer ce profil", role: .destructive) {
                            onDelete()
                        }
                    }
                }
            }
            .navigationTitle(initial.name.isEmpty ? "Nouveau profil" : "Modifier \(initial.name)")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Annuler") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Enregistrer") {
                        let spec = ProfileAvatars.find(avatar)
                        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanPin = pin.trimmingCharacters(in: .whitespacesAndNewlines)
                        onSave(Profile(
                            id: initial.id,
                            name: cleanName.isEmpty ? "Profil" : cleanName,
                            colorHex: spec?.bgTop ?? initial.colorHex,
                            avatar: avatar,
                            pin: cleanPin.isEmpty ? nil : cleanPin,
                            kids: kids,
                            maxAge: initial.maxAge
                        ))
                    }
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
