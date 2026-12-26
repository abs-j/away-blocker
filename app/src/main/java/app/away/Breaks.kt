package app.away

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Every number a break uses. The defaults and ranges are the ones ScreenBreak had. */
enum class BreakSetting(val key: String, val title: String, val unit: String, val default: Int, val range: IntRange) {
    SESSION("breakSession", "Time between breaks", "min", 20, 1..240),
    LEAD("breakLead", "Countdown before a break", "sec", 5, 1..5),
    EYES("breakEyes", "Rest your eyes", "sec", 30, 5..1800),
    MIND("breakMind", "Take a breath", "sec", 60, 5..1800),
    MOVE("breakMove", "Move and hydrate", "sec", 120, 5..1800),
    SNOOZE("breakSnooze", "Snooze", "min", 5, 1..60),
    EXTRA("breakExtra", "Extra break after a snooze", "%", 50, 0..200),
    HOLD("breakHold", "Hold to skip", "sec", 3, 1..15),
    IDLE("breakIdle", "Pause when idle for", "sec", 120, 10..1800),
}

enum class BreakOption(val key: String, val title: String, val summary: String, val default: Boolean) {
    VIDEO("breakVideo", "Count video", "Watching without touching still counts as screen time", true),
    RESET("breakReset", "Start over after time away", "Five minutes off the phone restarts the wait", true),
    WAIT("breakWait", "Wait for a pause in tapping", "Holds a due break for up to 90 seconds", false),
    FULL("breakFull", "Not in full screen", "Waits while an app is full screen or presenting", false),
    CHIME("breakChime", "Soft chime", "When a break starts and ends", false),
    SHARE("breakShare", "Share with Life Journal", "Break counts for the last 30 days, on this phone only", false),
}

/** The three breaks, taken in turn. */
enum class BreakKind(val title: String, val length: BreakSetting, private val tips: List<String>, private val other: String) {
    EYES("Rest your eyes", BreakSetting.EYES, listOf("Look toward a distant tree.", "Let your gaze drift past the screen.", "Look at the far side of the room."), "Blink slowly, then look far away."),
    MIND("Take a breath", BreakSetting.MIND, listOf("Start gently with a slow breath.", "Unclench your jaw as you exhale.", "Let the day go with each exhale."), "Drop your shoulders as you breathe."),
    MOVE("Move and hydrate", BreakSetting.MOVE, listOf("Reach up gently and sip some water.", "Take a few steps and refill your glass.", "Roll your shoulders and sip water."), "Stand tall, stretch and take a sip.");

    /** Alternates between a tip for the time of day and a general one. */
    fun tip(hour: Int, count: Int) = if (count % 2 == 0) tips[if (hour < 12) 0 else if (hour < 18) 1 else 2] else other
}

/** The clock behind breaks. Counts only time the phone is really in use. Pure, so it can be unit tested. */
class BreakCycle(private val onBreak: (done: Boolean) -> Unit = {}) {
    var session = 1200; private set
    var snooze = 300; private set
    private var extra = 50
    private var lengths = listOf(30, 60, 120)
    var left = 1200.0; private set
    var duration = 0.0; private set
    var index = 0; private set
    var misses = 0; private set
    var resting = false; private set
    var snoozed = false; private set
    /** How long a due break has waited for a gap in tapping. */
    var grace = 0.0; private set

    val kind get() = BreakKind.entries[index]

    /** New settings apply straight away, keeping time already worked. A running break keeps its length. */
    fun configure(sessionMin: Int, lengths: List<Int>, snoozeMin: Int, extra: Int) {
        val updated = sessionMin * 60
        if (!resting && !snoozed && updated != session) { grace = 0.0; left = max(0.0, left + updated - session) }
        session = updated; this.lengths = lengths; snooze = snoozeMin * 60; this.extra = extra
    }

    fun warning(lead: Int) = !resting && left > 0 && left <= lead

    fun advance(seconds: Double, active: Boolean, busy: Boolean, typing: Boolean = false) {
        if (busy || (!active && !resting)) return
        left = max(0.0, left - seconds)
        if (left > 0) return
        if (resting) finish(true)
        else if (typing && grace < 90) grace += seconds
        else start()
    }

    fun start() {
        if (resting) return
        grace = 0.0; resting = true
        duration = lengths[index] * if (snoozed) 1 + extra / 100.0 else 1.0
        left = duration
    }

    /** Once per break. */
    fun postpone() {
        if (snoozed) return
        snoozed = true; resting = false; grace = 0.0; left = snooze.toDouble()
    }

    fun finish(done: Boolean) {
        if (!resting) return
        onBreak(done)
        misses = if (done) 0 else misses + 1
        index = (index + 1) % BreakKind.entries.size
        restart()
    }

    /** Back to a full wait. The next break stays the same. */
    fun restart() { left = session.toDouble(); grace = 0.0; duration = 0.0; resting = false; snoozed = false }

    fun away(seconds: Double) { if (seconds >= 300 && !resting && !snoozed) { left = session.toDouble(); grace = 0.0 } }

    /** Each skip in a row adds a second to the hold, up to three. */
    fun holdSecs(base: Int) = min(15, base + min(3, misses))

    /** A short copy for trying it out. */
    fun preview(lead: Int) = BreakCycle().also { it.index = index; it.left = lead.toDouble(); it.snooze = snooze; it.lengths = listOf(5, 5, 5) }
}

/** Runs [BreakCycle] inside the accessibility service and puts breaks on screen. Main thread only. */
class BreakTimer(
    private val svc: AccessibilityService,
    private val wm: WindowManager,
    /** Another full-screen pause is up, so breaks wait. */
    private val covered: () -> Boolean,
) {
    private val h = Handler(Looper.getMainLooper())
    private val c = BreakCycle { Stats.recordBreak(System.currentTimeMillis(), it) }
    private var demo: BreakCycle? = null
    private var demoUntil = 0L
    private var on = false
    private var last = 0L
    private var touched = 0L
    private var offAt = 0L
    private var pausedUntil = 0L
    private var asleep = true
    private var blocked = false
    private var busy = false
    private var idle = false
    private var video = false
    private var full = false
    private var sensedAt = 0L
    private val cameras = HashSet<String>()
    private var view: ShieldView? = null
    private var viewFor: Pair<BreakCycle, Boolean>? = null
    private val audio = svc.getSystemService(AudioManager::class.java)
    private val power = svc.getSystemService(PowerManager::class.java)
    private val keyguard = svc.getSystemService(KeyguardManager::class.java)

    /** A break or its countdown is on screen, so the shield waits. */
    val covering get() = view != null
    val paused get() = SystemClock.elapsedRealtime() < pausedUntil

    private fun v(s: BreakSetting) = Prefs.breakValue(s)
    private val lead get() = v(BreakSetting.LEAD)

    private val camera = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) { cameras -= id }
        override fun onCameraUnavailable(id: String) { cameras += id }
    }

    /** One invisible pixel that is told when the screen is touched, never where or what. */
    @SuppressLint("ClickableViewAccessibility")
    private val sensor = View(svc).apply {
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) touched = SystemClock.elapsedRealtime(); false }
    }

    fun setOn(v: Boolean) {
        if (v == on) return
        on = v
        if (v) begin() else end()
    }

    private fun begin() {
        c.restart()
        last = SystemClock.elapsedRealtime(); touched = last
        val p = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { wm.addView(sensor, p) }
        svc.getSystemService(CameraManager::class.java).registerAvailabilityCallback(camera, h)
        h.removeCallbacks(loop)
        loop.run()
    }

    private fun end() {
        h.removeCallbacks(loop)
        demo = null
        pausedUntil = 0
        svc.getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(camera)
        cameras.clear()
        runCatching { wm.removeViewImmediate(sensor) }
        hide()
    }

    fun close() { setOn(false); h.removeCallbacksAndMessages(null) }

    private val loop = object : Runnable {
        override fun run() {
            step()
            val near = covering || demo != null || (!asleep && !blocked && !idle && c.left <= lead + 3)
            h.postDelayed(this, if (asleep) 2000 else if (near) 250 else 1000)
        }
    }

    private fun step() {
        val now = SystemClock.elapsedRealtime()
        c.configure(v(BreakSetting.SESSION), BreakKind.entries.map { v(it.length) }, v(BreakSetting.SNOOZE), v(BreakSetting.EXTRA))
        val reset = Prefs.breakOn(BreakOption.RESET)
        val off = !power.isInteractive || keyguard.isKeyguardLocked
        if (off && !asleep) offAt = now
        if (!off && asleep) {
            if (offAt > 0 && now >= pausedUntil && reset) c.away((now - offAt) / 1000.0)
            touched = now
        }
        asleep = off
        if (!off && now - sensedAt >= 1000) { sense(); sensedAt = now }
        busy = audio.mode != AudioManager.MODE_NORMAL || cameras.isNotEmpty() || full ||
            runCatching { audio.activeRecordingConfigurations.isNotEmpty() }.getOrDefault(false)
        blocked = busy || now < pausedUntil || covered()
        if (!off && (video || blocked || c.resting)) touched = now
        val idleMs = v(BreakSetting.IDLE) * 1000L
        if (!off && now - touched >= idleMs && reset) c.away((now - touched) / 1000.0)
        val was = c.resting
        // A longer gap means the process was frozen, which is not time in use.
        if (now - last < 4000) {
            c.advance((now - last) / 1000.0, now - touched < idleMs, blocked || off, Prefs.breakOn(BreakOption.WAIT) && now - touched < 2000)
        }
        last = now
        demo?.let {
            val left = (demoUntil - now) / 1000.0
            if (busy || off || c.resting || c.warning(lead) || (left <= 0 && it.resting)) demo = null
            else if (left <= 0) { it.start(); demoUntil = now + 5000; chime() }
            else it.advance(it.left - left, active = true, busy = left > it.left)
        }
        if (was != c.resting) { chime(); touched = now }
        idle = now - touched >= idleMs && !c.resting
        render()
    }

    private fun sense() {
        video = Prefs.breakOn(BreakOption.VIDEO) && runCatching {
            audio.activePlaybackConfigurations.any { it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MOVIE }
        }.getOrDefault(false)
        full = Prefs.breakOn(BreakOption.FULL) && (
            (Build.VERSION.SDK_INT >= 30 && sensor.rootWindowInsets?.isVisible(WindowInsets.Type.statusBars()) == false) ||
                svc.getSystemService(DisplayManager::class.java).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).isNotEmpty()
            )
    }

    private fun render() {
        val shown = demo ?: c
        val show = demo != null || (!blocked && !asleep && !idle && (c.resting || c.warning(lead)))
        if (!show) { hide(); return }
        val key = shown to shown.resting
        if (viewFor != key) {
            val old = view
            val next = build(shown)
            if (runCatching { wm.addView(next, ShieldView.params()) }.isFailure) return
            view = next; viewFor = key
            // Taken away after the new one is up, so the app never shows through between them.
            old?.let { o -> h.postDelayed({ runCatching { wm.removeView(o) } }, 100) }
        }
        val secs = ceil(shown.left).toInt()
        view?.apply {
            status(if (shown.resting) "%d:%02d left".format(secs / 60, secs % 60) else (if (demo != null) "Preview. " else "") + "Break in $secs")
            dots.level(if (shown.resting) ceil(shown.duration).toInt() else lead, shown.left.toFloat())
            if (shown.resting && shown.kind == BreakKind.MIND) {
                caption(if ((shown.duration - shown.left) % 8 < 4) "Breathe in" else "Breathe out")
            }
        }
    }

    private fun build(s: BreakCycle): ShieldView {
        val trial = s !== c
        val today = Stats.lastDays(1).last()
        val v = ShieldView(svc).headline(s.kind.title)
            .line(s.kind.tip(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), today.breaksDone + today.breaksSkipped))
        fun act(f: () -> Unit) { f(); touched = SystemClock.elapsedRealtime(); render() }
        val snooze: () -> Unit = { act { Stats.recordSnooze(System.currentTimeMillis()); c.postpone() } }
        when {
            !s.resting -> {
                v.close("Start now") { act { s.start(); if (trial) demoUntil = SystemClock.elapsedRealtime() + 5000; chime() } }
                if (trial) v.also("End preview") { act { demo = null } }
                else if (!s.snoozed) v.also("Snooze ${s.snooze / 60} min", snooze)
            }
            trial -> v.close("End preview") { act { demo = null } }
            else -> {
                val secs = s.holdSecs(v(BreakSetting.HOLD))
                v.hold("Hold ${secs}s to skip", secs * 1000L) { act { c.finish(false) } }
                if (!s.snoozed) v.also("Snooze ${s.snooze / 60} min", snooze)
            }
        }
        if (s.resting && s.kind == BreakKind.MIND) v.dots.breathe()
        return v
    }

    private fun hide() {
        view?.let { runCatching { wm.removeViewImmediate(it) } }
        view = null; viewFor = null
    }

    private fun poke() { h.removeCallbacks(loop); loop.run() }

    // From the Breaks page. Each returns a message for the user, or null.

    fun startNow(): String? {
        if (busy) return "Wait until the call, camera or presentation ends"
        pausedUntil = 0; demo = null
        c.start(); chime(); poke()
        return null
    }

    fun test(): String? {
        if (busy) return "Wait until the call, camera or presentation ends"
        if (c.resting || c.warning(lead)) return "A break is already due"
        demo = c.preview(lead)
        demoUntil = SystemClock.elapsedRealtime() + lead * 1000L
        poke()
        return null
    }

    fun restart(): String { c.restart(); touched = SystemClock.elapsedRealtime(); poke(); return "Started a fresh wait" }

    /** 0 resumes. */
    fun pause(minutes: Int) { pausedUntil = SystemClock.elapsedRealtime() + minutes * 60_000L; poke() }

    fun status(): String {
        val now = SystemClock.elapsedRealtime()
        fun t(s: Double) = ceil(s).toInt().let { "%d:%02d".format(it / 60, it % 60) }
        return when {
            now < pausedUntil -> "Paused for ${t((pausedUntil - now) / 1000.0)}"
            busy -> "Waiting for a call, camera or presentation"
            c.grace > 0 -> "Waiting for a pause in tapping"
            idle -> "Paused while you are not using the phone"
            c.resting -> "On a break"
            else -> "${c.kind.title} in ${t(c.left)}"
        }
    }

    private fun chime() { if (Prefs.breakOn(BreakOption.CHIME)) play(Prefs.chimeVolume) }

    companion object {
        /** A soft bell, made here so no sound file is needed. */
        fun play(percent: Int) {
            Thread {
                val data = ShortArray(22050) { j ->
                    val t = j / 22050.0
                    (3900 * sin(2 * PI * 528 * t) * exp(-6 * t) * min(1.0, t * 80)).toInt().toShort()
                }
                var track: AudioTrack? = null
                try {
                    track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(22050).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build()
                    track.setVolume(percent / 100f)
                    track.write(data, 0, data.size)
                    track.play()
                    Thread.sleep(1100)
                } catch (e: RuntimeException) {
                    // No sound is fine; the break is on screen.
                } finally { track?.release() }
            }.start()
        }
    }
}
