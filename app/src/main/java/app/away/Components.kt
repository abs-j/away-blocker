package app.away

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------------------------
// Shared building blocks
// ---------------------------------------------------------------------------------------------

internal val PagePad = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)

@Composable
internal fun PageHeader(title: String, subtitle: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
    }
}

/** Rounded surface that groups related rows. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().animateContentSize(androidx.compose.animation.core.spring(stiffness = 400f)).glass(RoundedCornerShape(28.dp))
            .padding(vertical = 8.dp),
        content = content,
    )
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        letterSpacing = 1.2.sp,
    )
}

/** A row with a title, optional description and a trailing switch. The whole row toggles. */
@Composable
internal fun ToggleRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().pressScale(src, 0.985f)
            .toggleable(
                value = checked, enabled = enabled, role = Role.Switch, interactionSource = src, indication = null,
                onValueChange = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(it) },
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = awaySwitchColors())
    }
}

@Composable
internal fun awayChipColors() = androidx.compose.material3.FilterChipDefaults.filterChipColors(
    containerColor = Color.Transparent, labelColor = Glow.InkDim,
    selectedContainerColor = Glow.Indigo.copy(alpha = 0.40f), selectedLabelColor = Color.White,
)

@Composable
internal fun chipBorder(selected: Boolean) = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
    enabled = true, selected = selected, borderColor = Color.White.copy(alpha = 0.22f), selectedBorderColor = Glow.Indigo,
)

@Composable
internal fun awaySwitchColors() = androidx.compose.material3.SwitchDefaults.colors(
    checkedTrackColor = Glow.Indigo, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
    uncheckedTrackColor = Color.White.copy(alpha = 0.08f), uncheckedThumbColor = Glow.InkDim,
    uncheckedBorderColor = Color.White.copy(alpha = 0.18f),
)

/** A row with a title, optional value underneath and trailing actions. */
@Composable
internal fun SettingRow(title: String, value: String? = null, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        actions()
    }
}

@Composable
internal fun Hint(text: String) {
    Text(
        text, Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun AddRow(label: String, onClick: () -> Unit) {
    Text(
        "+  $label",
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)

/** Small rounded label, used for status and "urgent". */
@Composable
internal fun Pill(text: String, container: Color, content: Color) {
    Text(
        text,
        Modifier.clip(CircleShape).background(container).padding(horizontal = 12.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium, color = content,
    )
}

fun a11yEnabled(ctx: Context): Boolean {
    val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    val me = ComponentName(ctx, BlockerService::class.java).flattenToString()
    return s.split(':').any { it.equals(me, ignoreCase = true) }
}

fun listenerEnabled(ctx: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

fun appLabel(ctx: Context, pkg: String): String =
    runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }
        .getOrDefault(pkg)

internal fun fmtTime(min: Int) = "%02d:%02d".format(min / 60, min % 60)

internal fun clock(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

/** A bar for a limit: mint while there is room, amber near the end, rose once it is reached. */
@Composable
internal fun LimitBar(fraction: Float) {
    val f = fraction.coerceIn(0f, 1f)
    GlowBar(f, when { f >= 1f -> Glow.Rose; f > 0.75f -> Glow.Amber; else -> Glow.Mint })
}

@Composable
internal fun GlowBar(fraction: Float, c: Color) {
    val f by androidx.compose.animation.core.animateFloatAsState(
        fraction.coerceIn(0f, 1f), androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 80f), label = "bar",
    )
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
        Box(
            Modifier.fillMaxWidth(f).fillMaxHeight().clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.55f), c))),
        )
    }
}

/** Compact h:mm for the narrow bar labels. */
internal fun fmtHm(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "%d:%02d".format(m / 60, m % 60) else "${m}m"
}

internal fun fmtUse(ms: Long): String {
    val m = ms / 60_000
    return when {
        m >= 60 && m % 60 == 0L -> "${m / 60}h"
        m >= 60 -> "${m / 60}h ${m % 60}m"
        m >= 1 -> "${m}m"
        ms > 0 -> "<1m"
        else -> "0m"
    }
}

/** A searchable list of apps to pick one from. */
@Composable
internal fun AppPickerDialog(
    title: String,
    apps: List<AppEntry>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val matches = remember(q, apps) { Apps.search(apps, emptyMap(), q) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    placeholder = { Text("Search apps") }, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = 8.dp)) {
                    items(matches, key = { it.pkg }) { app ->
                        Text(
                            app.label,
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(app.pkg) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One [Feature] as a row: what it does, its switch, and what it is missing if it cannot work yet. [detail]
 * replaces the summary with the current setting, [onOpen] adds a tap target for its own page, and [extra]
 * holds options that only matter while it is on.
 */
@Composable
internal fun FeatureRow(
    f: Feature,
    on: Boolean,
    missing: Boolean,
    enabled: Boolean = true,
    detail: String? = null,
    openLabel: String? = null,
    onOpen: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        ToggleRow(f.title, detail ?: f.summary, on && enabled, enabled = enabled, onChange = onChange)
        if (on && enabled && (missing || onOpen != null || extra != null)) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
                if (missing && f.need != null) {
                    Text(
                        "Needs ${f.need.label.lowercase()} · Allow",
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { openNeed(ctx, f.need) }.padding(vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge, color = Glow.Amber,
                    )
                }
                if (onOpen != null && openLabel != null) {
                    Text(
                        "$openLabel  ›",
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onOpen).padding(vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    )
                }
                extra?.invoke(this)
            }
        }
    }
}

/** A row of chips where exactly one is picked. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceChips(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, label ->
            FilterChip(
                selected = selected == i, onClick = { onPick(i) },
                colors = awayChipColors(), border = chipBorder(selected == i),
                label = { Text(label, maxLines = 1, softWrap = false) },
            )
        }
    }
}

fun hasNeed(ctx: Context, need: Need?): Boolean = when (need) {
    null -> true
    Need.ACCESSIBILITY -> a11yEnabled(ctx)
    Need.NOTIFICATIONS -> listenerEnabled(ctx)
    Need.USAGE -> UsageTracker.hasAccess(ctx)
}

fun openNeed(ctx: Context, need: Need) = safeStart(
    ctx,
    Intent(
        when (need) {
            Need.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            Need.NOTIFICATIONS -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            Need.USAGE -> Settings.ACTION_USAGE_ACCESS_SETTINGS
        },
    ),
)
