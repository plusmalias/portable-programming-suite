package com.ppsuite.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch

/**
 * adb shell am broadcast -n com.ppsuite.app/.TestReceiver --es run setup
 * adb shell am broadcast -n com.ppsuite.app/.TestReceiver --es run "claude --version"
 * Output goes to logcat, tag PPSuite. Runs inside the app, so Android's real limits apply (unlike run-as).
 */
class TestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val cmd = intent.getStringExtra("run") ?: return
        if (cmd == "setup") return app.startSetup()
        app.scope.launch {
            val start = System.nanoTime()
            val code = runCatching { app.linux.run(listOf("/bin/sh", "-c", cmd)) { app.linux.log("| $it") } }
            app.linux.log("TEST exit=${code.getOrElse { it.toString() }} ms=${(System.nanoTime() - start) / 1_000_000}")
        }
    }
}
