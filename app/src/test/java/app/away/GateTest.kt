package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.random.Random

class GateTest {
    private val min = 60_000L
    private val now = 1_000_000_000L
    private fun left(usedMs: Long, away: Long = 0) = GateRules.secondsLeft(GateRules.Turn(usedMs, now - away), now, 10)

    @Test fun openingAsks() {
        assertEquals("never opened", 0, GateRules.secondsLeft(null, now, 10))
        assertEquals("just solved", 600, left(0))
        assertEquals("back within a minute", 300, left(5 * min, away = min - 1))
        assertEquals("away for a minute", 0, left(5 * min, away = min))
    }

    @Test fun asksAgainAfterTenMinutesOfUse() {
        var t = GateRules.Turn(0, now)
        var looks = 0
        while (GateRules.secondsLeft(t, t.seenAt, 10) > 0) { t = GateRules.seen(t, t.seenAt + 3000, counts = true); looks++ }
        assertEquals(200, looks) // every 3 seconds for 10 minutes
        assertTrue("time is up, not a new open", GateRules.live(t, t.seenAt))
    }

    @Test fun onlyUseCounts() {
        val t = GateRules.Turn(min, now)
        assertEquals("time away between looks", min + GateRules.STEP_MS, GateRules.seen(t, now + 50_000, counts = true).usedMs)
        assertEquals("a call", GateRules.Turn(min, now + 3000), GateRules.seen(t, now + 3000, counts = false))
        assertEquals("shorter setting applies at once", 0, GateRules.secondsLeft(GateRules.Turn(6 * min, now), now, 5))
    }

    @Test fun score() {
        var s = Score(0, 0).stopped(true).stopped(true).stopped(false)
        assertEquals(Score(25, 2), s)
        s = s.continued(false)
        assertEquals(2, s.streak)
        assertEquals(Score(25, 0), s.continued(true))
    }

    @Test fun dotsAlwaysFit() = (1..1440).forEach { n ->
        val c = GateRules.columns(n, 900, 600, 95f)
        val cell = 900.0 / c
        assertTrue("dots overflow at $n", ceil(n / c.toDouble()) * cell <= 600.001 && cell <= 95)
    }

    @Test fun shieldWords() {
        assertEquals("47 minutes of Instagram today", ShieldText.headline(47, "Instagram"))
        assertEquals("1 minute of Instagram today", ShieldText.headline(1, "Instagram"))
        assertEquals("1h 50m on your phone today", ShieldText.headline(110, null))
        assertEquals("Under a minute of X today", ShieldText.headline(0, "X"))
        assertEquals("Pink is past yesterday's 31 minutes by now", ShieldText.caption(47, 31))
        assertEquals("Faint dots are yesterday's 1h 0m by now", ShieldText.caption(47, 60))
        assertEquals("Level with this time yesterday", ShieldText.caption(5, 5))
        assertEquals("None by this time yesterday", ShieldText.caption(5, 0))
    }
}

class PuzzleTest {
    @Test fun everyPuzzleCanBeSolvedAndKindsNeverRepeat() {
        val r = Random(7)
        val seen = HashSet<Puzzle.Kind>()
        var previous: Puzzle.Kind? = null
        repeat(5000) {
            val p = Puzzle.next(r, previous)
            assertTrue(p.kind != previous)
            previous = p.kind; seen += p.kind
            assertEquals("duplicate tile", p.tiles.size, p.tiles.toSet().size)
            assertTrue(p.tiles.containsAll(p.answer))
            assertTrue(!p.tap("nope") && p.at == 0)
            p.answer.forEach { assertFalse(p.solved); assertTrue(p.tap(it)) }
            assertTrue(p.solved && !p.tap(p.answer[0]))
        }
        assertEquals(Puzzle.Kind.entries.toSet(), seen)
    }

    @Test fun mathIsRight() = repeat(500) {
        val p = Puzzle.make(Random(it), Puzzle.Kind.MATH)
        val t = p.prompt.split(" ")
        assertEquals("${t[0].toInt() * t[2].toInt() + t[4].toInt()}", p.answer.joinToString(""))
    }

    @Test fun progressNeverGivesTheAnswerAway() {
        val p = Puzzle.make(Random(1), Puzzle.Kind.MEMORY)
        p.tap(p.answer[0])
        assertEquals("● ○ ○ ○ ○", p.progress())
    }
}
