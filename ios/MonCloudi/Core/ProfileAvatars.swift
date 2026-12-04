import SwiftUI

enum AvatarCategory: String, CaseIterable, Identifiable {
    case classics = "Classiques"
    case animals = "Animaux"
    case cinema = "Cinéma & Pop"
    case vibes = "Ambiance & Loisirs"

    var id: String { rawValue }
}

struct ProfileAvatarSpec: Identifiable, Hashable {
    let id: String
    let label: String
    let category: AvatarCategory
    let bgTop: UInt64
    let bgBottom: UInt64
    let symbol: String
    let accent: UInt64
}

extension Color {
    init(argb: UInt64) {
        let a = Double((argb >> 24) & 0xFF) / 255.0
        let r = Double((argb >> 16) & 0xFF) / 255.0
        let g = Double((argb >> 8) & 0xFF) / 255.0
        let b = Double(argb & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    static let mcBackground = Color(argb: 0xFF0A0A0D)
    static let mcSurface = Color(argb: 0xFF141620)
    static let mcSurfaceHigh = Color(argb: 0xFF1F2232)
    static let mcPrimary = Color(argb: 0xFF3D50FA)
    static let mcPrimarySoft = Color(argb: 0xFF6B7BFF)
    static let mcMuted = Color(argb: 0xFFA2A7BC)
}

enum ProfileAvatars {
    static let all: [ProfileAvatarSpec] = [
        // 1. Classiques (8)
        ProfileAvatarSpec(id: "classic_smile", label: "Sourire Bleu", category: .classics, bgTop: 0xFF3B82F6, bgBottom: 0xFF1D4ED8, symbol: "face.smiling.inverse", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "classic_wink", label: "Clin d'œil Rose", category: .classics, bgTop: 0xFFEC4899, bgBottom: 0xFFBE185D, symbol: "sparkles", accent: 0xFFFDE047),
        ProfileAvatarSpec(id: "classic_cool", label: "Cool Sunset", category: .classics, bgTop: 0xFFFB923C, bgBottom: 0xFFEA580C, symbol: "sunglasses.fill", accent: 0xFF111827),
        ProfileAvatarSpec(id: "classic_star", label: "Étoile Violette", category: .classics, bgTop: 0xFF8B5CF6, bgBottom: 0xFF5B21B6, symbol: "star.fill", accent: 0xFFFDE047),
        ProfileAvatarSpec(id: "classic_heart", label: "Cœur Corail", category: .classics, bgTop: 0xFFF43F5E, bgBottom: 0xFFBE123C, symbol: "heart.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "classic_happy", label: "Joyeux Menthe", category: .classics, bgTop: 0xFF10B981, bgBottom: 0xFF047857, symbol: "sun.max.fill", accent: 0xFFFEF08A),
        ProfileAvatarSpec(id: "classic_dream", label: "Rêveur Nuit", category: .classics, bgTop: 0xFF4F46E5, bgBottom: 0xFF1E1B4B, symbol: "moon.stars.fill", accent: 0xFFFDE68A),
        ProfileAvatarSpec(id: "classic_3d", label: "Cinéphile 3D", category: .classics, bgTop: 0xFFF59E0B, bgBottom: 0xFFB45309, symbol: "eyeglasses", accent: 0xFFFFFFFF),

        // 2. Animaux (8)
        ProfileAvatarSpec(id: "animal_cat", label: "Chat", category: .animals, bgTop: 0xFFFDA4AF, bgBottom: 0xFFE11D48, symbol: "pawprint.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "animal_fox", label: "Renard", category: .animals, bgTop: 0xFF14B8A6, bgBottom: 0xFF0F766E, symbol: "lizard.fill", accent: 0xFFFFEDD5),
        ProfileAvatarSpec(id: "animal_panda", label: "Panda", category: .animals, bgTop: 0xFF6EE7B7, bgBottom: 0xFF059669, symbol: "teddybear.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "animal_bear", label: "Ours", category: .animals, bgTop: 0xFF38BDF8, bgBottom: 0xFF0284C7, symbol: "hare.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "animal_bunny", label: "Lapin", category: .animals, bgTop: 0xFFC084FC, bgBottom: 0xFF7E22CE, symbol: "tortoise.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "animal_owl", label: "Hibou", category: .animals, bgTop: 0xFF6366F1, bgBottom: 0xFF312E81, symbol: "bird.fill", accent: 0xFFFDE68A),
        ProfileAvatarSpec(id: "animal_penguin", label: "Pingouin", category: .animals, bgTop: 0xFF22D3EE, bgBottom: 0xFF0369A1, symbol: "fish.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "animal_frog", label: "Grenouille", category: .animals, bgTop: 0xFF84CC16, bgBottom: 0xFF3F6212, symbol: "leaf.fill", accent: 0xFFFFFFFF),

        // 3. Cinéma & Pop (8)
        ProfileAvatarSpec(id: "pop_robot", label: "Robot", category: .cinema, bgTop: 0xFF06B6D4, bgBottom: 0xFF1E40AF, symbol: "cpu.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "pop_alien", label: "Alien", category: .cinema, bgTop: 0xFF34D399, bgBottom: 0xFF065F46, symbol: "sparkles", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "pop_astronaut", label: "Astronaute", category: .cinema, bgTop: 0xFF1E293B, bgBottom: 0xFF0F172A, symbol: "globe.europe.africa.fill", accent: 0xFF38BDF8),
        ProfileAvatarSpec(id: "pop_ghost", label: "Fantôme", category: .cinema, bgTop: 0xFF9333EA, bgBottom: 0xFF4C1D95, symbol: "theatermasks.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "pop_ninja", label: "Ninja", category: .cinema, bgTop: 0xFFDC2626, bgBottom: 0xFF7F1D1D, symbol: "bolt.fill", accent: 0xFFFDE047),
        ProfileAvatarSpec(id: "pop_crown", label: "Royal", category: .cinema, bgTop: 0xFF7C3AED, bgBottom: 0xFF3B0764, symbol: "crown.fill", accent: 0xFFFACC15),
        ProfileAvatarSpec(id: "pop_popcorn", label: "Pop-corn", category: .cinema, bgTop: 0xFFEF4444, bgBottom: 0xFF991B1B, symbol: "popcorn.fill", accent: 0xFFFEF08A),
        ProfileAvatarSpec(id: "pop_clapper", label: "Clap Ciné", category: .cinema, bgTop: 0xFF475569, bgBottom: 0xFF1E293B, symbol: "film.fill", accent: 0xFFFFFFFF),

        // 4. Ambiance & Loisirs (8)
        ProfileAvatarSpec(id: "vibe_sakura", label: "Fleur Sakura", category: .vibes, bgTop: 0xFFF472B6, bgBottom: 0xFFDB2777, symbol: "camera.macro", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "vibe_butterfly", label: "Papillon", category: .vibes, bgTop: 0xFFA855F7, bgBottom: 0xFFEC4899, symbol: "wind", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "vibe_saturn", label: "Saturne", category: .vibes, bgTop: 0xFF312E81, bgBottom: 0xFF0F172A, symbol: "moon.fill", accent: 0xFFC4B5FD),
        ProfileAvatarSpec(id: "vibe_gamer", label: "Gamer", category: .vibes, bgTop: 0xFF6D28D9, bgBottom: 0xFF312E81, symbol: "gamecontroller.fill", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "vibe_music", label: "Musique", category: .vibes, bgTop: 0xFF0EA5E9, bgBottom: 0xFF0D9488, symbol: "music.note", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "vibe_sport", label: "Sport", category: .vibes, bgTop: 0xFF22C55E, bgBottom: 0xFF15803D, symbol: "soccerball", accent: 0xFFFFFFFF),
        ProfileAvatarSpec(id: "vibe_coffee", label: "Cosy", category: .vibes, bgTop: 0xFFD97706, bgBottom: 0xFF78350F, symbol: "cup.and.saucer.fill", accent: 0xFFFEF3C7),
        ProfileAvatarSpec(id: "vibe_flame", label: "Flamme", category: .vibes, bgTop: 0xFFF97316, bgBottom: 0xFFB91C1C, symbol: "flame.fill", accent: 0xFFFEF08A),
    ]

    static func find(_ id: String) -> ProfileAvatarSpec? {
        all.first(where: { $0.id == id })
    }

    static func pickUnused(existing: [Profile]) -> ProfileAvatarSpec {
        let used = Set(existing.map { $0.avatar })
        return all.first(where: { !used.contains($0.id) }) ?? all[existing.count % all.count]
    }
}

struct ProfileAvatarView: View {
    let avatarId: String
    let fallbackColor: UInt64
    let fallbackName: String
    var size: CGFloat = 64

    var body: some View {
        let spec = ProfileAvatars.find(avatarId)
        ZStack {
            LinearGradient(
                colors: spec != nil
                    ? [Color(argb: spec!.bgTop), Color(argb: spec!.bgBottom)]
                    : [Color(argb: fallbackColor), Color(argb: fallbackColor).opacity(0.7)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            RadialGradient(
                colors: [Color.white.opacity(0.24), .clear],
                center: UnitPoint(x: 0.24, y: 0.18),
                startRadius: 2,
                endRadius: size * 0.7
            )

            if let spec {
                if spec.id.hasPrefix("classic_") {
                    ClassicFaceOverlay(avatarId: spec.id, size: size)
                } else {
                    Image(systemName: spec.symbol)
                        .resizable()
                        .scaledToFit()
                        .frame(width: size * 0.52, height: size * 0.52)
                        .foregroundStyle(Color(argb: spec.accent))
                        .shadow(color: .black.opacity(0.25), radius: 3, y: 2)
                }
            } else {
                Text(String(fallbackName.prefix(1)).uppercased().isEmpty ? "?" : String(fallbackName.prefix(1)).uppercased())
                    .font(.system(size: size * 0.44, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: size * 0.2, style: .continuous))
    }
}

private struct ClassicFaceOverlay: View {
    let avatarId: String
    let size: CGFloat

    var body: some View {
        Canvas { ctx, sz in
            let w = sz.width
            let h = sz.height
            let eyeY = h * 0.40
            let eyeR = w * 0.068
            let leftX = w * 0.34
            let rightX = w * 0.66

            // Left eye
            ctx.fill(Path(ellipseIn: CGRect(x: leftX - eyeR, y: eyeY - eyeR, width: eyeR * 2, height: eyeR * 2)), with: .color(.white))
            // Right eye (wink or circle)
            if avatarId == "classic_wink" {
                var wink = Path()
                wink.move(to: CGPoint(x: rightX - eyeR * 1.4, y: eyeY))
                wink.addQuadCurve(to: CGPoint(x: rightX + eyeR * 1.4, y: eyeY), control: CGPoint(x: rightX, y: eyeY - eyeR * 1.2))
                ctx.stroke(wink, with: .color(.white), style: StrokeStyle(lineWidth: w * 0.055, lineCap: .round))
            } else {
                ctx.fill(Path(ellipseIn: CGRect(x: rightX - eyeR, y: eyeY - eyeR, width: eyeR * 2, height: eyeR * 2)), with: .color(.white))
            }

            // Sunglasses on cool/3D
            if avatarId == "classic_cool" || avatarId == "classic_3d" {
                let leftColor: Color = avatarId == "classic_3d" ? Color(argb: 0xFFEF4444) : Color(argb: 0xFF111827)
                let rightColor: Color = avatarId == "classic_3d" ? Color(argb: 0xFF06B6D4) : Color(argb: 0xFF111827)
                let gW = w * 0.26
                let gH = h * 0.17
                ctx.fill(Path(roundedRect: CGRect(x: leftX - gW / 2, y: eyeY - gH / 2, width: gW, height: gH), cornerRadius: w * 0.04), with: .color(leftColor))
                ctx.fill(Path(roundedRect: CGRect(x: rightX - gW / 2, y: eyeY - gH / 2, width: gW, height: gH), cornerRadius: w * 0.04), with: .color(rightColor))
                var bridge = Path()
                bridge.move(to: CGPoint(x: leftX + gW / 2, y: eyeY))
                bridge.addLine(to: CGPoint(x: rightX - gW / 2, y: eyeY))
                ctx.stroke(bridge, with: .color(.white), lineWidth: w * 0.03)
            }

            // Smile arc
            var smile = Path()
            smile.move(to: CGPoint(x: w * 0.30, y: h * 0.62))
            smile.addQuadCurve(to: CGPoint(x: w * 0.70, y: h * 0.62), control: CGPoint(x: w * 0.50, y: h * 0.79))
            ctx.stroke(smile, with: .color(.white), style: StrokeStyle(lineWidth: w * 0.06, lineCap: .round))
        }
        .frame(width: size, height: size)
    }
}
