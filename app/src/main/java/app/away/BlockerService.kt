package app.away

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.util.Log
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.graphics.Typeface
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.media.AudioManager

/**
 * Detects blocked apps opening, covers the screen, sends the user Home and kills the app's
 * background process. Also hosts the lock screen notification (today's screen time).
 */
class BlockerService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var shield: View? = null
    private var currentPkg: String? = null
    private var lastBlockAt = 0L
    private var quitting = false
    private var quitPkg: String? = null
    private val hideRunnable = Runnable { hideShield(); quitting = false }

    private val tick = object : Runnable {
        override fun run() {
            refreshLabels()
            val now = System.currentTimeMillis()
            val pkg = currentPkg
            val interactive = getSystemService(PowerManager::class.java).isInteractive
            if (pkg != null && pkg != packageName && interactive) {
                if (Blocking.shouldBlock(pkg, now)) {
                    // Already open when blocking started or a pause ended.
                    block(pkg, now)
                } else if (pkg == delayPkg) {
                    // Countdown still running: the app has not been opened yet.
                } else if (passUntil.containsKey(pkg)) {
                    // Keep the grace window rolling while you stay in an app you already cleared.
                    passUntil[pkg] = now + DelayRules.GRACE_MS
                }
            }
            syncPhoneState()
            handler.postDelayed(this, 3000)
        }
    }

    override fun onServiceConnected() {
        instance = this
        registerScreenReceiver()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // App names, needed to add up screen time. Loading them is slow, so not on the main thread.
        if (Apps.cache.isEmpty()) Thread { Apps.cache = Apps.loadAll(applicationContext) }.start()
        ensureShield()
        refreshLabels()
        handler.post(tick)
    }

    @Volatile private var blockedLabels: Set<String> = emptySet()
    /** Label to package, for apps with a launch delay. */
    @Volatile private var delayedLabels: Map<String, String> = emptyMap()
    private var labelsFor: Pair<Set<String>, Set<String>> = emptySet<String>() to emptySet()

    private fun refreshLabels() {
        val want = Prefs.blocked to (if (Prefs.isOn(Feature.LAUNCH_DELAY)) Prefs.delays.keys else emptySet())
        if (want == labelsFor) return
        labelsFor = want
        blockedLabels = want.first.map { appLabel(it).lowercase() }.toSet()
        delayedLabels = want.second.associateBy { appLabel(it).lowercase() }
    }

    private val preemptHide = Runnable { if (!quitting) hideShield() }

    /**
     * Tapping a blocked or delayed app's icon in the launcher or Recents: cover the screen before the app even
     * starts, so it is never seen between the tap and the block or countdown.
     */
    private fun preempt(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || quitting) return
        val now = System.currentTimeMillis()
        val blocking = Blocking.isActive(now) && !Blocking.isPaused(now)
        val delayed = delayedLabels
        if (!blocking && delayed.isEmpty()) return
        if (!pkg.contains("launcher", ignoreCase = true) && pkg != homePackageCached(now)) return
        // Cheap checks only (no binder calls): the label cache is refreshed off the hot path.
        val tapped = listOfNotNull(event.contentDescription, *event.text.toTypedArray())
            .map { it.toString().trim().lowercase() }.filter { it.isNotEmpty() }
        if (tapped.isEmpty()) return
        fun hit(label: String) = tapped.any { it == label || it.startsWith("$label,") }
        when {
            blocking && blockedLabels.any(::hit) -> showShield()
            delayed.any { (label, app) -> hit(label) && now >= (passUntil[app] ?: 0L) } -> showShield("")
            else -> return
        }
        handler.removeCallbacks(preemptHide)
        handler.postDelayed(preemptHide, 3000) // if no block follows (launch failed), drop it
    }

    @Volatile private var homePkg: String? = null
    private var homePkgAt = 0L

    private fun homePackageCached(now: Long): String? {
        if (now - homePkgAt > 60_000L) { homePkgAt = now; homePkg = homePackage() }
        return homePkg
    }

    private fun homePackage(): String? = packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
    )?.activityInfo?.packageName

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) { preempt(event); return }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == "com.android.systemui" || IME_HINTS.any { pkg.contains(it, ignoreCase = true) }) return
        // Away's own overlay windows (shield) also fire window events; only real Away
        // screens count, otherwise the foreground flips to Away.
        if (pkg == packageName && event.className?.startsWith("app.away.") != true) return
        val prev = currentPkg
        currentPkg = pkg
        val now = System.currentTimeMillis()
        // Any other window ends a pending countdown. Checked before Away's own windows are skipped, because
        // Away can be the home screen you just went back to.
        if (delayView != null) {
            if (pkg != delayPkg) {
                leaveDelay(toHome = if (pkg == packageName) event.className?.endsWith("LauncherActivity") == true
                    else pkg.contains("launcher", ignoreCase = true) || pkg == homePackageCached(now))
            } else if (delayLeft <= 0) {
                hideDelay() // started after a countdown on the home screen, and now showing
            } else {
                delayOpened = true
            }
        }
        if (pkg == packageName) return
        // Being closed right now; its window can still report in on the way out.
        if (quitting && pkg == quitPkg) { currentPkg = null; return }
        if (Blocking.shouldBlock(pkg, now)) {
            block(pkg, now)
        } else if (pkg != prev && pkg != delayPkg &&
            DelayRules.applies(Prefs.delayFor(pkg), false, passUntil[pkg] ?: 0L, now)
        ) {
            showDelay(pkg, Prefs.delayFor(pkg), now, opened = true)
        } else if (pkg in Prefs.blocked && pkg != prev && pkg != delayPkg) {
            // A distracting app opened without being blocked. Blocked attempts never get here.
            Stats.recordOpen(now)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(screenReceiver) }
        handler.removeCallbacksAndMessages(null)
        if (::wm.isInitialized) pauseView?.let { v -> runCatching { wm.removeViewImmediate(v) } }
        pauseView = null
        hidePause()
        delayView?.let { v -> runCatching { wm.removeViewImmediate(v) } }
        delayView = null
        shield?.let { runCatching { wm.removeView(it) } }
        shield = null
        super.onDestroy()
    }

    private fun block(pkg: String, now: Long) {
        // A quit sequence (Home, Recents, close card, Home) is already running; do not restart it.
        if (quitting) return
        Stats.recordBlocked(now)
        Log.d("Away", "block $pkg")
        lastBlockAt = now
        showShield()
        performGlobalAction(GLOBAL_ACTION_HOME)
        currentPkg = null
        // Keep the shield up until the launcher has surely taken over, then drop it.
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 1200)
        quitFromRecents(pkg)
        // Android 14+ only lets an app kill its own processes, so this is a no-op there.
        if (Build.VERSION.SDK_INT < 34) {
            val am = getSystemService(ActivityManager::class.java)
            handler.postDelayed({ am.killBackgroundProcesses(pkg) }, 700)
            handler.postDelayed({ am.killBackgroundProcesses(pkg) }, 3000)
        }
    }

    /** Open Recents, swipe the blocked app card away (ends the app, removes its thumbnail), go Home. */
    private fun quitFromRecents(pkg: String) {
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull() ?: return
        quitting = true
        quitPkg = pkg
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 5000) // hard fallback so the shield can never stick
        handler.postDelayed({
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            pollForCard(label, 0)
        }, 350)
    }

    private fun pollForCard(label: String, attempt: Int) {
        handler.postDelayed({
            val roots = (windows.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow))
            Log.d("Away", "poll $attempt label=$label windows=${roots.map { it.packageName }}")
            val card = roots.firstNotNullOfOrNull { findCard(it, label) }
            if (card != null) {
                Log.d("Away", "card found, swiping")
                val r = Rect()
                card.getBoundsInScreen(r)
                Log.d("Away", "card bounds $r actions=${card.actionList.map { "${it.id}:${it.label}" }}")
                // Prefer the card's own Close/Dismiss accessibility action; fall back to a swipe.
                val close = card.actionList.firstOrNull {
                    it.label?.toString()?.contains(Regex("(?i)close|dismiss|remove")) == true
                } ?: card.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_DISMISS }
                if (close != null && card.performAction(close.id)) {
                    Log.d("Away", "closed card via action ${close.label}")
                    handler.postDelayed({ finishQuit() }, 400)
                    return@postDelayed
                }
                handler.postDelayed({
                    val r2 = Rect()
                    card.refresh()
                    card.getBoundsInScreen(r2)
                    Log.d("Away", "settled bounds $r2")
                    swipeUp(r2)
                }, 500)
            } else if (attempt < 8) {
                pollForCard(label, attempt + 1)
            } else {
                finishQuit()
            }
        }, 250)
    }

    private fun findCard(n: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        val d = n.contentDescription?.toString()
        if (d != null && d.startsWith(label, ignoreCase = true)) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() > 300 && r.height() > 600) return n
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findCard(c, label)?.let { return it }
        }
        return null
    }

    private fun swipeUp(r: Rect) {
        val path = Path().apply {
            moveTo(r.exactCenterX(), r.centerY().toFloat())
            lineTo(r.exactCenterX(), maxOf(5f, r.top - r.height() * 0.4f))
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 180)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d("Away", "swipe completed")
                handler.postDelayed({ finishQuit() }, 300)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.d("Away", "swipe cancelled"); finishQuit()
            }
        }, null)
        if (!ok) finishQuit()
    }

    private fun finishQuit() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 500)
    }

    companion object {
        @Volatile var instance: BlockerService? = null

        /** Locks the screen via the accessibility service. False if the service is not running. */
        fun lockScreen(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false

        private val IME_HINTS = listOf("inputmethod", "keyboard", "honeyboard", "swiftkey")
    }

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    )

    /** The shield window stays attached (invisible) so showing it is a single visibility flip, not a window add. */
    private fun ensureShield() {
        if (shield != null) return
        val v = TextView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF05060B.toInt(), 0xFF13163A.toInt(), 0xFF05060B.toInt()),
            )
            text = "Blocked"
            setTextColor(0xFFEDEEF6.toInt())
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            letterSpacing = 0.08f
            textSize = 26f
            gravity = Gravity.CENTER
            visibility = View.INVISIBLE
        }
        val p = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        ).apply {
            format = PixelFormat.OPAQUE
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        runCatching { wm.addView(v, p); shield = v }
    }

    private fun showShield(text: String = "Blocked") {
        ensureShield()
        shield?.let { (it as TextView).text = text; it.visibility = View.VISIBLE }
    }

    private fun hideShield() {
        shield?.visibility = View.INVISIBLE
    }

    /** True from unlock until the screen turns off again. */
    private var unlocked = false
    private var shownText = ""
    private var indicatorHidden = false
    /** False until the first state check after the service starts, which is not a real pickup. */
    private var synced = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            syncPhoneState()
            // Face and fingerprint unlock may send no broadcast; watch closely while the lock screen is up.
            if (i.action == Intent.ACTION_SCREEN_ON && !unlocked) startUnlockWatch()
        }
    }

    private val unlockWatch = object : Runnable {
        var until = 0L
        override fun run() {
            syncPhoneState()
            val interactive = getSystemService(PowerManager::class.java).isInteractive
            if (!unlocked && interactive && System.currentTimeMillis() < until) handler.postDelayed(this, 250)
        }
    }

    private fun startUnlockWatch() {
        handler.removeCallbacks(unlockWatch)
        unlockWatch.until = System.currentTimeMillis() + 60_000
        handler.post(unlockWatch)
    }

    private fun registerScreenReceiver() {
        syncPhoneState()
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /**
     * Works out whether the phone is in use by checking the keyguard directly (face and fingerprint
     * unlock do not always send USER_PRESENT), counts pickups, and refreshes the
     * lock screen notification. Called from the screen broadcasts and every tick while awake.
     */
    private fun syncPhoneState() {
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        val inUse = interactive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (unlocked && !inUse) {
            unlocked = false
            hidePause()
            if (delayOpened) closeOnUnlock = delayPkg
            hideDelay()
        } else if (!unlocked && inUse) {
            unlocked = true
            val now = System.currentTimeMillis()
            // Locked during a countdown: the app is still underneath, so close it now.
            closeOnUnlock?.let { closeApp(it) }
            closeOnUnlock = null
            if (synced) {
                Stats.recordPickup(now)
                maybeShowUnlockPause(now)
            }
        }
        synced = true
        postIndicatorNotification()
    }

    // --- Launch delay: a countdown over the app before it opens, showing how much you have used it today. ---

    private var delayView: View? = null
    private var delayPkg: String? = null
    private var delayLeft = 0
    /** True when the app is already running under the countdown, false when it has not been started yet. */
    private var delayOpened = false
    private var closeOnUnlock: String? = null
    /** App to the time (ms) before which it opens without a countdown, after you continue. */
    private val passUntil = HashMap<String, Long>()

    private val delayTick = object : Runnable {
        override fun run() {
            val v = delayView ?: return
            delayLeft -= 1
            if (delayLeft <= 0) { continueDelay(); return }
            v.findViewWithTag<TextView>("count")?.let { popDigit(it, delayLeft.toString()) }
            handler.postDelayed(this, 1000)
        }
    }
    private val delayFailsafe = Runnable { hideDelay() }

    /**
     * Counts down on Away's home screen before the app is started, so the app is never seen or running if you
     * change your mind. False if no countdown applies and the app should just open.
     */
    fun delayBeforeLaunch(pkg: String): Boolean {
        val now = System.currentTimeMillis()
        if (delayView != null) return true
        if (Blocking.shouldBlock(pkg, now)) return false
        if (!DelayRules.applies(Prefs.delayFor(pkg), false, passUntil[pkg] ?: 0L, now)) return false
        showDelay(pkg, Prefs.delayFor(pkg), now, opened = false)
        return delayView != null
    }

    /** Home or Back on Away's home screen while it counts down. */
    fun cancelBeforeLaunch() { if (delayView != null && !delayOpened) hideDelay() }

    private fun appLabel(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun showDelay(pkg: String, secs: Int, now: Long, opened: Boolean) {
        if (!::wm.isInitialized || delayView != null) return
        // The app is already on screen: cover it first with the window that is ready to go.
        if (opened) showShield("")
        val ink = 0xFFE9EEF5.toInt()
        val soft = 0xFF9FB3C8.toInt()
        fun label(t: String, sp: Float, c: Int) = TextView(this).apply {
            text = t; textSize = sp; setTextColor(c); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val name = appLabel(pkg)
        val used = if (UsageTracker.hasAccess(this)) UsageTracker.todayCached(now)[pkg] ?: 0L else 0L
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0A0F1C.toInt(), 0xFF112A3A.toInt(), 0xFF0A0F1C.toInt()),
            )
            setPadding(64, 64, 64, 64)
            // Fades in over the home screen, but never over the app, which would show through.
            alpha = if (opened) 1f else 0f
            isClickable = true // swallow taps so the app underneath cannot be touched
        }
        root.addView(label(if (used >= 60_000L) Blocking.formatDuration(used) + " today" else name, 44f, ink).apply {
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        })
        root.addView(label(if (used >= 60_000L) "on $name. Open it again?" else "Do you need this right now?", 16f, soft).apply {
            setPadding(0, 12, 0, 48)
        })
        // Room is kept for the roast from the start, so nothing moves when it arrives.
        val roast = if (!Roast.isOn()) null else label("", 18f, 0xFFD5DEE9.toInt()).apply { minLines = 4; setPadding(0, 0, 0, 24) }
        if (roast != null) root.addView(roast)
        root.addView(label("", 72f, ink).apply { tag = "count"; typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL) })
        root.addView(Button(this).apply {
            text = "Never mind"; isAllCaps = false; setTextColor(ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply {
                setColor(0x26FFFFFF); cornerRadius = 100f; setStroke(2, 0x40FFFFFF)
            }
            setPadding(72, 26, 72, 26)
            setOnClickListener { leaveDelay(toHome = true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 72 })
        val p = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        ).apply {
            format = PixelFormat.OPAQUE
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        if (runCatching { wm.addView(root, p) }.isFailure) return
        delayView = root
        delayPkg = pkg
        delayLeft = secs
        delayOpened = opened
        if (!opened) root.animate().alpha(1f).setDuration(200).start()
        if (roast != null) {
            fun say(t: String?) {
                if (t == null || delayView !== root || roast.text.isNotEmpty()) return
                roast.text = t
                roast.alpha = 0f
                roast.animate().alpha(1f).setDuration(300).start()
            }
            Roast.forOpen(this, pkg) { say(it) }
            // A short delay can end before ChatGPT answers, so show the current comment while there is time to read it.
            handler.postDelayed({ say(DaySummary.cached(this, now)?.let { Roast.comment(this, it, now) }) }, DelayRules.roastWaitMs(secs))
        }
        // The countdown covers the screen by itself once it has been drawn.
        handler.removeCallbacks(preemptHide)
        handler.postDelayed(preemptHide, 300)
        root.findViewWithTag<TextView>("count")?.let { popDigit(it, secs.toString()) }
        handler.removeCallbacks(delayTick)
        handler.postDelayed(delayTick, 1000)
        // Never trap the phone, whatever the delay was set to.
        handler.removeCallbacks(delayFailsafe)
        handler.postDelayed(delayFailsafe, secs * 1000L + 60_000L)
    }

    /** Countdown finished: the app is now really being opened. */
    private fun continueDelay() {
        val pkg = delayPkg
        val now = System.currentTimeMillis()
        if (pkg != null) {
            passUntil[pkg] = now + DelayRules.GRACE_MS
            if (!delayOpened && Apps.launch(this, pkg)) {
                // Stay up until the app's window arrives, which also counts the open.
                handler.removeCallbacks(delayFailsafe)
                handler.postDelayed(delayFailsafe, 3000)
                return
            }
            if (delayOpened && pkg in Prefs.blocked) Stats.recordOpen(now)
        }
        hideDelay()
    }

    /** You left before the countdown ended. An app that was already running underneath is closed. */
    private fun leaveDelay(toHome: Boolean) {
        val pkg = delayPkg
        if (pkg != null && DelayRules.closesOnLeave(delayOpened, toHome)) closeApp(pkg) else hideDelay()
    }

    /** Covers the screen, goes Home and swipes the app out of Recents. */
    private fun closeApp(pkg: String) {
        if (!quitting) {
            showShield("Closing ${appLabel(pkg)}")
            performGlobalAction(GLOBAL_ACTION_HOME)
            quitFromRecents(pkg)
        }
        currentPkg = null
        hideDelay(fade = false) // the shield is already underneath, so the app never shows through
    }

    private fun hideDelay(fade: Boolean = true) {
        handler.removeCallbacks(delayTick)
        handler.removeCallbacks(delayFailsafe)
        delayView?.let { v ->
            if (fade) v.animate().alpha(0f).setDuration(200).withEndAction { runCatching { wm.removeView(v) } }.start()
            // Give the shield a frame or two to be drawn first.
            else handler.postDelayed({ runCatching { wm.removeView(v) } }, 100)
        }
        delayView = null
        delayPkg = null
        delayOpened = false
    }

    // --- Unlock pause: a short full-screen count after unlocking, to think before using the phone. ---

    private var pauseView: View? = null
    private var pauseLeft = 0
    private val pauseTick = object : Runnable {
        override fun run() {
            val v = pauseView ?: return
            if (inCall()) { hidePause(); return }
            if (pauseLeft > 0) {
                pauseLeft -= 1
                v.findViewWithTag<TextView>("count")?.let { popDigit(it, pauseLeft.toString()) }
            }
            if (pauseLeft == 0) {
                v.findViewWithTag<View>("go")?.let { go ->
                    if (go.visibility != View.VISIBLE) {
                        go.alpha = 0f
                        go.visibility = View.VISIBLE
                        go.animate().alpha(1f).setDuration(900).start()
                    }
                }
            }
            handler.postDelayed(this, 1000)
        }
    }
    private val pauseFailsafe = Runnable { hidePause() }

    /** The old digit melts away and the next one drifts in, slowly and without any bounce. */
    private fun popDigit(tv: TextView, text: String) {
        if (tv.text.isNullOrEmpty()) { tv.text = text; tv.alpha = 0f; tv.animate().alpha(1f).setDuration(900).start(); return }
        tv.animate().alpha(0f).setDuration(260).withEndAction {
            tv.text = text
            tv.scaleX = 0.94f; tv.scaleY = 0.94f
            tv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(760).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    private var pauseBreath: ValueAnimator? = null

    private fun inCall(): Boolean {
        val mode = getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun maybeShowUnlockPause(now: Long) {
        if (pauseView != null || inCall()) return
        if (!Prefs.isOn(Feature.UNLOCK_PAUSE)) return
        if (!Prefs.pauseFocusOnly || Blocking.isFocusOn(now)) showPause(now)
    }

    private fun showPause(now: Long) {
        if (!::wm.isInitialized) return
        val prompts = listOf(
            "Take a breath.",
            "What are you here for?",
            "No rush. Still want to go in?",
            "Your day is yours.",
        )
        val ink = 0xFFE9EEF5.toInt()
        val soft = 0xFF9FB3C8.toInt()
        fun label(t: String, sp: Float, c: Int) = TextView(this).apply {
            text = t; textSize = sp; setTextColor(c); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // A calm, deep teal-navy rather than a hard black.
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0A0F1C.toInt(), 0xFF112A3A.toInt(), 0xFF0A0F1C.toInt()),
            )
            setPadding(64, 64, 64, 64)
            alpha = 0f
        }
        val day = DaySummary.cached(this, now)
        if (day != null) root.addView(label("${Blocking.formatDuration(day.total)} on your phone today", 15f, soft))
        // The digit sits on a slow breathing glow.
        val glow = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x00000000)).apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = 300f
                colors = intArrayOf(0x4D4FA3C7, 0x00000000)
                shape = GradientDrawable.OVAL
            }
        }
        val digit = label("", 96f, ink).apply {
            tag = "count"
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        }
        val box = FrameLayout(this).apply {
            addView(glow, FrameLayout.LayoutParams(600, 600, Gravity.CENTER))
            addView(digit, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        root.addView(box, LinearLayout.LayoutParams(600, 600))
        root.addView(label(day?.let { Roast.comment(this, it, now) } ?: prompts.random(), 18f, 0xFFD5DEE9.toInt()).apply { setPadding(0, 8, 0, 72) })
        root.addView(Button(this).apply {
            text = "Lock phone"; isAllCaps = false; setTextColor(ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply {
                setColor(0x26FFFFFF); cornerRadius = 100f; setStroke(2, 0x40FFFFFF)
            }
            setPadding(72, 26, 72, 26)
            setOnClickListener { hidePause(); performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
        })
        root.addView(Button(this).apply {
            text = "Continue"; tag = "go"; isAllCaps = false; setTextColor(soft)
            background = null
            visibility = View.INVISIBLE
            setOnClickListener { hidePause() }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 24 })
        pauseBreath?.cancel()
        pauseBreath = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3600
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                glow.scaleX = 0.86f + 0.24f * t; glow.scaleY = glow.scaleX; glow.alpha = 0.55f + 0.45f * t
            }
            start()
        }
        val p = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        ).apply {
            // Translucent so the fade-in is real: an opaque window ignores the view's alpha and cuts in.
            format = PixelFormat.TRANSLUCENT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        if (runCatching { wm.addView(root, p) }.isFailure) return
        pauseView = root
        pauseLeft = 5
        // Start the fade and the first digit only once the first frame is drawn, so building the
        // window cannot eat the start of the animation and make it jump.
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                if (pauseView !== root) return true
                root.animate().alpha(1f).setDuration(700).setInterpolator(DecelerateInterpolator()).withLayer().start()
                root.findViewWithTag<TextView>("count")?.let { popDigit(it, "5") }
                handler.removeCallbacks(pauseTick)
                handler.postDelayed(pauseTick, 1000)
                return true
            }
        })
        // Never trap the phone: the overlay removes itself after two minutes whatever happens.
        handler.removeCallbacks(pauseFailsafe)
        handler.postDelayed(pauseFailsafe, 120_000)
    }

    private fun hidePause() {
        handler.removeCallbacks(pauseTick)
        handler.removeCallbacks(pauseFailsafe)
        pauseBreath?.cancel(); pauseBreath = null
        pauseView?.let { v ->
            // Fade out rather than vanish; the window is removed once the fade ends.
            v.animate().alpha(0f).setDuration(320).withLayer().withEndAction { runCatching { wm.removeView(v) } }.start()
        }
        pauseView = null
    }

    /**
     * Lock screen notification with today's screen time, refreshed whenever the screen wakes. Only up while the
     * phone is locked. Anyone can read a lock screen, so the comment never names an app.
     */
    private fun postIndicatorNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        val day = if (unlocked || !Prefs.isOn(Feature.LOCK_TIME)) null else DaySummary.cached(this, now)
        if (day == null) {
            // Also clears one left by an earlier run of the service.
            if (!indicatorHidden) { nm.cancel(1); indicatorHidden = true; shownText = "" }
            return
        }
        indicatorHidden = false
        val title = Blocking.formatDuration(day.total) + " of screen time today"
        val comment = Nudge.now(day, now, named = false)
        if (title + comment == shownText) return
        shownText = title + comment
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(this, AwayApp.CH_INDICATOR)
            .setSmallIcon(R.drawable.ic_stat_away)
            .setContentTitle(title)
            .setContentText(comment)
            .setStyle(Notification.BigTextStyle().bigText(comment))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
        nm.notify(1, b.build())
    }
}
