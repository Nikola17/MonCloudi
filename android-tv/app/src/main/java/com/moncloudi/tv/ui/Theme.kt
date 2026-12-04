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
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object TvColors {
    val Background = Color(0xFF0A0A0D)
    val Surface = Color(0xFF141620)
    val SurfaceHigh = Color(0xFF1F2232)
    val Primary = Color(0xFF3D50FA)
    val PrimarySoft = Color(0xFF6B7BFF)
    val Text = Color(0xFFF4F5FA)
    val TextMuted = Color(0xFFA2A7BC)
    val Good = Color(0xFF22C55E)
    val Error = Color(0xFFEF4444)
    val Gold = Color(0xFFF5C518)
}

private val TvDarkScheme = darkColorScheme(
    primary = TvColors.Primary,
    onPrimary = Color.White,
    background = TvColors.Background,
    onBackground = TvColors.Text,
    surface = TvColors.Surface,
    onSurface = TvColors.Text,
    surfaceVariant = TvColors.SurfaceHigh,
    onSurfaceVariant = TvColors.TextMuted,
    error = TvColors.Error,
)

@Composable
fun MonCloudiTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvDarkScheme) {
        Surface(color = TvColors.Background, contentColor = TvColors.Text, content = content)
    }
}

/**
 * D-Pad focusable TV container with crisp white focus ring + subtle Netflix-style zoom.
 * Works seamlessly with Android TV remote AND touch/mouse.
 */
@Composable
fun TvFocusBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    containerColor: Color = TvColors.Surface,
    focusedColor: Color = TvColors.SurfaceHigh,
    focusScale: Float = 1.05f,
    borderWidth: Dp = 2.5.dp,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "tvScale")
    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(if (focused) focusedColor else containerColor)
            .border(
                BorderStroke(if (focused) borderWidth else 1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.09f)),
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
    padding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val baseBg = if (primary) TvColors.Primary else TvColors.SurfaceHigh
    val focusBg = if (primary) Color.White else TvColors.Primary
    TvFocusBox(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        containerColor = baseBg,
        focusedColor = focusBg,
        focusScale = 1.04f,
    ) { focused ->
        val fg = if (primary && focused) Color.Black else Color.White
        Row(
            modifier = Modifier.padding(padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) leading()
            Text(
                text = label,
                color = fg,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
