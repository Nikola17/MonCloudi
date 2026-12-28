package com.moncloudi.player

import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.moncloudi.core.SourcePreferences

/**
 * Smart Source Picker: scores the available sources of a title so the automatic playback picks
 * the best one. Pure logic (no network, no state): every rule is unit-tested in SmartPickerTest.
 *
 * Scoring (higher wins): personal server Direct Play +100, preferred language +40 (strongest tag,
 * decreasing along the preference list), meeting the resolution target +30 (scaled below it),
 * CAM/TS rip -100, then the raw quality as a tiebreak.
 */
object SmartPicker {
    /** Unknown quality is usually an adaptive (multi-quality) HLS playlist: rank it just under 720p. */
    fun qualityRank(link: ExtractorLink): Int =
        if (link.quality == Qualities.Unknown.value || link.quality <= 0) 719 else link.quality

    /** True for the Direct Play links of a connected personal server (Plex / Jellyfin). */
    fun isLocalServer(link: ExtractorLink): Boolean =
        link.name.startsWith("Plex ·") || link.name.startsWith("Jellyfin ·")

    /**
     * CAM / telesync / screener rips. Deliberately no bare "TS" and no URL matching: MPEG-TS live
     * streams ("MPEG-TS", ".ts" files) must never be mistaken for a telesync rip.
     */
    private val camTs = Regex("(?i)\\b(cam|camrip|hdcam|hdts|hdtc|telesync|telecine|tc|dvdscr|scr|workprint)\\b")

    fun isCamTs(link: ExtractorLink): Boolean = camTs.containsMatchIn(link.name)

    private val sizePattern = Regex("(?i)\\b(\\d+(?:[.,]\\d+)?)\\s*(gb|go|mb|mo)\\b")

    /** Extracts approximate file size in GB from a source title ("12.4 Go", "4.2 GB", "850 MB"), or null. */
    fun fileSizeGb(link: ExtractorLink): Double? {
        val m = sizePattern.find(link.name) ?: return null
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase()) {
            "gb", "go" -> value
            "mb", "mo" -> value / 1024.0
            else -> null
        }
    }

    /** The strongest preferred language tag found in the source name, or null. */
    fun languageTag(link: ExtractorLink, preferred: List<String>): String? {
        if (preferred.isEmpty()) return null
        val name = link.name
        return preferred.firstOrNull { tag ->
            tag.isNotBlank() && Regex("(?i)\\b${Regex.escape(tag)}\\b").containsMatchIn(name)
        }
    }

    /**
     * Scores a source against the user's rules. [qualityCap] is the resolution cap
     * (Settings.preferredQuality, null = 4K target).
     */
    fun score(link: ExtractorLink, prefs: SourcePreferences, qualityCap: Int?): Int {
        var score = 0
        if (prefs.preferLocalServers && isLocalServer(link)) score += 100
        val tag = languageTag(link, prefs.preferredLanguages)
        if (tag != null) {
            // Earlier tag in the preference list = stronger bonus (40, then -5 per position, min 25).
            val index = prefs.preferredLanguages.indexOf(tag).coerceAtLeast(0)
            score += (40 - index * 5).coerceAtLeast(25)
        }
        val rank = qualityRank(link)
        val target = (qualityCap ?: 2160).coerceAtLeast(144)
        score += if (rank >= target) 30 else (rank * 30 / target).coerceIn(0, 29)
        if (prefs.excludeCamTs && isCamTs(link)) score -= 100
        if (prefs.maxFileSizeGb > 0.0) {
            val sizeGb = fileSizeGb(link)
            if (sizeGb != null && sizeGb > prefs.maxFileSizeGb) score -= 80
        }
        score += rank / 100 // quality tiebreak (0..21)
        return score
    }
}
