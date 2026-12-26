package app.away

/** A system permission a feature cannot work without. */
enum class Need(val label: String) {
    ACCESSIBILITY("Accessibility"),
    NOTIFICATIONS("Notification access"),
    USAGE("Usage access"),
}

/** Where a feature sits on the Focus tab: only while Focus runs, all day, breaks, or feedback about screen time. */
enum class FeatureGroup(val title: String) {
    FOCUS("While Focus is on"),
    ALWAYS("All day"),
    BREAKS("Breaks"),
    FEEDBACK("Screen time"),
}

/**
 * Everything in Away that can be switched on or off, in the order the Focus tab lists it. To add a feature, add
 * an entry here and check [Prefs.isOn] where it acts. Each switch is remembered on its own and never changes another.
 */
enum class Feature(
    /** Preference key. The first two and AI_TRIAGE keep the keys they had before this list existed. */
    val key: String,
    val group: FeatureGroup,
    val title: String,
    val summary: String,
    val need: Need?,
    val default: Boolean = true,
    /** Does nothing unless this one is on too, so its row is greyed out without it. */
    val parent: Feature? = null,
) {
    BLOCK_APPS("focusBlocksApps", FeatureGroup.FOCUS, "Block distracting apps", "Hidden from home and closed if opened", Need.ACCESSIBILITY),
    HOLD_ALERTS("focusHoldsNotifs", FeatureGroup.FOCUS, "Hold notifications", "They wait in Digest until Focus ends", Need.NOTIFICATIONS),
    URGENT_ALERTS("featUrgent", FeatureGroup.FOCUS, "Let urgent ones through", "Codes, VIPs, emergencies and travel changes", Need.NOTIFICATIONS, parent = HOLD_ALERTS),
    AI_TRIAGE("triageEnabled", FeatureGroup.FOCUS, "AI triage", "AI judges what the built-in rules miss", null, default = false, parent = URGENT_ALERTS),

    DAILY_LIMITS("featLimits", FeatureGroup.ALWAYS, "Daily limits", "Blocks an app until midnight at its limit", Need.USAGE),
    LAUNCH_DELAY("featDelay", FeatureGroup.ALWAYS, "Launch delay", "A pause and a roast before chosen apps open", Need.ACCESSIBILITY),
    CHALLENGE("featChallenge", FeatureGroup.ALWAYS, "Challenge", "Solve a small puzzle to get in", Need.ACCESSIBILITY, parent = LAUNCH_DELAY),
    TIMED_WINDOWS("featWindows", FeatureGroup.ALWAYS, "Timed windows", "Each open lasts a set time, then the pause returns", Need.ACCESSIBILITY, parent = LAUNCH_DELAY),
    LOCKOUT("featLockout", FeatureGroup.ALWAYS, "Lockout hours", "Distracting apps stay shut, with no unlock", Need.ACCESSIBILITY, default = false),
    UNLOCK_PAUSE("featUnlockPause", FeatureGroup.ALWAYS, "Unlock pause", "5 seconds to think after you unlock", Need.ACCESSIBILITY),

    BREAKS("featBreaks", FeatureGroup.BREAKS, "Screen breaks", "Rest your eyes, breathe and move every 20 minutes", Need.ACCESSIBILITY, default = false),

    HOME_TIME("featHomeTime", FeatureGroup.FEEDBACK, "Show on home screen", "Today's total under the clock", Need.USAGE),
    LOCK_TIME("featLockTime", FeatureGroup.FEEDBACK, "Show on lock screen", "Today's total. App names are never shown", Need.USAGE),
    COMMENTS("featComments", FeatureGroup.FEEDBACK, "Comments", "A roast or some encouragement under the total", Need.USAGE),
    AI_COMMENTS("featAiComments", FeatureGroup.FEEDBACK, "Written by ChatGPT", "Personal lines from your ChatGPT plan or AI key", null, default = false, parent = COMMENTS),
    ;

    companion object {
        fun of(group: FeatureGroup) = entries.filter { it.group == group }
    }
}
