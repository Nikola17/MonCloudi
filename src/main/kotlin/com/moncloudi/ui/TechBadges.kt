package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * High-fidelity technical badges (HBO Max style) parsed from a source name:
 * "Torrentio · Film 2160p DV ATMOS MULTI" -> [4K UHD, DOLBY VISION, ATMOS, MULTI].
 */
object TechBadges {

    /** Badges carried by a source/link name, in display order. Pure function (unit tested). */
    fun of(text: String): List<String> {
        val t = " " + text.lowercase().replace('_', ' ') + " "
        val badges = mutableListOf<String>()
        if (Regex("""\b(2160p|4k|uhd)\b""").containsMatchIn(t)) badges += "4K UHD"
        if (Regex("""\b(dv|dolby[ .]?vision)\b""").containsMatchIn(t)) badges += "DOLBY VISION"
        if (Regex("""hdr10\+?""").containsMatchIn(t)) badges += "HDR10+"
        else if (Regex("""\bhdr\b""").containsMatchIn(t)) badges += "HDR"
        if (Regex("""\b(atmos|dolby[ .]?atmos)\b""").containsMatchIn(t)) badges += "ATMOS"
        if (Regex("""\b[57]\.1\b""").containsMatchIn(t)) badges += "5.1"
        when {
            Regex("""\b(vostfr|vost|sub[ .]?fr|subtitles?\b.*fr)""").containsMatchIn(t) -> badges += "VOSTFR"
            Regex("""\b(multi|dl|dual[ .]?audio)\b""").containsMatchIn(t) -> badges += "MULTI"
            Regex("""\b(vf|vff|french|true[ .]?french|fr)\b""").containsMatchIn(t) -> badges += "VF"
        }
        if (Regex("""direct[ .]?play""").containsMatchIn(t)) badges += "DIRECT PLAY"
        return badges
    }
}

/** The technical badges of a source name, as small colored chips. No-op when there are none. */
@Composable
fun TechBadgeRow(text: String, modifier: Modifier = Modifier) {
    val badges = remember(text) { TechBadges.of(text) }
    if (badges.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        badges.forEach { badge ->
            Box(
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(CsColors.Primary.copy(alpha = 0.18f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(badge, fontSize = 9.sp, color = CsColors.Primary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
