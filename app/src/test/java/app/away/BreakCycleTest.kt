package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The checks ScreenBreak's timer had, against the same timings. */
class BreakCycleTest {
    private fun BreakCycle.use(s: Int, typing: Boolean = false) = advance(s.toDouble(), active = true, busy = false, typing = typing)
    private fun left(want: Double, c: BreakCycle) = assertEquals(want, c.left, 0.001)

    @Test fun threeBreaksInTurnWithOneSnoozeEach() {
        val c = BreakCycle()
        c.advance(100.0, active = false, busy = false); c.advance(100.0, active = true, busy = true)
        left(1200.0, c)
        for (d in listOf(30.0, 60.0, 120.0)) {
            c.use(1170); left(30.0, c); assertFalse(c.resting)
            c.use(30); assertTrue(c.resting); left(d, c)
            c.advance(10.0, active = true, busy = true); left(d, c)
            c.postpone(); c.use(300); c.postpone()
            assertTrue(c.resting); left(d * 1.5, c)
            c.advance(c.left, active = false, busy = false)
            assertTrue(!c.snoozed && !c.resting)
        }
        assertEquals(0, c.index)
    }

    @Test fun skipsMakeTheHoldLonger() {
        val c = BreakCycle()
        repeat(2) { c.start(); c.finish(false) }
        assertEquals(5, c.holdSecs(3))
        repeat(5) { c.start(); c.finish(false) }
        assertEquals(6, c.holdSecs(3))
        assertEquals(15, c.holdSecs(15))
        c.start(); c.finish(true)
        assertEquals(3, c.holdSecs(3))
    }

    @Test fun newSettingsKeepTimeAlreadyWorked() {
        val c = BreakCycle()
        c.use(1139); assertFalse(c.warning(60))
        c.use(1); assertTrue(c.warning(60) && !c.warning(30))
        c.configure(25, listOf(45, 90, 150), 2, 100); left(360.0, c)
        c.start(); left(45.0, c); assertFalse(c.warning(60))
        c.postpone(); left(120.0, c)
        c.use(120); left(90.0, c)
        c.finish(true); left(1500.0, c)
        c.start(); c.configure(10, listOf(12, 15, 20), 1, 0); left(90.0, c)
        c.finish(true); left(600.0, c)
    }

    @Test fun previewChangesNothing() {
        val c = BreakCycle()
        c.start(); c.finish(false); c.postpone()
        val demo = c.preview(5)
        assertTrue(demo.warning(5) && demo.index == 1 && !demo.snoozed)
        demo.start(); left(5.0, demo); demo.use(5)
        assertEquals(1, c.misses); left(300.0, c); assertEquals(1, c.index)
    }

    @Test fun startingOverKeepsTheNextBreak() {
        val c = BreakCycle()
        c.configure(37, listOf(12, 23, 34), 3, 50)
        c.start(); c.finish(false); c.postpone(); c.restart()
        left(2220.0, c); assertEquals(1, c.index); assertTrue(!c.resting && !c.snoozed)
    }

    @Test fun timeAwayAndTapping() {
        val events = ArrayList<Boolean>()
        val c = BreakCycle { events += it }
        c.use(30); c.away(299.0); left(1170.0, c)
        c.away(300.0); left(1200.0, c)
        c.use(1199); repeat(90) { c.use(1, typing = true) }
        assertFalse(c.resting)
        c.use(1, typing = true); assertTrue("waits 90 seconds at most", c.resting)
        c.finish(false)
        c.preview(5).run { start(); finish(true) }
        assertEquals(listOf(false), events)
        c.use(1200); c.postpone(); c.away(600.0)
        left(300.0, c); assertTrue("a snoozed break is still owed", c.snoozed)
    }
}
