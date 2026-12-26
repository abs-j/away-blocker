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
import android.util.Log
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.graphics.Typeface
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Detects blocked apps opening, covers the screen, sends the user Home and kills the app's
 * background process. Shows every full-screen pause (launch delay, unlock pause, blocked, breaks), and hosts the
 * lock screen notification (today's screen time).
 */
class BlockerService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var shield: ShieldView? = null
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
                    // The shield is still up: the app has not been opened yet.
                } else if (passUntil.containsKey(pkg)) {
                    // Keep the grace window rolling while you stay in an app you already cleared.
                    passUntil[pkg] = now + DelayRules.GRACE_MS
                }
            }
            syncPhoneState()
            watchWindow.run()
            breaks.setOn(Prefs.isOn(Feature.BREAKS))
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
        Roast.warm(this)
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
        blockedLabels = want.first.map { appLabel(this, it).lowercase() }.toSet()
        delayedLabels = want.second.associateBy { appLabel(this, it).lowercase() }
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
        val blocking = Blocking.isLockedOut(now) || (Blocking.isActive(now) && !Blocking.isPaused(now))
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
            delayed.any { (label, app) -> hit(label) && gate(app, now) != null } -> showShield("")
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
            } else if (delayPassed) {
                hideDelay() // started from the shield on the home screen, and now showing
            } else {
                delayOpened = true
            }
        }
        if (pkg == packageName) return
        // Being closed right now; its window can still report in on the way out.
        if (quitting && pkg == quitPkg) { currentPkg = null; return }
        if (Blocking.shouldBlock(pkg, now)) {
            block(pkg, now)
            return
        }
        val state = if (pkg != prev && pkg != delayPkg && !inCall()) gate(pkg, now) else null
        if (state != null) {
            showDelay(pkg, state, opened = true)
        } else if (pkg in Prefs.blocked && pkg != prev && pkg != delayPkg) {
            // A distracting app opened without being blocked. Blocked attempts never get here.
            Stats.recordOpen(now)
        }
        watchWindow.run()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(screenReceiver) }
        handler.removeCallbacksAndMessages(null)
        if (::wm.isInitialized) {
            breaks.close()
            listOfNotNull(pauseView, delayView, banner, shield).forEach { v -> runCatching { wm.removeViewImmediate(v) } }
        }
        pauseView = null; delayView = null; banner = null; shield = null
        quiet(false)
        super.onDestroy()
    }

    private fun block(pkg: String, now: Long) {
        // A quit sequence (Home, Recents, close card, Home) is already running; do not restart it.
        if (quitting) return
        Stats.recordBlocked(now)
        Log.d("Away", "block $pkg")
        lastBlockAt = now
        showShield("${label(pkg)} is closed", Blocking.reason(pkg, now))
        if (UsageTracker.hasAccess(this)) shield?.dots?.fill(((UsageTracker.todayCached(now)[pkg] ?: 0L) / 60_000).toInt(), 0, 700)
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
        val label = appLabel(this, pkg)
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

    /** The cover stays attached (invisible) so showing it is a single visibility flip, not a window add. */
    private fun ensureShield() {
        if (shield != null) return
        val v = ShieldView(this).apply { visibility = View.INVISIBLE }
        runCatching { wm.addView(v, ShieldView.params(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)); shield = v }
    }

    private fun showShield(title: String = "Blocked", why: String = "") {
        ensureShield()
        shield?.apply { blank().headline(title).line(why); visibility = View.VISIBLE }
    }

    private fun hideShield() {
        shield?.apply { visibility = View.INVISIBLE; blank() }
    }

    private val breaks by lazy { BreakTimer(this, wm) { delayView != null || pauseView != null || quitting } }

    /** The break timer, for the Breaks page. Null while breaks are off. */
    fun breakTimer(): BreakTimer? = if (Prefs.isOn(Feature.BREAKS)) breaks.also { it.setOn(true) } else null.also { breaks.setOn(false) }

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

    // --- Launch delay: the shield over an app before it opens, and again when its timed window ends. ---

    private var delayView: ShieldView? = null
    private var delayPkg: String? = null
    /** You chose to continue and the app is on its way. */
    private var delayPassed = false
    /** True when the app is already running under the shield, false when it has not been started yet. */
    private var delayOpened = false
    private var closeOnUnlock: String? = null
    /** App to the time (ms) before which it opens without a shield, after you continue. Unused while timed windows are on. */
    private val passUntil = HashMap<String, Long>()

    private val delayArrived = Runnable { hideDelay() }
    /** Left alone for minutes: go Home rather than let the app through or hold the phone. */
    private val delayFailsafe = Runnable { leaveDelay(toHome = true) }

    private fun gate(pkg: String, now: Long) = Gate.state(pkg, passUntil[pkg] ?: 0L, now)

    /** Counts down the last seconds of a timed window, then puts the shield back. */
    private val watchWindow = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            val pkg = currentPkg
            val now = System.currentTimeMillis()
            if (pkg == null || pkg == packageName || !unlocked || delayView != null || pauseView != null || quitting || !Gate.windowed(pkg)) {
                hideBanner(); return
            }
            val left = Gate.secondsLeft(pkg, now)
            if (left == 0) {
                hideBanner()
                if (inCall() || breaks.covering) return // the next tick looks again
                gate(pkg, now)?.let { showDelay(pkg, it, opened = true, timeUp = Prefs.windowUntil(pkg) in 1..now) }
                return
            }
            if (left <= GateRules.WARN_SECS) showBanner(pkg, left) else hideBanner()
            if (left <= GateRules.WARN_SECS + 4) handler.postDelayed(this, 1000)
        }
    }

    private var banner: TextView? = null
    /** App whose banner was tapped away, until its window ends. */
    private var bannerHushed: String? = null

    private fun showBanner(pkg: String, left: Int) {
        if (bannerHushed == pkg) return
        val v = banner ?: TextView(this).apply {
            val d = resources.displayMetrics.density
            textSize = 15f
            setTextColor(ShieldColors.LIGHT)
            typeface = Typeface.create(Typeface.SANS_SERIF, 500, false)
            background = GradientDrawable().apply { cornerRadius = 14 * d; setColor(ShieldColors.INDIGO) }
            setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
            setOnClickListener { bannerHushed = pkg; hideBanner(keepHush = true) }
            val p = WindowManager.LayoutParams(
                -2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (12 * d).toInt() }
            if (runCatching { wm.addView(this, p) }.isFailure) return
            banner = this
        }
        v.text = "${left}s left. Wrap it up."
    }

    private fun hideBanner(keepHush: Boolean = false) {
        banner?.let { runCatching { wm.removeViewImmediate(it) } }
        banner = null
        if (!keepHush) bannerHushed = null
    }

    /** Pauses whatever is playing under the shield, and lets it go on afterwards. */
    private var focus: AudioFocusRequest? = null
    private fun quiet(on: Boolean) {
        val am = getSystemService(AudioManager::class.java)
        if (on && focus == null) {
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener {}.build().also { am.requestAudioFocus(it) }
        } else if (!on) {
            focus?.let { am.abandonAudioFocusRequest(it) }
            focus = null
        }
    }

    /**
     * Shows the shield on Away's home screen before the app is started, so the app is never seen or running if you
     * change your mind. False if no shield applies and the app should just open.
     */
    fun delayBeforeLaunch(pkg: String): Boolean {
        val now = System.currentTimeMillis()
        if (delayView != null) return true
        if (Blocking.shouldBlock(pkg, now)) return false
        showDelay(pkg, gate(pkg, now) ?: return false, opened = false)
        return delayView != null
    }

    /** Home or Back on Away's home screen while the shield is up. */
    fun cancelBeforeLaunch() { if (delayView != null && !delayOpened) hideDelay() }

    private fun label(pkg: String): String = Prefs.renames[pkg] ?: appLabel(this, pkg)

    private fun showDelay(pkg: String, state: GateRules.State, opened: Boolean, timeUp: Boolean = false) {
        if (!::wm.isInitialized || delayView != null) return
        // The app is already on screen: cover it first with the window that is ready to go.
        if (opened) showShield("")
        val v = ShieldView.forApp(
            this, pkg, state, timeUp,
            onStop = { Gate.stopped(timeUp); leaveDelay(toHome = true) },
            onProceed = { continueDelay(timeUp) },
        )
        // Fades in over the home screen, but never over the app, which would show through.
        if (!opened) v.alpha = 0f
        if (runCatching { wm.addView(v, ShieldView.params()) }.isFailure) { hideShield(); return }
        delayView = v
        delayPkg = pkg
        delayPassed = false
        delayOpened = opened
        hideBanner()
        if (opened) quiet(true) else v.animate().alpha(1f).setDuration(200).start()
        // It covers the screen by itself once it has been drawn.
        handler.removeCallbacks(preemptHide)
        handler.postDelayed(preemptHide, 300)
        handler.removeCallbacks(delayFailsafe)
        handler.postDelayed(delayFailsafe, Prefs.delayFor(pkg) * 1000L + 180_000L)
    }

    /** The wait is over, any challenge is solved, and you still want in. */
    private fun continueDelay(timeUp: Boolean) {
        val pkg = delayPkg ?: return
        if (delayPassed) return
        delayPassed = true
        val now = System.currentTimeMillis()
        Gate.proceed(pkg, timeUp, now)
        passUntil[pkg] = now + DelayRules.GRACE_MS
        if (!delayOpened && Apps.launch(this, pkg)) {
            // Stay up until the app's window arrives, which also counts the open.
            handler.removeCallbacks(delayFailsafe)
            handler.postDelayed(delayArrived, 3000)
            return
        }
        if (delayOpened && !timeUp && pkg in Prefs.blocked) Stats.recordOpen(now)
        hideDelay()
    }

    /** You left at the shield. An app that was already running underneath is closed. */
    private fun leaveDelay(toHome: Boolean) {
        val pkg = delayPkg
        if (pkg != null && DelayRules.closesOnLeave(delayOpened, toHome)) closeApp(pkg) else hideDelay()
    }

    /** Covers the screen, goes Home and swipes the app out of Recents. */
    private fun closeApp(pkg: String) {
        if (!quitting) {
            showShield("Closing ${label(pkg)}")
            performGlobalAction(GLOBAL_ACTION_HOME)
            quitFromRecents(pkg)
        }
        currentPkg = null
        hideDelay(fade = false) // the shield is already underneath, so the app never shows through
    }

    private fun hideDelay(fade: Boolean = true) {
        handler.removeCallbacks(delayArrived)
        handler.removeCallbacks(delayFailsafe)
        quiet(false)
        delayView?.let { v ->
            if (fade) v.animate().alpha(0f).setDuration(200).withEndAction { runCatching { wm.removeView(v) } }.start()
            // Give the shield a frame or two to be drawn first.
            else handler.postDelayed({ runCatching { wm.removeView(v) } }, 100)
        }
        delayView = null
        delayPkg = null
        delayOpened = false
    }

    // --- Unlock pause: the same shield for five seconds after unlocking, to think before using the phone. ---

    private var pauseView: ShieldView? = null
    private val pauseWatch = object : Runnable {
        override fun run() { if (inCall()) hidePause() else handler.postDelayed(this, 1000) }
    }
    private val pauseFailsafe = Runnable { hidePause() }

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
        val prompts = listOf(
            "Take a breath.",
            "What are you here for?",
            "No rush. Still want to go in?",
            "Your day is yours.",
        )
        val day = DaySummary.cached(this, now)
        val v = ShieldView(this).status("Before you start")
            .close("Lock phone") { hidePause(); performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
            .after(5, "Continue") { hidePause() }
            .line(day?.let { Roast.comment(this, it, now) } ?: prompts.random())
        if (day == null) v.headline("Take a second") else {
            val mins = (day.total / 60_000).toInt()
            v.minutes(mins, null, null)
            UsageTracker.pace(this, null) { _, yesterday -> v.minutes(mins, yesterday, null) }
        }
        showOver(v)
    }

    /** Tries the shield on [pkg] without opening anything or changing any count. */
    fun previewShield(pkg: String) {
        if (pauseView != null || delayView != null) return
        showOver(ShieldView.forApp(this, pkg, GateRules.State.ASK, false, onStop = { hidePause() }, onProceed = { hidePause() }))
    }

    private fun showOver(v: ShieldView) {
        if (!::wm.isInitialized) return
        v.alpha = 0f
        if (runCatching { wm.addView(v, ShieldView.params()) }.isFailure) return
        pauseView = v
        v.animate().alpha(1f).setDuration(300).start()
        handler.removeCallbacks(pauseWatch)
        handler.postDelayed(pauseWatch, 1000)
        // Never trap the phone: it removes itself after two minutes whatever happens.
        handler.removeCallbacks(pauseFailsafe)
        handler.postDelayed(pauseFailsafe, 120_000)
    }

    private fun hidePause() {
        handler.removeCallbacks(pauseWatch)
        handler.removeCallbacks(pauseFailsafe)
        pauseView?.let { v ->
            // Fade out rather than vanish; the window is removed once the fade ends.
            v.animate().alpha(0f).setDuration(320).withEndAction { runCatching { wm.removeView(v) } }.start()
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
