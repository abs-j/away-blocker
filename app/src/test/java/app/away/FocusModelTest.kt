package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FocusModelTest {
    @Test fun turningFocusOffAndOnKeepsYourChoices() {
        val mine = FocusState(on = true, hide = true, hold = false)
        assertEquals(mine, mine.withMaster(false).withMaster(true))
    }

    @Test fun turningOnWithNothingPickedPicksBoth() {
        assertEquals(FocusState(true, true, true), FocusState(false, false, false).withMaster(true))
    }

    @Test fun choosingWhileOffDoesNotStartFocus() {
        assertEquals(FocusState(false, true, false), FocusState(false, false, false).withHide(true))
    }

    @Test fun turningOneChoiceOffKeepsFocusOn() {
        assertEquals(FocusState(true, false, true), FocusState(true, true, true).withHide(false))
    }

    @Test fun turningTheLastChoiceOffTurnsFocusOff() {
        assertFalse(FocusState(true, true, false).withHide(false).on)
        assertFalse(FocusState.of(enabled = true, blocks = false, holds = false).on)
    }
}
