package app.away

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** A number you tap to change, with its allowed range. */
@Composable
internal fun NumberRow(title: String, value: Int, unit: String, range: IntRange, shown: String = "$value $unit", onSet: (Int) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    SettingRow(title) { TextButton(onClick = { editing = true }) { Text(shown) } }
    if (editing) {
        var text by remember { mutableStateOf("$value") }
        val n = text.toIntOrNull()?.takeIf { it in range }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { v -> text = v.filter(Char::isDigit).take(4) }, singleLine = true,
                    isError = n == null, suffix = { Text(unit) }, supportingText = { Text("${range.first} to ${range.last}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = { TextButton(enabled = n != null, onClick = { editing = false; n?.let(onSet) }) { Text("Set") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

/** A change that loosens a limit. It takes the same 30 seconds everywhere. */
internal class Loosen(val title: String, val text: String, val confirm: String, val act: () -> Unit)

@Composable
internal fun LoosenDialog(l: Loosen, onDone: () -> Unit) {
    var wait by remember(l) { mutableIntStateOf(30) }
    LaunchedEffect(l, wait) { if (wait > 0) { delay(1000); wait -= 1 } }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(l.title) },
        text = { Text(l.text) },
        confirmButton = { TextButton(enabled = wait == 0, onClick = { l.act(); onDone() }) { Text(if (wait > 0) "${l.confirm} in ${wait}s" else l.confirm) } },
        dismissButton = { TextButton(onClick = onDone) { Text("Keep it") } },
    )
}

/** Length and daily number of timed windows, a way to try the shield, and the points it keeps. */
@Composable
fun WindowsScreen() {
    var rev by remember { mutableIntStateOf(0) }
    var loosen by remember { mutableStateOf<Loosen?>(null) }
    val mins = remember(rev) { Prefs.windowMins }
    val cap = remember(rev) { Prefs.windowCap }
    val score = remember(rev) { Prefs.score }
    loosen?.let { LoosenDialog(it) { loosen = null; rev++ } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePad)) {
        PageHeader("Timed windows", "Getting past the pause opens an app for a set time. A banner counts down the last 30 seconds, then the pause returns.")
        Panel {
            NumberRow("Each open lasts", mins, "min", 1..120) { n ->
                val set = { Prefs.windowMins = n }
                if (n > mins) loosen = Loosen("Allow $n minutes?", "Each open would last longer than now.", "Allow", set) else { set(); rev++ }
            }
            Divider()
            NumberRow("Opens per app each day", cap, "a day", 0..50, if (cap == 0) "No limit" else "$cap a day") { n ->
                val set = { Prefs.windowCap = n }
                val looser = cap != 0 && (n == 0 || n > cap)
                if (looser) loosen = Loosen(if (n == 0) "Remove the daily limit?" else "Allow $n opens a day?", "Apps that are done for today could open again.", "Allow", set)
                else { set(); rev++ }
            }
            Hint("0 opens means no limit. Phone, Messages, Maps and Settings never have a window.")
        }
        SectionLabel("Points")
        Panel {
            SettingRow("${score.xp} points", "5 for closing an app at the pause, 10 when its time is up")
            SettingRow("${score.streak} in a row", "Times you stopped when a window ended")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BreaksScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var rev by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    LaunchedEffect(rev) {
        while (true) {
            val t = BlockerService.instance?.breakTimer()
            status = t?.status() ?: "Waiting for Accessibility"
            paused = t?.paused == true
            delay(1000)
        }
    }
    fun say(s: String?) { if (s != null) android.widget.Toast.makeText(ctx, s, android.widget.Toast.LENGTH_SHORT).show() }
    fun timer(f: (BreakTimer) -> String?) { BlockerService.instance?.breakTimer()?.let { say(f(it)) }; rev++ }
    val today = remember(Stats.version.intValue) { Stats.lastDays(1).last() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePad)) {
        PageHeader("Screen breaks", status)
        Panel {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { timer { it.startNow() } }) { Text("Start now") }
                    FilledTonalButton(onClick = { timer { it.test() } }) { Text("Try it") }
                    TextButton(onClick = { timer { it.restart() } }) { Text("Start over") }
                }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    if (!paused) Text("Pause for", style = MaterialTheme.typography.bodyMedium)
                    if (paused) TextButton(onClick = { timer { it.pause(0); null } }) { Text("Resume breaks") }
                    else listOf(15, 30, 60).forEach { m -> TextButton(onClick = { timer { it.pause(m); null } }) { Text("$m min") } }
                }
                Text(
                    "Today: ${today.breaksDone} done, ${today.breaksSkipped} skipped. ${Prefs.breakRun} in a row.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        }

        SectionLabel("Timing")
        Panel {
            BreakSetting.entries.forEachIndexed { i, s ->
                val v = remember(rev) { Prefs.breakValue(s) }
                NumberRow(s.title, v, s.unit, s.range) { Prefs.setBreakValue(s, it); rev++ }
                if (i < BreakSetting.entries.lastIndex) Divider()
            }
        }

        SectionLabel("Options")
        Panel {
            BreakOption.entries.forEachIndexed { i, o ->
                val isOn = remember(rev) { Prefs.breakOn(o) }
                ToggleRow(o.title, o.summary, isOn) { Prefs.setBreakOn(o, it); rev++ }
                if (o == BreakOption.CHIME && isOn) {
                    var volume by remember { mutableFloatStateOf(Prefs.chimeVolume.toFloat()) }
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Slider(
                            value = volume, onValueChange = { volume = it }, valueRange = 0f..100f,
                            onValueChangeFinished = { Prefs.chimeVolume = volume.toInt(); BreakTimer.play(volume.toInt()) },
                        )
                        Text(
                            "Play it", Modifier.clickable(role = Role.Button) { BreakTimer.play(volume.toInt()) }.padding(bottom = 12.dp),
                            style = MaterialTheme.typography.labelLarge, color = cs.primary,
                        )
                    }
                }
                if (i < BreakOption.entries.lastIndex) Divider()
            }
        }
        Text(
            "Breaks wait during calls, while the camera or microphone is in use, and while a launch pause is up. Only time you are using the phone counts.",
            Modifier.padding(horizontal = 4.dp, vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }
}
