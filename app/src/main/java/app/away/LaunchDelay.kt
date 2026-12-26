package app.away

/**
 * Pure rules for the per-app launch delay. The accessibility service puts up the shield on any way of
 * opening the app (launcher, notification, Recents), so the delay cannot be skipped by a different route.
 */
object DelayRules {
    /** Seconds a toggle cycles through. 0 is off. */
    val STEPS = listOf(0, 5, 10, 15, 30, 60, 120)

    /** Seconds used the first time a delay is switched on. */
    const val DEFAULT_SECS = 5

    /** How long an app stays open without a new countdown after you continue, and between uses. */
    const val GRACE_MS = 60_000L

    fun next(current: Int): Int {
        val i = STEPS.indexOf(current)
        return if (i < 0 || i == STEPS.lastIndex) 0 else STEPS[i + 1]
    }

    fun label(secs: Int): String = if (secs <= 0) "off" else "${secs}s"

    /**
     * The shield shows when the app has a delay, is not already hard-blocked (a block always wins),
     * and its last countdown has not just been cleared.
     */
    fun applies(secs: Int, hardBlocked: Boolean, passUntil: Long, now: Long): Boolean =
        secs > 0 && !hardBlocked && now >= passUntil

    /** How long a [secs] wait gives an AI roast before a line written on the phone is shown. */
    fun roastWaitMs(secs: Int): Long = (secs * 600L).coerceIn(2_500L, 9_000L)

    /**
     * Leaving at the shield closes the app, if it was running underneath. Not when you went to another app or
     * a call came in: closing means passing through Recents, which would pull you out of it.
     */
    fun closesOnLeave(appRunning: Boolean, toHome: Boolean): Boolean = appRunning && toHome
}
