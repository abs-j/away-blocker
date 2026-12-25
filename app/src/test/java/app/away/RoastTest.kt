package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class RoastTest {
    private val min = 60_000L
    private val at = ZonedDateTime.of(2026, 12, 25, 11, 12, 0, 0, ZoneId.of("UTC"))
    private fun facts(app: String? = "YouTube", name: String = "Sam") = RoastFacts(
        name, "Read more", at, app, 110 * min, 45 * min, 21,
        listOf(RoastFacts.Use("YouTube", 34 * min, 160 * min)),
        listOf(
            RoastFacts.Day(LocalDate.of(2026, 12, 24), 340 * min, 108 * min, 60),
            RoastFacts.Day(LocalDate.of(2026, 12, 23), 200 * min, 52 * min, 0),
        ),
    )

    @Test fun saysTimeNameGoalsAndWeek() {
        val s = facts().describe()
        listOf(
            "Name: Sam", "Read more", "11:12 AM, Friday 25 December", "just opened YouTube", "1h 50m, 21 pickups",
            "Thursday: whole phone 5h 40m, YouTube 1h 48m, 60 pickups", "daily average 4h 30m", "YouTube: 34 minutes",
        ).forEach { assertTrue("$it in\n$s", it in s) }
        assertFalse(", 0 pickups" in s)
    }

    @Test fun commentStaysTrueForAnHour() {
        val s = RoastPrompt.request(facts(app = null), Tone.KIND, "X", named = false, recent = listOf("Old line."))
        assertTrue("home screen" in s && "do not give the exact time" in s && "No teasing" in s)
        assertTrue("Do not use their name" in s && "- Old line." in s)
    }

    @Test fun leavesOutWhatIsMissing() {
        val s = RoastPrompt.request(facts(name = "").copy(goals = "", week = emptyList()), Tone.MIX, "X", named = true, recent = emptyList())
        listOf("Name", "goals, in", "Use their name", "full day", "Recent lines").forEach { assertFalse(it, it in s) }
    }

    @Test fun tidiesReplies() {
        assertEquals("One, two.", RoastPrompt.tidy(" \"One \u2014  two.\"\n"))
        assertThrows(IOException::class.java) { RoastPrompt.tidy("YouTube nearly ate two hours\u2014") }
        assertThrows(IOException::class.java) { RoastPrompt.tidy(" ") }
        assertTrue(RoastPrompt.tidy("word ".repeat(80) + "end.").length <= 281)
    }

    @Test fun roastFallsBackBeforeTheCountdownEnds() {
        DelayRules.STEPS.filter { it > 0 }.forEach { assertTrue(DelayRules.roastWaitMs(it) < it * 1000L) }
    }
}
