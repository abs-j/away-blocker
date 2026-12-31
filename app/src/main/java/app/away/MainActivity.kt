package app.away

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Away is always dark, so the status bar icons are always light.
        val bars = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        // People who set Away up before onboarding existed skip it.
        if (!Prefs.onboardedKnown && a11yEnabled(this)) Prefs.onboarded = true
        if (Prefs.onboarded && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val startTab = intent.getIntExtra("tab", 0)
        setContent {
            AwayTheme {
                var onboarded by remember { mutableStateOf(Prefs.onboarded) }
                if (onboarded) App(startTab, onRunSetup = { Prefs.onboarded = false; onboarded = false })
                else Onboarding(onDone = { Prefs.onboarded = true; onboarded = true })
            }
        }
    }
}

/** Positions in [TABS], for opening Away on a given tab. */
const val TAB_TODAY = 0
const val TAB_FOCUS = 1
const val TAB_DIGEST = 2
const val TAB_LAUNCHER = 3

/** Pages opened from a row on the Focus tab. */
enum class SubPage { DISTRACTING, TRIAGE, COMMENTS, CHALLENGE }

private data class Tab(val label: String, val on: ImageVector, val off: ImageVector)

private val TABS = listOf(
    Tab("Today", Icons.Filled.DateRange, Icons.Outlined.DateRange),
    Tab("Focus", Icons.Filled.Lock, Icons.Outlined.Lock),
    Tab("Digest", Icons.Filled.Notifications, Icons.Outlined.Notifications),
    Tab("Launcher", Icons.Filled.Home, Icons.Outlined.Home),
)

/** Four screens you can swipe between; the glass bar follows the swipe and jumps on tap. */
@Composable
fun App(startTab: Int = 0, onRunSetup: () -> Unit = {}) {
    val pager = rememberPagerState(initialPage = startTab.coerceIn(0, TABS.lastIndex)) { TABS.size }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(pager.settledPage) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    var sub by rememberSaveable { mutableStateOf<SubPage?>(null) }
    val navItems = remember { TABS.map { NavItem(it.label, it.on, it.off) } }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = { GlassNav(pager, navItems) { scope.launch { pager.animateScrollToPage(it, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 260f)) } } },
        ) { pad ->
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize().padding(pad),
                beyondViewportPageCount = 1,
            ) { page ->
                val offset = { (pager.currentPage - page) + pager.currentPageOffsetFraction }
                androidx.compose.runtime.CompositionLocalProvider(LocalPageOffset provides offset) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            // Pages recede and fade as they leave, and rise into focus as they arrive.
                            val o = kotlin.math.abs(offset()).coerceIn(0f, 1f)
                            alpha = 1f - 0.65f * o
                            scaleX = 1f - 0.06f * o
                            scaleY = 1f - 0.06f * o
                        },
                    ) {
                        when (page) {
                            TAB_TODAY -> TodayScreen()
                            TAB_FOCUS -> FocusScreen(sub, { sub = it }, { scope.launch { pager.animateScrollToPage(it) } }, onRunSetup)
                            TAB_DIGEST -> DigestScreen()
                            else -> LauncherSettingsScreen()
                        }
                    }
                }
            }
        }
        sub?.let { page ->
            BackHandler { sub = null }
            // Its own surface, so touches cannot reach the tabs underneath.
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Glow.Night) {
                AmbientBackground()
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    IconButton(onClick = { sub = null }, Modifier.padding(start = 8.dp, top = 8.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to Focus")
                    }
                    when (page) {
                        SubPage.DISTRACTING -> AppsScreen()
                        SubPage.TRIAGE -> TriageScreen()
                        SubPage.COMMENTS -> CommentsScreen()
                        SubPage.CHALLENGE -> ChallengeScreen()
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Distracting apps
// ---------------------------------------------------------------------------------------------

/** Installed apps, drawn instantly from the cache and refreshed off the main thread. */
@Composable
internal fun rememberInstalledApps(): List<AppEntry> {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf(Apps.cache.ifEmpty { Apps.loadAll(ctx) }.sortedBy { it.label.lowercase() }) }
    LaunchedEffect(Unit) {
        val fresh = withContext(Dispatchers.Default) { Apps.loadAll(ctx.applicationContext) }
        Apps.cache = fresh
        val sorted = fresh.sortedBy { it.label.lowercase() }
        if (sorted != apps) apps = sorted
    }
    return apps
}

@Composable
fun AppsScreen() {
    val ctx = LocalContext.current
    val apps = rememberInstalledApps()
    var blocked by remember { mutableStateOf(Prefs.blocked) }
    var delays by remember { mutableStateOf(Prefs.delays) }
    // Order is fixed when the screen opens so rows do not jump while you tick them.
    val initial = remember { Prefs.blocked }
    val delayOn = remember { Prefs.isOn(Feature.LAUNCH_DELAY) }
    var loosen by remember { mutableStateOf<Loosen?>(null) }
    loosen?.let { LoosenDialog(it) { loosen = null } }
    var q by remember { mutableStateOf("") }
    val shown = remember(q, apps) { Apps.search(apps, emptyMap(), q) }
    val chosen = shown.filter { it.pkg in initial }
    val rest = shown.filter { it.pkg !in initial }

    fun LazyListScope.appRows(list: List<AppEntry>) {
        items(list, key = { it.pkg }) { app ->
            val on = app.pkg in blocked
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(on, role = Role.Checkbox) {
                        val set = { blocked = if (on) blocked - app.pkg else blocked + app.pkg; Prefs.blocked = blocked }
                        // Taking an app off the list also takes away its challenge. One you only just ticked comes off at once.
                        if (on && app.pkg in initial && Prefs.isOn(Feature.CHALLENGE))
                            loosen = Loosen("Remove ${app.label}?", "It would open without a challenge.", "Remove", set)
                        else set()
                    }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(app.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (on && delayOn) {
                    val secs = delays[app.pkg] ?: 0
                    TextButton(
                        onClick = {
                            val n = if (secs == 0) DelayRules.DEFAULT_SECS else DelayRules.next(secs)
                            Prefs.setDelay(app.pkg, n)
                            delays = Prefs.delays
                        },
                        modifier = Modifier.semantics { contentDescription = "Launch delay for ${app.label}: ${DelayRules.label(secs)}" },
                    ) { Text("Delay ${DelayRules.label(secs)}") }
                }
                Checkbox(checked = on, onCheckedChange = null)
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePad) {
        item {
            val count = apps.count { it.pkg in blocked }
            PageHeader("Distracting apps", "$count chosen. Blocked while Focus is on. The rest of the time they open after a challenge, if it is on." + if (delayOn) " Tap Delay to change the countdown." else "")
        }
        item {
            OutlinedTextField(
                value = q, onValueChange = { q = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text("Search apps") },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }
        if (chosen.isNotEmpty()) {
            item { SectionLabel("Selected") }
            appRows(chosen)
        }
        if (rest.isNotEmpty()) {
            item { SectionLabel("All apps") }
            appRows(rest)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Digest
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DigestScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val version = Prefs.digestVersion.intValue
    val items = remember(version) { Prefs.digest() }
    val urgent = items.count { it.urgent }
    val held = TriageListener.heldCount.intValue
    val rules = remember(version) { Prefs.passRules() }
    val keys = remember(items) { DigestKeys.of(items) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PageHeader(
                "Digest",
                when {
                    items.isEmpty() -> "Held notifications appear here"
                    else -> "Last 24 hours · ${items.size} total · $urgent urgent"
                },
            ) {
                if (items.isNotEmpty()) TextButton(onClick = { Prefs.clearDigest() }) { Text("Clear") }
            }
        }
        if (held > 0) {
            item {
                Panel(Modifier.cascade(1)) {
                    val notifsOn = remember(held) { notificationsAllowed(ctx) }
                    SettingRow(
                        "$held held right now",
                        if (notifsOn) "They return when Focus ends" else "Away's notifications are off. They come back once you turn them on.",
                    ) {
                        if (!notifsOn) {
                            TextButton(onClick = {
                                safeStart(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                            }) { Text("Turn on") }
                        }
                        FilledTonalButton(onClick = { TriageListener.releaseNow() }, modifier = Modifier.padding(end = 12.dp)) {
                            Text("Release all")
                        }
                    }
                }
            }
        }
        if (rules.isNotEmpty()) {
            item {
                Panel(Modifier.cascade(1)) {
                    Text("Not held", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
                    rules.forEach { (key, until) ->
                        val pkg = key.substringBefore('|')
                        val chat = key.substringAfter('|', "").replaceFirstChar { it.uppercase() }
                        SettingRow(
                            appLabel(ctx, pkg) + if (chat.isNotBlank()) " · $chat" else "",
                            if (until == Prefs.PASS_ALWAYS) "Always comes through" else "Comes through until ${clock(until)}",
                        ) { TextButton(onClick = { Prefs.clearPass(key) }) { Text("Hold again") } }
                    }
                }
            }
        }
        if (items.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Notifications, null, Modifier.size(48.dp), tint = cs.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("Nothing held", style = MaterialTheme.typography.titleMedium)
                    Text("Notifications wait here while Focus holds them.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        } else {
            item {
                Text(
                    "Tap to open the app. Swipe to dismiss.",
                    Modifier.padding(start = 4.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(items, key = { i, _ -> keys[i] }) { _, d ->
            val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                if (v != SwipeToDismissBoxValue.Settled) { Prefs.removeDigest(d); true } else false
            })
            SwipeToDismissBox(
                state = state,
                modifier = Modifier.animateItem().cascade(2),
                backgroundContent = {
                    // The card is translucent glass, so the hint must only exist while a swipe is under way.
                    if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                        Box(
                            Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Glow.Rose.copy(alpha = 0.18f))
                                .padding(horizontal = 28.dp),
                            contentAlignment = if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
                        ) { Text("Dismiss", style = MaterialTheme.typography.labelLarge, color = Glow.Rose) }
                    }
                },
            ) {
                val launch = remember(d.pkg) { d.pkg.takeIf { it.isNotBlank() }?.let { ctx.packageManager.getLaunchIntentForPackage(it) } }
                Panel(Modifier.clip(RoundedCornerShape(24.dp)).clickable(enabled = launch != null, onClickLabel = "Open ${d.app}") { launch?.let { safeStart(ctx, it) } }) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${d.app} · ${clock(d.time)}", Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                            )
                            if (d.urgent) Pill("Urgent", cs.primary, cs.onPrimary)
                        }
                        if (d.title.isNotBlank()) Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (d.text.isNotBlank()) Text(d.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (d.reason.isNotBlank()) Text(d.reason, style = MaterialTheme.typography.bodySmall, color = cs.primary)
                        if (d.pkg.isNotBlank()) {
                            val chatKey = Prefs.passKey(d.pkg, d.title)
                            val until = rules[d.pkg] ?: rules[chatKey]
                            val canScope = d.title.isNotBlank()
                            var wholeApp by remember(d.pkg, d.title) { mutableStateOf(!canScope) }
                            val target = if (canScope && !wholeApp) "“${d.title}”" else d.app
                            if (until != null) {
                                Text(
                                    if (until == Prefs.PASS_ALWAYS) "$target is never held" else "$target is not held until ${clock(until)}",
                                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                                )
                            } else {
                                if (canScope) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(selected = !wholeApp, colors = awayChipColors(), border = chipBorder(!wholeApp), onClick = { wholeApp = false }, label = { Text("This chat", maxLines = 1, softWrap = false) })
                                        FilterChip(selected = wholeApp, colors = awayChipColors(), border = chipBorder(wholeApp), onClick = { wholeApp = true }, label = { Text("All of ${d.app}", maxLines = 1, softWrap = false) })
                                    }
                                }
                                Text("Don't hold $target for", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("30 min" to 30, "1 hour" to 60, "4 hours" to 240, "Always" to -1).forEach { (label, mins) ->
                                        AssistChip(
                                            onClick = {
                                                val key = if (wholeApp) d.pkg else chatKey
                                                Prefs.setPass(key, if (mins < 0) Prefs.PASS_ALWAYS else System.currentTimeMillis() + mins * 60_000L)
                                                TriageListener.releaseApp(d.pkg, if (wholeApp) null else d.title)
                                            },
                                            label = { Text(label, maxLines = 1, softWrap = false) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Triage
// ---------------------------------------------------------------------------------------------

@Composable
fun TriageScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var rules by remember { mutableStateOf(Prefs.isOn(Feature.URGENT_ALERTS)) }
    var on by remember { mutableStateOf(Prefs.isOn(Feature.AI_TRIAGE)) }
    var key by remember { mutableStateOf(Prefs.apiKey) }
    var model by remember { mutableStateOf(Prefs.model) }
    var vips by remember { mutableStateOf(Prefs.vips) }
    var priv by remember { mutableStateOf(Prefs.privateSet()) }
    var picking by remember { mutableStateOf(false) }
    val apps = rememberInstalledApps()
    fun setPrivate(v: Set<String>) { priv = v; Prefs.privateApps = v.joinToString(",") }
    val openRouter = key.trim().startsWith("sk-or-")
    val defaultModel = if (openRouter) "openai/gpt-4o-mini" else "claude-haiku-5-5"
    val provider = when {
        key.isBlank() -> "Optional. Add your own key below"
        openRouter -> "OpenRouter · ${model.ifBlank { defaultModel }}"
        else -> "Anthropic · ${model.ifBlank { defaultModel }}"
    }
    val calls = Prefs.callsToday()

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(PagePad)) {
        PageHeader("Triage", "Decides which held notifications are urgent enough to come through")
        Panel {
            ToggleRow(
                Feature.URGENT_ALERTS.title,
                "Codes, VIPs, calls to call back, emergencies, travel and security alerts. Checked on your phone.",
                rules,
            ) { rules = it; Prefs.setOn(Feature.URGENT_ALERTS, it) }
            Divider()
            ToggleRow("AI for everything else", provider, rules && on && key.isNotBlank(), enabled = rules && key.isNotBlank()) {
                on = it; Prefs.setOn(Feature.AI_TRIAGE, it)
            }
            Divider()
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row {
                    Text("Calls today", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("$calls / ${Prefs.DAILY_CAP}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                LimitBar(calls / Prefs.DAILY_CAP.toFloat())
            }
            if (Prefs.lastError.isNotBlank()) {
                Text(
                    "Last error: ${Prefs.lastError}",
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = cs.error,
                )
            }
        }

        SectionLabel("Connection")
        Panel {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = key, onValueChange = { key = it; Prefs.apiKey = it },
                    label = { Text("API key") }, supportingText = { Text("Anthropic (sk-ant-…) or OpenRouter (sk-or-…)") },
                    singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                )
                OutlinedTextField(
                    value = model, onValueChange = { model = it; Prefs.model = it },
                    label = { Text("Model") }, placeholder = { Text(defaultModel) },
                    singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SectionLabel("Rules")
        Panel {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = vips, onValueChange = { vips = it; Prefs.vips = it },
                    label = { Text("VIP names") }, supportingText = { Text("Comma separated. Messages from them count as urgent.") },
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SectionLabel("Private apps")
        Panel {
            if (priv.isEmpty()) Hint("Notifications from these are never sent to the AI. Your bank is a good one to add.")
            priv.forEach { pkg ->
                SettingRow(appLabel(ctx, pkg)) {
                    IconButton(onClick = { setPrivate(priv - pkg) }) { Icon(Icons.Outlined.Close, "Remove ${appLabel(ctx, pkg)}") }
                }
            }
            AddRow("Add app") { picking = true }
        }
        if (picking) AppPickerDialog("Keep private", apps.filter { it.pkg !in priv }, onDismiss = { picking = false }) { setPrivate(priv + it); picking = false }

        Text(
            "With AI on, notification text is sent to your chosen provider with numbers, emails and links removed. Private apps and everything the rules catch never leave the phone.",
            Modifier.padding(horizontal = 4.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Launcher
// ---------------------------------------------------------------------------------------------

private enum class PickFor(val title: String) {
    PIN("Add to home screen"), HIDE("Hide an app"), DELAY("Add a launch delay"),
    LEFT("Swipe left opens"), RIGHT("Swipe right opens"),
}

fun isDefaultHome(ctx: Context): Boolean =
    runCatching { ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) }
        .getOrDefault(false)

/**
 * Launcher settings: one place to see and change everything the home screen does, instead of
 * hunting through long-press menus. Each group lists only what is set, plus an add row that opens
 * a searchable app picker.
 */
@Composable
fun LauncherSettingsScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val apps = rememberInstalledApps()
    val byPkg = remember(apps) { apps.associateBy { it.pkg } }
    var rev by remember { mutableIntStateOf(0) }
    var isHome by remember { mutableStateOf(isDefaultHome(ctx)) }
    var picker by remember { mutableStateOf<PickFor?>(null) }
    val screenActive = LocalAnimActive.current
    LaunchedEffect(screenActive) {
        while (screenActive) { isHome = isDefaultHome(ctx); delay(1500) }
    }

    // Snapshots of the launcher prefs, refreshed after every edit. Uninstalled apps are skipped.
    val pinned = remember(rev, byPkg) { Prefs.pinned.filter { it in byPkg } }
    val hidden = remember(rev, byPkg) { Prefs.hidden.filter { it in byPkg }.sortedBy { byPkg[it]!!.label.lowercase() } }
    val renames = remember(rev, byPkg) { Prefs.renames.filterKeys { it in byPkg } }
    val delays = remember(rev, byPkg) { Prefs.delays.filterKeys { it in byPkg }.toList().sortedBy { byPkg[it.first]!!.label.lowercase() } }
    fun name(pkg: String) = renames[pkg] ?: byPkg[pkg]?.label ?: pkg
    fun edit(block: () -> Unit) { block(); rev++ }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePad) {
        item { PageHeader("Launcher", "Your home screen, gestures and app rules") }
        item {
            Panel {
                SettingRow(
                    if (isHome) "Away is your home screen" else "Away is not your home screen",
                    if (isHome) "Press Home to see it" else "Set it as the default home app",
                ) {
                    if (isHome) TextButton(onClick = { safeStart(ctx, Intent(Settings.ACTION_HOME_SETTINGS)) }) { Text("Change") }
                    else Button(onClick = { safeStart(ctx, Intent(Settings.ACTION_HOME_SETTINGS)) }) { Text("Set") }
                }
            }
        }

        item { SectionLabel("Home screen apps") }
        item {
            Panel {
                if (pinned.isEmpty()) Hint("No apps pinned yet.")
                pinned.forEachIndexed { i, pkg ->
                    SettingRow(name(pkg), if (i == 3 && pinned.size > 4) "Last one shown while Focus hides apps" else null) {
                        IconButton(enabled = i > 0, onClick = {
                            edit { Prefs.pinned = pinned.toMutableList().apply { add(i - 1, removeAt(i)) } }
                        }) { Icon(Icons.Outlined.KeyboardArrowUp, "Move ${name(pkg)} up") }
                        IconButton(enabled = i < pinned.lastIndex, onClick = {
                            edit { Prefs.pinned = pinned.toMutableList().apply { add(i + 1, removeAt(i)) } }
                        }) { Icon(Icons.Outlined.KeyboardArrowDown, "Move ${name(pkg)} down") }
                        IconButton(onClick = { edit { Prefs.pinned = pinned - pkg } }) { Icon(Icons.Outlined.Close, "Remove ${name(pkg)}") }
                    }
                }
                AddRow("Add app") { picker = PickFor.PIN }
            }
        }
        item {
            Text(
                "While Focus hides apps, only the first 4 show.",
                Modifier.padding(start = 4.dp, top = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
        }

        item { SectionLabel("Gestures") }
        item {
            Panel {
                SettingRow("Swipe left", Prefs.swipeLeftApp.takeIf { it in byPkg }?.let(::name) ?: "Camera") {
                    if (Prefs.swipeLeftApp.isNotBlank()) TextButton(onClick = { edit { Prefs.swipeLeftApp = "" } }) { Text("Reset") }
                    TextButton(onClick = { picker = PickFor.LEFT }) { Text("Change") }
                }
                SettingRow("Swipe right", Prefs.swipeRightApp.takeIf { it in byPkg }?.let(::name) ?: "Phone") {
                    if (Prefs.swipeRightApp.isNotBlank()) TextButton(onClick = { edit { Prefs.swipeRightApp = "" } }) { Text("Reset") }
                    TextButton(onClick = { picker = PickFor.RIGHT }) { Text("Change") }
                }
                Divider()
                SettingRow("Swipe up", "Search apps")
                SettingRow("Swipe down in search", "Back to home")
                SettingRow("Double tap", "Lock screen")
                SettingRow("Long-press home", "Away settings")
            }
        }

        item { SectionLabel("Launch delays") }
        item {
            Panel {
                if (delays.isNotEmpty() && !Prefs.isOn(Feature.LAUNCH_DELAY)) Hint("Launch delay is off on the Focus tab, so these are paused.")
                if (delays.isEmpty()) Hint("A pause before an app opens. None set.")
                delays.forEach { (pkg, secs) ->
                    SettingRow(name(pkg)) {
                        TextButton(onClick = {
                            val next = DelayRules.next(secs).takeIf { it > 0 } ?: DelayRules.DEFAULT_SECS
                            edit { Prefs.setDelay(pkg, next) }
                        }) { Text("${secs}s") }
                        IconButton(onClick = { edit { Prefs.setDelay(pkg, 0) } }) { Icon(Icons.Outlined.Close, "Remove delay for ${name(pkg)}") }
                    }
                }
                AddRow("Add delay") { picker = PickFor.DELAY }
            }
        }

        if (renames.isNotEmpty()) {
            item { SectionLabel("Renamed apps") }
            item {
                Panel {
                    renames.toList().forEach { (pkg, label) ->
                        SettingRow(label, byPkg[pkg]?.label) {
                            TextButton(onClick = { edit { Prefs.renames = Prefs.renames - pkg } }) { Text("Reset") }
                        }
                    }
                }
            }
        }

        item { SectionLabel("Hidden apps") }
        item {
            Panel {
                if (hidden.isEmpty()) Hint("Hidden apps never appear in search. None hidden.")
                hidden.forEach { pkg ->
                    SettingRow(byPkg[pkg]!!.label) {
                        TextButton(onClick = { edit { Prefs.hidden = Prefs.hidden - pkg } }) { Text("Unhide") }
                    }
                }
                AddRow("Hide an app") { picker = PickFor.HIDE }
            }
        }
    }

    picker?.let { mode ->
        val exclude = when (mode) {
            PickFor.PIN -> pinned.toSet() + hidden
            PickFor.HIDE -> hidden.toSet()
            PickFor.DELAY -> delays.map { it.first }.toSet()
            PickFor.LEFT, PickFor.RIGHT -> emptySet()
        }
        AppPickerDialog(mode.title, apps.filter { it.pkg !in exclude }, onDismiss = { picker = null }) { pkg ->
            edit {
                when (mode) {
                    PickFor.PIN -> Prefs.pinned = pinned + pkg
                    PickFor.HIDE -> { Prefs.hidden = Prefs.hidden + pkg; Prefs.pinned = Prefs.pinned - pkg }
                    PickFor.DELAY -> Prefs.setDelay(pkg, DelayRules.DEFAULT_SECS)
                    PickFor.LEFT -> Prefs.swipeLeftApp = pkg
                    PickFor.RIGHT -> Prefs.swipeRightApp = pkg
                }
            }
            picker = null
        }
    }
}
