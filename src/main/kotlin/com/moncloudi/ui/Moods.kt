package com.moncloudi.ui

import com.lagradost.cloudstream3.SearchResponse
import java.time.Year

/**
 * Quick discovery moods (Netflix style pills): one-click filters applied to the home rows.
 * The matching logic is pure ([matches]) so it is unit tested; the pills only carry ids.
 */
object Moods {

    data class Mood(val id: String, val label: String)

    /** The pills shown on the home, in order. */
    val all: List<Mood> = listOf(
        Mood("recent", "Sorties ${Year.now().value - 1}–${Year.now().value}"),
        Mood("masterpiece", "Chefs-d'œuvre > 8.0"),
        Mood("vf", "En VF"),
        Mood("vostfr", "En VOSTFR"),
    )

    private val vfPattern = Regex("""\b(vf|vff|french|true[ .]?french|multi|dl)\b""", RegexOption.IGNORE_CASE)
    private val vostfrPattern = Regex("""\b(vostfr|vost|sub[ .]?fr)\b""", RegexOption.IGNORE_CASE)

    /** Whether a title (name, year, score /10) matches the mood. Pure function (unit tested). */
    fun matches(moodId: String?, name: String, year: Int?, score10: Double?): Boolean {
        if (moodId == null) return true
        return when (moodId) {
            "recent" -> year != null && year >= Year.now().value - 1
            "masterpiece" -> score10 != null && score10 >= 8.0
            "vf" -> !vostfrPattern.containsMatchIn(name) && vfPattern.containsMatchIn(name)
            "vostfr" -> vostfrPattern.containsMatchIn(name)
            else -> true
        }
    }

    /** The items of one row that match the mood (null mood = everything). */
    fun filter(items: List<SearchResponse>, moodId: String?): List<SearchResponse> {
        if (moodId == null) return items
        return items.filter { matches(moodId, it.name, it.yearOrNull(), it.score?.toDouble(10)?.takeIf { s -> s > 0 }) }
    }
}
