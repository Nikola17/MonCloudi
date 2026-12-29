package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.StremioAccountProvider

val HomeInset: Dp = 36.dp
val PosterWidth: Dp = 148.dp

fun formatTimeSec(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun SearchResponse.yearOrNull(): Int? = when (this) {
    is MovieSearchResponse -> year
    is TvSeriesSearchResponse -> year
    is AnimeSearchResponse -> year
    else -> null
}

fun qualityBadge(q: SearchQuality?): String? = when (q) {
    SearchQuality.UHD, SearchQuality.FourK -> "4K"
    SearchQuality.HD, SearchQuality.BlueRay, SearchQuality.WebRip, SearchQuality.HDR -> "HD"
    SearchQuality.SD, SearchQuality.DVD -> "SD"
    SearchQuality.Cam, SearchQuality.CamRip -> "CAM"
    else -> null
}

fun tvTypeLabel(type: TvType?): String = when (type) {
    TvType.Movie -> "Film"
    TvType.AnimeMovie -> "Film d'animation"
    TvType.TvSeries -> "Série"
    TvType.Anime -> "Animé"
    TvType.OVA -> "OVA"
    TvType.Cartoon -> "Dessin animé"
    TvType.Documentary -> "Documentaire"
    TvType.AsianDrama -> "Drama"
    TvType.Live -> "Direct"
    else -> "Média"
}

/** PC-identical screen header with optional D-Pad back arrow and trailing actions. */
@Composable
fun ScreenHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 20.dp else 32.dp, end = 32.dp, top = 22.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            TvFocusBox(
                onClick = onBack,
                shape = CircleShape,
                containerColor = CsColors.SurfaceHigh.copy(alpha = 0.8f),
                focusedColor = CsColors.Primary,
                modifier = Modifier.size(42.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** PC-identical poster card with top-left HD/year badge, top-right gold star rating, and crisp D-Pad focus ring. */
@Composable
fun PosterCard(
    title: String,
    posterUrl: String?,
    badge: String? = null,
    score: String? = null,
    subtitle: String? = null,
    horizontal: Boolean = false,
    width: Dp = if (horizontal) 236.dp else PosterWidth,
    onClick: () -> Unit,
) {
    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvFocusBox(
            onClick = onClick,
            modifier = Modifier
                .width(width)
                .aspectRatio(if (horizontal) 16f / 9f else 2f / 3f),
            shape = RoundedCornerShape(10.dp),
            containerColor = CsColors.Surface,
            focusScale = 1.06f,
        ) {
            if (!posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(CsColors.SurfaceHigh, CsColors.Surface))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        title.take(2).uppercase(),
                        fontFamily = AppFonts.Display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        color = CsColors.TextMuted,
                    )
                }
            }
            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CsColors.Badge)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (!score.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CsColors.Badge)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(score, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Icon(Icons.Default.Star, null, tint = CsColors.Gold, modifier = Modifier.size(11.dp))
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = CsColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SearchResponsePosterCard(
    item: SearchResponse,
    horizontal: Boolean = false,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    PosterCard(
        title = item.name,
        posterUrl = item.posterUrl,
        badge = qualityBadge(item.quality) ?: item.yearOrNull()?.toString(),
        score = item.score?.toDouble(10)?.takeIf { it > 0 }?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
        subtitle = subtitle,
        horizontal = horizontal,
        onClick = onClick,
    )
}

/** PC-identical horizontal streaming row with title and D-Pad "Tout voir ›" action. */
@Composable
fun MediaRow(
    title: String,
    onSeeAll: (() -> Unit)? = null,
    spacing: Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 26.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = HomeInset, end = 28.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFE8E8E8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onSeeAll != null) {
                TvFocusBox(
                    onClick = onSeeAll,
                    shape = RoundedCornerShape(8.dp),
                    containerColor = Color.Transparent,
                    focusedColor = CsColors.Primary,
                    unfocusedBorderColor = Color.Transparent,
                    focusScale = 1.04f,
                ) { focused ->
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Tout voir", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (focused) Color.White else Color(0xFF54B9C5))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "Tout voir", tint = if (focused) Color.White else Color(0xFF54B9C5), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = HomeInset, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

/** Exact PC Netflix-style "Top 10" row with giant vertical-gradient ranks 1..10 behind posters. */
@Composable
fun Top10Row(
    title: String,
    items: List<SearchResponse>,
    onOpen: (SearchResponse) -> Unit,
) {
    if (items.size < 4) return
    val posterHeight = PosterWidth * 1.5f
    MediaRow(title, spacing = 10.dp) {
        itemsIndexed(items.take(10), key = { i, it -> "top10/$i/${it.url}" }) { index, item ->
            Box(Modifier.width(PosterWidth + 78.dp).height(posterHeight + 52.dp)) {
                androidx.compose.material3.Text(
                    text = "${index + 1}",
                    style = TextStyle(
                        fontFamily = AppFonts.Display,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = (posterHeight.value * 0.85f).sp,
                        lineHeight = (posterHeight.value * 0.85f).sp,
                        letterSpacing = (-0.08).em,
                        brush = Brush.verticalGradient(listOf(Color(0xFF888894), Color(0xFF202026))),
                    ),
                    modifier = Modifier.align(Alignment.BottomStart).offset(x = (-2).dp, y = (-30).dp),
                )
                Box(Modifier.align(Alignment.TopEnd)) {
                    SearchResponsePosterCard(item) { onOpen(item) }
                }
            }
        }
    }
}

/** Exact PC SourceSwitcherBar placed right below the Hero banner. */
@Composable
fun SourceSwitcherBar(
    providers: List<MainAPI>,
    selected: MainAPI,
    onSelect: (MainAPI) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = HomeInset, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(providers, key = { _, it -> it.name }) { _, api ->
            val active = api.name == selected.name
            val tag = when (api) {
                is IptvProvider -> "IPTV"
                is StremioAccountProvider -> "Stremio"
                else -> "CloudStream"
            }
            val label = if (api is IptvProvider || api is StremioAccountProvider) api.name else "${api.name} · $tag"
            TvFocusBox(
                onClick = { onSelect(api) },
                shape = RoundedCornerShape(8.dp),
                containerColor = if (active) CsColors.Primary.copy(alpha = 0.30f) else CsColors.Surface,
                focusedColor = CsColors.Primary,
                unfocusedBorderColor = if (active) CsColors.Primary else Color.White.copy(alpha = 0.14f),
                focusScale = 1.04f,
            ) { focused ->
                Text(
                    text = label,
                    color = if (active || focused) Color.White else CsColors.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = if (active || focused) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** Exact PC UnifiedAddonCard with colored platform badge (IPTV teal, Stremio purple, CloudStream blue). */
@Composable
fun UnifiedAddonCard(
    title: String,
    subtitle: String,
    badge: String,
    badgeColor: Color,
    statusText: String,
    statusOk: Boolean,
    icon: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CsColors.Surface)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) { icon() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                androidx.compose.material3.Text(
                    text = badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeColor)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(subtitle, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(statusText, color = if (statusOk) CsColors.Good else CsColors.Error, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            trailing()
        }
    }
}

@Composable
fun MessageBox(
    title: String,
    detail: String? = null,
    modifier: Modifier = Modifier.fillMaxSize(),
    action: (@Composable () -> Unit)? = null,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(32.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White)
            if (!detail.isNullOrBlank()) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = CsColors.TextMuted)
            }
            if (action != null) {
                Spacer(Modifier.height(4.dp))
                action()
            }
        }
    }
}

@Composable
fun LoadingBox(label: String = "Chargement…", modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = CsColors.Primary)
            Text(label, color = CsColors.TextMuted, fontSize = 14.sp)
        }
    }
}
