package app.away

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableIntStateOf
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What ChatGPT is told. Only distracting apps, or the app being opened, are ever named. Pure, so it can be unit tested. */
data class RoastFacts(
    val name: String,
    val goals: String,
    val now: ZonedDateTime,
    /** The app being opened, or null for the comment about the day as a whole. */
    val app: String?,
    val total: Long,
    val totalByNowYesterday: Long,
    val pickups: Int,
    /** Named apps: label, today, and over the days in [week]. */
    val apps: List<Use>,
    /** Full days before today, newest first. Days Android no longer remembers are left out. */
    val week: List<Day>,
    /** Opens of [app] today including this one, and the time away before it. */
    val opens: Int = 0,
    val awayMs: Long? = null,
    val turn: Turn? = null,
) {
    /** Challenges for [app]: the minutes each one buys, how many were solved today, whether time just ran out, and the stopping streak. */
    data class Turn(val minutes: Int, val solved: Int, val timeUp: Boolean, val streak: Int)

    data class Use(val label: String, val today: Long, val week: Long)
    data class Day(val date: LocalDate, val total: Long, val app: Long, val pickups: Int)

    fun describe(): String = buildString {
        fun line(s: String) { append(s).append('\n') }
        if (name.isNotBlank()) line("Name: $name")
        if (goals.isNotBlank()) line("Their goals, in their words: $goals")
        line("Right now: " + now.format(DateTimeFormatter.ofPattern("h:mm a, EEEE d MMMM", Locale.ENGLISH)))
        line(
            when {
                app == null -> "Moment: they are looking at their home screen"
                turn?.timeUp == true -> "Moment: their ${turn.minutes} minutes in $app just ran out and they are deciding whether to keep going"
                else -> "Moment: they just opened $app and are waiting to get in"
            },
        )
        line("\nToday so far\nWhole phone: ${Nudge.spoken(total)}, ${count(pickups, "pickup")}")
        line("Whole phone by this time yesterday: ${Nudge.spoken(totalByNowYesterday)}")
        apps.forEach { line("${it.label}: ${Nudge.spoken(it.today)}") }
        if (app != null && opens > 0) line("$app opened ${count(opens, "time")} today")
        if (awayMs != null && turn?.timeUp != true) line("Last left $app: ${if (awayMs < 60_000) "under a minute" else Nudge.spoken(awayMs)} ago")
        if (turn != null) {
            line("Challenges solved to use $app today: ${turn.solved}")
            line("Times in a row they stopped when their time ran out: ${turn.streak}")
        }
        if (week.isNotEmpty()) {
            line("\nThe last ${count(week.size, "full day")}")
            week.forEach { d ->
                line(
                    d.date.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)) + ": whole phone ${Nudge.spoken(d.total)}" +
                        (if (app != null) ", $app ${Nudge.spoken(d.app)}" else "") + (if (d.pickups > 0) ", ${count(d.pickups, "pickup")}" else ""),
                )
            }
            val sum = week.sumOf { it.total }
            line("Total phone: ${Nudge.spoken(sum)}, daily average ${Nudge.spoken(sum / week.size)}")
            apps.forEach { line("Total ${it.label}: ${Nudge.spoken(it.week)}, daily average ${Nudge.spoken(it.week / week.size)}") }
        }
    }.trim()

    private fun count(n: Int, unit: String) = "$n $unit" + if (n == 1) "" else "s"
}

/** The words sent to the model, and checks on what comes back. Pure. */
object RoastPrompt {
    const val SYSTEM =
        "You write the one line someone reads on a phone app that helps them use their phone less. They asked for this so they stay accountable. " +
            "Sound like a sharp, funny friend who knows them, has seen the data and wants better for them.\n" +
            "Rules:\n" +
            "- Build it on one or two details from the data that say something true about this exact moment. Do not list statistics.\n" +
            "- Be aware of the time and day: what this hour is usually for and what they could be doing instead. Mention the clock only when it helps the line.\n" +
            "- When you use a number, copy it exactly. Never calculate, estimate or invent one. Never invent facts about their life, plans or people.\n" +
            "- Talk about the habit and the choice in front of them. Never their looks, health, relationships, money or worth.\n" +
            "- If they are doing better than usual, give them credit.\n" +
            "- Follow the tone and angle you are given. Do not reuse the jokes, openings or sentence shapes of the recent lines.\n" +
            "- One or two sentences, plain text in everyday words. No hashtags, emoji, quotation marks or em dashes. Reply with the line only."

    val ANGLES = listOf(
        "The time of day, and what this hour could be instead.",
        "The gap between their stated goals and what their thumb is doing.",
        "How often they pick the phone up.",
        "The pattern across the week: the worst day, the best day or the trend.",
        "Today against their usual day.",
        "What the week's total for one app could have been spent on.",
        "Deadpan, like an award or a performance review.",
        "A direct question they will not enjoy answering.",
        "The apps themselves, and how little is likely to have changed in there.",
        "The choice in the next ten seconds, and the version of them who puts the phone down.",
        "Narrate the moment like a nature documentary or sports commentary.",
        "One small, concrete thing they could do in the next ten minutes that fits their goals.",
    )

    fun request(facts: RoastFacts, tone: Tone, angle: String, named: Boolean, recent: List<String>): String = buildString {
        append(facts.describe())
        append("\n\nTone: ").append(
            when (tone) {
                Tone.ROAST -> "roast them, whatever the numbers say."
                Tone.KIND -> "warm and encouraging. No teasing or guilt."
                Tone.MIX -> "roast a bad stretch, encourage a good one."
            },
        )
        append("\nAngle for this one: ").append(angle)
        append(
            if (facts.app != null) "\nAt most 30 words."
            else "\nAt most 20 words. It stays on screen for an hour under today's total, so do not give the exact time or repeat today's total.",
        )
        if (facts.name.isNotBlank()) append(if (named) "\nUse their name." else "\nDo not use their name this time.")
        if (recent.isNotEmpty()) append("\n\nRecent lines, do not repeat:\n- ").append(recent.joinToString("\n- "))
    }

    /** Cleans up a reply, or throws when it is empty or cut off. */
    fun tidy(raw: String): String {
        val s = raw.trim().replace(Regex("\\s*\u2014\\s*"), ", ").replace(Regex("\\s+"), " ").removeSurrounding("\"")
        if (s.isEmpty()) throw IOException("ChatGPT sent no line")
        if (!s.contains(Regex("[.!?\u2026][\"')]?$"))) throw IOException("ChatGPT sent half a line")
        return if (s.length > 280) s.take(280).substringBeforeLast(' ') + "\u2026" else s
    }
}

/** The shield's own lines, for when there is no AI or it is late. Pure. */
object ShieldLines {
    fun options(f: RoastFacts, tone: Tone): List<String> {
        val app = f.app ?: return emptyList()
        val use = f.apps.firstOrNull()
        val today = use?.today ?: 0L
        val average = if (f.week.isEmpty()) 0L else (use?.week ?: 0L) / f.week.size
        val at = f.now.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)).lowercase(Locale.ENGLISH)
        val good = f.week.isNotEmpty() && today <= average
        val streak = f.turn?.takeIf { it.timeUp }?.streak ?: 0
        val kind = tone == Tone.KIND || (tone == Tone.MIX && good && f.opens < 5)
        return buildList {
            if (kind) {
                add("Is this what you want to do right now?")
                add("$app will still be there later. What were you about to do?")
                if (streak > 0) add("You stopped ${count(streak, "time")} in a row. You can do it again.")
                if (today >= MIN && good) add("${Nudge.spoken(today)} of $app today, under your usual. A good place to stay.")
                return@buildList
            }
            if (f.opens > 1) add("It is $at and this is open number ${f.opens} of $app.")
            if (today >= MIN) add("${Nudge.spoken(today)} of $app today. Name one thing from it you will remember tomorrow.")
            f.awayMs?.takeIf { it < 30 * MIN && f.turn?.timeUp != true }?.let {
                add("You left $app ${if (it < MIN) "under a minute" else Nudge.spoken(it)} ago. What did you think happened in there?")
            }
            if ((use?.week ?: 0L) >= 60 * MIN) add("$app took ${Nudge.spoken(use!!.week)} over your last ${count(f.week.size, "day")}. Quick, what did you get for it?")
            if (average >= MIN && today > average) add("You usually spend ${Nudge.spoken(average)} a day on $app. It is $at and you are already past it.")
            if (streak > 1) add("You have walked away $streak times in a row. Bold thing to throw out for more $app.")
            if (isEmpty()) add("Do you need $app right now, or did your thumb decide?")
        }.map { it.replaceFirstChar(Char::uppercase) }
    }

    private const val MIN = 60_000L
    private fun count(n: Int, unit: String) = "$n $unit" + if (n == 1) "" else "s"
}

/** When the hourly comment is shown and replaced. Pure, so it can be unit tested. */
object CommentPlan {
    private const val HOUR = 60 * 60_000L

    /** The least time between two requests for a comment. */
    const val GAP_MS = 60_000L

    /** A time slightly ahead of [now] counts as just written. */
    private fun current(at: Long, today: Long, sameTone: Boolean) = sameTone && at >= today

    fun due(at: Long, now: Long, today: Long, sameTone: Boolean) = !current(at, today, sameTone) || now - at > HOUR

    /** An old comment stays up a little longer while the next one is written. */
    fun usable(at: Long, now: Long, today: Long, sameTone: Boolean) = current(at, today, sameTone) && now - at < HOUR * 3 / 2
}

/**
 * Comments and roasts written by ChatGPT, with [Nudge]'s built-in lines whenever it is off, signed out or slow.
 * The comment under the day's total is written about once an hour; the launch delay gets a new one every time.
 */
object Roast {
    private const val REMEMBER = 12
    /** Stops a fault from using up the plan. Normal use is well under this. */
    const val DAILY_CAP = 150
    const val GOALS = "Reduce my screen time and live more meaningfully."

    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "away-roast").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val writing = AtomicBoolean(false)
    @Volatile private var retryAt = 0L

    /** Bumped when a new comment arrives, so the screens showing it refresh. */
    val version = mutableIntStateOf(0)

    fun isOn(): Boolean = Prefs.isOn(Feature.COMMENTS) && Prefs.isOn(Feature.AI_COMMENTS) && hasAi()

    /** Signed in to ChatGPT, or told to use the AI key instead. */
    fun hasAi(): Boolean = Prefs.chatEmail.isNotEmpty() || (Prefs.commentsWithKey && Prefs.apiKey.isNotBlank())

    /** The comment under today's total: ChatGPT's if there is a recent one, else a built-in line. Null when Comments is off. */
    fun comment(ctx: Context, day: DaySummary, now: Long = System.currentTimeMillis()): String? {
        val plain = Nudge.now(day, now) ?: return null
        if (!isOn()) return plain
        // Not [now]: a screen's clock can be behind the time the comment was written.
        val clock = System.currentTimeMillis()
        val sameTone = Prefs.aiCommentTone == Prefs.tone.name
        val today = UsageTracker.dayStart(clock)
        if (CommentPlan.due(Prefs.aiCommentAt, clock, today, sameTone) && clock >= retryAt && writing.compareAndSet(false, true)) {
            // Set before asking, so whatever happens there is a pause before the next request.
            retryAt = clock + CommentPlan.GAP_MS
            refresh(ctx.applicationContext)
        }
        return if (CommentPlan.usable(Prefs.aiCommentAt, clock, today, sameTone)) Prefs.aiComment else plain
    }

    private fun refresh(app: Context) = pool.execute {
        try {
            val tone = Prefs.tone
            val text = write(app, null)
            Prefs.setAiComment(text, tone, System.currentTimeMillis())
            main.post { version.intValue++ }
        } catch (e: Exception) {
            retryAt = System.currentTimeMillis() + 10 * 60_000L
        } finally { writing.set(false) }
    }

    /** Whether [forOpen] will ask an AI about [pkg]. Private apps are never sent. */
    fun asksAi(pkg: String): Boolean = isOn() && pkg !in Prefs.privateSet()

    /**
     * Lines for the shield in front of [pkg], both handed over on the main thread. [builtIn] is written on the phone
     * and comes first. [done] follows only if [asksAi], with null when the AI cannot answer.
     */
    fun forOpen(ctx: Context, pkg: String, timeUp: Boolean, builtIn: (String) -> Unit, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        pool.execute {
            val facts = runCatching { facts(app, pkg, timeUp) }.getOrNull()
            val recent = Prefs.aiRecent
            val lines = facts?.let { ShieldLines.options(it, Prefs.tone) }.orEmpty()
            val plain = lines.filter { it !in recent }.ifEmpty { lines }.randomOrNull() ?: "Do you need this right now?"
            main.post { builtIn(plain) }
            if (!asksAi(pkg)) return@execute
            val text = runCatching { write(app, pkg, facts) }.getOrNull()
            main.post { done(text) }
        }
    }

    /** Reads the past week once, so the first shield of the day is not kept waiting. */
    fun warm(ctx: Context) { val app = ctx.applicationContext; pool.execute { runCatching { facts(app, null) } } }

    /** For the Test button: the line, or the reason there is none. */
    fun test(ctx: Context, done: (text: String?, problem: String) -> Unit) {
        val app = ctx.applicationContext
        pool.execute {
            val r = runCatching { write(app, null) }
            main.post { done(r.getOrNull(), Prefs.aiProblem) }
        }
    }

    private fun write(ctx: Context, pkg: String?, known: RoastFacts? = null): String {
        try {
            if (Prefs.roastsToday() >= DAILY_CAP) throw IOException("That is $DAILY_CAP lines today, the most Away asks for")
            val content = RoastPrompt.request(known ?: facts(ctx, pkg), Prefs.tone, angle(), Math.random() < 0.5, Prefs.aiRecent)
            Prefs.countRoast()
            val text = RoastPrompt.tidy(
                if (Prefs.chatEmail.isNotEmpty()) ChatGpt.ask(RoastPrompt.SYSTEM, content) else Haiku.write(RoastPrompt.SYSTEM, content),
            )
            synchronized(this) { Prefs.aiRecent = (Prefs.aiRecent + text).takeLast(REMEMBER) }
            Prefs.aiProblem = ""
            return text
        } catch (e: Exception) {
            Prefs.aiProblem = ChatGpt.explain(e)
            throw e
        }
    }

    /** Every angle is used once, in random order, before any comes back. */
    @Synchronized
    private fun angle(): String {
        val left = Prefs.aiAngles.filter { it in RoastPrompt.ANGLES.indices }.ifEmpty { RoastPrompt.ANGLES.indices.shuffled() }
        Prefs.aiAngles = left.drop(1)
        return RoastPrompt.ANGLES[left.first()]
    }

    /** Full days do not change, so each is read once. */
    private val days = java.util.concurrent.ConcurrentHashMap<Long, Map<String, Long>>()

    private fun facts(ctx: Context, pkg: String?, timeUp: Boolean = false): RoastFacts {
        val now = System.currentTimeMillis()
        val visits = pkg?.let { UsageTracker.visits(ctx, it, now) }
        if (Apps.cache.isEmpty()) Apps.cache = Apps.loadAll(ctx)
        val labels = Apps.cache.associate { it.pkg to (Prefs.renames[it.pkg] ?: it.label) }
        val zone = ZoneId.systemDefault()
        val today = UsageTracker.today(ctx, now).filterKeys { it in labels }
        val pickups = Stats.lastDays(8, now).reversed()
        val starts = (1..7).map { UsageTracker.dayStart(now, it) }
        days.keys.retainAll(starts.toSet())
        val past = (1..7).map { ago ->
            days.getOrPut(starts[ago - 1]) { UsageTracker.usage(ctx, starts[ago - 1], UsageTracker.dayStart(now, ago - 1)).filterKeys { it in labels } }
        }
        val week = past.mapIndexedNotNull { i, use ->
            if (use.isEmpty()) null
            else RoastFacts.Day(Instant.ofEpochMilli(starts[i]).atZone(zone).toLocalDate(), use.values.sum(), pkg?.let { use[it] } ?: 0L, pickups[i + 1].pickups)
        }
        // [pkg] itself can be private: [asksAi] keeps those facts on the phone. Other private apps are never named to the AI, and neither is anything you have not marked as distracting.
        val named = (listOfNotNull(pkg) + Prefs.blocked).distinct().filter { it in labels && (it == pkg || it !in Prefs.privateSet()) }
        val yesterday = UsageTracker.dayStart(now, 1)
        return RoastFacts(
            name = Prefs.myName.orEmpty(), goals = Prefs.goals, now = Instant.ofEpochMilli(now).atZone(zone),
            app = pkg?.let { labels[it] }, total = today.values.sum(),
            totalByNowYesterday = UsageTracker.usage(ctx, yesterday, yesterday + (now - UsageTracker.dayStart(now))).filterKeys { it in labels }.values.sum(),
            pickups = pickups[0].pickups,
            apps = named.map { p -> RoastFacts.Use(labels.getValue(p), today[p] ?: 0L, past.sumOf { it[p] ?: 0L }) }
                .filterIndexed { i, u -> (pkg != null && i == 0) || u.today >= 60_000 || u.week >= 60_000 },
            week = week,
            opens = visits?.opens ?: 0, awayMs = visits?.awayMs,
            turn = pkg?.takeIf { Gate.challenged(it) }?.let { RoastFacts.Turn(Prefs.challengeMins, Prefs.challengesToday(it), timeUp, Prefs.score.streak) },
        )
    }
}
