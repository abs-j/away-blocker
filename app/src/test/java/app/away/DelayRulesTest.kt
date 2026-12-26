package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DelayRulesTest {
    @Test fun cyclesThroughStepsAndBackToOff() {
        var s = 0
        val seen = mutableListOf<Int>()
        repeat(DelayRules.STEPS.size) { s = DelayRules.next(s); seen += s }
        assertEquals(listOf(5, 10, 15, 30, 60, 120, 0), seen)
    }

    @Test fun unknownValueResetsToOff() = assertEquals(0, DelayRules.next(7))

    @Test fun labels() {
        assertEquals("off", DelayRules.label(0))
        assertEquals("10s", DelayRules.label(10))
    }

    @Test fun appliesWhenDelayedAndNotBlocked() =
        assertTrue(DelayRules.applies(10, hardBlocked = false, passUntil = 0, now = 1000))

    @Test fun neverAppliesWithoutDelay() =
        assertFalse(DelayRules.applies(0, hardBlocked = false, passUntil = 0, now = 1000))

    @Test fun hardBlockWins() =
        assertFalse(DelayRules.applies(10, hardBlocked = true, passUntil = 0, now = 1000))

    @Test fun graceSuppressesUntilItEnds() {
        assertFalse(DelayRules.applies(10, false, passUntil = 2000, now = 1999))
        assertTrue(DelayRules.applies(10, false, passUntil = 2000, now = 2000))
    }

    @Test fun leavingClosesAnAppThatWasRunning() =
        assertTrue(DelayRules.closesOnLeave(appRunning = true, toHome = true))

    @Test fun leavingNeverPullsYouOutOfAnotherApp() =
        assertFalse(DelayRules.closesOnLeave(appRunning = true, toHome = false))

    @Test fun nothingToCloseBeforeTheAppStarts() =
        assertFalse(DelayRules.closesOnLeave(appRunning = false, toHome = true))
}
