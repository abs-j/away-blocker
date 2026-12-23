package app.away

import android.content.Context
import java.util.Calendar

/** Today's screen time, as shown on home, the lock screen, the Today tab and the pauses. */
data class DaySummary(
    val total: Long,
    /** The distracting app used most today, if any. */
    val topPkg: String? = null,
    val topLabel: String? = null,
    val topMs: Long = 0L,
) {
    companion object {
        /**
         * Adds up only apps you can open from a launcher, so every screen shows the same total.
         * [labels] maps those apps to their names.
         */
        fun of(usage: Map<String, Long>, labels: Map<String, String>, distracting: Set<String>): DaySummary {
            val apps = usage.filterKeys { it in labels }
            val top = apps.entries.filter { it.key in distracting && it.value > 0 }.maxByOrNull { it.value }
            return DaySummary(apps.values.sum(), top?.key, top?.let { labels[it.key] }, top?.value ?: 0L)
        }

        /** From the cached usage; null without Usage access or before the app list has loaded. */
        fun cached(ctx: Context, now: Long = System.currentTimeMillis()): DaySummary? {
            val apps = Apps.cache
            if (apps.isEmpty() || !UsageTracker.hasAccess(ctx)) return null
            return of(UsageTracker.todayCached(now), apps.associate { it.pkg to it.label }, Prefs.blocked)
        }
    }
}

enum class Tone(val label: String) { MIX("Mix"), ROAST("Roast me"), KIND("Be nice") }

/** Picks the comment under today's screen time. Pure, so it can be unit tested. */
object Nudge {
    private const val MIN = 60_000L

    /** A day at or under this is a good one. Spread over 7am to 11pm to judge how the day is going so far. */
    const val DAY_TARGET = 180 * MIN

    /** A distracting app gets called out by name from here. */
    const val CALL_OUT = 20 * MIN

    enum class Mood { LATE, FRESH, APP, OVER, GOOD }

    /** How much screen time would be on track by [minute] of the day. Never below 20 minutes. */
    fun pace(minute: Int): Long =
        (DAY_TARGET * (minute - 7 * 60).coerceIn(0, 16 * 60) / (16 * 60)).coerceAtLeast(20 * MIN)

    fun mood(day: DaySummary, minute: Int): Mood = when {
        minute >= 23 * 60 || minute < 4 * 60 -> Mood.LATE
        day.total < 5 * MIN -> Mood.FRESH
        day.topLabel != null && day.topMs >= CALL_OUT -> Mood.APP
        day.total > pace(minute) -> Mood.OVER
        else -> Mood.GOOD
    }

    /** "11am", "3pm". */
    fun hour(minute: Int): String {
        val h = minute / 60
        return "${if (h % 12 == 0) 12 else h % 12}${if (h < 12) "am" else "pm"}"
    }

    /** "1 minute", "30 minutes", "1h 5m". */
    fun spoken(ms: Long): String {
        val m = ms / MIN
        return when {
            m >= 60 && m % 60 == 0L -> if (m == 60L) "an hour" else "${m / 60} hours"
            m >= 60 -> "${m / 60}h ${m % 60}m"
            m == 1L -> "1 minute"
            else -> "$m minutes"
        }
    }

    /**
     * One line about the day so far. The same [seed] gives the same line, so it does not flicker on refresh.
     * With [named] false no app is mentioned, for places other people can see.
     */
    fun line(day: DaySummary, minute: Int, tone: Tone, seed: Int, named: Boolean = true): String {
        val found = mood(if (named) day else day.copy(topLabel = null), minute)
        val app = day.topLabel ?: "your phone"
        val used = spoken(day.topMs)
        val total = spoken(day.total)
        val at = hour(minute)
        val soFar = if (minute < 12 * 60) "It's only $at." else "It's $at."
        val roast = when (found) {
            Mood.LATE -> listOf(
                "Nothing good is on there at this hour. Go to bed.",
                "Tomorrow you is already annoyed. Sleep.",
                "The feed will still be bad in the morning.",
            )
            Mood.FRESH -> listOf(
                "Clean so far. Let's see how long that lasts.",
                "Suspiciously good. Don't ruin it.",
            )
            Mood.APP -> listOf(
                "Did you really need $used of $app already? $soFar",
                "$used on $app. Name one thing you remember.",
                "$app got $used of your day. What did you get?",
                "$used of $app and the to-do list hasn't moved.",
            )
            Mood.OVER -> listOf(
                "$total already? $soFar",
                "$total in. Your to-do list says hi.",
                "Your thumb has done more work than you today.",
                "$total of screen. Go look at something further away.",
            )
            Mood.GOOD -> listOf(
                "Not bad. So why are you looking at this?",
                "Under control, for once. Put it down.",
                "Decent numbers. Don't celebrate by scrolling.",
            )
        }
        val kind = when (found) {
            Mood.LATE -> listOf(
                "Day's done. Rest is productive too.",
                "Good time to put it down and sleep.",
            )
            Mood.FRESH -> listOf(
                "Fresh start. Pick one thing and begin.",
                "The day is wide open. Go get it.",
            )
            Mood.APP -> listOf(
                "$used on $app so far. A good place to stop.",
                "$app can wait. What's the next small thing?",
            )
            Mood.OVER -> listOf(
                "$total so far. The rest of the day is still yours.",
                "Bit of a heavy one. Ten minutes off the phone resets it.",
            )
            Mood.GOOD -> listOf(
                "On track today. Keep it going.",
                "Nice and light. Go finish something.",
                "Your attention is yours today. Spend it well.",
            )
        }
        val options = when (tone) {
            Tone.ROAST -> roast
            Tone.KIND -> kind
            // Roast a bad stretch, encourage a good one.
            Tone.MIX -> if (found == Mood.GOOD || found == Mood.FRESH) kind else roast
        }
        return options[Math.floorMod(seed, options.size)]
    }

    /** The current comment, or null when Comments is off. A new line each hour. */
    fun now(day: DaySummary, now: Long = System.currentTimeMillis(), named: Boolean = true): String? {
        if (!Prefs.isOn(Feature.COMMENTS)) return null
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val hour = c.get(Calendar.HOUR_OF_DAY)
        return line(day, hour * 60 + c.get(Calendar.MINUTE), Prefs.tone, c.get(Calendar.DAY_OF_YEAR) * 24 + hour, named)
    }
}
