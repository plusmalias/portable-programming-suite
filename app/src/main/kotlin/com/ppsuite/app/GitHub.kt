package com.ppsuite.app

import com.ppsuite.core.GitFailure
import com.ppsuite.core.GitProblem
import com.ppsuite.core.GitText
import com.ppsuite.core.Output
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface GitHubAccount {
    data object Checking : GitHubAccount
    data object SignedOut : GitHubAccount
    data class SignedIn(val login: String) : GitHubAccount
    data class Unknown(val why: String) : GitHubAccount
}

/** GitHub's own command line tool. It keeps the sign-in itself; this app never reads it. */
class GitHub(private val app: App) {
    private val _account = MutableStateFlow<GitHubAccount>(GitHubAccount.Checking)
    val account: StateFlow<GitHubAccount> = _account

    private fun gh(cwd: String, vararg a: String): Output = app.linux.capture(listOf("gh") + a, cwd, mapOf("GH_PROMPT_DISABLED" to "1", "NO_COLOR" to "1", "GH_NO_UPDATE_NOTIFIER" to "1"))
    private fun ok(o: Output): String {
        if (o.code == 4) { _account.value = GitHubAccount.SignedOut; throw GitFailure(GitProblem.SIGN_IN, "Sign in to GitHub first.") }
        if (o.code != 0) throw GitText.explain(o.error.ifBlank { o.text })
        return o.text.trim()
    }

    fun check() = app.scope.launch {
        _account.value = runCatching { gh("/root", "api", "user", "--jq", ".login") }.fold({ o ->
            when (o.code) { 0 -> GitHubAccount.SignedIn(o.text.trim()); 4 -> GitHubAccount.SignedOut; else -> GitHubAccount.Unknown(GitText.explain(o.error).message.orEmpty()) }
        }, { GitHubAccount.Unknown(it.message ?: "GitHub's tool didn't start") })
    }

    fun signOut(login: String) = app.scope.launch { gh("/root", "auth", "logout", "--hostname", "github.com", "--user", login); check() }

    /** Makes a repository from a project and uploads its commits. Returns its address. */
    fun createRepository(project: String, name: String, private: Boolean): String =
        ok(gh(Projects.guest(project), "repo", "create", name, if (private) "--private" else "--public", "--source", ".", "--remote", "origin", "--push")).lines().firstOrNull { it.startsWith("https://") }.orEmpty()

    fun openPullRequest(project: String, branch: String, title: String, body: String): String =
        ok(gh(Projects.guest(project), "pr", "create", "--head", branch, "--title", title, "--body", body)).lines().lastOrNull { it.startsWith("https://") }.orEmpty()

    companion object {
        /** Signs in through the browser, then lets git use that sign-in. Stays open if something went wrong, so it can be read. */
        val SIGN_IN = listOf("/bin/bash", "-lc", "gh auth login --hostname github.com --git-protocol https --web --scopes workflow && gh auth setup-git --hostname github.com || { echo; read -rp 'That did not work. Press Enter to go back. '; }")
        private val CODE = Regex("""one-time code: ([A-Z0-9]{4}-[A-Z0-9]{4})""")
        fun code(screen: String) = CODE.findAll(screen).lastOrNull()?.groupValues?.get(1)
    }
}
