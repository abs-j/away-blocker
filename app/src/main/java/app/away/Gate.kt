package app.away

import kotlin.math.ceil
import kotlin.math.max

/** Pure rules for timed windows: solve the shield, get some minutes, a set number of times a day. */
object GateRules {
    enum class State { OPEN, ASK, CAPPED }

    /** The banner counts down this many seconds before a window ends. */
    const val WARN_SECS = 30

    /** A window ending later than now plus its own length means the clock moved, so it is void. */
    fun live(now: Long, until: Long, minutes: Int): Boolean = until > now && until - now <= minutes * 60_000L

    /** [cap] 0 means no daily limit. A window that is already running is never cut short by the cap. */
    fun decide(now: Long, until: Long, minutes: Int, used: Int, cap: Int): State = when {
        live(now, until, minutes) -> State.OPEN
        cap > 0 && used >= cap -> State.CAPPED
        else -> State.ASK
    }

    fun secondsLeft(now: Long, until: Long): Int = max(0L, (until - now + 999) / 1000).toInt()

    /** Fewest columns, so the largest dots, that fit [total] square cells into the space. */
    fun columns(total: Int, width: Int, height: Int, largest: Float): Int {
        var c = max(1, ceil(width / largest).toInt())
        while (c < total && ceil(total / c.toDouble()) * (width / c.toDouble()) > height) c++
        return c
    }
}

/** Points for stopping, and how many times in a row you stopped when a window ended. */
data class Score(val xp: Int, val streak: Int) {
    fun stopped(timeUp: Boolean) = Score(xp + if (timeUp) 10 else 5, if (timeUp) streak + 1 else streak)
    fun continued(timeUp: Boolean) = if (timeUp) copy(streak = 0) else this
}

/** [GateRules] applied to the saved settings. The one place that decides whether an app opens behind the shield. */
object Gate {
    /** Phone, Messages, Maps and Settings may have a delay, but never a window, a cap or a challenge. */
    fun windowed(pkg: String) =
        Prefs.isOn(Feature.LAUNCH_DELAY) && Prefs.isOn(Feature.TIMED_WINDOWS) && !UsageTracker.isNeverBlock(pkg)

    fun challenged(pkg: String) = Prefs.isOn(Feature.CHALLENGE) && !UsageTracker.isNeverBlock(pkg)

    /** ASK or CAPPED when the shield should be up, null when the app may simply open. */
    fun state(pkg: String, passUntil: Long, now: Long): GateRules.State? {
        if (!Prefs.isOn(Feature.LAUNCH_DELAY)) return null
        val secs = Prefs.delayFor(pkg)
        if (!windowed(pkg)) return GateRules.State.ASK.takeIf { DelayRules.applies(secs, false, passUntil, now) }
        val s = GateRules.decide(now, Prefs.windowUntil(pkg), Prefs.windowMins, Prefs.windowsUsed(pkg), Prefs.windowCap)
        // Removing the delay is not a way around a cap that has already been reached today.
        return s.takeIf { it == GateRules.State.CAPPED || (it == GateRules.State.ASK && secs > 0) }
    }

    /** Seconds left in the window that is running for [pkg], or 0. */
    fun secondsLeft(pkg: String, now: Long): Int {
        if (!windowed(pkg)) return 0
        val until = Prefs.windowUntil(pkg)
        return if (GateRules.live(now, until, Prefs.windowMins)) GateRules.secondsLeft(now, until) else 0
    }

    fun stopped(timeUp: Boolean) { Prefs.score = Prefs.score.stopped(timeUp) }

    /** The shield was passed: score it and start a window, if this app has them. */
    fun proceed(pkg: String, timeUp: Boolean, now: Long) {
        Prefs.score = Prefs.score.continued(timeUp)
        if (windowed(pkg)) Prefs.openWindow(pkg, now + Prefs.windowMins * 60_000L)
    }

    /** The small line at the top of the shield. */
    fun status(pkg: String, state: GateRules.State, timeUp: Boolean): String {
        if (!windowed(pkg)) return "Take a second"
        val cap = Prefs.windowCap
        val used = Prefs.windowsUsed(pkg)
        if (state == GateRules.State.CAPPED) return "That's all for today. $used of $cap windows used"
        val left = if (cap > 0) "${cap - used} of $cap windows left today" else "No daily limit"
        return if (timeUp) "Time's up. $left" else left
    }
}
