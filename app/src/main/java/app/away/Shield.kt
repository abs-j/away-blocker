package app.away

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

/** Colours of every full-screen pause: launch delay, unlock pause, blocked, and breaks. */
object ShieldColors {
    const val INDIGO = 0xFF2B2A6B.toInt()
    const val LIGHT = 0xFFE8E6FF.toInt()
    const val SOFT = 0xFFBDBAEA.toInt()
    const val PINK = 0xFFF0508A.toInt()
    const val TILE = 0xFF3F3E8C.toInt()
}

/** The words around the dots. Pure, so they can be unit tested. */
object ShieldText {
    fun minutes(n: Int) = "$n minute" + if (n == 1) "" else "s"

    private fun amount(n: Int) = when {
        n == 0 -> "Under a minute"
        n < 60 -> minutes(n)
        else -> "${n / 60}h ${n % 60}m"
    }

    /** "47 minutes of Instagram today", or "1h 50m on your phone today" without an app. */
    fun headline(now: Int, app: String?) = amount(now) + (if (app == null) " on your phone today" else " of $app today")

    /** Explains the dots. [pace] is yesterday's minutes by this time. */
    fun caption(now: Int, pace: Int) = when {
        pace == 0 && now == 0 -> "None by this time yesterday either"
        pace == 0 -> "None by this time yesterday"
        now > pace -> "Pink is past yesterday's ${amount(pace)} by now"
        now == pace -> "Level with this time yesterday"
        else -> "Faint dots are yesterday's ${amount(pace)} by now"
    }
}

/** One dot per minute (or per second in a break). Pink dots are past yesterday's pace, faint ones are not reached yet. */
class DotsView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private var now = 0
    private var pace = 0
    private var shown = 0f
    private var size = 1f
    private var anim: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Fills in [now] dots over [ms], keeping any that are already lit. */
    fun fill(now: Int, pace: Int, ms: Long) {
        this.now = now; this.pace = pace
        anim?.cancel()
        anim = ValueAnimator.ofFloat(shown.coerceAtMost(now.toFloat()), now.toFloat()).apply {
            interpolator = LinearInterpolator()
            duration = ms
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** [total] dots with [left] of them still lit. */
    fun level(total: Int, left: Float) {
        now = total; pace = 0; shown = left
        invalidate()
    }

    /** Swells and shrinks the dots over eight seconds, to breathe with. */
    fun breathe() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            interpolator = LinearInterpolator()
            duration = BREATH_MS
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { size = (0.72f - 0.28f * cos(it.animatedValue as Float * 2 * PI).toFloat()); invalidate() }
            start()
        }
    }

    fun clear() { anim?.cancel(); now = 0; pace = 0; shown = 0f; size = 1f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val total = max(now, pace)
        if (total == 0 || width == 0 || height == 0) return
        val columns = GateRules.columns(total, width, height, 46 * density)
        val cell = width / columns.toFloat()
        for (i in 0 until total) {
            val on = (shown - i).coerceIn(0f, 1f)
            paint.color = if (pace in 1..i) ShieldColors.PINK else ShieldColors.LIGHT
            paint.alpha = (36 + 219 * on).roundToInt()
            canvas.drawCircle(cell * (i % columns + 0.5f), cell * (i / columns + 0.5f), cell * 0.4f * size, paint)
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    companion object { const val BREATH_MS = 8000L }
}

/**
 * The one look every full-screen pause shares: a small status line, a big headline, dots, a sentence, then a
 * solid button with the way out and a quiet one underneath to go on. Can swap itself for a [Puzzle].
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class ShieldView(ctx: Context) : FrameLayout(ctx) {
    private val h = Handler(Looper.getMainLooper())
    private val density = resources.displayMetrics.density
    private var readyAt = 0L
    private var closeLabel = ""
    private var onClose: () -> Unit = {}

    private val page = newPage()
    private val statusText = page.text("", 14, ShieldColors.SOFT, false)
    private val headlineText = page.text("", 28, ShieldColors.LIGHT, true).apply { setPadding(0, dp(6), 0, dp(18)) }
    val dots = DotsView(ctx).apply { minimumHeight = dp(140) }
    private val captionText: TextView
    private val lineText: TextView
    private val primary: Button
    private val secondary: TextView

    init {
        isClickable = true // swallow taps so nothing underneath can be touched
        setBackgroundColor(ShieldColors.INDIGO)
        page.addView(dots, LinearLayout.LayoutParams(-1, 0, 1f))
        captionText = page.text(" ", 13, ShieldColors.SOFT, false).apply { setPadding(0, dp(10), 0, dp(16)) }
        lineText = page.text("", 19, ShieldColors.LIGHT, true).apply {
            minLines = 4 // room is kept from the start, so nothing moves when the line arrives
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        primary = button("", ShieldColors.LIGHT, ShieldColors.INDIGO).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            visibility = GONE
        }
        page.addView(primary, wide(54, 14))
        secondary = page.text("", 16, ShieldColors.LIGHT, false).apply {
            gravity = Gravity.CENTER
            layoutParams = wide(52, 4)
            visibility = GONE
        }
    }

    fun status(s: String) = apply { if (statusText.text.toString() != s) statusText.text = s }
    fun headline(s: String) = apply { if (headlineText.text.toString() != s) headlineText.text = s }
    fun caption(s: String) = apply { if (captionText.text.toString() != s) captionText.text = s.ifEmpty { " " } }

    /** The sentence under the dots. Fades in the first time. */
    fun line(s: String, fade: Boolean = false) = apply {
        lineText.text = s
        if (fade) { lineText.alpha = 0f; lineText.animate().alpha(1f).setDuration(300).start() }
    }
    val hasLine get() = lineText.text.isNotEmpty()

    /** The solid button: the way out. Also stays under a challenge. */
    fun close(label: String, onTap: () -> Unit) = apply {
        closeLabel = label; onClose = onTap
        primary.text = label
        primary.visibility = VISIBLE
        primary.setOnClickListener { onTap() }
    }

    /** The quiet button, straight away. */
    fun also(label: String, onTap: () -> Unit) = apply {
        secondary.text = label
        secondary.visibility = VISIBLE
        secondary.setOnClickListener { onTap() }
    }

    /** The quiet button after a wait: "Continue in 5", then [label]. */
    fun after(secs: Int, label: String, onTap: () -> Unit) = apply {
        readyAt = SystemClock.elapsedRealtime() + secs * 1000L
        also(label) { if (SystemClock.elapsedRealtime() >= readyAt) onTap() }
        object : Runnable {
            override fun run() {
                val left = (readyAt - SystemClock.elapsedRealtime() + 999) / 1000
                secondary.text = if (left > 0) "Continue in $left" else label
                secondary.isEnabled = left <= 0
                secondary.setTextColor(if (left > 0) ShieldColors.SOFT else ShieldColors.LIGHT)
                if (left > 0) h.postDelayed(this, 200)
            }
        }.run()
    }

    /** Turns the solid button into one that has to be held for [ms], filling as you hold. */
    @SuppressLint("ClickableViewAccessibility")
    fun hold(label: String, ms: Long, onDone: () -> Unit) = apply {
        val fill = ClipDrawable(shape(ShieldColors.PINK), Gravity.START, ClipDrawable.HORIZONTAL)
        primary.text = label
        primary.visibility = VISIBLE
        primary.setTextColor(ShieldColors.LIGHT)
        primary.background = LayerDrawable(arrayOf<Drawable>(shape(ShieldColors.TILE), fill))
        // Touches never reach this, only a screen reader's click, which cannot hold.
        primary.setOnClickListener { onDone() }
        var held: ValueAnimator? = null
        fun release() { held?.cancel(); held = null; fill.level = 0 }
        primary.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    held = ValueAnimator.ofInt(0, 10_000).apply {
                        duration = ms
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            fill.level = it.animatedValue as Int
                            if (fill.level >= 10_000 && held != null) { held = null; h.post(onDone) }
                        }
                        start()
                    }
                }
                MotionEvent.ACTION_MOVE -> if (e.x < 0 || e.y < 0 || e.x > v.width || e.y > v.height) release()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            true
        }
    }

    /** Today against yesterday: headline, dots and what the dots mean. Dots finish just before Continue unlocks. */
    fun minutes(now: Int, pace: Int?, app: String?) = apply {
        headline(ShieldText.headline(now, app))
        if (pace != null) caption(ShieldText.caption(now, pace))
        dots.fill(now, pace ?: 0, max(700L, ((readyAt - SystemClock.elapsedRealtime()) * 0.8).roundToLong()))
    }

    /** Back to an empty indigo screen, for reuse as a plain cover. */
    fun blank() = apply {
        status(""); headline(""); caption(""); line("")
        dots.clear()
    }

    /** Shows a fresh challenge of a different kind from the last one, always in the same place. */
    fun challenge(note: String? = null, onSolved: () -> Unit) {
        h.removeCallbacksAndMessages(null)
        removeAllViews()
        val puzzle = Puzzle.next(Random, lastKind)
        lastKind = puzzle.kind
        val memory = puzzle.kind == Puzzle.Kind.MEMORY
        val page = newPage()
        val head = page.text(note ?: "Solve this to continue", 14, ShieldColors.SOFT, false)
        head.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        page.text(puzzle.title, 28, ShieldColors.LIGHT, true).setPadding(0, dp(6), 0, 0)
        val middle = column().apply { gravity = Gravity.CENTER }
        page.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        middle.text(puzzle.prompt, if (memory || puzzle.kind == Puzzle.Kind.ORDER) 17 else 30, ShieldColors.LIGHT, true).gravity = Gravity.CENTER
        val typed = middle.text(puzzle.progress(), 22, ShieldColors.LIGHT, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(16)) }
        val gap = dp(4)
        val room = (if (width > 0) width else resources.displayMetrics.widthPixels) - dp(52)
        val cell = minOf(dp(if (puzzle.columns == 3) 84 else 62), room / puzzle.columns - 2 * gap)
        val tiles = ArrayList<Button>()
        puzzle.tiles.chunked(puzzle.columns).forEach { labels ->
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
            middle.addView(row, LinearLayout.LayoutParams(-1, -2))
            labels.forEach { label ->
                val b = button(if (memory) "" else label, ShieldColors.TILE, ShieldColors.LIGHT).apply {
                    textSize = 20f
                    setPadding(0, 0, 0, 0)
                    minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                    if (memory) contentDescription = "Tile $label"
                }
                row.addView(b, LinearLayout.LayoutParams(cell, cell).apply { setMargins(gap, gap, gap, gap) })
                tiles += b
                b.setOnClickListener {
                    if (!puzzle.tap(label)) { challenge("Not quite. Here's a new one.", onSolved); return@setOnClickListener }
                    typed.text = puzzle.progress()
                    if (puzzle.kind == Puzzle.Kind.ORDER) { b.isEnabled = false; b.alpha = 0.25f }
                    if (memory) flash(b, 160)
                    if (puzzle.solved) onSolved()
                }
            }
        }
        page.addView(button(closeLabel, ShieldColors.LIGHT, ShieldColors.INDIGO).apply {
            isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { onClose() }
        }, wide(54, 14))
        if (memory) {
            tiles.forEach { it.isEnabled = false }
            puzzle.answer.forEachIndexed { i, n -> h.postDelayed({ flash(tiles[n.toInt() - 1], 420) }, 700 + i * 620L) }
            h.postDelayed({ tiles.forEach { it.isEnabled = true }; head.text = "Your turn" }, 700 + puzzle.answer.size * 620L)
        }
    }

    private fun flash(b: Button, ms: Long) {
        b.background = shape(ShieldColors.PINK)
        h.postDelayed({ b.background = shape(ShieldColors.TILE) }, ms)
    }

    private fun dp(n: Int) = (n * density).roundToInt()
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun newPage(): LinearLayout {
        val p = column().apply { setPadding(dp(26), dp(60), dp(26), dp(36)) }
        addView(ScrollView(context).apply { isFillViewport = true; addView(p, LayoutParams(-1, -2)) }, LayoutParams(-1, -1))
        return p
    }
    private fun wide(height: Int, top: Int) = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(top) }
    private fun shape(fill: Int) = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(fill) }
    private fun LinearLayout.text(s: String, size: Int, color: Int, bold: Boolean) = TextView(context).also {
        it.text = s
        it.textSize = size.toFloat()
        it.setTextColor(color)
        if (bold) it.typeface = Typeface.create(Typeface.SANS_SERIF, if (size >= 24) 700 else 500, false)
        addView(it, LinearLayout.LayoutParams(-1, -2))
    }
    private fun button(s: String, fill: Int, color: Int) = Button(context).apply {
        text = s
        isAllCaps = false
        textSize = 17f
        stateListAnimator = null
        setTextColor(color)
        typeface = Typeface.create(Typeface.SANS_SERIF, 700, false)
        background = RippleDrawable(ColorStateList.valueOf(0x55F0508A), shape(fill), null)
    }

    override fun onDetachedFromWindow() { h.removeCallbacksAndMessages(null); super.onDetachedFromWindow() }

    companion object {
        private var lastKind: Puzzle.Kind? = null

        /** Layout for a full-screen pause shown by the accessibility service. */
        fun params(extraFlags: Int = 0) = WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or extraFlags,
            PixelFormat.OPAQUE,
        ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }

        /**
         * The shield in front of an app: today's minutes, a line about them, a wait, then the challenge if it is
         * on. Used by the service, and by the home screen while the service is not running.
         */
        fun forApp(ctx: Context, pkg: String, state: GateRules.State, timeUp: Boolean, onStop: () -> Unit, onProceed: () -> Unit): ShieldView {
            val name = Prefs.renames[pkg] ?: appLabel(ctx, pkg)
            val v = ShieldView(ctx).status(Gate.status(pkg, state, timeUp)).close("Close $name", onStop)
            val secs = Prefs.delayFor(pkg).coerceAtLeast(if (state == GateRules.State.ASK) 1 else 0)
            if (state == GateRules.State.ASK) {
                v.after(secs, if (Gate.windowed(pkg)) "Continue for ${Prefs.windowMins} min" else "Continue") {
                    if (Gate.challenged(pkg)) v.challenge { onProceed() } else onProceed()
                }
            }
            if (UsageTracker.hasAccess(ctx)) {
                v.minutes(((UsageTracker.todayCached()[pkg] ?: 0L) / 60_000).toInt(), null, name)
                UsageTracker.pace(ctx, pkg) { now, pace -> v.minutes(now, pace, name) }
            } else v.headline("Open $name?")
            if (!Prefs.isOn(Feature.COMMENTS)) return v.line("Do you need this right now?")
            var ready: String? = null
            fun say(s: String) { if (!v.hasLine) v.line(s, fade = true) }
            var late = false
            Roast.forOpen(
                ctx, pkg, timeUp,
                // ChatGPT gets a moment to answer. After that the line written on the phone is shown.
                builtIn = { ready = it; if (late || !Roast.asksAi(pkg)) say(it) },
                done = { say(it ?: ready ?: "Do you need this right now?") },
            )
            v.h.postDelayed({ late = true; ready?.let { say(it) } }, DelayRules.roastWaitMs(secs.coerceAtLeast(5)))
            return v
        }
    }
}
