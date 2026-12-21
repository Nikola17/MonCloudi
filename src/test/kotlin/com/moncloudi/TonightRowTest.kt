package com.moncloudi

import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.Programme
import com.moncloudi.ui.pickTonight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pure selection of the « Ce soir à la TV » home row. */
class TonightRowTest {
    private val now = 1_000_000L

    private fun channel(name: String, epgId: String?) =
        IptvProvider.GuideChannel(name, "logo.png", "France", epgId, "iptv://x/live/$name")

    private fun programme(start: Long, stop: Long, title: String) = Programme(start, stop, title)

    @Test
    fun keepsOnlyChannelsWithSomethingOnNow() {
        val channels = listOf(
            channel("TF1", "tf1.fr"),
            channel("France 2", "f2.fr"),
            channel("Sans guide", null),
            channel("Rien en ce moment", "vide.fr"),
        )
        val programmes = mapOf(
            "tf1.fr" to listOf(programme(900_000, 1_100_000, "Journal"), programme(1_100_000, 1_300_000, "Film")),
            "f2.fr" to listOf(programme(1_200_000, 1_400_000, "Plus tard")),
            "vide.fr" to listOf(programme(100, 200, "Passé")),
        )
        val entries = pickTonight(channels, programmes, now)
        assertEquals(listOf("TF1"), entries.map { it.channelName })
        val entry = entries.single()
        assertEquals("Journal", entry.current.title)
        assertEquals("Film", entry.next?.title)
        assertEquals("iptv://x/live/TF1", entry.channelUrl)
        assertEquals("logo.png", entry.logo)
    }

    @Test
    fun epgIdIsMatchedCaseInsensitively() {
        val entries = pickTonight(
            listOf(channel("TF1", "TF1.FR")),
            mapOf("tf1.fr" to listOf(programme(900_000, 1_100_000, "Journal"))),
            now,
        )
        assertEquals(1, entries.size)
    }

    @Test
    fun respectsTheMaxLimit() {
        val channels = (1..5).map { channel("C$it", "c$it.fr") }
        val programmes = channels.associate { it.epgId!! to listOf(programme(900_000, 1_100_000, "P")) }
        assertEquals(3, pickTonight(channels, programmes, now, max = 3).size)
    }

    @Test
    fun replayFlagComesFromTheAccount() {
        val channels = listOf(channel("TF1", "tf1.fr"), channel("F2", "f2.fr"))
        val programmes = channels.associate { it.epgId!! to listOf(programme(900_000, 1_100_000, "P")) }
        val entries = pickTonight(channels, programmes, now) { ch, prog -> ch.name == "TF1" && prog.title == "P" }
        assertEquals(listOf(true, false), entries.map { it.replay })
    }

    @Test
    fun noNextProgrammeWhenNothingFollows() {
        val entries = pickTonight(
            listOf(channel("TF1", "tf1.fr")),
            mapOf("tf1.fr" to listOf(programme(900_000, 1_100_000, "Journal"))),
            now,
        )
        assertNull(entries.single().next)
    }
}
