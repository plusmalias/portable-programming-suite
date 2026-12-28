package com.ppsuite.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.FileObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.linux.Step
import com.ppsuite.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    private var links: FileObserver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        openFrom(intent)
        setContent {
            val appSettings by app.settings.state.collectAsStateWithLifecycle()
            Theme(appSettings.theme) { Surface(Modifier.fillMaxSize()) { Main() } }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openFrom(intent) }
    private fun openFrom(i: Intent?) { i?.getStringExtra("project")?.let { app.openProject.value = it; i.removeExtra("project") } }
    override fun onStart() { super.onStart(); app.visible = true }
    override fun onStop() { app.visible = false; app.keepTyping(); super.onStop() }

    @Composable
    private fun Main() {
        val setup by app.linux.state.collectAsStateWithLifecycle()
        var route by rememberSaveable { mutableStateOf("projects") }
        /** Where Back goes from shared utility screens (GitHub, Antigravity, Tools, Terminal, Settings). */
        var from by rememberSaveable { mutableStateOf("projects") }
        val wanted by app.openProject.collectAsStateWithLifecycle()
        LaunchedEffect(wanted, setup.ready) {
            val w = wanted ?: return@LaunchedEffect
            if (setup.ready && w in withContext(Dispatchers.IO) { app.projects.names() }) route = "p/$w"
            app.openProject.value = null
        }
        LaunchedEffect(setup.ready) { if (links == null) watchLinks() }
        val m = Modifier.fillMaxSize().safeDrawingPadding()
        val home = { route = "projects" }
        val backToOrigin = {
            route = if (route == "privacy") "settings" else if (route in setOf("github", "antigravity", "tools", "terminal", "settings") && from != route) from else "projects"
        }
        fun goSub(dest: String) {
            from = route
            route = dest
        }
        BackHandler(route != "projects") { backToOrigin() }
        when {
            !setup.ready -> SetupScreen(app, m)
            route == "login" -> SignInScreen(m, home) { console -> route = if (console) "login-console" else "login-plan" }
            route.startsWith("login-") -> TerminalScreen(app, route, "/root", m, listOf("claude", "auth", "login", if (route == "login-console") "--console" else "--claudeai")) { app.checkAccount(); home() }
            route == "privacy" -> PrivacyScreen(m) { route = "settings" }
            route == "terminal" -> Column(m) {
                ScreenHeader("Terminal", back = { route = from })
                TerminalScreen(app, "home", "/root", Modifier.weight(1f).fillMaxWidth())
            }
            route == "github" -> GitHubScreen(app, m) { route = from }
            route == "antigravity" -> AntigravityScreen(app, m) { route = from }
            route == "tools" -> ToolkitsScreen(app, m, back = { route = from })
            route == "settings" -> SettingsScreen(app, m, { route = "privacy" }) { route = from }
            route.startsWith("p/") -> ProjectScreen(
                app = app,
                name = route.removePrefix("p/"),
                modifier = m,
                back = home,
                signIn = { route = "login" },
                gitHub = { goSub("github") },
                antigravity = { goSub("antigravity") },
                tools = { goSub("tools") },
                settings = { goSub("settings") },
            )
            else -> ProjectsScreen(
                app = app,
                modifier = m,
                open = { route = "p/$it" },
                signIn = { route = "login" },
                terminal = { goSub("terminal") },
                tools = { goSub("tools") },
                gitHub = { goSub("github") },
                antigravity = { goSub("antigravity") },
                settings = { goSub("settings") },
            )
        }
    }

    /** Claude Code signs in on Anthropic's own page either way. */
    @Composable
    private fun SignInScreen(modifier: Modifier, back: () -> Unit, start: (console: Boolean) -> Unit) = Column(modifier) {
        ScreenHeader("Sign in to Claude", back)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Claude Code opens Anthropic's page in your browser. PP Suite never sees your password.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({ start(false) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Use my Claude plan") }
            Text("Pro, Max, Team or Enterprise. Uses your plan's limits.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ start(true) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Use an Anthropic Console account") }
            Text("Pays for what you use, as with an API key.", style = MaterialTheme.typography.bodySmall)
        }
    }

    override fun onResume() { super.onResume(); watchLinks() }
    override fun onPause() { links?.stopWatching(); links = null; super.onPause() }

    /** Opens links that programs inside Linux pass to xdg-open, only while the app is on screen. */
    private fun watchLinks() {
        val home = File(app.linux.rootfs, "root")
        if (!home.isDirectory) return
        @Suppress("DEPRECATION")
        links = object : FileObserver(home.path, MOVED_TO) {
            override fun onEvent(event: Int, name: String?) {
                if (name != ".open-url") return
                val uri = runCatching { Uri.parse(File(home, name).readText().trim()) }.getOrNull() ?: return
                if (uri.scheme != "https" && uri.scheme != "http") return
                runOnUiThread { runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) } }
            }
        }.also { it.startWatching() }
    }

    @Composable
    private fun SetupScreen(app: App, modifier: Modifier) {
        val s by app.linux.state.collectAsStateWithLifecycle()
        val list = rememberLazyListState()
        LaunchedEffect(s.log.size) { if (s.log.isNotEmpty()) list.scrollToItem(s.log.size - 1) }
        Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Portable Programming Suite", style = MaterialTheme.typography.headlineSmall)
            if (s.outdated) Text("This update of PP Suite brings newer tools. Your projects, chats and sign-ins stay as they are.")
            for (step in Edition.steps) Text(
                (if (step in s.done) "✓ " else if (step == s.running) "… " else "○ ") + step.label +
                    if (step == Step.CHECK && s.version != null) ": ${s.version}" else ""
            )
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (s.running == null) Button({ app.startSetup() }) { Text(if (s.error != null) "Try again" else if (s.outdated) "Update" else Edition.SETUP_NOTE) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), list) { items(s.log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) } }
        }
    }
}
