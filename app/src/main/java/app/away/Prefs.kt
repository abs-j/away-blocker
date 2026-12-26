package app.away

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prefs {
    private lateinit var sp: SharedPreferences
    private lateinit var appCtx: Context
    private val secure: SharedPreferences by lazy { createSecure() }

    var lastError: String
        get() = sp.getString("lastError", "") ?: ""
        set(v) = sp.edit().putString("lastError", v).apply()

    private fun createSecure(): SharedPreferences {
        fun make(): SharedPreferences {
            val key = MasterKey.Builder(appCtx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                appCtx, "away_secure", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
        return try { make() } catch (e: Exception) {
            appCtx.deleteSharedPreferences("away_secure")
            runCatching {
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
            make()
        }
    }

    val DEFAULT_BLOCKED = setOf(
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.twitter.android",
        "com.google.android.youtube",
        "com.reddit.frontpage",
        "com.snapchat.android",
        "com.facebook.katana",
        "com.instagram.barcelona",
        "app.revanced.android.youtube",
    )

    @Synchronized
    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        val app = ctx.applicationContext
        sp = app.getSharedPreferences("away", Context.MODE_PRIVATE)
        appCtx = app
        migrateToFocus()
        migrateFocusChoices()
        migrateUnlockPause()
        if (!sp.getBoolean("shieldMigrated", false) && onboardedKnown) addDefaultDelays()
        Stats.init(app)
        UsageTracker.init(app)
    }

    /**
     * One-time move from separate Blocking and Hold settings to a single Focus mode. Focus reuses the
     * old blocking keys (enabled, schedule); the old hold settings decide the two Focus checkboxes.
     */
    private fun migrateToFocus() {
        if (sp.getBoolean("focusMigrated", false)) return
        val oldBlock = enabled
        val oldHold = holdEnabled
        val on = oldBlock || oldHold
        val e = sp.edit()
            .putBoolean("enabled", on)
            .putBoolean("focusBlocksApps", oldBlock || !on)
            .putBoolean("focusHoldsNotifs", oldHold || !on)
        if (!oldBlock && oldHold) {
            // Only the hold was on, so its schedule becomes the Focus schedule.
            e.putBoolean("scheduleEnabled", holdScheduleEnabled)
                .putInt("startMin", holdStartMin).putInt("endMin", holdEndMin)
        }
        e.putBoolean("focusMigrated", true).apply()
    }

    /**
     * Turning Focus off used to clear both of its choices. They are now remembered, so a pair cleared that
     * way goes back to on, which is what switching Focus on would have done.
     */
    private fun migrateFocusChoices() {
        if (sp.getBoolean("choicesMigrated", false)) return
        val e = sp.edit().putBoolean("choicesMigrated", true)
        if (!isOn(Feature.BLOCK_APPS) && !isOn(Feature.HOLD_ALERTS)) {
            // Focus with nothing picked did nothing, so it must not start now.
            e.putBoolean("enabled", false).putBoolean(Feature.BLOCK_APPS.key, true).putBoolean(Feature.HOLD_ALERTS.key, true)
        }
        e.apply()
    }

    /**
     * The unlock pause used to be one number where 0 meant off and 3 meant "after an hour away". It is now a
     * switch plus a choice of when, and the time-away option is gone, so 3 becomes every unlock.
     */
    private fun migrateUnlockPause() {
        if (sp.contains(Feature.UNLOCK_PAUSE.key)) return
        val old = sp.getInt("unlockPause", 1)
        sp.edit().putBoolean(Feature.UNLOCK_PAUSE.key, old != 0).putBoolean("pauseFocusOnly", old == 2).apply()
    }

    /**
     * Away became the one place for launch delays when ScreenBreak's shield moved in. If none were set, every
     * installed distracting app gets the default. Runs once: on update, or when first-run setup ends.
     */
    fun addDefaultDelays() {
        if (sp.getBoolean("shieldMigrated", false)) return
        if (delays.isEmpty()) {
            delays = blocked.filter { appCtx.packageManager.getLaunchIntentForPackage(it) != null }.associateWith { DelayRules.DEFAULT_SECS }
        }
        sp.edit().putBoolean("shieldMigrated", true).apply()
    }

    // Timed windows: how long one open lasts, how many a day, and which are running.
    var windowMins: Int
        get() = sp.getInt("windowMins", 10)
        set(v) = sp.edit().putInt("windowMins", v).apply()

    /** Windows per app each day. 0 means no limit. */
    var windowCap: Int
        get() = sp.getInt("windowCap", 5)
        set(v) = sp.edit().putInt("windowCap", v).apply()

    fun windowUntil(pkg: String): Long = getMap("windowUntil")[pkg]?.toLongOrNull() ?: 0L

    fun windowsUsed(pkg: String): Int =
        if (sp.getString("windowsDay", "") == today()) getMap("windowsUsed")[pkg]?.toIntOrNull() ?: 0 else 0

    @Synchronized
    fun openWindow(pkg: String, until: Long) {
        val used = if (sp.getString("windowsDay", "") == today()) getMap("windowsUsed") else emptyMap()
        putMap("windowsUsed", used + (pkg to "${(used[pkg]?.toIntOrNull() ?: 0) + 1}"))
        putMap("windowUntil", getMap("windowUntil") + (pkg to "$until"))
        sp.edit().putString("windowsDay", today()).apply()
    }

    var score: Score
        get() = Score(sp.getInt("xp", 0), sp.getInt("stopStreak", 0))
        set(v) = sp.edit().putInt("xp", v.xp).putInt("stopStreak", v.streak).apply()

    /** Lockout hours, in minutes after midnight. */
    var lockFrom: Int
        get() = sp.getInt("lockFrom", 22 * 60)
        set(v) = sp.edit().putInt("lockFrom", v).apply()

    var lockTo: Int
        get() = sp.getInt("lockTo", 7 * 60)
        set(v) = sp.edit().putInt("lockTo", v).apply()

    // Breaks
    fun breakValue(s: BreakSetting): Int = sp.getInt(s.key, s.default).coerceIn(s.range)
    fun setBreakValue(s: BreakSetting, v: Int) = sp.edit().putInt(s.key, v.coerceIn(s.range)).apply()
    fun breakOn(o: BreakOption): Boolean = bool(o.key, o.default)
    fun setBreakOn(o: BreakOption, v: Boolean) = putBool(o.key, v)
    var chimeVolume: Int
        get() = sp.getInt("chimeVolume", 50)
        set(v) = sp.edit().putInt("chimeVolume", v).apply()

    /** Breaks finished in a row. */
    var breakRun: Int
        get() = sp.getInt("breakRun", 0)
        set(v) = sp.edit().putInt("breakRun", v).apply()

    /** Comments may use the AI triage key while signed out of ChatGPT. Off until it is chosen. */
    var commentsWithKey: Boolean
        get() = bool("commentsWithKey", false)
        set(v) = putBool("commentsWithKey", v)

    /** Whether a feature is switched on. See [Feature] for the full list. */
    fun isOn(f: Feature): Boolean = bool(f.key, f.default)
    fun setOn(f: Feature, v: Boolean) = putBool(f.key, v)

    /** Show the unlock pause only while Focus is running, instead of on every unlock. */
    var pauseFocusOnly: Boolean
        get() = bool("pauseFocusOnly", false)
        set(v) = putBool("pauseFocusOnly", v)

    /** How the comments under screen time talk to you. */
    var tone: Tone
        get() = Tone.entries.getOrElse(sp.getInt("tone", 0)) { Tone.MIX }
        set(v) = sp.edit().putInt("tone", v.ordinal).apply()

    private fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun putBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    /** True once first-run setup has been finished. */
    var onboarded: Boolean
        get() = bool("onboarded", false)
        set(v) { putBool("onboarded", v); if (v) addDefaultDelays() }

    /** False until onboarding has been completed or reset at least once (distinguishes upgrades). */
    val onboardedKnown: Boolean get() = sp.contains("onboarded")

    /** Focus mode on/off. Stored under the original blocking key. */
    var enabled: Boolean
        get() = bool("enabled", false)
        set(v) = putBool("enabled", v)

    var scheduleEnabled: Boolean
        get() = bool("scheduleEnabled", false)
        set(v) = putBool("scheduleEnabled", v)

    /** Minutes after midnight. */
    var startMin: Int
        get() = sp.getInt("startMin", 9 * 60)
        set(v) = sp.edit().putInt("startMin", v).apply()

    var endMin: Int
        get() = sp.getInt("endMin", 17 * 60)
        set(v) = sp.edit().putInt("endMin", v).apply()

    // Legacy separate hold settings, read only by migrateToFocus().
    private var holdEnabled: Boolean
        get() = if (sp.contains("holdEnabled")) bool("holdEnabled", false) else enabled
        set(v) = putBool("holdEnabled", v)

    private var holdScheduleEnabled: Boolean
        get() = if (sp.contains("holdScheduleEnabled")) bool("holdScheduleEnabled", false) else scheduleEnabled
        set(v) = putBool("holdScheduleEnabled", v)

    private var holdStartMin: Int
        get() = if (sp.contains("holdStartMin")) sp.getInt("holdStartMin", 0) else startMin
        set(v) = sp.edit().putInt("holdStartMin", v).apply()

    private var holdEndMin: Int
        get() = if (sp.contains("holdEndMin")) sp.getInt("holdEndMin", 0) else endMin
        set(v) = sp.edit().putInt("holdEndMin", v).apply()

    var unlockUntil: Long
        get() = sp.getLong("unlockUntil", 0L)
        set(v) = sp.edit().putLong("unlockUntil", v).apply()

    /** Apps the user said no to when Away suggested adding them to the distracting list. */
    var suggestDismissed: Set<String>
        get() = getList("suggestDismissed").toSet()
        set(v) = putList("suggestDismissed", v)

    /** Package to daily limit in minutes. Reaching it blocks the app until midnight. */
    var limits: Map<String, Int>
        get() = getMap("limits").mapValues { it.value.toIntOrNull() ?: 0 }.filterValues { it > 0 }
        set(v) = putMap("limits", v.mapValues { it.value.toString() })

    /** Sets one app's daily limit, or removes it with null. Setting one turns Daily limits on. */
    fun setLimit(pkg: String, minutes: Int?) {
        limits = if (minutes == null) limits - pkg else limits + (pkg to minutes)
        if (minutes != null) setOn(Feature.DAILY_LIMITS, true)
    }

    /**
     * Key to the time (ms) until which matching notifications are not held. A key is a package
     * alone (the whole app) or a package plus conversation title (one chat). [PASS_ALWAYS] means no end.
     */
    private fun passMap(): Map<String, Long> =
        getMap("passRules").mapValues { it.value.toLongOrNull() ?: 0L }

    const val PASS_ALWAYS = Long.MAX_VALUE

    /** Rule key for one conversation in an app; a blank title means the whole app. */
    fun passKey(pkg: String, title: String? = null): String = PassRules.key(pkg, title)

    /** Active rules, keyed as [passKey] builds them, with when each ends. */
    fun passRules(now: Long = System.currentTimeMillis()): Map<String, Long> =
        passMap().filterValues { it > now }

    /** True if the app as a whole, or this conversation, is currently let through. */
    fun isPassing(pkg: String, title: String? = null, now: Long = System.currentTimeMillis()): Boolean {
        return PassRules.isPassing(passMap(), pkg, title, now)
    }

    @Synchronized
    fun setPass(key: String, until: Long) {
        putMap("passRules", (passRules() + (key to until)).mapValues { it.value.toString() })
        digestVersion.intValue++
    }

    @Synchronized
    fun clearPass(key: String) {
        putMap("passRules", (passRules() - key).mapValues { it.value.toString() })
        digestVersion.intValue++
    }

    var blocked: Set<String>
        get() = HashSet(sp.getStringSet("blocked", DEFAULT_BLOCKED) ?: DEFAULT_BLOCKED)
        set(v) = sp.edit().putStringSet("blocked", HashSet(v)).apply()

    var apiKey: String
        get() = secure.getString("apiKey", "") ?: ""
        set(v) = secure.edit().putString("apiKey", v.trim()).apply()

    /** The ChatGPT sign-in as JSON, encrypted. Read and written only by [ChatGpt]. */
    var chatGpt: String
        get() = secure.getString("chatgpt", "") ?: ""
        set(v) = secure.edit().putString("chatgpt", v).apply()

    /** The signed-in ChatGPT account, or blank when signed out. */
    var chatEmail: String
        get() = sp.getString("chatEmail", "") ?: ""
        set(v) = sp.edit().putString("chatEmail", v).apply()

    var chatModels: String
        get() = sp.getString("chatModels", "[]") ?: "[]"
        set(v) = sp.edit().putString("chatModels", v).apply()

    var chatModel: String?
        get() = sp.getString("chatModel", null)
        set(v) = sp.edit().putString("chatModel", v).apply()

    /** What the comments call you. Null until it is typed or comes from the ChatGPT account. */
    var myName: String?
        get() = sp.getString("myName", null)
        set(v) = sp.edit().putString("myName", v).apply()

    var goals: String
        get() = sp.getString("goals", null) ?: Roast.GOALS
        set(v) = sp.edit().putString("goals", v).apply()

    // The current ChatGPT comment and what keeps the next one different.
    val aiComment: String get() = sp.getString("aiComment", "") ?: ""
    val aiCommentTone: String get() = sp.getString("aiCommentTone", "") ?: ""
    val aiCommentAt: Long get() = sp.getLong("aiCommentAt", 0L)
    fun setAiComment(text: String, tone: Tone, at: Long) =
        sp.edit().putString("aiComment", text).putString("aiCommentTone", tone.name).putLong("aiCommentAt", at).apply()

    var aiRecent: List<String>
        get() = getList("aiRecent")
        set(v) = putList("aiRecent", v)

    var aiAngles: List<Int>
        get() = getList("aiAngles").mapNotNull { it.toIntOrNull() }
        set(v) = putList("aiAngles", v.map { it.toString() })

    /** Why the last ChatGPT line failed, or blank if it worked. */
    var aiProblem: String
        get() = sp.getString("aiProblem", "") ?: ""
        set(v) = sp.edit().putString("aiProblem", v).apply()

    fun roastsToday(): Int = if (sp.getString("aiCallsDay", "") == today()) sp.getInt("aiCalls", 0) else 0

    @Synchronized
    fun countRoast() {
        val n = roastsToday() + 1
        sp.edit().putString("aiCallsDay", today()).putInt("aiCalls", n).apply()
    }

    /** Optional model override. Blank means the provider default. */
    var model: String
        get() = sp.getString("model", "") ?: ""
        set(v) = sp.edit().putString("model", v.trim()).apply()

    /** OpenRouter keys start with sk-or-; anything else is treated as an Anthropic key. */
    val isOpenRouter: Boolean get() = apiKey.startsWith("sk-or-")

    /** Comma separated names. */
    var vips: String
        get() = sp.getString("vips", "") ?: ""
        set(v) = sp.edit().putString("vips", v).apply()

    /** Comma separated package names never sent to the AI. */
    var privateApps: String
        get() = sp.getString("privateApps", "") ?: ""
        set(v) = sp.edit().putString("privateApps", v).apply()

    fun vipList(): List<String> = vips.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    fun privateSet(): Set<String> = privateApps.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    const val DAILY_CAP = 200

    fun callsToday(): Int = if (sp.getString("callsDay", "") == today()) sp.getInt("calls", 0) else 0

    fun incCalls() {
        val n = callsToday() + 1
        sp.edit().putString("callsDay", today()).putInt("calls", n).apply()
    }

    // Launcher
    private fun getList(k: String): List<String> {
        return runCatching {
            val a = JSONArray(sp.getString(k, "[]"))
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    private fun putList(k: String, v: Collection<String>) =
        sp.edit().putString(k, JSONArray(v.toList()).toString()).apply()

    private fun getMap(k: String): Map<String, String> {
        return runCatching {
            val o = JSONObject(sp.getString(k, "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
    }

    private fun putMap(k: String, v: Map<String, String>) =
        sp.edit().putString(k, JSONObject(v).toString()).apply()

    /** Ordered package names shown as text on the launcher home. */
    var pinned: List<String>
        get() = getList("pinned")
        set(v) = putList("pinned", v)

    /** Packages hidden from the launcher drawer. */
    var hidden: Set<String>
        get() = getList("hidden").toSet()
        set(v) = putList("hidden", v)

    var renames: Map<String, String>
        get() = getMap("renames")
        set(v) = putMap("renames", v)

    /** Package to seconds of pause before launching. */
    var delays: Map<String, Int>
        get() = getMap("delays").mapValues { it.value.toIntOrNull() ?: 0 }
        private set(v) = putMap("delays", v.mapValues { it.value.toString() })

    /** Sets one app's launch delay; 0 removes it. Setting one turns Launch delay on. */
    fun setDelay(pkg: String, secs: Int) {
        delays = if (secs <= 0) delays - pkg else delays + (pkg to secs)
        if (secs > 0) setOn(Feature.LAUNCH_DELAY, true)
    }

    /** The delay that applies right now: 0 when there is none or Launch delay is off. */
    fun delayFor(pkg: String): Int = if (isOn(Feature.LAUNCH_DELAY)) delays[pkg] ?: 0 else 0

    /** Package launched by swiping left / right on home. Blank means camera / phone. */
    var swipeLeftApp: String
        get() = sp.getString("swipeLeftApp", "") ?: ""
        set(v) = sp.edit().putString("swipeLeftApp", v).apply()

    var swipeRightApp: String
        get() = sp.getString("swipeRightApp", "") ?: ""
        set(v) = sp.edit().putString("swipeRightApp", v).apply()

    // Digest storage
    val digestVersion = mutableIntStateOf(0)

    /** Digest entries older than this are dropped, so the list stays about today. */
    private const val DIGEST_KEEP_MS = 24 * 60 * 60_000L

    @Synchronized
    fun digest(): List<DigestItem> {
        val arr = runCatching { JSONArray(sp.getString("digest", "[]")) }.getOrNull() ?: return emptyList()
        val cutoff = System.currentTimeMillis() - DIGEST_KEEP_MS
        return (0 until arr.length())
            .mapNotNull { runCatching { DigestItem.from(arr.getJSONObject(it)) }.getOrNull() }
            .filter { it.time >= cutoff }
    }

    private fun saveDigest(list: List<DigestItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("digest", arr.toString()).apply()
        digestVersion.intValue++
    }

    @Synchronized
    fun addDigest(item: DigestItem) = saveDigest((listOf(item) + digest()).take(200))

    @Synchronized
    fun removeDigest(item: DigestItem) {
        val list = digest().toMutableList()
        if (list.remove(item)) saveDigest(list)
    }

    /** Held notifications saved as JSON, so a restart does not lose them. Written by TriageListener. */
    var heldStore: String
        get() = sp.getString("heldStore", "[]") ?: "[]"
        set(v) = sp.edit().putString("heldStore", v).apply()

    @Synchronized
    fun clearDigest() {
        sp.edit().putString("digest", "[]").apply()
        digestVersion.intValue++
    }
}

data class DigestItem(
    val app: String,
    val title: String,
    val text: String,
    val time: Long,
    val urgent: Boolean,
    val reason: String,
    /** Source app package, for opening it from the digest. Blank on entries saved before it existed. */
    val pkg: String = "",
) {
    fun toJson() = JSONObject()
        .put("app", app).put("title", title).put("text", text)
        .put("time", time).put("urgent", urgent).put("reason", reason).put("pkg", pkg)

    companion object {
        fun from(o: JSONObject) = DigestItem(
            o.optString("app"), o.optString("title"), o.optString("text"),
            o.optLong("time"), o.optBoolean("urgent"), o.optString("reason"), o.optString("pkg"),
        )
    }
}

/** Pure rules for letting an app or one chat through Focus. */
object PassRules {
    /** Rule key for one conversation in an app; a blank title means the whole app. */
    fun key(pkg: String, title: String? = null): String =
        if (title.isNullOrBlank()) pkg else pkg + "|" + title.trim().lowercase()

    /** True if the whole app, or this chat, has a rule that has not yet ended. */
    fun isPassing(rules: Map<String, Long>, pkg: String, title: String?, now: Long): Boolean =
        (rules[pkg] ?: 0L) > now || (rules[key(pkg, title)] ?: 0L) > now
}

object Blocking {
    /** True when Focus is on and inside its schedule (if any). */
    fun isFocusOn(now: Long = System.currentTimeMillis()): Boolean {
        if (!Prefs.enabled) return false
        return !Prefs.scheduleEnabled || inWindow(minute(now), Prefs.startMin, Prefs.endMin)
    }

    private fun minute(now: Long): Int = java.util.Calendar.getInstance().apply { timeInMillis = now }
        .let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }

    /** Inside lockout hours. Separate from Focus: it needs no switch, and the unlock does not pause it. */
    fun isLockedOut(now: Long = System.currentTimeMillis()): Boolean =
        Prefs.isOn(Feature.LOCKOUT) && inWindow(minute(now), Prefs.lockFrom, Prefs.lockTo)

    /** Whether [minute] (of the day) falls in the schedule from [start] up to but not including [end]; end may wrap past midnight. */
    fun inWindow(minute: Int, start: Int, end: Int): Boolean =
        if (start <= end) minute in start until end else (minute >= start || minute < end)

    /** Focus is on and set to hide distracting apps. The unlock pause is checked separately. */
    fun isActive(now: Long = System.currentTimeMillis()) = isFocusOn(now) && Prefs.isOn(Feature.BLOCK_APPS)

    /** Focus is on and set to hold notifications. Not affected by the unlock pause. */
    fun isHoldActive(now: Long = System.currentTimeMillis()) = isFocusOn(now) && Prefs.isOn(Feature.HOLD_ALERTS)

    fun isPaused(now: Long = System.currentTimeMillis()) = now < Prefs.unlockUntil

    fun shouldBlock(pkg: String?, now: Long = System.currentTimeMillis()): Boolean =
        pkg != null && !UsageTracker.isNeverBlock(pkg) &&
            ((pkg in Prefs.blocked && (isLockedOut(now) || (isActive(now) && !isPaused(now)))) || UsageTracker.overLimit(pkg, now))

    /** Why [pkg] is shut, for the blocked screen. */
    fun reason(pkg: String, now: Long = System.currentTimeMillis()): String = when {
        pkg in Prefs.blocked && isLockedOut(now) -> "Locked until ${fmtTime(Prefs.lockTo)}."
        UsageTracker.overLimit(pkg, now) -> "That's today's limit. It opens again at midnight."
        Prefs.scheduleEnabled -> "Focus is on until ${fmtTime(Prefs.endMin)}."
        else -> "Focus is on."
    }

    fun formatDuration(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms / 60_000) % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }
}
