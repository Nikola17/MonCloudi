package com.moncloudi.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.moncloudi.tv.core.Profile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class AvatarCategory(val label: String) {
    Classics("Classiques"),
    Animals("Animaux"),
    Cinema("Cinéma & Pop"),
    Vibes("Ambiance & Loisirs"),
}

data class ProfileAvatar(
    val id: String,
    val label: String,
    val category: AvatarCategory,
    val bgTop: Long,
    val bgBottom: Long,
)

/**
 * 32 bespoke Netflix-style illustrated avatars grouped into 4 categories,
 * rendered cleanly as resolution-independent vector art on Canvas.
 */
object ProfileAvatars {
    const val INITIAL_ID = "initial"

    val all: List<ProfileAvatar> = listOf(
        // --- 1. Classiques (8) : expressive Netflix-inspired faces ---
        ProfileAvatar("classic_smile", "Sourire Bleu", AvatarCategory.Classics, 0xFF3B82F6, 0xFF1D4ED8),
        ProfileAvatar("classic_wink", "Clin d'œil Rose", AvatarCategory.Classics, 0xFFEC4899, 0xFFBE185D),
        ProfileAvatar("classic_cool", "Cool Sunset", AvatarCategory.Classics, 0xFFFB923C, 0xFFEA580C),
        ProfileAvatar("classic_star", "Étoile Violette", AvatarCategory.Classics, 0xFF8B5CF6, 0xFF5B21B6),
        ProfileAvatar("classic_heart", "Cœur Corail", AvatarCategory.Classics, 0xFFF43F5E, 0xFFBE123C),
        ProfileAvatar("classic_happy", "Joyeux Menthe", AvatarCategory.Classics, 0xFF10B981, 0xFF047857),
        ProfileAvatar("classic_dream", "Rêveur Nuit", AvatarCategory.Classics, 0xFF4F46E5, 0xFF1E1B4B),
        ProfileAvatar("classic_3d", "Cinéphile 3D", AvatarCategory.Classics, 0xFFF59E0B, 0xFFB45309),

        // --- 2. Animaux (8) : cute geometric flat animal portraits ---
        ProfileAvatar("animal_cat", "Chat", AvatarCategory.Animals, 0xFFFDA4AF, 0xFFE11D48),
        ProfileAvatar("animal_fox", "Renard", AvatarCategory.Animals, 0xFF14B8A6, 0xFF0F766E),
        ProfileAvatar("animal_panda", "Panda", AvatarCategory.Animals, 0xFF6EE7B7, 0xFF059669),
        ProfileAvatar("animal_bear", "Ours", AvatarCategory.Animals, 0xFF38BDF8, 0xFF0284C7),
        ProfileAvatar("animal_bunny", "Lapin", AvatarCategory.Animals, 0xFFC084FC, 0xFF7E22CE),
        ProfileAvatar("animal_owl", "Hibou", AvatarCategory.Animals, 0xFF6366F1, 0xFF312E81),
        ProfileAvatar("animal_penguin", "Pingouin", AvatarCategory.Animals, 0xFF22D3EE, 0xFF0369A1),
        ProfileAvatar("animal_frog", "Grenouille", AvatarCategory.Animals, 0xFF84CC16, 0xFF3F6212),

        // --- 3. Cinéma & Pop (8) : pop-culture & movie personas ---
        ProfileAvatar("pop_robot", "Robot", AvatarCategory.Cinema, 0xFF06B6D4, 0xFF1E40AF),
        ProfileAvatar("pop_alien", "Alien", AvatarCategory.Cinema, 0xFF34D399, 0xFF065F46),
        ProfileAvatar("pop_astronaut", "Astronaute", AvatarCategory.Cinema, 0xFF1E293B, 0xFF0F172A),
        ProfileAvatar("pop_ghost", "Fantôme", AvatarCategory.Cinema, 0xFF9333EA, 0xFF4C1D95),
        ProfileAvatar("pop_ninja", "Ninja", AvatarCategory.Cinema, 0xFFDC2626, 0xFF7F1D1D),
        ProfileAvatar("pop_crown", "Royal", AvatarCategory.Cinema, 0xFF7C3AED, 0xFF3B0764),
        ProfileAvatar("pop_popcorn", "Pop-corn", AvatarCategory.Cinema, 0xFFEF4444, 0xFF991B1B),
        ProfileAvatar("pop_clapper", "Clap Ciné", AvatarCategory.Cinema, 0xFF475569, 0xFF1E293B),

        // --- 4. Ambiance & Loisirs (8) : lifestyle, romantic, gaming, sport ---
        ProfileAvatar("vibe_sakura", "Fleur Sakura", AvatarCategory.Vibes, 0xFFF472B6, 0xFFDB2777),
        ProfileAvatar("vibe_butterfly", "Papillon", AvatarCategory.Vibes, 0xFFA855F7, 0xFFEC4899),
        ProfileAvatar("vibe_saturn", "Saturne", AvatarCategory.Vibes, 0xFF312E81, 0xFF0F172A),
        ProfileAvatar("vibe_gamer", "Gamer", AvatarCategory.Vibes, 0xFF6D28D9, 0xFF312E81),
        ProfileAvatar("vibe_music", "Musique", AvatarCategory.Vibes, 0xFF0EA5E9, 0xFF0D9488),
        ProfileAvatar("vibe_sport", "Sport", AvatarCategory.Vibes, 0xFF22C55E, 0xFF15803D),
        ProfileAvatar("vibe_coffee", "Cosy", AvatarCategory.Vibes, 0xFFD97706, 0xFF78350F),
        ProfileAvatar("vibe_flame", "Flamme", AvatarCategory.Vibes, 0xFFF97316, 0xFFB91C1C),
    )

    private val byId = all.associateBy { it.id }

    fun find(id: String?): ProfileAvatar? = id?.let { byId[it] }

    /** Picks a fresh unused avatar when creating a new profile so every family member looks distinct. */
    fun pickUnused(existing: List<Profile>): ProfileAvatar {
        val used = existing.map { it.avatar }.toSet()
        return all.firstOrNull { it.id !in used } ?: all[existing.size % all.size]
    }
}

/**
 * Renders a profile's illustrated Netflix-style rounded-square avatar tile (or an initial monogram
 * when `avatar == "initial"`).
 */
@Composable
fun ProfileAvatarTile(
    avatarId: String,
    fallbackColor: Long,
    fallbackName: String,
    sizeDp: Int,
    modifier: Modifier = Modifier,
    cornerPercent: Int = 18,
) {
    val spec = ProfileAvatars.find(avatarId)
    val shape = RoundedCornerShape(percent = cornerPercent)
    if (spec == null) {
        val base = Color(fallbackColor)
        Box(
            modifier = modifier
                .size(sizeDp.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(base, base.copy(alpha = 0.72f)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                fallbackName.take(1).uppercase().ifBlank { "?" },
                                fontSize = (sizeDp * 0.44f).sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
        return
    }
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(spec.bgTop), Color(spec.bgBottom)))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Soft top-left studio glow for depth.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(size.width * 0.24f, size.height * 0.18f),
                    radius = size.width * 0.65f,
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.24f, size.height * 0.18f),
            )
            drawAvatarArtwork(spec.id)
        }
    }
}

private fun DrawScope.drawAvatarArtwork(id: String) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.062f
    val white = Color.White
    val dark = Color(0xFF14161F)

    fun p(x: Float, y: Float) = Offset(w * x, h * y)

    fun drawSmile(y: Float = 0.62f, width: Float = 0.42f, depth: Float = 0.14f, color: Color = white, thick: Float = stroke) {
        val left = 0.5f - width / 2f
        val right = 0.5f + width / 2f
        val path = Path().apply {
            moveTo(w * left, h * y)
            quadraticTo(w * 0.5f, h * (y + depth), w * right, h * y)
        }
        drawPath(path, color = color, style = Stroke(width = thick, cap = StrokeCap.Round))
    }

    fun drawStar(cx: Float, cy: Float, outerR: Float, innerR: Float, color: Color) {
        val path = Path()
        for (i in 0 until 10) {
            val angle = -PI / 2.0 + i * PI / 5.0
            val r = if (i % 2 == 0) outerR else innerR
            val x = w * cx + (w * r * cos(angle)).toFloat()
            val y = h * cy + (h * r * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color)
    }

    fun drawHeart(cx: Float, cy: Float, s: Float, color: Color) {
        val x = w * cx
        val y = h * cy
        val r = w * s
        val path = Path().apply {
            moveTo(x, y + r * 0.85f)
            cubicTo(x - r * 1.35f, y + r * 0.05f, x - r * 1.15f, y - r * 0.95f, x, y - r * 0.28f)
            cubicTo(x + r * 1.15f, y - r * 0.95f, x + r * 1.35f, y + r * 0.05f, x, y + r * 0.85f)
            close()
        }
        drawPath(path, color)
    }

    when (id) {
        // ===== CLASSIQUES =====
        "classic_smile" -> {
            drawCircle(white, w * 0.085f, p(0.32f, 0.38f))
            drawCircle(white, w * 0.085f, p(0.68f, 0.38f))
            drawCircle(Color(0xFF1E3A8A), w * 0.032f, p(0.335f, 0.39f))
            drawCircle(Color(0xFF1E3A8A), w * 0.032f, p(0.695f, 0.39f))
            drawSmile(y = 0.59f, width = 0.46f, depth = 0.21f, thick = w * 0.075f)
        }
        "classic_wink" -> {
            drawCircle(Color(0xFFFFB4D2).copy(alpha = 0.45f), w * 0.095f, p(0.22f, 0.56f))
            drawCircle(Color(0xFFFFB4D2).copy(alpha = 0.45f), w * 0.095f, p(0.78f, 0.56f))
            drawCircle(white, w * 0.082f, p(0.32f, 0.38f))
            drawCircle(Color(0xFF831843), w * 0.03f, p(0.33f, 0.39f))
            // Winking curved eye
            val wink = Path().apply {
                moveTo(w * 0.59f, h * 0.40f)
                quadraticTo(w * 0.68f, h * 0.31f, w * 0.77f, h * 0.40f)
            }
            drawPath(wink, white, style = Stroke(w * 0.068f, cap = StrokeCap.Round))
            drawSmile(y = 0.58f, width = 0.40f, depth = 0.19f, thick = w * 0.072f)
        }
        "classic_cool" -> {
            // Sunglasses bridge + frames
            drawRoundRect(dark, p(0.14f, 0.29f), Size(w * 0.32f, h * 0.20f), CornerRadius(w * 0.06f))
            drawRoundRect(dark, p(0.54f, 0.29f), Size(w * 0.32f, h * 0.20f), CornerRadius(w * 0.06f))
            drawLine(dark, p(0.45f, 0.36f), p(0.55f, 0.36f), strokeWidth = w * 0.055f)
            drawLine(dark, p(0.08f, 0.34f), p(0.16f, 0.34f), strokeWidth = w * 0.045f, cap = StrokeCap.Round)
            drawLine(dark, p(0.84f, 0.34f), p(0.92f, 0.34f), strokeWidth = w * 0.045f, cap = StrokeCap.Round)
            // White diagonal lens reflections
            drawLine(white.copy(alpha = 0.45f), p(0.20f, 0.44f), p(0.30f, 0.33f), strokeWidth = w * 0.032f, cap = StrokeCap.Round)
            drawLine(white.copy(alpha = 0.45f), p(0.60f, 0.44f), p(0.70f, 0.33f), strokeWidth = w * 0.032f, cap = StrokeCap.Round)
            // Confident slight smirk
            val smirk = Path().apply {
                moveTo(w * 0.34f, h * 0.66f)
                quadraticTo(w * 0.54f, h * 0.75f, w * 0.70f, h * 0.61f)
            }
            drawPath(smirk, white, style = Stroke(w * 0.068f, cap = StrokeCap.Round))
        }
        "classic_star" -> {
            val gold = Color(0xFFFDE047)
            drawStar(0.31f, 0.38f, 0.135f, 0.058f, gold)
            drawStar(0.69f, 0.38f, 0.135f, 0.058f, gold)
            drawSmile(y = 0.60f, width = 0.42f, depth = 0.19f, thick = w * 0.07f)
        }
        "classic_heart" -> {
            drawHeart(0.31f, 0.39f, 0.115f, white)
            drawHeart(0.69f, 0.39f, 0.115f, white)
            drawSmile(y = 0.61f, width = 0.38f, depth = 0.17f, thick = w * 0.068f)
        }
        "classic_happy" -> {
            drawCircle(Color(0xFFA7F3D0).copy(alpha = 0.45f), w * 0.085f, p(0.20f, 0.55f))
            drawCircle(Color(0xFFA7F3D0).copy(alpha = 0.45f), w * 0.085f, p(0.80f, 0.55f))
            val leftEye = Path().apply { moveTo(w * 0.23f, h * 0.41f); quadraticTo(w * 0.32f, h * 0.30f, w * 0.41f, h * 0.41f) }
            val rightEye = Path().apply { moveTo(w * 0.59f, h * 0.41f); quadraticTo(w * 0.68f, h * 0.30f, w * 0.77f, h * 0.41f) }
            drawPath(leftEye, white, style = Stroke(w * 0.065f, cap = StrokeCap.Round))
            drawPath(rightEye, white, style = Stroke(w * 0.065f, cap = StrokeCap.Round))
            val grin = Path().apply {
                moveTo(w * 0.27f, h * 0.56f)
                lineTo(w * 0.73f, h * 0.56f)
                quadraticTo(w * 0.50f, h * 0.84f, w * 0.27f, h * 0.56f)
                close()
            }
            drawPath(grin, white)
        }
        "classic_dream" -> {
            // Crescent moon top right + stars
            drawCircle(Color(0xFFFDE68A), w * 0.10f, p(0.76f, 0.22f))
            drawCircle(Color(0xFF4338CA), w * 0.085f, p(0.80f, 0.19f))
            drawStar(0.22f, 0.20f, 0.055f, 0.025f, Color(0xFFFDE68A))
            // Peaceful closed eyes
            val l = Path().apply { moveTo(w * 0.24f, h * 0.46f); quadraticTo(w * 0.33f, h * 0.54f, w * 0.42f, h * 0.46f) }
            val r = Path().apply { moveTo(w * 0.58f, h * 0.46f); quadraticTo(w * 0.67f, h * 0.54f, w * 0.76f, h * 0.46f) }
            drawPath(l, white, style = Stroke(w * 0.055f, cap = StrokeCap.Round))
            drawPath(r, white, style = Stroke(w * 0.055f, cap = StrokeCap.Round))
            drawSmile(y = 0.65f, width = 0.30f, depth = 0.12f, thick = w * 0.055f)
        }
        "classic_3d" -> {
            // White retro 3D glasses frame with cyan + red lenses
            drawRoundRect(white, p(0.11f, 0.27f), Size(w * 0.78f, h * 0.25f), CornerRadius(w * 0.06f))
            drawRoundRect(Color(0xFF06B6D4), p(0.16f, 0.315f), Size(w * 0.30f, h * 0.16f), CornerRadius(w * 0.03f))
            drawRoundRect(Color(0xFFEF4444), p(0.54f, 0.315f), Size(w * 0.30f, h * 0.16f), CornerRadius(w * 0.03f))
            drawCircle(white.copy(alpha = 0.35f), w * 0.04f, p(0.23f, 0.37f))
            drawCircle(white.copy(alpha = 0.35f), w * 0.04f, p(0.61f, 0.37f))
            drawSmile(y = 0.64f, width = 0.40f, depth = 0.18f, thick = w * 0.068f)
        }

        // ===== ANIMAUX =====
        "animal_cat" -> {
            val fur = Color(0xFFFFF7ED)
            val pink = Color(0xFFFB7185)
            // Ears
            drawPath(Path().apply { moveTo(w * 0.20f, h * 0.46f); lineTo(w * 0.23f, h * 0.17f); lineTo(w * 0.44f, h * 0.31f); close() }, fur)
            drawPath(Path().apply { moveTo(w * 0.80f, h * 0.46f); lineTo(w * 0.77f, h * 0.17f); lineTo(w * 0.56f, h * 0.31f); close() }, fur)
            drawPath(Path().apply { moveTo(w * 0.24f, h * 0.40f); lineTo(w * 0.26f, h * 0.23f); lineTo(w * 0.38f, h * 0.32f); close() }, pink)
            drawPath(Path().apply { moveTo(w * 0.76f, h * 0.40f); lineTo(w * 0.74f, h * 0.23f); lineTo(w * 0.62f, h * 0.32f); close() }, pink)
            // Face
            drawOval(fur, p(0.18f, 0.28f), Size(w * 0.64f, h * 0.56f))
            // Eyes
            drawCircle(dark, w * 0.058f, p(0.37f, 0.51f))
            drawCircle(dark, w * 0.058f, p(0.63f, 0.51f))
            drawCircle(white, w * 0.02f, p(0.355f, 0.49f))
            drawCircle(white, w * 0.02f, p(0.615f, 0.49f))
            // Nose + mouth + whiskers
            drawPath(Path().apply { moveTo(w * 0.46f, h * 0.60f); lineTo(w * 0.54f, h * 0.60f); lineTo(w * 0.50f, h * 0.65f); close() }, pink)
            drawLine(dark.copy(alpha = 0.55f), p(0.11f, 0.59f), p(0.27f, 0.61f), w * 0.022f, cap = StrokeCap.Round)
            drawLine(dark.copy(alpha = 0.55f), p(0.12f, 0.67f), p(0.27f, 0.66f), w * 0.022f, cap = StrokeCap.Round)
            drawLine(dark.copy(alpha = 0.55f), p(0.89f, 0.59f), p(0.73f, 0.61f), w * 0.022f, cap = StrokeCap.Round)
            drawLine(dark.copy(alpha = 0.55f), p(0.88f, 0.67f), p(0.73f, 0.66f), w * 0.022f, cap = StrokeCap.Round)
            drawSmile(y = 0.67f, width = 0.16f, depth = 0.07f, color = dark, thick = w * 0.03f)
        }
        "animal_fox" -> {
            val orange = Color(0xFFF97316)
            val cream = Color(0xFFFFF7ED)
            // Pointed ears
            drawPath(Path().apply { moveTo(w * 0.18f, h * 0.48f); lineTo(w * 0.22f, h * 0.15f); lineTo(w * 0.45f, h * 0.34f); close() }, orange)
            drawPath(Path().apply { moveTo(w * 0.82f, h * 0.48f); lineTo(w * 0.78f, h * 0.15f); lineTo(w * 0.55f, h * 0.34f); close() }, orange)
            drawPath(Path().apply { moveTo(w * 0.23f, h * 0.38f); lineTo(w * 0.25f, h * 0.22f); lineTo(w * 0.37f, h * 0.33f); close() }, dark)
            drawPath(Path().apply { moveTo(w * 0.77f, h * 0.38f); lineTo(w * 0.75f, h * 0.22f); lineTo(w * 0.63f, h * 0.33f); close() }, dark)
            // Diamond/heart fox head
            drawPath(Path().apply {
                moveTo(w * 0.16f, h * 0.48f)
                quadraticTo(w * 0.50f, h * 0.22f, w * 0.84f, h * 0.48f)
                lineTo(w * 0.50f, h * 0.84f)
                close()
            }, orange)
            // White cheek tufts
            drawPath(Path().apply { moveTo(w * 0.17f, h * 0.50f); quadraticTo(w * 0.34f, h * 0.52f, w * 0.50f, h * 0.83f); close() }, cream)
            drawPath(Path().apply { moveTo(w * 0.83f, h * 0.50f); quadraticTo(w * 0.66f, h * 0.52f, w * 0.50f, h * 0.83f); close() }, cream)
            drawCircle(dark, w * 0.05f, p(0.36f, 0.52f))
            drawCircle(dark, w * 0.05f, p(0.64f, 0.52f))
            drawCircle(white, w * 0.018f, p(0.345f, 0.505f))
            drawCircle(white, w * 0.018f, p(0.625f, 0.505f))
            drawCircle(dark, w * 0.055f, p(0.50f, 0.76f))
        }
        "animal_panda" -> {
            drawCircle(dark, w * 0.125f, p(0.24f, 0.26f))
            drawCircle(dark, w * 0.125f, p(0.76f, 0.26f))
            drawOval(white, p(0.16f, 0.24f), Size(w * 0.68f, h * 0.60f))
            rotate(-18f, p(0.34f, 0.51f)) { drawOval(dark, p(0.23f, 0.41f), Size(w * 0.21f, h * 0.18f)) }
            rotate(18f, p(0.66f, 0.51f)) { drawOval(dark, p(0.56f, 0.41f), Size(w * 0.21f, h * 0.18f)) }
            drawCircle(white, w * 0.036f, p(0.35f, 0.49f))
            drawCircle(white, w * 0.036f, p(0.65f, 0.49f))
            drawOval(dark, p(0.44f, 0.61f), Size(w * 0.12f, h * 0.075f))
            drawSmile(y = 0.69f, width = 0.18f, depth = 0.07f, color = dark, thick = w * 0.032f)
        }
        "animal_bear" -> {
            val brown = Color(0xFF92400E)
            val tan = Color(0xFFFDE68A)
            drawCircle(brown, w * 0.13f, p(0.24f, 0.27f))
            drawCircle(brown, w * 0.13f, p(0.76f, 0.27f))
            drawCircle(tan, w * 0.068f, p(0.24f, 0.27f))
            drawCircle(tan, w * 0.068f, p(0.76f, 0.27f))
            drawCircle(brown, w * 0.33f, p(0.50f, 0.55f))
            drawOval(tan, p(0.34f, 0.54f), Size(w * 0.32f, h * 0.24f))
            drawCircle(dark, w * 0.052f, p(0.36f, 0.47f))
            drawCircle(dark, w * 0.052f, p(0.64f, 0.47f))
            drawCircle(white, w * 0.018f, p(0.348f, 0.455f))
            drawCircle(white, w * 0.018f, p(0.628f, 0.455f))
            drawOval(dark, p(0.44f, 0.57f), Size(w * 0.12f, h * 0.08f))
            drawSmile(y = 0.66f, width = 0.16f, depth = 0.06f, color = dark, thick = w * 0.03f)
        }
        "animal_bunny" -> {
            val pink = Color(0xFFF9A8D4)
            // Tall ears
            drawOval(white, p(0.26f, 0.08f), Size(w * 0.17f, h * 0.44f))
            drawOval(white, p(0.57f, 0.08f), Size(w * 0.17f, h * 0.44f))
            drawOval(pink, p(0.305f, 0.14f), Size(w * 0.08f, h * 0.30f))
            drawOval(pink, p(0.615f, 0.14f), Size(w * 0.08f, h * 0.30f))
            // Face
            drawOval(white, p(0.20f, 0.38f), Size(w * 0.60f, h * 0.48f))
            drawCircle(pink.copy(alpha = 0.55f), w * 0.065f, p(0.29f, 0.66f))
            drawCircle(pink.copy(alpha = 0.55f), w * 0.065f, p(0.71f, 0.66f))
            drawCircle(dark, w * 0.052f, p(0.38f, 0.58f))
            drawCircle(dark, w * 0.052f, p(0.62f, 0.58f))
            drawCircle(white, w * 0.018f, p(0.368f, 0.565f))
            drawCircle(white, w * 0.018f, p(0.608f, 0.565f))
            drawOval(Color(0xFFEC4899), p(0.455f, 0.645f), Size(w * 0.09f, h * 0.06f))
            drawSmile(y = 0.72f, width = 0.16f, depth = 0.06f, color = dark, thick = w * 0.028f)
        }
        "animal_owl" -> {
            val feather = Color(0xFFA78BFA)
            val gold = Color(0xFFFACC15)
            // Ear tufts + round body
            drawPath(Path().apply { moveTo(w * 0.22f, h * 0.38f); lineTo(w * 0.20f, h * 0.16f); lineTo(w * 0.40f, h * 0.28f); close() }, feather)
            drawPath(Path().apply { moveTo(w * 0.78f, h * 0.38f); lineTo(w * 0.80f, h * 0.16f); lineTo(w * 0.60f, h * 0.28f); close() }, feather)
            drawOval(feather, p(0.18f, 0.24f), Size(w * 0.64f, h * 0.62f))
            drawCircle(white, w * 0.165f, p(0.36f, 0.49f))
            drawCircle(white, w * 0.165f, p(0.64f, 0.49f))
            drawCircle(gold, w * 0.115f, p(0.36f, 0.49f))
            drawCircle(gold, w * 0.115f, p(0.64f, 0.49f))
            drawCircle(dark, w * 0.065f, p(0.36f, 0.49f))
            drawCircle(dark, w * 0.065f, p(0.64f, 0.49f))
            drawCircle(white, w * 0.024f, p(0.335f, 0.465f))
            drawCircle(white, w * 0.024f, p(0.615f, 0.465f))
            // Orange diamond beak
            drawPath(Path().apply {
                moveTo(w * 0.50f, h * 0.56f); lineTo(w * 0.57f, h * 0.65f)
                lineTo(w * 0.50f, h * 0.75f); lineTo(w * 0.43f, h * 0.65f); close()
            }, Color(0xFFF97316))
        }
        "animal_penguin" -> {
            val navy = Color(0xFF1E293B)
            drawOval(navy, p(0.18f, 0.16f), Size(w * 0.64f, h * 0.72f))
            // White face mask (two overlapping circles + lower belly)
            drawCircle(white, w * 0.18f, p(0.39f, 0.47f))
            drawCircle(white, w * 0.18f, p(0.61f, 0.47f))
            drawOval(white, p(0.24f, 0.44f), Size(w * 0.52f, h * 0.40f))
            drawCircle(dark, w * 0.052f, p(0.37f, 0.47f))
            drawCircle(dark, w * 0.052f, p(0.63f, 0.47f))
            drawCircle(white, w * 0.018f, p(0.355f, 0.455f))
            drawCircle(white, w * 0.018f, p(0.615f, 0.455f))
            drawCircle(Color(0xFFFDA4AF).copy(alpha = 0.65f), w * 0.055f, p(0.29f, 0.58f))
            drawCircle(Color(0xFFFDA4AF).copy(alpha = 0.65f), w * 0.055f, p(0.71f, 0.58f))
            drawPath(Path().apply {
                moveTo(w * 0.41f, h * 0.55f); lineTo(w * 0.59f, h * 0.55f); lineTo(w * 0.50f, h * 0.68f); close()
            }, Color(0xFFFB923C))
        }
        "animal_frog" -> {
            val lime = Color(0xFFA3E635)
            // Perched eyes on top
            drawCircle(lime, w * 0.145f, p(0.30f, 0.30f))
            drawCircle(lime, w * 0.145f, p(0.70f, 0.30f))
            drawOval(lime, p(0.15f, 0.34f), Size(w * 0.70f, h * 0.50f))
            drawCircle(white, w * 0.095f, p(0.30f, 0.30f))
            drawCircle(white, w * 0.095f, p(0.70f, 0.30f))
            drawCircle(dark, w * 0.052f, p(0.30f, 0.30f))
            drawCircle(dark, w * 0.052f, p(0.70f, 0.30f))
            drawCircle(white, w * 0.018f, p(0.285f, 0.285f))
            drawCircle(white, w * 0.018f, p(0.685f, 0.285f))
            drawCircle(Color(0xFFFDA4AF).copy(alpha = 0.6f), w * 0.07f, p(0.25f, 0.58f))
            drawCircle(Color(0xFFFDA4AF).copy(alpha = 0.6f), w * 0.07f, p(0.75f, 0.58f))
            drawSmile(y = 0.58f, width = 0.42f, depth = 0.18f, color = Color(0xFF1A2E05), thick = w * 0.048f)
        }

        // ===== CINÉMA & POP =====
        "pop_robot" -> {
            val metal = Color(0xFFE2E8F0)
            // Antenna
            drawLine(metal, p(0.50f, 0.16f), p(0.50f, 0.29f), w * 0.045f, cap = StrokeCap.Round)
            drawCircle(Color(0xFFFACC15), w * 0.065f, p(0.50f, 0.15f))
            // Side bolts
            drawRoundRect(Color(0xFF94A3B8), p(0.11f, 0.44f), Size(w * 0.10f, h * 0.16f), CornerRadius(w * 0.04f))
            drawRoundRect(Color(0xFF94A3B8), p(0.79f, 0.44f), Size(w * 0.10f, h * 0.16f), CornerRadius(w * 0.04f))
            // Head
            drawRoundRect(metal, p(0.19f, 0.28f), Size(w * 0.62f, h * 0.54f), CornerRadius(w * 0.12f))
            // Visor screen
            drawRoundRect(dark, p(0.25f, 0.37f), Size(w * 0.50f, h * 0.22f), CornerRadius(w * 0.06f))
            drawCircle(Color(0xFF38BDF8), w * 0.065f, p(0.38f, 0.48f))
            drawCircle(Color(0xFF38BDF8), w * 0.065f, p(0.62f, 0.48f))
            // Mouth grille
            drawRoundRect(Color(0xFF475569), p(0.33f, 0.67f), Size(w * 0.34f, h * 0.08f), CornerRadius(w * 0.04f))
            drawLine(metal, p(0.44f, 0.67f), p(0.44f, 0.75f), w * 0.024f)
            drawLine(metal, p(0.56f, 0.67f), p(0.56f, 0.75f), w * 0.024f)
        }
        "pop_alien" -> {
            val green = Color(0xFF86EFAC)
            drawLine(green, p(0.34f, 0.32f), p(0.24f, 0.16f), w * 0.042f, cap = StrokeCap.Round)
            drawLine(green, p(0.66f, 0.32f), p(0.76f, 0.16f), w * 0.042f, cap = StrokeCap.Round)
            drawCircle(green, w * 0.055f, p(0.24f, 0.15f))
            drawCircle(green, w * 0.055f, p(0.76f, 0.15f))
            drawOval(green, p(0.18f, 0.27f), Size(w * 0.64f, h * 0.56f))
            // 3 eyes!
            listOf(0.33f to 0.50f, 0.50f to 0.42f, 0.67f to 0.50f).forEach { (ex, ey) ->
                drawCircle(white, w * 0.082f, p(ex, ey))
                drawCircle(dark, w * 0.042f, p(ex, ey))
            }
            drawSmile(y = 0.67f, width = 0.28f, depth = 0.12f, color = Color(0xFF064E3B), thick = w * 0.042f)
        }
        "pop_astronaut" -> {
            drawStar(0.18f, 0.18f, 0.045f, 0.02f, Color(0xFFFDE68A))
            drawStar(0.83f, 0.22f, 0.038f, 0.018f, white.copy(alpha = 0.8f))
            // White helmet
            drawCircle(white, w * 0.33f, p(0.50f, 0.53f))
            drawRoundRect(Color(0xFFCBD5E1), p(0.14f, 0.45f), Size(w * 0.08f, h * 0.17f), CornerRadius(w * 0.03f))
            drawRoundRect(Color(0xFFCBD5E1), p(0.78f, 0.45f), Size(w * 0.08f, h * 0.17f), CornerRadius(w * 0.03f))
            // Golden reflective visor
            drawOval(
                Brush.linearGradient(listOf(Color(0xFFF59E0B), Color(0xFF0EA5E9))),
                p(0.26f, 0.34f),
                Size(w * 0.48f, h * 0.36f),
            )
            // Visor highlight
            drawLine(white.copy(alpha = 0.65f), p(0.35f, 0.43f), p(0.46f, 0.39f), w * 0.038f, cap = StrokeCap.Round)
        }
        "pop_ghost" -> {
            val body = Path().apply {
                moveTo(w * 0.22f, h * 0.78f)
                lineTo(w * 0.22f, h * 0.44f)
                cubicTo(w * 0.22f, h * 0.16f, w * 0.78f, h * 0.16f, w * 0.78f, h * 0.44f)
                lineTo(w * 0.78f, h * 0.78f)
                quadraticTo(w * 0.69f, h * 0.70f, w * 0.60f, h * 0.78f)
                quadraticTo(w * 0.50f, h * 0.85f, w * 0.40f, h * 0.78f)
                quadraticTo(w * 0.31f, h * 0.70f, w * 0.22f, h * 0.78f)
                close()
            }
            drawPath(body, white)
            drawCircle(Color(0xFFF9A8D4).copy(alpha = 0.65f), w * 0.055f, p(0.32f, 0.54f))
            drawCircle(Color(0xFFF9A8D4).copy(alpha = 0.65f), w * 0.055f, p(0.68f, 0.54f))
            drawCircle(dark, w * 0.058f, p(0.40f, 0.46f))
            drawCircle(dark, w * 0.058f, p(0.60f, 0.46f))
            drawCircle(dark, w * 0.042f, p(0.50f, 0.58f))
        }
        "pop_ninja" -> {
            // Hood
            drawCircle(Color(0xFF1F2937), w * 0.34f, p(0.50f, 0.52f))
            // Red headband + trailing ties
            drawRect(Color(0xFFEF4444), p(0.17f, 0.31f), Size(w * 0.66f, h * 0.10f))
            drawPath(Path().apply { moveTo(w * 0.78f, h * 0.34f); lineTo(w * 0.93f, h * 0.26f); lineTo(w * 0.90f, h * 0.37f); close() }, Color(0xFFEF4444))
            // Face opening
            drawRoundRect(Color(0xFFFDE68A), p(0.26f, 0.43f), Size(w * 0.48f, h * 0.18f), CornerRadius(w * 0.08f))
            // Sharp determined eyes
            drawCircle(dark, w * 0.048f, p(0.39f, 0.52f))
            drawCircle(dark, w * 0.048f, p(0.61f, 0.52f))
            drawLine(Color(0xFF1F2937), p(0.32f, 0.45f), p(0.46f, 0.49f), w * 0.036f, cap = StrokeCap.Round)
            drawLine(Color(0xFF1F2937), p(0.68f, 0.45f), p(0.54f, 0.49f), w * 0.036f, cap = StrokeCap.Round)
        }
        "pop_crown" -> {
            val gold = Color(0xFFFACC15)
            val crown = Path().apply {
                moveTo(w * 0.18f, h * 0.72f)
                lineTo(w * 0.14f, h * 0.34f)
                lineTo(w * 0.34f, h * 0.50f)
                lineTo(w * 0.50f, h * 0.24f)
                lineTo(w * 0.66f, h * 0.50f)
                lineTo(w * 0.86f, h * 0.34f)
                lineTo(w * 0.82f, h * 0.72f)
                close()
            }
            drawPath(crown, gold)
            drawRoundRect(Color(0xFFEAB308), p(0.18f, 0.67f), Size(w * 0.64f, h * 0.11f), CornerRadius(w * 0.04f))
            drawCircle(Color(0xFFF43F5E), w * 0.048f, p(0.50f, 0.56f))
            drawCircle(Color(0xFF38BDF8), w * 0.036f, p(0.32f, 0.60f))
            drawCircle(Color(0xFF38BDF8), w * 0.036f, p(0.68f, 0.60f))
            drawCircle(Color(0xFFFEF08A), w * 0.042f, p(0.50f, 0.22f))
        }
        "pop_popcorn" -> {
            val kernel = Color(0xFFFEF9C3)
            val butter = Color(0xFFFDE047)
            // Fluffy popcorn puffs on top
            drawCircle(kernel, w * 0.11f, p(0.32f, 0.35f))
            drawCircle(butter, w * 0.11f, p(0.50f, 0.27f))
            drawCircle(kernel, w * 0.11f, p(0.68f, 0.35f))
            drawCircle(kernel, w * 0.10f, p(0.42f, 0.38f))
            drawCircle(butter, w * 0.10f, p(0.59f, 0.38f))
            // Striped cinema bucket
            val bucket = Path().apply {
                moveTo(w * 0.23f, h * 0.42f); lineTo(w * 0.77f, h * 0.42f)
                lineTo(w * 0.70f, h * 0.84f); lineTo(w * 0.30f, h * 0.84f); close()
            }
            drawPath(bucket, white)
            drawPath(Path().apply {
                moveTo(w * 0.34f, h * 0.42f); lineTo(w * 0.44f, h * 0.42f)
                lineTo(w * 0.45f, h * 0.84f); lineTo(w * 0.37f, h * 0.84f); close()
            }, Color(0xFFDC2626))
            drawPath(Path().apply {
                moveTo(w * 0.56f, h * 0.42f); lineTo(w * 0.66f, h * 0.42f)
                lineTo(w * 0.63f, h * 0.84f); lineTo(w * 0.55f, h * 0.84f); close()
            }, Color(0xFFDC2626))
            drawRoundRect(Color(0xFFFACC15), p(0.39f, 0.57f), Size(w * 0.22f, h * 0.13f), CornerRadius(w * 0.03f))
        }
        "pop_clapper" -> {
            // Clapperboard body
            drawRoundRect(Color(0xFF0F172A), p(0.18f, 0.42f), Size(w * 0.64f, h * 0.40f), CornerRadius(w * 0.06f))
            // Top tilted clapper arm
            rotate(-12f, p(0.20f, 0.40f)) {
                drawRoundRect(white, p(0.18f, 0.25f), Size(w * 0.64f, h * 0.13f), CornerRadius(w * 0.04f))
                drawRect(Color(0xFF0F172A), p(0.28f, 0.25f), Size(w * 0.10f, h * 0.13f))
                drawRect(Color(0xFF0F172A), p(0.48f, 0.25f), Size(w * 0.10f, h * 0.13f))
                drawRect(Color(0xFF0F172A), p(0.68f, 0.25f), Size(w * 0.10f, h * 0.13f))
            }
            // Play triangle inside
            drawPath(Path().apply {
                moveTo(w * 0.43f, h * 0.52f); lineTo(w * 0.63f, h * 0.62f); lineTo(w * 0.43f, h * 0.72f); close()
            }, Color(0xFFFACC15))
        }

        // ===== AMBIANCE & LOISIRS =====
        "vibe_sakura" -> {
            val petal = Color(0xFFFFF1F2)
            for (k in 0 until 5) {
                val angle = -PI / 2.0 + k * 2.0 * PI / 5.0
                val cx = 0.50f + (0.20f * cos(angle)).toFloat()
                val cy = 0.50f + (0.20f * sin(angle)).toFloat()
                drawCircle(petal, w * 0.165f, p(cx, cy))
            }
            drawCircle(Color(0xFFFDE047), w * 0.115f, p(0.50f, 0.50f))
            drawCircle(Color(0xFFF59E0B), w * 0.055f, p(0.50f, 0.50f))
        }
        "vibe_butterfly" -> {
            val wingTop = Color(0xFFFDE047)
            val wingBot = Color(0xFFF9A8D4)
            // Upper wings
            drawOval(wingTop, p(0.14f, 0.22f), Size(w * 0.34f, h * 0.34f))
            drawOval(wingTop, p(0.52f, 0.22f), Size(w * 0.34f, h * 0.34f))
            // Lower wings
            drawOval(wingBot, p(0.20f, 0.50f), Size(w * 0.28f, h * 0.28f))
            drawOval(wingBot, p(0.52f, 0.50f), Size(w * 0.28f, h * 0.28f))
            // Wing spots
            drawCircle(white.copy(alpha = 0.7f), w * 0.055f, p(0.28f, 0.36f))
            drawCircle(white.copy(alpha = 0.7f), w * 0.055f, p(0.72f, 0.36f))
            // Body & antennae
            drawRoundRect(dark, p(0.46f, 0.27f), Size(w * 0.08f, h * 0.48f), CornerRadius(w * 0.04f))
            drawLine(dark, p(0.48f, 0.28f), p(0.39f, 0.17f), w * 0.025f, cap = StrokeCap.Round)
            drawLine(dark, p(0.52f, 0.28f), p(0.61f, 0.17f), w * 0.025f, cap = StrokeCap.Round)
        }
        "vibe_saturn" -> {
            drawStar(0.20f, 0.22f, 0.045f, 0.02f, Color(0xFFFDE68A))
            drawStar(0.80f, 0.76f, 0.042f, 0.018f, white.copy(alpha = 0.85f))
            drawCircle(
                Brush.linearGradient(listOf(Color(0xFFFB923C), Color(0xFFF43F5E))),
                w * 0.24f,
                p(0.50f, 0.50f),
            )
            rotate(-24f, p(0.50f, 0.50f)) {
                drawOval(
                    color = Color(0xFFFDE047),
                    topLeft = p(0.11f, 0.41f),
                    size = Size(w * 0.78f, h * 0.18f),
                    style = Stroke(width = w * 0.052f),
                )
            }
        }
        "vibe_gamer" -> {
            // Gamepad body
            drawRoundRect(white, p(0.16f, 0.34f), Size(w * 0.68f, h * 0.34f), CornerRadius(w * 0.16f))
            drawCircle(white, w * 0.155f, p(0.28f, 0.58f))
            drawCircle(white, w * 0.155f, p(0.72f, 0.58f))
            // D-pad left
            drawLine(dark, p(0.24f, 0.50f), p(0.38f, 0.50f), w * 0.055f, cap = StrokeCap.Round)
            drawLine(dark, p(0.31f, 0.43f), p(0.31f, 0.57f), w * 0.055f, cap = StrokeCap.Round)
            // Colorful face buttons right
            drawCircle(Color(0xFF10B981), w * 0.042f, p(0.69f, 0.44f))
            drawCircle(Color(0xFFEF4444), w * 0.042f, p(0.76f, 0.51f))
            drawCircle(Color(0xFF3B82F6), w * 0.042f, p(0.69f, 0.58f))
            drawCircle(Color(0xFFF59E0B), w * 0.042f, p(0.62f, 0.51f))
        }
        "vibe_music" -> {
            // Headband arc
            val arc = Path().apply {
                moveTo(w * 0.22f, h * 0.55f)
                cubicTo(w * 0.22f, h * 0.16f, w * 0.78f, h * 0.16f, w * 0.78f, h * 0.55f)
            }
            drawPath(arc, white, style = Stroke(w * 0.08f, cap = StrokeCap.Round))
            // Ear cups
            drawRoundRect(white, p(0.15f, 0.50f), Size(w * 0.16f, h * 0.28f), CornerRadius(w * 0.07f))
            drawRoundRect(white, p(0.69f, 0.50f), Size(w * 0.16f, h * 0.28f), CornerRadius(w * 0.07f))
            drawRoundRect(Color(0xFFFACC15), p(0.27f, 0.54f), Size(w * 0.06f, h * 0.20f), CornerRadius(w * 0.03f))
            drawRoundRect(Color(0xFFFACC15), p(0.67f, 0.54f), Size(w * 0.06f, h * 0.20f), CornerRadius(w * 0.03f))
        }
        "vibe_sport" -> {
            drawCircle(white, w * 0.34f, p(0.50f, 0.50f))
            // Center pentagon
            val pent = Path()
            for (i in 0 until 5) {
                val a = -PI / 2.0 + i * 2.0 * PI / 5.0
                val x = w * (0.50f + 0.135f * cos(a).toFloat())
                val y = h * (0.50f + 0.135f * sin(a).toFloat())
                if (i == 0) pent.moveTo(x, y) else pent.lineTo(x, y)
            }
            pent.close()
            drawPath(pent, dark)
            // Outer seam lines & patches
            for (i in 0 until 5) {
                val a = -PI / 2.0 + i * 2.0 * PI / 5.0
                val sx = 0.50f + 0.13f * cos(a).toFloat()
                val sy = 0.50f + 0.13f * sin(a).toFloat()
                val ex = 0.50f + 0.32f * cos(a).toFloat()
                val ey = 0.50f + 0.32f * sin(a).toFloat()
                drawLine(dark, p(sx, sy), p(ex, ey), w * 0.025f)
                drawCircle(dark, w * 0.055f, p(ex, ey))
            }
        }
        "vibe_coffee" -> {
            // Steam wisps
            val s1 = Path().apply { moveTo(w * 0.38f, h * 0.33f); quadraticTo(w * 0.33f, h * 0.24f, w * 0.40f, h * 0.16f) }
            val s2 = Path().apply { moveTo(w * 0.52f, h * 0.31f); quadraticTo(w * 0.47f, h * 0.22f, w * 0.54f, h * 0.14f) }
            drawPath(s1, white.copy(alpha = 0.7f), style = Stroke(w * 0.036f, cap = StrokeCap.Round))
            drawPath(s2, white.copy(alpha = 0.7f), style = Stroke(w * 0.036f, cap = StrokeCap.Round))
            // Handle
            drawArc(
                color = white,
                startAngle = -90f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = p(0.60f, 0.45f),
                size = Size(w * 0.22f, h * 0.24f),
                style = Stroke(width = w * 0.065f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // Mug body
            drawRoundRect(white, p(0.22f, 0.39f), Size(w * 0.48f, h * 0.42f), CornerRadius(w * 0.10f))
            drawHeart(0.46f, 0.60f, 0.095f, Color(0xFFE11D48))
        }
        "vibe_flame" -> {
            val outer = Path().apply {
                moveTo(w * 0.50f, h * 0.14f)
                cubicTo(w * 0.78f, h * 0.36f, w * 0.80f, h * 0.64f, w * 0.66f, h * 0.79f)
                quadraticTo(w * 0.50f, h * 0.90f, w * 0.34f, h * 0.79f)
                cubicTo(w * 0.20f, h * 0.64f, w * 0.24f, h * 0.38f, w * 0.50f, h * 0.14f)
                close()
            }
            val inner = Path().apply {
                moveTo(w * 0.50f, h * 0.38f)
                cubicTo(w * 0.66f, h * 0.54f, w * 0.66f, h * 0.72f, w * 0.50f, h * 0.81f)
                cubicTo(w * 0.34f, h * 0.72f, w * 0.34f, h * 0.54f, w * 0.50f, h * 0.38f)
                close()
            }
            drawPath(outer, Color(0xFFFDE047))
            drawPath(inner, white)
        }
    }
}

