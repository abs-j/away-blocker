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

    @Test fun oneCommentLastsAnHour() {
        val day = 1_000 * 60 * min
        val at = day + 600 * min
        fun due(now: Long, tone: Boolean = true) = CommentPlan.due(at, now, day, tone)
        fun usable(now: Long, tone: Boolean = true) = CommentPlan.usable(at, now, day, tone)
        // Once it arrives nothing more is asked for, even by a screen whose clock is behind.
        listOf(at - 5 * min, at - 1, at, at + 59 * min).forEach { assertFalse(due(it)); assertTrue(usable(it)) }
        assertTrue(due(at + 61 * min) && usable(at + 61 * min))
        assertFalse(usable(at + 91 * min))
        assertTrue(due(at + min, tone = false) && !usable(at + min, tone = false))
        assertTrue(CommentPlan.due(day - min, day + min, day, true) && !CommentPlan.usable(day - min, day + min, day, true))
        assertTrue(CommentPlan.due(0L, at, day, true))
    }

    @Test fun roastFallsBackBeforeTheCountdownEnds() {
        DelayRules.STEPS.filter { it > 0 }.forEach { assertTrue(DelayRules.roastWaitMs(it) < it * 1000L) }
    }

    @Test fun roastKnowsAboutOpensAndChallenges() {
        val f = facts().copy(opens = 14, awayMs = 4 * min, turn = RoastFacts.Turn(10, 2, timeUp = false, streak = 3))
        val s = f.describe()
        listOf("YouTube opened 14 times today", "Last left YouTube: 4 minutes ago", "Challenges solved to use YouTube today: 2").forEach { assertTrue("$it in\n$s", it in s) }
        val up = f.copy(turn = RoastFacts.Turn(10, 2, timeUp = true, streak = 3)).describe()
        assertTrue("10 minutes in YouTube just ran out" in up && "Last left" !in up)
    }

    @Test fun shieldAlwaysHasALine() {
        val f = facts().copy(opens = 14, awayMs = 4 * min)
        Tone.entries.forEach { t -> assertTrue(ShieldLines.options(f, t).isNotEmpty()) }
        assertTrue(ShieldLines.options(facts().copy(apps = emptyList(), week = emptyList()), Tone.MIX).isNotEmpty())
        val lines = ShieldLines.options(f, Tone.MIX)
        assertTrue(lines.any { "open number 14" in it } && lines.any { "4 minutes ago" in it })
        lines.forEach { assertTrue(it, it.first().isUpperCase() || it.first().isDigit()) }
        assertTrue(ShieldLines.options(facts(app = null), Tone.MIX).isEmpty())
    }
}
