package app.away

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** ChatGPT account, and what the comments know about you. */
@Composable
fun CommentsScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var email by remember { mutableStateOf(Prefs.chatEmail) }
    var model by remember { mutableStateOf(ChatGpt.model()) }
    var waiting by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var welcome by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Prefs.myName.orEmpty()) }
    var goals by remember { mutableStateOf(Prefs.goals) }
    var testing by remember { mutableStateOf(false) }
    var sample by remember { mutableStateOf("") }
    var withKey by remember { mutableStateOf(Prefs.commentsWithKey && Prefs.apiKey.isNotBlank()) }

    fun signedIn(problem: String) {
        waiting = false
        note = problem
        email = Prefs.chatEmail
        model = ChatGpt.model()
        name = Prefs.myName.orEmpty()
        if (email.isNotEmpty() && problem.isEmpty()) { Prefs.setOn(Feature.AI_COMMENTS, true); welcome = true }
    }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(PagePad)) {
        PageHeader("AI comments", "Lines about your day, and a new roast each time an app is paused")
        Panel {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (email.isEmpty()) {
                    Text("Use your ChatGPT plan", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Sign in on OpenAI's page. There is no API key, and usage counts towards your plan.",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    )
                    Button(onClick = { waiting = true; note = ""; ChatGpt.signIn(ctx) { signedIn(it) } }) { Text("Continue with ChatGPT") }
                    if (waiting) Text("Finish in the browser, then come back here.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("Using ChatGPT plan", style = MaterialTheme.typography.titleMedium)
                    Text(email, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    FilledTonalButton(onClick = { picking = true }) { Text("Model: ${model?.name ?: "chosen on first use"}") }
                    TextButton(onClick = { leaving = true }) { Text("Sign out") }
                }
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodyMedium, color = cs.error)
            }
        }

        if (email.isEmpty() && Prefs.apiKey.isNotBlank()) {
            Panel(Modifier.padding(top = 12.dp)) {
                ToggleRow("Use my AI key instead", "The one from AI triage, at your provider's price", withKey) {
                    withKey = it
                    Prefs.commentsWithKey = it
                    if (it) Prefs.setOn(Feature.AI_COMMENTS, true)
                }
            }
        }

        SectionLabel("About you")
        Panel {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; Prefs.myName = it.trim() }, label = { Text("Your name") },
                    singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = goals, onValueChange = { goals = it; Prefs.goals = it.trim() }, label = { Text("What you want instead") },
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (email.isNotEmpty() || withKey) {
            SectionLabel("Try it")
            Panel {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (sample.isNotEmpty()) Text(sample, style = MaterialTheme.typography.titleMedium)
                    val last = Prefs.aiProblem
                    if (sample.isEmpty() && last.isNotEmpty()) {
                        Text("Last attempt: $last. A built-in line was shown instead.", style = MaterialTheme.typography.bodyMedium, color = cs.error)
                    }
                    FilledTonalButton(enabled = !testing, onClick = {
                        testing = true
                        Roast.test(ctx) { text, problem -> testing = false; sample = text ?: problem }
                    }) { Text(if (testing) "Writing…" else "Write one now") }
                }
            }
        }

        Text(
            "Each line sends OpenAI, or your key's provider, your name and goals, the time and date, total phone time and pickups, and the minutes for your distracting apps " +
                "and the app you are opening, for today and the last 7 days. A roast adds how often you opened that app today, when you last left it, " +
                "and the challenges you solved. Private apps and all other apps are never named. " +
                "The lock screen always uses the built-in lines.",
            Modifier.padding(horizontal = 4.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }

    if (welcome) AlertDialog(
        onDismissRequest = { welcome = false },
        title = { Text("You're using your ChatGPT plan") },
        text = { Text("Comments in Away now use your ChatGPT plan. Manage usage in your ChatGPT settings, under Usage.") },
        confirmButton = { TextButton(onClick = { welcome = false }) { Text("Got it") } },
    )
    if (leaving) {
        fun out(everything: Boolean) {
            leaving = false
            ChatGpt.signOut(everything) { note = it; email = Prefs.chatEmail; sample = "" }
        }
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Sign out of ChatGPT?") },
            text = { Text("Comments go back to the built-in lines. Forget the account if you want to use a different one.") },
            confirmButton = { TextButton(onClick = { out(false) }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { out(true) }) { Text("Sign out and forget") } },
        )
    }
    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text("Model") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Smaller models answer faster.", style = MaterialTheme.typography.bodyMedium)
                ChatGpt.models().forEach { m -> TextButton(onClick = { ChatGpt.choose(m); model = m; picking = false }) { Text(m.name) } }
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
    )
}
