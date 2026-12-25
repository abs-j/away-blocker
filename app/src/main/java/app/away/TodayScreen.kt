package app.away

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.outlined.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Today's screen time with a comment, then the week, then per-app time where limits are set. */
@Composable
fun TodayScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var access by remember { mutableStateOf(UsageTracker.hasAccess(ctx)) }
    var today by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var daily by remember { mutableStateOf<List<Long>>(emptyList()) }
    var limits by remember { mutableStateOf(Prefs.limits) }
    var limitsOn by remember { mutableStateOf(Prefs.isOn(Feature.DAILY_LIMITS)) }
    var blockedNow by remember { mutableStateOf(Prefs.blocked) }
    var dismissed by remember { mutableStateOf(Prefs.suggestDismissed) }
    var editing by remember { mutableStateOf<String?>(null) }
    val apps = rememberInstalledApps()
    val labels = remember(apps) { apps.associate { it.pkg to it.label } }
    val pickups = remember(Stats.version.intValue) { Stats.lastDays(1).last().pickups }

    // Query only while this tab is on screen. The seven daily totals are the expensive part, so they refresh
    // once a minute while today's per-app numbers refresh every ten seconds.
    val appActive = LocalAnimActive.current
    val pageOffset = LocalPageOffset.current
    val onScreen by remember { androidx.compose.runtime.derivedStateOf { kotlin.math.abs(pageOffset()) < 0.99f } }
    LaunchedEffect(appActive, onScreen, labels) {
        var round = 0
        // Limits and the distracting list can change on the Focus tab.
        limits = Prefs.limits; blockedNow = Prefs.blocked; limitsOn = Prefs.isOn(Feature.DAILY_LIMITS)
        // Starts the moment the tab comes into view, so the numbers are there as soon as you arrive.
        while (appActive && onScreen) {
            access = UsageTracker.hasAccess(ctx)
            if (access && labels.isNotEmpty()) withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                today = UsageTracker.usage(ctx, UsageTracker.dayStart(now), now)
                if (round % 6 == 0 || daily.isEmpty()) daily = UsageTracker.dailyTotals(ctx, 7, labels.keys, now)
                loaded = true
            }
            round++
            delay(10_000)
        }
    }

    editing?.let { pkg ->
        val existing = limits[pkg]
        var mins by remember(pkg) { mutableIntStateOf(existing ?: 30) }
        // Loosening a limit (higher, or removing it) takes a 30 second wait, like unlocking apps in Focus.
        var wait by remember(pkg) { mutableIntStateOf(if (existing != null) 30 else 0) }
        LaunchedEffect(pkg, wait) { if (wait > 0) { delay(1000); wait -= 1 } }
        val loosening = existing != null && mins > existing
        val locked = wait > 0 && loosening
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Daily limit for ${labels[pkg] ?: pkg}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fmtUse(mins * 60_000L), style = MaterialTheme.typography.headlineMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 60, 120).forEach { m ->
                            FilterChip(selected = mins == m, colors = awayChipColors(), border = chipBorder(mins == m), onClick = { mins = m }, label = { Text(fmtUse(m * 60_000L), maxLines = 1, softWrap = false) })
                        }
                    }
                    Row {
                        TextButton(onClick = { mins = (mins - 5).coerceAtLeast(5) }) { Text("-5m") }
                        TextButton(onClick = { mins = (mins + 5).coerceAtMost(12 * 60) }) { Text("+5m") }
                        if (pkg in limits) TextButton(enabled = wait == 0, onClick = {
                            Prefs.setLimit(pkg, null); limits = Prefs.limits; editing = null
                        }) { Text(if (wait > 0) "Remove in ${wait}s" else "Remove limit") }
                    }
                    Text(
                        if (existing != null) "Lowering a limit is instant. Raising or removing it takes 30 seconds."
                        else "The app is blocked for the rest of the day once you reach it.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(enabled = !locked, onClick = { Prefs.setLimit(pkg, mins); limits = Prefs.limits; limitsOn = true; editing = null }) {
                    Text(if (locked) "Set in ${wait}s" else "Set")
                }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }

    val rows = today.filterKeys { it in labels }.entries.sortedByDescending { it.value }.take(25)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!access) {
            item { PageHeader("Today", "Your screen time, app by app") }
            item {
                Panel {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Usage access needed", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Android only shares app usage with apps you allow. It stays on this phone.",
                            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                        )
                        Button(onClick = { safeStart(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Allow usage access") }
                    }
                }
            }
            return@LazyColumn
        }
        item {
            val day = remember(today, labels, blockedNow) { DaySummary.of(today, labels, blockedNow) }
            val total = day.total
            val yesterday = daily.getOrNull(daily.size - 2) ?: 0L
            val shown = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(total / 60_000L) {
                shown.animateTo((total / 60_000L).toFloat(), androidx.compose.animation.core.tween(1300, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 12.dp).staggerIn(0).cascade(0).glass(RoundedCornerShape(32.dp), 0.05f)
                    .background(Brush.verticalGradient(listOf(Glow.Violet.copy(alpha = 0.26f), Glow.Indigo.copy(alpha = 0.08f), Color.Transparent)))
                    .padding(24.dp),
            ) {
                Column {
                    Text("SCREEN TIME TODAY", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, letterSpacing = 1.6.sp)
                    Text(fmtUse((shown.value * 60_000L).toLong()), style = MaterialTheme.typography.displayLarge, color = cs.onSurface, maxLines = 1, softWrap = false)
                    // Empty until the first query lands, so it does not praise a zero that is still loading.
                    Roast.version.intValue
                    if (loaded) Roast.comment(ctx, day)?.let {
                        Text(it, Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("$pickups pickups", Modifier.glass(CircleShape, 0.08f).padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                        if (yesterday > 0) {
                            val lower = total <= yesterday
                            Text(
                                (if (lower) "↓ " else "↑ ") + "vs ${fmtUse(yesterday)} yesterday",
                                Modifier.glass(CircleShape, 0.08f).padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelLarge, color = if (lower) Glow.Mint else Glow.Amber,
                            )
                        }
                    }
                }
            }
        }
        if (daily.isNotEmpty()) {
            item {
                Panel(Modifier.staggerIn(1).cascade(1)) {
                    val max = (daily.maxOrNull() ?: 0L).coerceAtLeast(1L)
                    val fmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
                    val fullDay = remember { SimpleDateFormat("EEEE", Locale.getDefault()) }
                    val now = System.currentTimeMillis()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom,
                    ) {
                        daily.forEachIndexed { i, ms ->
                            val dayDate = Date(UsageTracker.dayStart(now, daily.size - 1 - i))
                            val day = fmt.format(dayDate)
                            Column(
                                Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${fullDay.format(dayDate)}: ${fmtUse(ms)}" },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(fmtHm(ms), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                                var grown by remember { mutableStateOf(false) }
                                LaunchedEffect(daily) { delay(120L + i * 70L); grown = true }
                                val barH by androidx.compose.animation.core.animateDpAsState(
                                    if (grown) maxOf(3L, 72L * ms / max).toInt().dp else 3.dp,
                                    androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 120f), label = "bar",
                                )
                                Box(
                                    Modifier.padding(vertical = 4.dp).width(20.dp).height(barH)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (i == daily.lastIndex) Brush.verticalGradient(listOf(Glow.Violet, Glow.Indigo))
                                            else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.07f))),
                                        ),
                                )
                                Text(day, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        val suggestions = Suggestions.pick(today, labels.keys, blockedNow, UsageTracker.neverBlock(ctx), dismissed)
        if (suggestions.isNotEmpty()) {
            item {
                Panel(Modifier.staggerIn(2).cascade(2)) {
                    Text("Add to distracting apps?", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
                    suggestions.forEach { (pkg, ms) ->
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                            Text(
                                "${labels[pkg] ?: pkg} took ${fmtUse(ms)} today. Block it while Focus is on?",
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                FilledTonalButton(onClick = { blockedNow = blockedNow + pkg; Prefs.blocked = blockedNow }) { Text("Add ${labels[pkg] ?: pkg}") }
                                TextButton(onClick = { dismissed = dismissed + pkg; Prefs.suggestDismissed = dismissed }) { Text("Not now") }
                            }
                        }
                    }
                }
            }
        }
        item { SectionLabel("Apps today") }
        item {
            Text(
                if (limitsOn) "Tap an app to set a daily limit." else "Daily limits are off. Setting one turns them on.",
                Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
        }
        if (rows.isEmpty()) {
            item { Hint("No app use recorded yet today.") }
        } else {
            item {
                Panel(Modifier.staggerIn(2).cascade(2)) {
                    rows.forEachIndexed { i, (pkg, ms) ->
                        val limit = limits[pkg]
                        Column(Modifier.fillMaxWidth().clickable(enabled = !UsageTracker.isNeverBlock(pkg)) { editing = pkg }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(labels[pkg] ?: pkg, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (UsageTracker.isNeverBlock(pkg)) {
                                        Text("  always available", style = MaterialTheme.typography.labelSmall, color = Glow.Mint, maxLines = 1, softWrap = false)
                                    }
                                }
                                Text(
                                    fmtUse(ms) + if (limit != null) " / ${fmtUse(limit * 60_000L)}" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (limit != null && ms >= limit * 60_000L) cs.error else cs.onSurfaceVariant,
                                )
                            }
                            if (limit != null) {
                                Spacer(Modifier.height(6.dp))
                                LimitBar(ms / (limit * 60_000f))
                            }
                        }
                        if (i < rows.lastIndex) Divider()
                    }
                }
            }
        }
        val unused = limits.keys.filter { it !in today }
        if (unused.isNotEmpty()) {
            item { SectionLabel("Other limits") }
            item {
                Panel {
                    unused.forEach { pkg ->
                        SettingRow(labels[pkg] ?: pkg, "Limit ${fmtUse(limits.getValue(pkg) * 60_000L)} a day") {
                            TextButton(onClick = { editing = pkg }) { Text("Edit") }
                        }
                    }
                }
            }
        }
        item { SectionLabel("Distracting apps") }
        item { WeekStats(System.currentTimeMillis()) }
    }
}

/** This week at a glance: a bar per day of distracting-app opens, then the key numbers. */
@Composable
private fun WeekStats(now: Long) {
    val cs = MaterialTheme.colorScheme
    val v = Stats.version.intValue
    val days = remember(v, now / 60_000) { Stats.lastDays(14, now) }
    val week = days.takeLast(7)
    val prev = days.take(7)
    val opens = week.sumOf { it.opens }
    val prevOpens = prev.sumOf { it.opens }
    val blocked = week.sumOf { it.blocked }
    val pickups = week.sumOf { it.pickups }
    val maxBar = maxOf(1, week.maxOf { it.opens })
    val dayFmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
    val dayName = remember { SimpleDateFormat("EEEE", Locale.getDefault()) }
    // Average over days that have any data, so the first week is not diluted by empty days.
    val tracked = week.count { it.opens > 0 || it.blocked > 0 || it.pickups > 0 }.coerceAtLeast(1)

    Panel {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("This week", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (prevOpens > 0) {
                val change = (opens - prevOpens) * 100 / prevOpens
                Pill(
                    if (change <= 0) "↓ ${-change}% opens" else "↑ $change% opens",
                    container = if (change <= 0) cs.primary else cs.surfaceContainerHigh,
                    content = if (change <= 0) cs.onPrimary else cs.onSurfaceVariant,
                )
            }
        }
        // Distracting-app opens per day, today highlighted.
        Row(
            Modifier.fillMaxWidth().height(110.dp).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            week.forEachIndexed { i, d ->
                Column(
                    Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${dayName.format(Date(d.start))}: ${d.opens} opens" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(if (d.opens > 0) "${d.opens}" else "", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Box(
                        Modifier.fillMaxWidth().height((6 + 64 * d.opens / maxBar).dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (i == week.lastIndex) cs.primary else cs.primary.copy(alpha = 0.35f)),
                    )
                    Text(dayFmt.format(Date(d.start)).take(1), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }
        Text(
            "Distracting-app opens per day",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
        Divider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            StatCell("Opens", "$opens", Modifier.weight(1f))
            StatCell("Blocked", "$blocked", Modifier.weight(1f))
            StatCell("Pickups a day", "${pickups / tracked}", Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}.padding(12.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), maxLines = 1, softWrap = false)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
