package app.away

import android.os.SystemClock
import kotlin.math.ceil
import kotlin.math.max

/** Pure rules for the challenge: one to open an app, then one after every so many minutes of using it. */
object GateRules {
    /** The banner counts down this many seconds before the next challenge. */
    const val WARN_SECS = 30

    /** The most one look at the app can add, so time away or asleep between looks is not counted as use. */
    const val STEP_MS = 5_000L

    /** Use of one app since its last solved challenge, and when it was last in front. Times are since boot. */
    data class Turn(val usedMs: Long, val seenAt: Long)

    /** Coming back within a minute carries on where you left. After that, opening the app is a new challenge. */
    fun live(t: Turn?, now: Long): Boolean = t != null && now - t.seenAt < DelayRules.GRACE_MS

    /** The app is in front at [now]. A call keeps the turn going without using it up. */
    fun seen(t: Turn, now: Long, counts: Boolean) =
        Turn(t.usedMs + if (counts) (now - t.seenAt).coerceIn(0, STEP_MS) else 0, now)

    /** Seconds of use left before the next challenge. 0 means one is due. */
    fun secondsLeft(t: Turn?, now: Long, minutes: Int): Int =
        if (t == null || !live(t, now)) 0 else max(0L, (minutes * 60_000L - t.usedMs + 999) / 1000).toInt()

    /** Fewest columns, so the largest dots, that fit [total] square cells into the space. */
    fun columns(total: Int, width: Int, height: Int, largest: Float): Int {
        var c = max(1, ceil(width / largest).toInt())
        while (c < total && ceil(total / c.toDouble()) * (width / c.toDouble()) > height) c++
        return c
    }
}

/** Points for stopping, and how many times in a row you stopped when your time was up. */
data class Score(val xp: Int, val streak: Int) {
    fun stopped(timeUp: Boolean) = Score(xp + if (timeUp) 10 else 5, if (timeUp) streak + 1 else streak)
    fun continued(timeUp: Boolean) = if (timeUp) copy(streak = 0) else this
}

/** [GateRules] applied to the saved settings. The one place that decides whether an app opens behind the shield. Main thread only. */
object Gate {
    /** Kept in memory: after a restart the next open simply asks again. */
    private val turns = HashMap<String, GateRules.Turn>()

    /** Phone, Messages, Maps and Settings may have a delay, but never a challenge. */
    fun challenged(pkg: String) = Prefs.isOn(Feature.CHALLENGE) && pkg in Prefs.blocked && !UsageTracker.isNeverBlock(pkg)

    /** True when the shield should be up, false when the app may simply open. */
    fun needed(pkg: String, passUntil: Long, now: Long): Boolean =
        if (challenged(pkg)) GateRules.secondsLeft(turns[pkg], SystemClock.elapsedRealtime(), Prefs.challengeMins) == 0
        else DelayRules.applies(Prefs.delayFor(pkg), false, passUntil, now)

    /** [pkg] is in front. Counts the time since the last look and returns the seconds left, 0 when a challenge is due. */
    fun seen(pkg: String, counts: Boolean): Int {
        val now = SystemClock.elapsedRealtime()
        val t = turns[pkg]?.takeIf { GateRules.live(it, now) }?.let { GateRules.seen(it, now, counts) }
        if (t == null) turns.remove(pkg) else turns[pkg] = t
        return GateRules.secondsLeft(t, now, Prefs.challengeMins)
    }

    /** After [seen] returned 0: whether the minutes ran out, rather than the app having just been opened. */
    fun timeUp(pkg: String) = pkg in turns

    fun stopped(pkg: String, timeUp: Boolean) {
        turns.remove(pkg)
        Prefs.score = Prefs.score.stopped(timeUp)
    }

    /** The shield was passed: score it and start counting again. */
    fun proceed(pkg: String, timeUp: Boolean) {
        Prefs.score = Prefs.score.continued(timeUp)
        if (!challenged(pkg)) return
        turns[pkg] = GateRules.Turn(0, SystemClock.elapsedRealtime())
        Prefs.countChallenge(pkg)
    }

    /** The small line at the top of the shield. */
    fun status(pkg: String, timeUp: Boolean): String {
        if (!challenged(pkg)) return "Take a second"
        val every = ShieldText.minutes(Prefs.challengeMins)
        return if (timeUp) "That's $every. Solve a challenge for more" else "Solve a challenge for $every"
    }
}
