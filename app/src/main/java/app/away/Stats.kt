package app.away

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Daily counters for the weekly stats card, stored per calendar day for the last three weeks.
 * Written by BlockerService as things happen; nothing leaves the phone.
 */
object Stats {
    private lateinit var sp: SharedPreferences

    /** Bumped on every write so the stats card refreshes. */
    val version = mutableIntStateOf(0)

    data class Day(
        val start: Long,
        /** Times a distracting app was opened and not blocked. */
        val opens: Int,
        /** Times Away blocked a distracting app. */
        val blocked: Int,
        /** Times the phone was unlocked. */
        val pickups: Int,
    )

    fun init(ctx: Context) {
        if (!::sp.isInitialized) sp = ctx.getSharedPreferences("away_stats", Context.MODE_PRIVATE)
    }

    private fun key(t: Long) = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))

    private fun all(): JSONObject = runCatching { JSONObject(sp.getString("days", "{}")) }.getOrDefault(JSONObject())

    @Synchronized
    private fun update(now: Long, change: (JSONObject) -> Unit) {
        val days = all()
        val k = key(now)
        val d = days.optJSONObject(k) ?: JSONObject()
        change(d)
        days.put(k, d)
        // Keep three weeks; yyyyMMdd keys sort as dates.
        val oldest = key(now - 21L * 24 * 60 * 60_000)
        days.keys().asSequence().toList().filter { it < oldest }.forEach { days.remove(it) }
        sp.edit().putString("days", days.toString()).apply()
        version.intValue++
    }

    /** A distracting app was opened and not blocked. */
    fun recordOpen(now: Long) = update(now) { d -> d.put("opens", d.optInt("opens") + 1) }

    fun recordBlocked(now: Long) = update(now) { d -> d.put("blocked", d.optInt("blocked") + 1) }

    fun recordPickup(now: Long) = update(now) { d -> d.put("pickups", d.optInt("pickups") + 1) }

    /** The last [n] calendar days, oldest first, today last. Days with no data are zero. */
    fun lastDays(n: Int, now: Long = System.currentTimeMillis()): List<Day> {
        val days = all()
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -(n - 1))
        }
        return (0 until n).map {
            val start = cal.timeInMillis
            val d = days.optJSONObject(key(start)) ?: JSONObject()
            cal.add(Calendar.DAY_OF_YEAR, 1)
            Day(start, d.optInt("opens"), d.optInt("blocked"), d.optInt("pickups"))
        }
    }
}
