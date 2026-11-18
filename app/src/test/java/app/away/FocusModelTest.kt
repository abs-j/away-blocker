package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusModelTest {
    private val off = FocusState.of(false, true, true)

    @Test fun storedOptionsDoNotShowWhileFocusIsOff() {
        assertEquals(FocusState(false, false, false), off)
    }

    @Test fun masterOnTurnsBothOptionsOn() {
        assertEquals(FocusState(true, true, true), off.withMaster(true))
    }

    @Test fun masterOffTurnsBothOptionsOff() {
        assertEquals(FocusState(false, false, false), FocusState(true, true, false).withMaster(false))
    }

    @Test fun optionFromOffTurnsFocusOnWithOnlyThatOption() {
        assertEquals(FocusState(true, true, false), off.withHide(true))
        assertEquals(FocusState(true, false, true), off.withHold(true))
    }

    @Test fun turningOneOptionOffKeepsFocusOn() {
        val s = FocusState(true, true, true).withHide(false)
        assertTrue(s.on); assertFalse(s.hide); assertTrue(s.hold)
    }

    @Test fun turningLastOptionOffTurnsFocusOff() {
        assertEquals(FocusState(false, false, false), FocusState(true, true, false).withHide(false))
    }

    @Test fun enabledWithNoOptionsIsShownOff() {
        assertFalse(FocusState.of(true, false, false).on)
    }
}
