package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureTest {
    @Test fun keysAreUnique() = assertEquals(Feature.entries.size, Feature.entries.map { it.key }.toSet().size)

    /** Settings saved before the feature list existed must still be found. */
    @Test fun olderKeysAreKept() {
        assertEquals("focusBlocksApps", Feature.BLOCK_APPS.key)
        assertEquals("focusHoldsNotifs", Feature.HOLD_ALERTS.key)
        assertEquals("triageEnabled", Feature.AI_TRIAGE.key)
    }

    @Test fun childrenSitBelowTheirParentInTheSameGroup() = Feature.entries.forEach { f ->
        f.parent?.let { assertTrue(f.name, it.ordinal < f.ordinal && it.group == f.group) }
    }
}
