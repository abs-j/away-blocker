package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NudgeTest {
    private val min = 60_000L
    private fun day(total: Long, top: Long = 0) =
        DaySummary(total * min, "insta".takeIf { top > 0 }, "Instagram".takeIf { top > 0 }, top * min)

    @Test fun callsOutTheAppByNameTimeAndHour() {
        assertEquals(
            "Did you really need 30 minutes of Instagram already? It's only 11am.",
            Nudge.line(day(45, 30), 11 * 60 + 5, Tone.ROAST, seed = 0),
        )
    }

    @Test fun moodFollowsTheDay() {
        assertEquals(Nudge.Mood.FRESH, Nudge.mood(day(2), 8 * 60))
        assertEquals(Nudge.Mood.GOOD, Nudge.mood(day(60), 15 * 60))
        assertEquals(Nudge.Mood.OVER, Nudge.mood(day(150), 11 * 60))
        assertEquals(Nudge.Mood.APP, Nudge.mood(day(60, 20), 15 * 60))
        assertEquals(Nudge.Mood.GOOD, Nudge.mood(day(60, 19), 15 * 60))
        assertEquals(Nudge.Mood.LATE, Nudge.mood(day(60), 23 * 60))
        assertEquals(Nudge.Mood.LATE, Nudge.mood(day(60), 30))
    }

    @Test fun paceGrowsThroughTheDay() {
        assertEquals(20 * min, Nudge.pace(5 * 60))
        assertEquals(90 * min, Nudge.pace(15 * 60))
        assertEquals(Nudge.DAY_TARGET, Nudge.pace(23 * 60 + 30))
    }

    @Test fun mixEncouragesGoodDaysAndRoastsBadOnes() {
        fun line(d: DaySummary, t: Tone) = Nudge.line(d, 15 * 60, t, 0)
        assertEquals(line(day(60), Tone.KIND), line(day(60), Tone.MIX))
        assertEquals(line(day(200), Tone.ROAST), line(day(200), Tone.MIX))
        assertNotEquals(line(day(200), Tone.ROAST), line(day(200), Tone.KIND))
    }

    /** The lock screen must never show which app you were on. */
    @Test fun unnamedLinesNeverMentionTheApp() {
        for (tone in Tone.entries) for (hour in 0..23) for (seed in 0..11) for (d in listOf(day(2, 1), day(60, 45), day(400, 300)))
            assertFalse(Nudge.line(d, hour * 60, tone, seed, named = false).contains("Instagram"))
    }

    @Test fun seedsPastTheEndAndNegativeStillGiveALine() {
        for (seed in listOf(-7, 0, 9000)) assertTrue(Nudge.line(day(60), 600, Tone.MIX, seed).isNotBlank())
    }

    @Test fun wordsForTime() {
        assertEquals(listOf("12am", "11am", "12pm", "3pm"), listOf(0, 11 * 60, 12 * 60, 15 * 60 + 59).map { Nudge.hour(it) })
        assertEquals(
            listOf("1 minute", "30 minutes", "an hour", "2 hours", "1h 5m"),
            listOf(1, 30, 60, 120, 65).map { Nudge.spoken(it * min) },
        )
    }

    @Test fun summaryCountsOnlyListedAppsAndPicksTheWorstDistractingOne() {
        val s = DaySummary.of(
            mapOf("maps" to 50 * min, "insta" to 30 * min, "tube" to 10 * min, "system.helper" to 99 * min),
            mapOf("maps" to "Maps", "insta" to "Instagram", "tube" to "YouTube"),
            setOf("insta", "tube"),
        )
        assertEquals(DaySummary(90 * min, "insta", "Instagram", 30 * min), s)
    }
}
