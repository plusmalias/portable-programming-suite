package com.ppsuite.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ppsuite.app.BuildConfig
import com.ppsuite.app.Edition

/** What the app does with the person's things, in plain words. Keep it true: Google Play holds the app to it. */
private val POLICY: List<Pair<String, String>> = listOfNotNull(
    "What PP Suite keeps" to "Your projects, chats, settings and sign-ins stay in the app's private storage on this phone. The maker of PP Suite has no server and receives nothing: there are no ads, no tracking and no crash reports.",
    "What goes to Anthropic" to "When you chat or run a swarm, Claude Code sends Anthropic your messages, the photos you attach, and the files and command results it needs for the answer. Your Claude account's own terms and privacy settings apply to that. PP Suite never sees your password.",
    (if (Edition.antigravity != null) "What goes to Google" to "Only if you set up Antigravity: what its agents work on goes to Google, under your Google account's terms." else null),
    "What goes to GitHub" to "Only when you clone, pull, push or open a pull request, and only for that project. The sign-in is kept by GitHub's own tool on this phone.",
    "Your voice" to "When you tap the microphone, your phone's speech service turns speech into text. Some phones do that online. PP Suite doesn't record or keep the sound.",
    "Programs you run" to "Your own projects, and commands you or an agent run in them, can use the internet like on any computer.",
    "Deleting it" to "Deleting a project removes it with its chats. Uninstalling PP Suite removes everything it kept. Backups you saved elsewhere are yours to delete.",
)

@Composable
fun PrivacyScreen(modifier: Modifier, back: () -> Unit) {
    val context = LocalContext.current
    Column(modifier) {
        ScreenHeader("Privacy", back)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for ((title, text) in POLICY) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(title, style = MaterialTheme.typography.titleSmall); Text(text, style = MaterialTheme.typography.bodyMedium) }
            if (BuildConfig.PRIVACY_URL.isNotEmpty()) TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_URL))) } }, contentPadding = PaddingValues(0.dp)) { Text("Read it on the web") }
        }
    }
}

/** Whether there is somewhere for a report to go. */
val canReport get() = BuildConfig.REPORT_EMAIL.isNotEmpty()

/** Lets the person tell the maker of the app about an answer that shouldn't have been given. Nothing goes until they send the mail. */
@Composable
fun ReportDialog(answer: String, close: () -> Unit) {
    val context = LocalContext.current
    val reasons = listOf("Harmful or dangerous", "Hateful or sexual", "Wrong in a way that could hurt someone", "Something else")
    var reason by remember { mutableStateOf(reasons[0]) }
    var note by remember { mutableStateOf("") }
    var include by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Report this answer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in reasons) Row(Modifier.fillMaxWidth().selectable(r == reason, role = Role.RadioButton) { reason = r }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(r == reason, null); Spacer(Modifier.width(10.dp)); Text(r) }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Anything to add (optional)") }, maxLines = 4)
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(include, { include = it }); Text("Include the answer. It may hold parts of your project") }
                if (failed) Text("No mail app is set up on this phone. Write to ${BuildConfig.REPORT_EMAIL}.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({ if (mail(context, reason, note, if (include) answer else null)) close() else failed = true }) { Text("Continue in mail") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

private fun mail(c: Context, reason: String, note: String, answer: String?): Boolean {
    val body = listOfNotNull("Reason: $reason", note.trim().ifEmpty { null }, "PP Suite ${BuildConfig.VERSION_NAME}", answer?.let { "The answer:\n${it.take(4000)}" }).joinToString("\n\n")
    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(BuildConfig.REPORT_EMAIL)).putExtra(Intent.EXTRA_SUBJECT, "PP Suite: a reported AI answer").putExtra(Intent.EXTRA_TEXT, body)
    return runCatching { c.startActivity(i) }.isSuccess
}
