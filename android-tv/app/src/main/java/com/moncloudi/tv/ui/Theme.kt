package com.moncloudi.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.R
import com.moncloudi.tv.core.TvStore

/**
 * Exact Desktop fonts (Outfit for Display titles, Inter for UI copy — SIL OFL).
 */
object AppFonts {
    val Display = FontFamily(
        Font(R.font.outfit_medium, FontWeight.Medium),
        Font(R.font.outfit_semibold, FontWeight.SemiBold),
        Font(R.font.outfit_bold, FontWeight.Bold),
        Font(R.font.outfit_extrabold, FontWeight.ExtraBold),
    )
    val Body = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
        Font(R.font.inter_bold, FontWeight.Bold),
    )
}

private val appTypography = Typography(
    displayLarge = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.ExtraBold, fontSize = 54.sp, lineHeight = 56.sp, letterSpacing = (-0.02).em),
    displayMedium = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.ExtraBold, fontSize = 42.sp, lineHeight = 46.sp, letterSpacing = (-0.015).em),
    displaySmall = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.01).em),
    headlineLarge = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.01).em),
    headlineMedium = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 25.sp),
    titleLarge = TextStyle(fontFamily = AppFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 24.sp, letterSpacing = 0.005.em),
    titleMedium = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    titleSmall = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 15.sp),
    labelLarge = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.01.em),
    labelMedium = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.02.em),
    labelSmall = TextStyle(fontFamily = AppFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 0.04.em),
)

/**
 * Exact Desktop CsColors: 6 themes + 10 primary accent colors.
 */
object CsColors {
    val Primary: Color get() = Color(TvStore.settings.primaryColor)
    val Background: Color
        get() = when (TvStore.settings.theme) {
            "dark" -> Color(0xFF111111)
            "gray" -> Color(0xFF1C1C1E)
            "navy" -> Color(0xFF070B17)
            "wine" -> Color(0xFF120709)
            "forest" -> Color(0xFF06100B)
            else -> Color(0xFF000000)
        }
    val Sidebar: Color
        get() = when (TvStore.settings.theme) {
            "gray" -> Color(0xFF26262A)
            "navy" -> Color(0xFF0E1527)
            "wine" -> Color(0xFF1E0E12)
            "forest" -> Color(0xFF0D1A13)
            else -> Color(0xFF1A1A1A)
        }
    val Surface: Color
        get() = when (TvStore.settings.theme) {
            "gray" -> Color(0xFF2A2A2E)
            "navy" -> Color(0xFF131C33)
            "wine" -> Color(0xFF26131A)
            "forest" -> Color(0xFF13241B)
            else -> Color(0xFF1C1C1E)
        }
    val SurfaceHigh: Color
        get() = when (TvStore.settings.theme) {
            "gray" -> Color(0xFF34343A)
            "navy" -> Color(0xFF1C2744)
            "wine" -> Color(0xFF331A22)
            "forest" -> Color(0xFF1B3024)
            else -> Color(0xFF26262A)
        }
    val Text = Color(0xFFF4F5FA)
    val TextMuted = Color(0xFFA0A0A8)
    val Good = Color(0xFF4CAF50)
    val Error = Color(0xFFE5484D)
    val Gold = Color(0xFFF5C518)
    val Badge = Color(0xCC000000)

    val themeChoices = listOf(
        "black" to "Noir OLED",
        "dark" to "Sombre",
        "gray" to "Gris",
        "navy" to "Nuit",
        "wine" to "Bordeaux",
        "forest" to "Forêt",
    )

    val primaryChoices = listOf(
        0xFF3D50FA to "Normal",
        0xFF7B61FF to "Violet",
        0xFFE91E63 to "Rose",
        0xFFF44336 to "Rouge",
        0xFFFF9800 to "Orange",
        0xFFFFC107 to "Jaune",
        0xFF4CAF50 to "Vert",
        0xFF00BCD4 to "Cyan",
        0xFF2196F3 to "Bleu",
        0xFF9E9E9E to "Gris",
    )
}

/** Backwards-compatible alias pointing straight to PC-identical CsColors. */
object TvColors {
    val Background: Color get() = CsColors.Background
    val Sidebar: Color get() = CsColors.Sidebar
    val Surface: Color get() = CsColors.Surface
    val SurfaceHigh: Color get() = CsColors.SurfaceHigh
    val Primary: Color get() = CsColors.Primary
    val PrimarySoft: Color get() = CsColors.Primary.copy(alpha = 0.85f)
    val Text: Color get() = CsColors.Text
    val TextMuted: Color get() = CsColors.TextMuted
    val Good: Color get() = CsColors.Good
    val Error: Color get() = CsColors.Error
    val Gold: Color get() = CsColors.Gold
}

@Composable
fun MonCloudiTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = CsColors.Primary,
            onPrimary = Color.White,
            secondary = CsColors.Primary,
            secondaryContainer = CsColors.Primary.copy(alpha = 0.25f),
            onSecondaryContainer = Color.White,
            background = CsColors.Background,
            onBackground = Color.White,
            surface = CsColors.Surface,
            onSurface = Color.White,
            surfaceVariant = CsColors.SurfaceHigh,
            onSurfaceVariant = CsColors.TextMuted,
            error = CsColors.Error,
        ),
        typography = appTypography,
    ) {
        val dir = if (TvI18n.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr
        CompositionLocalProvider(LocalLayoutDirection provides dir) {
            Surface(color = CsColors.Background, contentColor = Color.White, content = content)
        }
    }
}

/**
 * D-Pad focusable TV container with crisp white focus ring + subtle Netflix-style zoom.
 */
@Composable
fun TvFocusBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    containerColor: Color = CsColors.Surface,
    focusedColor: Color = CsColors.SurfaceHigh,
    focusScale: Float = 1.05f,
    borderWidth: Dp = 2.5.dp,
    unfocusedBorderColor: Color = Color.White.copy(alpha = 0.08f),
    contentAlignment: Alignment = Alignment.Center,
    onFocusedChanged: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    if (onFocusedChanged != null) {
        androidx.compose.runtime.LaunchedEffect(focused) { onFocusedChanged(focused) }
    }
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "tvScale")
    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(if (focused) focusedColor else containerColor)
            .border(
                BorderStroke(if (focused) borderWidth else 1.dp, if (focused) Color.White else unfocusedBorderColor),
                shape,
            )
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = contentAlignment,
    ) {
        content(focused)
    }
}

@Composable
fun TvButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    whiteHero: Boolean = false,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
    leading: (@Composable RowScope.(contentColor: Color) -> Unit)? = null,
) {
    val baseBg = when {
        whiteHero -> Color.White
        primary -> CsColors.Primary
        else -> CsColors.SurfaceHigh
    }
    val focusBg = when {
        whiteHero -> Color.White.copy(alpha = 0.92f)
        primary -> Color.White
        else -> CsColors.Primary
    }
    TvFocusBox(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        containerColor = baseBg,
        focusedColor = focusBg,
        focusScale = 1.04f,
        unfocusedBorderColor = if (whiteHero || primary) Color.Transparent else Color.White.copy(alpha = 0.14f),
    ) { focused ->
        val fg = when {
            whiteHero -> Color.Black
            primary && focused -> Color.Black
            else -> Color.White
        }
        Row(
            modifier = Modifier.padding(padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) leading(fg)
            Text(
                text = label,
                color = fg,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** PC-style rounded filter pill chip fully navigable by Android TV D-Pad. */
@Composable
fun TvFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvFocusBox(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        containerColor = if (selected) CsColors.Primary.copy(alpha = 0.28f) else CsColors.Surface,
        focusedColor = if (selected) CsColors.Primary else CsColors.SurfaceHigh,
        focusScale = 1.04f,
        borderWidth = 2.dp,
        unfocusedBorderColor = if (selected) CsColors.Primary.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.14f),
    ) { focused ->
        Text(
            text = label,
            color = if (selected || focused) Color.White else CsColors.TextMuted,
            fontSize = 13.sp,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}
