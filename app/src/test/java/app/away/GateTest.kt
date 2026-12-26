package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.random.Random

class GateTest {
    private val now = 1_000_000_000L
    private val min = 60_000L
    private fun decide(until: Long, used: Int, cap: Int = 5) = GateRules.decide(now, until, 10, used, cap)

    @Test fun windows() {
        assertEquals(GateRules.State.ASK, decide(0, 0))
        assertEquals(GateRules.State.OPEN, decide(now + 10 * min, 1))
        assertEquals("ends exactly now", GateRules.State.ASK, decide(now, 1))
        assertEquals("clock moved back", GateRules.State.ASK, decide(now + 11 * min, 1))
        assertEquals(GateRules.State.CAPPED, decide(0, 5))
        assertEquals("the last window still runs", GateRules.State.OPEN, decide(now + min, 5))
        assertEquals("zero means no cap", GateRules.State.ASK, decide(0, 99, cap = 0))
    }

    @Test fun secondsLeft() {
        assertEquals(30, GateRules.secondsLeft(now, now + 29_001))
        assertEquals(0, GateRules.secondsLeft(now, now - 5))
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
