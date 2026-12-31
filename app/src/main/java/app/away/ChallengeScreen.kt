package app.away

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

/** How much use one solved challenge buys, and the points it keeps. */
@Composable
fun ChallengeScreen() {
    var rev by remember { mutableIntStateOf(0) }
    var loosen by remember { mutableStateOf<Loosen?>(null) }
    val mins = remember(rev) { Prefs.challengeMins }
    val score = remember(rev) { Prefs.score }
    loosen?.let { LoosenDialog(it) { loosen = null; rev++ } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePad)) {
        PageHeader("Challenge", "Solve a puzzle to open a distracting app, and another each time you have used it for this long. A banner counts down the last 30 seconds.")
        Panel {
            NumberRow("New challenge every", mins, "min", 1..120) { n ->
                val set = { Prefs.challengeMins = n }
                if (n > mins) loosen = Loosen("Allow $n minutes?", "You could use an app for longer between challenges.", "Allow", set) else { set(); rev++ }
            }
            Hint("Only time in the app counts. Leaving for under a minute carries on where you were. Phone, Messages, Maps and Settings never ask.")
        }
        SectionLabel("Points")
        Panel {
            SettingRow("${score.xp} points", "5 for closing an app at the challenge, 10 when its time is up")
            SettingRow("${score.streak} in a row", "Times you stopped when your time was up")
        }
    }
}
