package com.ppsuite.core

/** What a finished command printed. */
class Output(val code: Int, val text: String, val error: String)

data class Commit(val hash: String, val author: String, /** Seconds. */ val time: Long, val subject: String)
/** [remote] is set for a branch that so far only exists on that remote. */
data class Branch(val name: String, val current: Boolean = false, val remote: String? = null)
data class FileDiff(val path: String, val lines: List<DiffLine>)

/** Where the project stands. [branch] is null when an old commit is checked out instead of a branch. */
data class Head(val branch: String? = null, val hasCommits: Boolean = false, val upstream: String? = null, val ahead: Int = 0, val behind: Int = 0)
data class Remote(val name: String, val url: String) {
    val label get() = GitText.remoteLabel(url)
    val isGitHub get() = label.startsWith("github.com/")
}
data class RepoState(val head: Head, val changes: List<Change>, val remote: Remote?, /** Commits that exist only on this phone. */ val unpushed: Int) {
    val conflicts get() = changes.any { it.kind == Change.Kind.CONFLICT }
}

enum class GitProblem { SIGN_IN, PULL_FIRST, DIVERGED, OFFLINE, NEEDS_NAME, WOULD_OVERWRITE, OTHER }
class GitFailure(val problem: GitProblem, message: String) : java.io.IOException(message)

/** One project's repository. [exec] runs a command in the project's folder. Every call blocks. */
class Repo(private val exec: (List<String>) -> Output) {
    // Names are always names, never patterns. A dead connection gives up instead of hanging.
    private fun raw(vararg a: String) = exec(listOf("git", "--literal-pathspecs", "-c", "core.quotePath=false", "-c", "color.ui=false", "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=30") + a)
    private fun git(vararg a: String): String {
        val o = raw(*a)
        if (o.code != 0) throw GitText.explain(o.error.ifBlank { o.text })
        return o.text
    }

    /** Null if the project isn't tracked by Git. */
    fun state(): RepoState? {
        val o = raw("status", "--porcelain", "-z", "-uall")
        if (o.code != 0) { if ("not a git repository" in o.error) return null; throw GitText.explain(o.error) }
        val head = GitText.head(git("status", "--porcelain=v2", "--branch", "-uno"))
        val names = git("remote").lines().filter { it.isNotBlank() }
        val name = names.firstOrNull { head.upstream?.startsWith("$it/") == true } ?: names.firstOrNull { it == "origin" } ?: names.firstOrNull()
        val remote = name?.let { Remote(it, git("remote", "get-url", "--push", it).trim()) }
        val unpushed = when {
            !head.hasCommits -> 0
            remote == null -> git("rev-list", "--count", "HEAD").trim().toInt()
            head.upstream == "${remote.name}/${head.branch}" -> head.ahead
            else -> git("rev-list", "--count", "HEAD", "--not", "--remotes=${remote.name}").trim().toInt()
        }
        return RepoState(head, Git.status(o.text), remote, unpushed)
    }

    /** Commits everything except [leaveOut]. */
    fun commit(message: String, leaveOut: List<Change> = emptyList()) {
        val now = Git.status(git("status", "--porcelain", "-z", "-uall"))
        // Adding a file with conflict markers would tell Git the conflict is solved.
        if (now.any { it.kind == Change.Kind.CONFLICT }) throw GitFailure(GitProblem.OTHER, "Some files have conflicts. Fix those first.")
        git("add", "-A")
        if (leaveOut.isNotEmpty()) git("reset", "-q", "--", *leaveOut.flatMap { listOfNotNull(it.path, it.from) }.toTypedArray())
        git("commit", "-q", "-m", message.trim())
    }

    fun log(count: Int = 100): List<Commit> {
        if (raw("rev-parse", "-q", "--verify", "HEAD").code != 0) return emptyList()
        return GitText.log(git("log", "-n", "$count", "-z", "--format=%H%x1f%an%x1f%at%x1f%s"))
    }

    fun show(hash: String): List<FileDiff> {
        require(HASH.matches(hash))
        return GitText.files(git("show", "--format=", "--no-ext-diff", "-m", "--first-parent", hash))
    }

    fun branches() = GitText.branches(git("for-each-ref", "--sort=-committerdate", "--format=%(HEAD)%1f%(refname)", "refs/heads", "refs/remotes"))
    fun switch(b: Branch) { if (b.remote == null) git("switch", "-q", b.name) else git("switch", "-q", "-c", b.name, "--track", "${b.remote}/${b.name}") }
    fun create(name: String) { Names.branchProblem(name, branches().map { it.name })?.let { throw GitFailure(GitProblem.OTHER, it) }; git("switch", "-q", "-c", name) }
    /** Refuses when the branch holds commits that aren't anywhere else. */
    fun delete(name: String) { git("branch", "-q", "-d", "--", name) }

    /** Only moves forward. It never mixes two histories on its own. */
    fun pull() { git("pull", "-q", "--ff-only") }
    fun fetch() { git("fetch", "-q") }
    /** Never forced, so it can't remove anything from the remote. */
    fun push(remote: String, branch: String) { git("push", "-q", "-u", "--", remote, "refs/heads/$branch:refs/heads/$branch") }

    // ---- Copies of the project for a swarm ----

    fun commitId(ref: String = "HEAD") = git("rev-parse", "--verify", "--end-of-options", "$ref^{commit}").trim()
    /** A second folder with its own branch, sharing this repository's history. */
    fun addCopy(path: String, branch: String, from: String) { git("worktree", "add", "-q", "-b", branch, "--", path, from) }
    fun forgetLostCopies() { raw("worktree", "prune") }
    /**
     * A complete, separate copy of one branch and its history, with no way back: no remote, no settings, nothing shared.
     * A swarm works in this, so nothing it does can reach the person's own repository.
     */
    fun copyHistory(to: String, branch: String) { git("clone", "-q", "--bare", "--no-local", "--no-tags", "--single-branch", "--branch", branch, "--template=", "--", ".", to) }
    fun forgetOrigin() { raw("remote", "remove", "origin") }
    /** Packs what [branch] has beyond [since] into a file, for a copy that can't see this repository. */
    fun pack(file: String, branch: String, since: String) { git("bundle", "create", "-q", file, "$since..refs/heads/$branch") }
    fun unpack(file: String) { git("bundle", "unbundle", file) }
    fun has(id: String) = raw("cat-file", "-e", "$id^{commit}").code == 0
    fun point(ref: String, id: String) { git("update-ref", ref, id) }
    fun forget(ref: String) { raw("update-ref", "-d", ref) }
    /** Brings one branch in from another repository. Git doesn't run that repository's hooks or programs for this. */
    fun take(from: String, branch: String, into: String) { git("fetch", "-q", "--no-tags", "--no-write-fetch-head", "--", from, "+refs/heads/$branch:$into") }
    fun removeCopy(path: String) { raw("worktree", "remove", "--force", "--", path); raw("worktree", "prune") }
    fun dropBranches(prefix: String) {
        require(prefix.startsWith("swarm/") && prefix.endsWith("/") && prefix.length > 7)
        branches().filter { it.remote == null && it.name.startsWith(prefix) }.forEach { git("branch", "-q", "-D", "--", it.name) }
    }
    fun contains(ref: String, inside: String = "HEAD") = raw("merge-base", "--is-ancestor", ref, inside).code == 0
    /** Brings [ref] into this branch. Returns false and leaves the conflict in place if both changed the same lines. */
    fun merge(ref: String, message: String): Boolean {
        val o = raw("merge", "-q", "--no-ff", "-m", message, ref)
        if (o.code == 0) return true
        if (state()!!.conflicts) return false
        throw GitText.explain(o.error.ifBlank { o.text })
    }
    val merging get() = raw("rev-parse", "-q", "--verify", "MERGE_HEAD").code == 0
    fun forwardTo(ref: String) { git("merge", "-q", "--ff-only", ref) }
    /** What [to] changed since it split from [from]. */
    fun compare(from: String, to: String) = GitText.files(git("diff", "--no-ext-diff", "$from...$to", "--"))

    private companion object { val HASH = Regex("[0-9a-f]{7,64}") }
}

/** Understands what Git prints. */
object GitText {
    fun log(out: String): List<Commit> = out.split('\u0000').mapNotNull { r ->
        val p = r.split('\u001f', limit = 4)
        if (p.size < 4) null else Commit(p[0].trim(), p[1], p[2].toLongOrNull() ?: 0, p[3])
    }

    /** The "# branch" lines of `git status --porcelain=v2 --branch`. */
    fun head(out: String): Head {
        var h = Head()
        for (l in out.lines()) when {
            l.startsWith("# branch.oid ") -> h = h.copy(hasCommits = !l.endsWith("(initial)"))
            l.startsWith("# branch.head ") -> h = h.copy(branch = l.removePrefix("# branch.head ").takeIf { it != "(detached)" })
            l.startsWith("# branch.upstream ") -> h = h.copy(upstream = l.removePrefix("# branch.upstream "))
            l.startsWith("# branch.ab ") -> l.removePrefix("# branch.ab ").split(' ').let { h = h.copy(ahead = it[0].drop(1).toInt(), behind = it[1].drop(1).toInt()) }
        }
        return h
    }

    /** Branches on this phone, then those that only exist on a remote. */
    fun branches(out: String): List<Branch> {
        val refs = out.lines().mapNotNull { l -> l.split('\u001f').takeIf { it.size == 2 } }
        val local = refs.filter { it[1].startsWith("refs/heads/") }.map { Branch(it[1].removePrefix("refs/heads/"), it[0] == "*") }
        val names = local.map { it.name }.toSet()
        val remote = refs.filter { it[1].startsWith("refs/remotes/") }.map { it[1].removePrefix("refs/remotes/") }
            .map { Branch(it.substringAfter('/'), remote = it.substringBefore('/')) }.filter { it.name != "HEAD" && it.name !in names }
        return local.sortedByDescending { it.current } + remote
    }

    /** Splits a diff of many files. */
    fun files(out: String): List<FileDiff> {
        val list = ArrayList<FileDiff>(); val part = StringBuilder()
        fun close() {
            if (part.isEmpty()) return
            val text = part.toString(); val top = text.substringBefore("\n@@").lines()
            fun name(prefix: String) = top.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trimEnd('\t')
            val path = name("+++ b/") ?: name("--- a/") ?: name("rename to ") ?: top[0].substringAfterLast(" b/")
            val note = when {
                top.any { it.startsWith("rename from ") } -> "Renamed from ${name("rename from ")}"
                top.any { it.startsWith("old mode ") } -> "Permissions changed"
                else -> "Empty file"
            }
            list += FileDiff(path, Git.diff(text).ifEmpty { listOf(DiffLine(LineKind.GAP, note)) })
            part.clear()
        }
        for (l in out.removeSuffix("\n").split("\n")) { if (l.startsWith("diff --git ")) close(); if (part.isNotEmpty() || l.startsWith("diff --git ")) part.append(l).append('\n') }
        close()
        return list
    }

    /** "github.com/owner/name", without any password the address may hold. */
    fun remoteLabel(url: String): String {
        val u = url.trim().trimEnd('/').removeSuffix(".git")
        val scheme = Regex("""^[a-z+]+://(?:[^@/]*@)?(.+)$""").matchEntire(u)
        if (scheme != null) return scheme.groupValues[1]
        return Regex("""^(?:[^@/]+@)?([\w.-]+):(.+)$""").matchEntire(u)?.let { "${it.groupValues[1]}/${it.groupValues[2].trimStart('/')}" } ?: u
    }

    /** Turns Git's message into one that says what to do next. */
    fun explain(error: String): GitFailure {
        fun has(vararg s: String) = s.any { it in error }
        return when {
            has("could not read Username", "could not read Password", "Authentication failed", "terminal prompts disabled") -> GitFailure(GitProblem.SIGN_IN, "Sign in to GitHub first.")
            has("Repository not found", "Permission to", "returned error: 403") -> GitFailure(GitProblem.SIGN_IN, "GitHub says this repository doesn't exist, or your account can't use it.")
            has("Could not resolve host", "Failed to connect", "Operation too slow", "Connection timed out", "unable to connect", "Network is unreachable") -> GitFailure(GitProblem.OFFLINE, "Can't reach the server. Check your internet connection.")
            has("[rejected]", "non-fast-forward", "fetch first") -> GitFailure(GitProblem.PULL_FIRST, "The remote has commits this phone doesn't have. Pull first.")
            has("Not possible to fast-forward", "Diverging branches") -> GitFailure(GitProblem.DIVERGED, "This phone and the remote both have new commits, so they need combining.")
            has("Please tell me who you are", "unable to auto-detect email", "empty ident name") -> GitFailure(GitProblem.NEEDS_NAME, "Git needs your name and email first.")
            has("would be overwritten by") -> GitFailure(GitProblem.WOULD_OVERWRITE, "This would overwrite changes you haven't committed. Commit them first.")
            has("is not fully merged") -> GitFailure(GitProblem.OTHER, "This branch has commits that aren't anywhere else, so it was kept.")
            has("There is no tracking information", "no upstream branch") -> GitFailure(GitProblem.OTHER, "This branch isn't on the remote yet. Push it first.")
            has("nothing to commit", "nothing added to commit", "no changes added") -> GitFailure(GitProblem.OTHER, "There is nothing to commit.")
            else -> GitFailure(GitProblem.OTHER, error.lines().map { it.trim().removePrefix("fatal: ").removePrefix("error: ") }.filter { it.isNotEmpty() && !it.startsWith("hint:") }.take(3).joinToString("\n").ifEmpty { "Git failed without saying why" })
        }
    }
}

/** Files people rarely mean to share. Only used to ask first. */
object PrivateFiles {
    private val names = setOf(".netrc", ".npmrc", ".pypirc", "id_rsa", "id_ed25519", "id_ecdsa", "credentials.json", "secrets.json", "keystore.properties", "recovery-codes.txt")
    private val ends = listOf(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore")
    fun looksPrivate(path: String): Boolean {
        val n = path.substringAfterLast('/').lowercase()
        if (n == ".env" || n.startsWith(".env.")) return listOf("example", "sample", "template").none { n.endsWith(it) }
        return n in names || ends.any { n.endsWith(it) }
    }
}
