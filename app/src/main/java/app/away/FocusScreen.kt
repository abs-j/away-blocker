package app.away

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * The Focus switch, then every [Feature] with its own switch, grouped by when it applies. Anything with more to
 * set up opens its own page, so this stays a list you can read at a glance.
 */
@Composable
fun FocusScreen(openPage: SubPage?, onOpen: (SubPage) -> Unit, onOpenTab: (Int) -> Unit, onRunSetup: () -> Unit = {}) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Bumped after every change so the rows below read their settings again.
    var rev by remember { mutableIntStateOf(0) }
    val on = remember(rev) { Feature.entries.associateWith { Prefs.isOn(it) } }
    val focus = remember(rev) { FocusState.of(Prefs.enabled, Prefs.isOn(Feature.BLOCK_APPS), Prefs.isOn(Feature.HOLD_ALERTS)) }
    fun applyFocus(s: FocusState) {
        Prefs.enabled = s.on
        Prefs.setOn(Feature.BLOCK_APPS, s.hide)
        Prefs.setOn(Feature.HOLD_ALERTS, s.hold)
        TriageListener.syncNow()
        rev++
    }
    var sched by remember { mutableStateOf(Prefs.scheduleEnabled) }
    var start by remember { mutableIntStateOf(Prefs.startMin) }
    var end by remember { mutableIntStateOf(Prefs.endMin) }
    var countdown by remember { mutableIntStateOf(0) }
    // Which schedule time is being edited: 0 none, 1 start, 2 end, 3 and 4 lockout start and end.
    var picking by remember { mutableIntStateOf(0) }
    var missing by remember { mutableStateOf(Need.entries.filterNot { hasNeed(ctx, it) }.toSet()) }
    var a11yRunning by remember { mutableStateOf(BlockerService.instance != null) }
    var loosen by remember { mutableStateOf<Loosen?>(null) }

    // Refresh once a second, but only while Away is actually on screen.
    val screenOn = LocalAnimActive.current
    // Other tabs and pages change some of the same settings, so read them again on the way back.
    val pageOffset = LocalPageOffset.current
    val onScreen by remember { androidx.compose.runtime.derivedStateOf { kotlin.math.abs(pageOffset()) < 0.99f } }
    LaunchedEffect(openPage, onScreen) { rev++ }
    LaunchedEffect(screenOn) {
        while (screenOn) {
            now = System.currentTimeMillis()
            missing = Need.entries.filterNot { hasNeed(ctx, it) }.toSet()
            a11yRunning = BlockerService.instance != null
            delay(1000)
        }
    }
    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
            if (countdown == 0) Prefs.unlockUntil = System.currentTimeMillis() + 10 * 60_000L
        }
    }

    if (picking != 0) {
        TimeDialog(
            title = when (picking) { 1 -> "Focus starts at"; 2 -> "Focus ends at"; 3 -> "Lockout starts at"; else -> "Lockout ends at" },
            minutes = when (picking) { 1 -> start; 2 -> end; 3 -> Prefs.lockFrom; else -> Prefs.lockTo },
            onPick = { m ->
                when (val p = picking) {
                    1 -> { start = m; Prefs.startMin = m }
                    2 -> { end = m; Prefs.endMin = m }
                    else -> loosen = Loosen("Change lockout hours?", "${if (p == 3) "They would start" else "They would end"} at ${fmtTime(m)}.", "Change") {
                        if (p == 3) Prefs.lockFrom = m else Prefs.lockTo = m
                    }
                }
                TriageListener.syncNow(); picking = 0
            },
            onDismiss = { picking = 0 },
        )
    }
    loosen?.let { LoosenDialog(it) { loosen = null; rev++ } }

    val running = Blocking.isFocusOn(now) && focus.on
    val paused = Blocking.isPaused(now)
    val status = when {
        !focus.on -> "Off"
        !running -> "Starts at ${fmtTime(start)}"
        else -> listOfNotNull(
            "Apps blocked".takeIf { focus.hide && !paused },
            "Unlocked until ${clock(Prefs.unlockUntil)}".takeIf { focus.hide && paused },
            "Notifications held".takeIf { focus.hold },
        ).joinToString(" · ")
    }

    @Composable
    fun row(f: Feature) {
        val isOn = on.getValue(f)
        val set = { v: Boolean -> Prefs.setOn(f, v); rev++; Unit }
        val lacks = f.need in missing
        // A child is only usable while every switch above it is on.
        val usable = generateSequence(f.parent) { it.parent }.all { on.getValue(it) }
        fun turnOff(title: String, text: String) { loosen = Loosen(title, text, "Turn off") { set(false) } }
        when (f) {
            Feature.BLOCK_APPS -> {
                val n = remember(rev) { Prefs.blocked.count { pkg -> runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess } }
                FeatureRow(f, isOn, lacks, openLabel = "$n app${if (n == 1) "" else "s"} chosen", onOpen = { onOpen(SubPage.DISTRACTING) }, onChange = { applyFocus(focus.withHide(it)) })
            }
            Feature.HOLD_ALERTS -> FeatureRow(f, isOn, lacks, onChange = { applyFocus(focus.withHold(it)) })
            Feature.URGENT_ALERTS -> FeatureRow(f, isOn, false, enabled = usable, openLabel = "VIPs and rules", onOpen = { onOpen(SubPage.TRIAGE) }, onChange = set)
            Feature.AI_TRIAGE -> {
                val hasKey = remember(rev) { Prefs.apiKey.isNotBlank() }
                FeatureRow(
                    f, isOn && hasKey, false, enabled = usable,
                    detail = if (hasKey) null else "Optional. Needs your own API key",
                    openLabel = "Key and private apps", onOpen = { onOpen(SubPage.TRIAGE) },
                    onChange = { if (it && !hasKey) onOpen(SubPage.TRIAGE) else set(it) },
                )
            }
            Feature.DAILY_LIMITS -> {
                val n = remember(rev) { Prefs.limits.size }
                FeatureRow(
                    f, isOn, lacks,
                    openLabel = if (n == 0) "Set one from Today" else "$n limit${if (n == 1) "" else "s"} set", onOpen = { onOpenTab(TAB_TODAY) },
                    // Same 30 second wait as loosening a single limit, so this is not a way around it.
                    onChange = { if (!it && n > 0) turnOff("Turn off daily limits?", "Apps over their limit open again. Your limits are kept for when you turn this back on.") else set(it) },
                )
            }
            Feature.LAUNCH_DELAY -> {
                val n = remember(rev) { Prefs.delays.count { it.value > 0 } }
                FeatureRow(f, isOn, lacks, openLabel = if (n == 0) "Choose apps" else "$n app${if (n == 1) "" else "s"} paused", onOpen = { onOpen(SubPage.DISTRACTING) }, onChange = {
                    // With timed windows on, this also holds the daily number of opens.
                    if (!it && on.getValue(Feature.TIMED_WINDOWS)) turnOff("Turn off launch pauses?", "Timed windows and their daily limit stop too.") else set(it)
                }) {
                    val sample = Prefs.delays.keys.firstOrNull() ?: Prefs.blocked.firstOrNull()
                    if (a11yRunning && sample != null) Text(
                        "Try it  ›",
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { BlockerService.instance?.previewShield(sample) }.padding(vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge, color = cs.primary,
                    )
                }
            }
            Feature.CHALLENGE -> FeatureRow(f, isOn, false, enabled = usable, onChange = set)
            Feature.TIMED_WINDOWS -> {
                val label = remember(rev) { "${Prefs.windowMins} min each, " + if (Prefs.windowCap == 0) "no daily limit" else "${Prefs.windowCap} a day" }
                FeatureRow(f, isOn, false, enabled = usable, openLabel = label, onOpen = { onOpen(SubPage.WINDOWS) }, onChange = {
                    if (!it) turnOff("Turn off timed windows?", "Apps that are done for today could open again.") else set(it)
                })
            }
            Feature.LOCKOUT -> FeatureRow(
                f, isOn, lacks, detail = if (isOn) "Distracting apps stay shut ${fmtTime(Prefs.lockFrom)} to ${fmtTime(Prefs.lockTo)}, with no unlock" else null,
                onChange = { if (!it) turnOff("Turn off lockout hours?", "Distracting apps open at night again.") else set(it) },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { picking = 3 }) { Text("From ${fmtTime(Prefs.lockFrom)}") }
                    FilledTonalButton(onClick = { picking = 4 }) { Text("To ${fmtTime(Prefs.lockTo)}") }
                }
            }
            Feature.BREAKS -> FeatureRow(f, isOn, lacks, openLabel = "Timing and options", onOpen = { onOpen(SubPage.BREAKS) }, onChange = {
                set(it); BlockerService.instance?.breakTimer()
            })
            Feature.UNLOCK_PAUSE -> FeatureRow(f, isOn, lacks, onChange = set) {
                ChoiceChips(listOf("Every unlock", "Only in Focus"), if (Prefs.pauseFocusOnly) 1 else 0) { Prefs.pauseFocusOnly = it == 1; rev++ }
            }
            Feature.HOME_TIME, Feature.LOCK_TIME -> FeatureRow(f, isOn, lacks, onChange = set)
            Feature.COMMENTS -> FeatureRow(f, isOn, lacks, onChange = set) {
                ChoiceChips(Tone.entries.map { it.label }, Prefs.tone.ordinal) { Prefs.tone = Tone.entries[it]; rev++ }
            }
            Feature.AI_COMMENTS -> {
                val signedIn = remember(rev) { Roast.hasAi() }
                FeatureRow(
                    f, isOn && signedIn, false, enabled = usable,
                    detail = if (signedIn) null else "Optional. Sign in with ChatGPT, or use your AI key",
                    openLabel = "Account, name and goals", onOpen = { onOpen(SubPage.COMMENTS) },
                    onChange = { if (it && !signedIn) onOpen(SubPage.COMMENTS) else set(it) },
                )
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePad),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        // Android sometimes leaves the service stopped after an update; only a restart of it helps.
        AnimatedVisibility(Need.ACCESSIBILITY in missing || !a11yRunning) {
            Card(
                Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Need.ACCESSIBILITY in missing) {
                        PermRow("Away can't block anything yet", "Turn on Accessibility for Away.") { openNeed(ctx, Need.ACCESSIBILITY) }
                        Text(
                            "Switch greyed out? Open App info below, tap the three-dot menu, choose Allow restricted settings.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        PermRow("Away has stopped running", "Turn it off and on again in Accessibility, or restart the phone.", action = "Open") { openNeed(ctx, Need.ACCESSIBILITY) }
                    }
                }
            }
        }

        // Both apps would cover the same launch and ask for a break.
        val old = remember(onScreen, screenOn) { ctx.packageManager.getLaunchIntentForPackage("local.screenbreak.fresh") }
        if (old != null) Panel {
            SettingRow("ScreenBreak now lives in Away", "Turn off its shield and breaks, or you will see both") {
                TextButton(onClick = { safeStart(ctx, old) }) { Text("Open it") }
            }
        }

        // The one control you use every day.
        val dot by rememberLoop(0.35f, 1f, 1100)
        Column(
            Modifier.fillMaxWidth().staggerIn(0).cascade(0)
                .glass(RoundedCornerShape(32.dp), 0.05f)
                .background(Brush.verticalGradient(listOf(Glow.Indigo.copy(alpha = if (running) 0.34f else 0.10f), Glow.Violet.copy(alpha = 0.06f), Color.Transparent)))
                .animateContentSize(androidx.compose.animation.core.spring(stiffness = 400f)),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(focus.on, role = Role.Switch, onValueChange = { applyFocus(focus.withMaster(it)) })
                    .padding(start = 24.dp, end = 20.dp, top = 22.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Focus", style = MaterialTheme.typography.headlineMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).graphicsLayer { alpha = if (running) dot else 0.5f }.clip(CircleShape).background(if (running) Glow.Mint else cs.onSurfaceVariant))
                        Text(status, style = MaterialTheme.typography.bodyMedium, color = if (running) cs.onSurface else cs.onSurfaceVariant)
                    }
                }
                Switch(checked = focus.on, onCheckedChange = null, colors = awaySwitchColors(), modifier = Modifier.scale(1.25f))
            }
            Divider()
            ToggleRow(
                "Daily schedule",
                if (sched && start == end) "Start and end are the same, so Focus never runs"
                else if (sched) "Runs ${fmtTime(start)} to ${fmtTime(end)} while Focus is on" else "Off. Focus runs until you turn it off",
                sched,
            ) { sched = it; Prefs.scheduleEnabled = it; TriageListener.syncNow() }
            AnimatedVisibility(sched, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { picking = 1 }) { Text("From ${fmtTime(start)}") }
                    FilledTonalButton(onClick = { picking = 2 }) { Text("To ${fmtTime(end)}") }
                }
            }
            // Unlock, only while apps are actually being blocked.
            AnimatedVisibility(running && focus.hide && (!paused || countdown > 0), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column {
                    Divider()
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (countdown > 0) {
                            GlowBar(1f - countdown / 30f, Glow.Indigo)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Unlocking in ${countdown}s", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { countdown = 0 }) { Text("Cancel") }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Need a blocked app? Wait 30 seconds, get 10 minutes.", Modifier.weight(1f).padding(end = 12.dp),
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                )
                                FilledTonalButton(onClick = { countdown = 30 }) { Text("Unlock") }
                            }
                        }
                    }
                }
            }
        }

        FeatureGroup.entries.forEachIndexed { g, group ->
            SectionLabel(group.title)
            Panel(Modifier.staggerIn(g + 1).cascade(g + 1)) {
                val rows = Feature.of(group)
                rows.forEachIndexed { i, f ->
                    row(f)
                    if (i < rows.lastIndex) Divider()
                }
            }
        }

        var about by remember { mutableStateOf(false) }
        if (about) AboutDialog(onDismiss = { about = false }, onRunSetup = { about = false; onRunSetup() })
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = { about = true }) { Text("About") }
            TextButton(onClick = {
                safeStart(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null)))
            }) { Text("App info") }
            TextButton(onClick = { safeStart(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery settings") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, minutes: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = androidx.compose.material3.rememberTimePickerState(minutes / 60, minutes % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { androidx.compose.material3.TimePicker(state) } },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit, onRunSetup: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AppMark(56) },
        title = { Text("Away $version") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Spend less time on your phone, without missing what matters.")
                Text(
                    "Everything stays on your phone unless you add AI. Your own AI key sends notification text to that provider, " +
                        "with numbers, emails and links removed. Signing in to ChatGPT sends your screen time to OpenAI to write comments.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { safeStart(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PROJECT_URL))) }) { Text("Website") }
                    TextButton(onClick = onRunSetup) { Text("Run setup again") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

const val PROJECT_URL = "https://github.com/abs-j/away-blocker"

@Composable
private fun PermRow(title: String, why: String, action: String = "Enable", onOpen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(why, style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = onOpen) { Text(action) }
    }
}
