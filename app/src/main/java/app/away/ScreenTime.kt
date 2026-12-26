package app.away

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import java.util.Calendar

/**
 * Per-app foreground time from the system's usage events. Needs Usage access; without it every
 * query returns nothing and limits are simply not enforced. Nothing leaves the phone.
 */
object UsageTracker {
    private lateinit var app: Context

    fun init(ctx: Context) {
        if (!::app.isInitialized) app = ctx.applicationContext
    }

    fun hasAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun dayStart(now: Long, daysAgo: Int = 0): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -daysAgo)
    }.timeInMillis

    private fun ignored(ctx: Context): Set<String> {
        val home = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        )?.activityInfo?.packageName
        return setOfNotNull(ctx.packageName, home, "com.android.systemui", "android")
    }

    /** Foreground milliseconds per package between [from] and [to]. */
    fun usage(ctx: Context, from: Long, to: Long): Map<String, Long> {
        if (!hasAccess(ctx)) return emptyMap()
        return UsageMath.total(events(ctx, from, to), ignored(ctx), to)
    }

    /** How often [pkg] was opened today, and how long it had been left alone before this visit. */
    fun visits(ctx: Context, pkg: String, now: Long): UsageMath.Visits =
        if (hasAccess(ctx)) UsageMath.visits(events(ctx, dayStart(now), now), pkg, now) else UsageMath.Visits(1, null)

    private fun events(ctx: Context, from: Long, to: Long): List<UsageMath.Ev> {
        val events = runCatching { ctx.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) }.getOrNull() ?: return emptyList()
        val list = ArrayList<UsageMath.Ev>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val pkg = e.packageName ?: continue
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageMath.Kind.RESUME
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageMath.Kind.PAUSE
                else -> continue
            }
            list += UsageMath.Ev(pkg, e.className ?: "", kind, e.timeStamp)
        }
        return list
    }

    /**
     * Minutes so far today and by this time yesterday, read in the background and handed over on the main thread.
     * For one app, or for every app that can be opened from a launcher when [pkg] is null.
     */
    fun pace(ctx: Context, pkg: String?, done: (today: Int, yesterday: Int) -> Unit) {
        val c = ctx.applicationContext
        worker.execute {
            val now = System.currentTimeMillis()
            val start = dayStart(now, 1)
            val open = if (pkg != null) setOf(pkg) else Apps.cache.map { it.pkg }.toSet()
            fun mins(m: Map<String, Long>) = (m.filterKeys { it in open }.values.sum() / 60_000).toInt()
            val a = mins(today(c, now))
            val b = mins(usage(c, start, start + (now - dayStart(now))))
            android.os.Handler(android.os.Looper.getMainLooper()).post { done(a, b) }
        }
    }

    fun today(ctx: Context, now: Long = System.currentTimeMillis()) = usage(ctx, dayStart(now), now)

    /** Total time in [apps] for each of the last [n] days, oldest first. */
    fun dailyTotals(ctx: Context, n: Int, apps: Set<String>, now: Long = System.currentTimeMillis()): List<Long> =
        (n - 1 downTo 0).map { ago ->
            val from = dayStart(now, ago)
            val to = if (ago == 0) now else dayStart(now, ago - 1)
            usage(ctx, from, to).filterKeys { it in apps }.values.sum()
        }

    // Cached for limit checks, which run every few seconds.
    @Volatile private var cache: Map<String, Long> = emptyMap()
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedDay = 0L
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "away-usage").apply { isDaemon = true } }
    }

    fun todayCached(now: Long = System.currentTimeMillis()): Map<String, Long> {
        if (!::app.isInitialized) return emptyMap()
        val day = dayStart(now)
        when (UsageCachePlan.plan(now, cachedAt, cachedDay, day, 15_000L)) {
            UsageCachePlan.Step.LOAD_NOW -> { cache = today(app, now); cachedAt = now; cachedDay = day }
            UsageCachePlan.Step.NEW_DAY -> { cache = emptyMap(); cachedDay = day; refreshAsync() }
            UsageCachePlan.Step.REFRESH -> refreshAsync()
            UsageCachePlan.Step.FRESH -> {}
        }
        return cache
    }

    private fun refreshAsync() {
        if (!refreshing.compareAndSet(false, true)) return
        worker.execute {
            try {
                val t = System.currentTimeMillis()
                cache = today(app, t); cachedAt = t; cachedDay = dayStart(t)
            } finally {
                refreshing.set(false)
            }
        }
    }

    @Volatile private var neverCache: Set<String>? = null

    /**
     * Apps that are never limited or blocked, so Away can never lock you out of calling, texting,
     * maps or Settings (where Away itself is switched off). Found by what the phone uses for each job.
     */
    fun neverBlock(ctx: Context): Set<String> {
        neverCache?.let { return it }
        val pm = ctx.packageManager
        fun handlers(i: Intent) = pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName }
        val found = HashSet<String>()
        found += handlers(Intent(Intent.ACTION_DIAL))
        found += handlers(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")))
        found += handlers(Intent(android.provider.Settings.ACTION_SETTINGS))
        found += handlers(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0")))
        found += listOf(
            "com.android.settings", "com.android.phone", "com.android.contacts", "com.android.emergency",
            "com.google.android.dialer", "com.google.android.apps.messaging", "com.google.android.apps.maps",
            "com.samsung.android.dialer", "com.samsung.android.messaging", "com.samsung.android.app.contacts",
            "com.android.vending", ctx.packageName,
        )
        return found.also { neverCache = it }
    }

    fun isNeverBlock(pkg: String): Boolean = ::app.isInitialized && pkg in neverBlock(app)

    /** True when [pkg] has a daily limit and today's use has reached it. */
    fun overLimit(pkg: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!Prefs.isOn(Feature.DAILY_LIMITS) || isNeverBlock(pkg)) return false
        val limit = Prefs.limits[pkg] ?: return false
        return (todayCached(now)[pkg] ?: 0L) >= limit * 60_000L
    }
}

/** Decides how the today-usage cache is refreshed; pure so it can be unit tested. */
object UsageCachePlan {
    enum class Step { FRESH, LOAD_NOW, NEW_DAY, REFRESH }

    fun plan(now: Long, cachedAt: Long, cachedDay: Long, today: Long, ttl: Long): Step = when {
        cachedAt == 0L -> Step.LOAD_NOW
        cachedDay != today -> Step.NEW_DAY
        now - cachedAt > ttl -> Step.REFRESH
        else -> Step.FRESH
    }
}

/** The pure arithmetic behind the Usage tab, kept free of Android types so it can be unit tested. */
object UsageMath {
    enum class Kind { RESUME, PAUSE }

    data class Ev(val pkg: String, val cls: String, val kind: Kind, val time: Long)

    /**
     * Foreground milliseconds per package from a time-ordered list of activity events, ending at [to].
     * An app is in use while any of its activities is resumed. Activities are tracked per class: during a
     * screen change the old activity's pause can arrive after the new one's resume, and a plain per-app flag
     * would then lose the whole stretch (this once dropped a 40 minute video).
     */
    fun total(events: List<Ev>, skip: Set<String>, to: Long): Map<String, Long> {
        val totals = HashMap<String, Long>()
        val classes = HashMap<String, MutableSet<String>>()
        val since = HashMap<String, Long>()
        fun close(pkg: String, at: Long) {
            classes.remove(pkg)
            val s0 = since.remove(pkg) ?: return
            if (at > s0) totals[pkg] = (totals[pkg] ?: 0L) + (at - s0)
        }
        for (e in events) {
            if (e.pkg in skip) continue
            when (e.kind) {
                Kind.RESUME -> {
                    // Another app coming forward ends any app whose pause event was never delivered.
                    since.keys.filter { it != e.pkg }.forEach { close(it, e.time) }
                    classes.getOrPut(e.pkg) { HashSet() }.add(e.cls)
                    since.putIfAbsent(e.pkg, e.time)
                }
                Kind.PAUSE -> {
                    val set = classes[e.pkg] ?: continue
                    set.remove(e.cls)
                    if (set.isEmpty()) close(e.pkg, e.time)
                }
            }
        }
        // Still in the foreground right now.
        since.keys.toList().forEach { close(it, to) }
        return totals
    }

    /** Opens today including the one happening now, and the time away before it (null for the first). */
    data class Visits(val opens: Int, val awayMs: Long?)

    /** Coming back within [same] without another app in between is the same visit, such as a screen change. */
    fun visits(events: List<Ev>, pkg: String, now: Long, same: Long = 30_000L): Visits {
        var opens = 0
        var away: Long? = null
        var left: Long? = null
        var other = true
        for (e in events) {
            if (e.pkg != pkg) { if (e.kind == Kind.RESUME) other = true; continue }
            if (e.kind == Kind.PAUSE) { left = e.time; continue }
            val gap = left?.let { e.time - it }
            if (other || (gap ?: 0L) > same) { opens++; away = gap }
            other = false
            left = null
        }
        // Not in front, so the shield is up before the app has started.
        return if (opens == 0) Visits(1, null) else if (left != null) Visits(opens + 1, now - left) else Visits(opens, away)
    }
}

/** Which apps to offer adding to the distracting list: the ones used a lot today that are not already on it. */
object Suggestions {
    fun pick(
        today: Map<String, Long>,
        labels: Set<String>,
        blocked: Set<String>,
        neverBlock: Set<String>,
        dismissed: Set<String>,
        minMs: Long = 15 * 60_000L,
        max: Int = 2,
    ): List<Pair<String, Long>> =
        today.entries
            .filter { it.key in labels && it.key !in blocked && it.key !in neverBlock && it.key !in dismissed && it.value >= minMs }
            .sortedByDescending { it.value }
            .take(max)
            .map { it.key to it.value }
}
