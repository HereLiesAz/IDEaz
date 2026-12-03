package com.hereliesaz.ideaz.git

import com.hereliesaz.ideaz.platform.Platform
import com.hereliesaz.ideaz.utils.DeployIgnore

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.errors.NoHeadException
import org.eclipse.jgit.api.errors.GitAPIException
import org.eclipse.jgit.transport.RemoteConfig
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.lib.ProgressMonitor
import java.io.File
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * Thrown when JGit reports a remote-side rejection or an unsuccessful merge that
 * its own API surfaces as a normal return value rather than a thrown exception
 * (e.g. a non-fast-forward push, or a pull whose merge/rebase step conflicts).
 * JGit only throws [GitAPIException] for transport/auth failures - callers must
 * still inspect [PushResult]/[PullResult] to catch a rejection, which is easy to
 * miss and previously went unchecked here, letting a rejected push read as success.
 */
class GitOperationRejectedException(message: String) : Exception(message)

// Git Wrapper
/**
 * Manages Git operations for a specific project directory using the JGit library.
 *
 * This class encapsulates all version control logic, including cloning, pulling, pushing,
 * committing, and branch management. It is designed to be thread-safe when used in conjunction
 * with external synchronization (e.g., [com.hereliesaz.ideaz.ui.MainViewModel.gitMutex]).
 *
 * @property projectDir The local directory of the project (the repository root).
 */
class GitManager(private val projectDir: File) {

    /**
     * Runs [block] (an `add`) with the per-repository in-JVM lock held, retrying once after
     * removing a *stale* `.git/index.lock` when the first attempt failed. The lock file is
     * deleted only when no other add in this JVM is running on the repository (we hold the
     * lock) and the file is older than [STALE_LOCK_MS], so a live commit or a concurrent
     * add is never pulled out from under itself.
     */
    private fun <T> withStaleLockRecovery(block: () -> T): T {
        val lock = addLocks.computeIfAbsent(projectDir.absoluteFile.path) { ReentrantLock() }
        lock.lock()
        try {
            return try {
                block()
            } catch (e: Exception) {
                val indexLock = File(projectDir, ".git/index.lock")
                if (indexLock.exists() && isStaleLock(indexLock.lastModified(), System.currentTimeMillis())) {
                    indexLock.delete()
                    block()
                } else {
                    throw e
                }
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * Clones a repository from GitHub.
     *
     * @param owner The GitHub username or organization name of the repository owner.
     * @param repo The name of the repository.
     * @param username The username for authentication (optional).
     * @param token The Personal Access Token (PAT) for authentication (optional).
     * @param onProgress A callback function to report progress (percentage 0-100, task description).
     * @throws org.eclipse.jgit.api.errors.GitAPIException If the clone operation fails.
     */
    fun clone(owner: String, repo: String, username: String? = null, token: String? = null, onProgress: ((Int, String) -> Unit)? = null) {
        val url = "https://github.com/$owner/$repo.git"
        val cmd = Git.cloneRepository()
            .setURI(url)
            .setDirectory(projectDir)

        if (onProgress != null) {
            cmd.setProgressMonitor(SimpleProgressMonitor(onProgress))
        }

        if (!token.isNullOrBlank()) {
            val user = if (!username.isNullOrBlank()) username else token
            cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider(user, token))
        }

        cmd.call().close()
    }

    /**
     * Pulls the latest changes from the remote origin.
     *
     * @param username The username for authentication (optional).
     * @param token The Personal Access Token (PAT) for authentication (optional).
     * @param onProgress A callback function to report progress.
     * @param rebase replay local commits on top of the remote's instead of merging: a deploy that
     *   found the remote ahead (a bot's commit) wants a straight line, not a merge commit.
     * @throws org.eclipse.jgit.api.errors.GitAPIException If the pull operation fails outright.
     * @throws GitOperationRejectedException If the pull completes without throwing but its
     *   merge/rebase step did not succeed (conflict, etc) - JGit reports that as a normal
     *   [org.eclipse.jgit.api.PullResult], not an exception.
     */
    fun pull(username: String? = null, token: String? = null, onProgress: ((Int, String) -> Unit)? = null, rebase: Boolean = false) {
        Git.open(projectDir).use { git ->
            val cmd = git.pull().setRebase(rebase)

            if (onProgress != null) {
                cmd.setProgressMonitor(SimpleProgressMonitor(onProgress))
            }

            credentialsFor(git, branchRemote(git), username, token)?.let { cmd.setCredentialsProvider(it) }

            val result = cmd.call()
            if (!result.isSuccessful) {
                val mergeStatus = result.mergeResult?.mergeStatus
                val rebaseStatus = result.rebaseResult?.status
                throw GitOperationRejectedException(
                    "Pull did not complete cleanly" +
                        (mergeStatus?.let { " (merge: $it)" } ?: "") +
                        (rebaseStatus?.let { " (rebase: $it)" } ?: "")
                )
            }
        }
    }

    /**
     * Checks if there are any uncommitted changes in the working directory or index.
     *
     * @return `true` if there are changes (modified, added, deleted, untracked files), `false` if clean.
     */
    fun hasChanges(): Boolean {
        Git.open(projectDir).use { git ->
            return !git.status().call().isClean
        }
    }

    /**
     * stages all changes in the working directory (equivalent to `git add .`).
     */
    fun addAll() {
        val before = trackedFiles().toSet()
        withStaleLockRecovery {
            Git.open(projectDir).use { git ->
                git.add().addFilepattern(".").call()
            }
        }
        // The .gitignore globs are case-sensitive but DeployIgnore.isExcluded is not, so
        // `Secrets.json`, `.ENV` or `MyKey.PEM` slip past the ignore file and get staged here.
        // Take back anything newly staged that the deny-list covers (files that were already
        // tracked are left alone; Deploy untracks those explicitly).
        val leaked = trackedFiles().filter { it !in before && DeployIgnore.isExcluded(it) }
        untrack(leaked)
    }

    /**
     * Stages exactly the given project-relative paths, unlike [addAll] — for
     * automated commits (e.g. CI-file regeneration) that must never sweep up
     * unrelated uncommitted user work sitting in the same working tree.
     */
    fun addPaths(paths: Collection<String>) {
        if (paths.isEmpty()) return
        withStaleLockRecovery {
            Git.open(projectDir).use { git ->
                val cmd = git.add()
                paths.forEach { cmd.addFilepattern(it) }
                cmd.call()
            }
        }
    }

    /** The remote the current branch pushes to and pulls from: its configured one, else `origin`. */
    private fun branchRemote(git: Git): String {
        val branch = git.repository.branch ?: return "origin"
        return git.repository.config.getString("branch", branch, "remote")?.takeIf { it.isNotBlank() } ?: "origin"
    }

    /**
     * Throws [UntrustedRemoteException] unless every fetch and push URL of remote [name] (as
     * JGit resolves them, `insteadOf` rewrites applied) is `https://github.com/...`.
     */
    private fun requireGitHubRemote(git: Git, name: String) {
        val config = RemoteConfig(git.repository.config, name)
        val uris = config.getURIs() + config.getPushURIs()
        if (!GitHubRemote.areAllTrusted(uris.map { it.toString() })) {
            val hosts = uris.map { it.host ?: it.scheme ?: "unknown" }.distinct()
            throw UntrustedRemoteException(
                "Remote '$name' " + (if (uris.isEmpty()) "has no URL" else "points at ${hosts.joinToString(", ")}") +
                    ", not https://github.com. Your GitHub token was not sent. " +
                    "Fix the remote URL (Git settings or .git/config) and try again."
            )
        }
    }

    /** Public form of the credential check, for callers that must fail before doing other work. */
    fun requireGitHubRemote(name: String = "origin") {
        Git.open(projectDir).use { requireGitHubRemote(it, name) }
    }

    /** Credentials for [remote], or null when no token is set. Never offered to a non-GitHub remote. */
    private fun credentialsFor(git: Git, remote: String, username: String?, token: String?): UsernamePasswordCredentialsProvider? {
        if (token.isNullOrBlank()) return null
        requireGitHubRemote(git, remote)
        val user = if (!username.isNullOrBlank()) username else token
        return UsernamePasswordCredentialsProvider(user, token)
    }

    /** Every path in the index (tracked files), project-relative and `/`-separated. */
    fun trackedFiles(): List<String> {
        Git.open(projectDir).use { git ->
            val cache = git.repository.readDirCache()
            return (0 until cache.entryCount).map { cache.getEntry(it).pathString }
        }
    }

    /**
     * Removes [paths] from the index only (`git rm --cached`): the next commit
     * stops tracking them, the files stay on disk. Also stages the deletion of a
     * tracked path that is already gone from the working tree, which [addPaths]
     * does not.
     */
    fun untrack(paths: Collection<String>) {
        if (paths.isEmpty()) return
        Git.open(projectDir).use { git ->
            val cmd = git.rm().setCached(true)
            paths.forEach { cmd.addFilepattern(it) }
            cmd.call()
        }
    }

    /**
     * Commits staged changes.
     *
     * @param message The commit message.
     * @param allowEmpty If `true`, allows creating a commit with no changes.
     */
    fun commit(message: String, allowEmpty: Boolean = false) {
        configureUser()
        Git.open(projectDir).use { git ->
            // setSign(false) is not a style preference. JGit reads the ambient
            // git config, so on any machine with `commit.gpgsign = true` every
            // commit here threw - and with `gpg.format = ssh` it threw
            // UnsupportedSigningFormatException ("No signer for ssh signatures")
            // rather than anything that names the real problem. IDEaz has no
            // signing key and no way to prompt for a passphrase, so it must
            // opt out explicitly rather than inherit the user's setting.
            //
            // IdeTools.checkpoint already did this; this path did not, so the
            // AI's checkpoints committed fine while the user's own commits,
            // Deploy, and the initial commit of a new project all failed. Most
            // visible on the desktop target, where a developer's global config
            // is right there - CI runners have no signing configured, which is
            // why CI never caught it.
            git.commit().setMessage(message).setAllowEmpty(allowEmpty).setSign(false).call()
        }
    }

    /**
     * Pushes committed changes to the remote origin.
     *
     * @param username The username for authentication (optional).
     * @param token The Personal Access Token (PAT) for authentication (optional).
     * @param onProgress A callback function to report progress.
     * @throws org.eclipse.jgit.api.errors.GitAPIException If the push operation fails outright.
     * @throws GitOperationRejectedException If every remote ref update reports success in the
     *   transport sense but is rejected by the remote (non-fast-forward, protected branch,
     *   etc) - JGit does not throw for this, it returns a [org.eclipse.jgit.transport.PushResult]
     *   whose per-ref [RemoteRefUpdate.Status] must be inspected.
     */
    fun push(username: String? = null, token: String? = null, onProgress: ((Int, String) -> Unit)? = null) {
        Git.open(projectDir).use { git ->
            val cmd = git.push()
            credentialsFor(git, branchRemote(git), username, token)?.let { cmd.setCredentialsProvider(it) }
            if (onProgress != null) {
                cmd.setProgressMonitor(SimpleProgressMonitor(onProgress))
            }
            val results = cmd.call()
            val rejected = results.flatMap { it.remoteUpdates }
                .filterNot { it.status == RemoteRefUpdate.Status.OK || it.status == RemoteRefUpdate.Status.UP_TO_DATE }
            if (rejected.isNotEmpty()) {
                val detail = rejected.joinToString("; ") { "${it.remoteName}: ${it.status}" +
                    (it.message?.let { m -> " ($m)" } ?: "") }
                throw GitOperationRejectedException("Push rejected: $detail")
            }
        }
    }

    /**
     * Fetches the latest objects and refs from the remote origin.
     *
     * @param username The username for authentication (optional).
     * @param token The Personal Access Token (PAT) for authentication (optional).
     * @param onProgress A callback function to report progress.
     */
    fun fetch(username: String? = null, token: String? = null, onProgress: ((Int, String) -> Unit)? = null) {
        Git.open(projectDir).use { git ->
            val cmd = git.fetch().setRemote("origin")
            credentialsFor(git, "origin", username, token)?.let { cmd.setCredentialsProvider(it) }
            if (onProgress != null) {
                cmd.setProgressMonitor(SimpleProgressMonitor(onProgress))
            }
            cmd.call()
        }
    }

    /**
     * Fetches a specific Pull Request branch from GitHub.
     *
     * This method fetches `refs/pull/{id}/head` into a local branch `pr-{id}` (or whatever is passed as `localBranch`).
     *
     * @param prId The ID of the pull request (e.g., "42").
     * @param localBranch The name of the local branch to create/update (e.g., "pr-42").
     * @param username The username for authentication (optional).
     * @param token The Personal Access Token (PAT) for authentication (optional).
     * @param onProgress A callback function to report progress.
     */
    fun fetchPr(prId: String, localBranch: String, username: String? = null, token: String? = null, onProgress: ((Int, String) -> Unit)? = null) {
        Git.open(projectDir).use { git ->
            val cmd = git.fetch()
                .setRemote("origin")
                .setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/pull/$prId/head:$localBranch"))

            credentialsFor(git, "origin", username, token)?.let { cmd.setCredentialsProvider(it) }
            if (onProgress != null) {
                cmd.setProgressMonitor(SimpleProgressMonitor(onProgress))
            }
            cmd.call()
        }
    }

    /**
     * Checks out [branch]. A name that exists only as `origin/<branch>` - which
     * [getBranches] lists alongside local ones - gets a local branch tracking it,
     * as `git switch` does; JGit alone fails with RefNotFoundException for it.
     *
     * @param branch The name of the branch to check out.
     */
    fun checkout(branch: String) {
        Git.open(projectDir).use { git ->
            val repository = git.repository
            val cmd = git.checkout().setName(branch)
            if (repository.findRef("refs/heads/$branch") == null &&
                repository.findRef("refs/remotes/origin/$branch") != null
            ) {
                cmd.setCreateBranch(true)
                    .setStartPoint("refs/remotes/origin/$branch")
                    .setUpstreamMode(org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode.TRACK)
            }
            cmd.call()
        }
    }

    /**
     * Creates a new branch if it doesn't exist, and checks it out.
     *
     * @param branch The name of the branch to create/checkout.
     */
    fun createAndCheckoutBranch(branch: String) {
        Git.open(projectDir).use { git ->
            val branchExists = git.branchList().call().any { it.name == "refs/heads/$branch" }
            if (branchExists) {
                git.checkout().setName(branch).call()
            } else {
                git.checkout().setCreateBranch(true).setName(branch).call()
            }
        }
    }

    /**
     * Deletes a local branch forcibly.
     *
     * @param branchName The name of the branch to delete.
     */
    fun deleteBranch(branchName: String) {
        Git.open(projectDir).use { git ->
            // Delete local branch
            git.branchDelete().setBranchNames(branchName).setForce(true).call()
        }
    }

    /**
     * Merges a branch into the current HEAD.
     *
     * @param branch The name of the branch to merge in.
     */
    fun merge(branch: String) {
        Git.open(projectDir).use { git ->
            val repository = git.repository
            val ref = repository.findRef(branch)
                ?: throw GitOperationRejectedException("No such branch: $branch")
            git.merge().include(ref).call()
        }
    }

    /**
     * Checks if a branch is ahead of a base branch (i.e., has commits not in base).
     *
     * @param branch The branch to check.
     * @param base The base branch to compare against.
     * @return `true` if `branch` has commits that are not reachable from `base`.
     */
    fun isAhead(branch: String, base: String): Boolean {
        return try {
            Git.open(projectDir).use { git ->
                val repository = git.repository
                val branchId = repository.resolve(branch)
                val baseId = repository.resolve(base)

                if (branchId == null || baseId == null) return@use false

                org.eclipse.jgit.revwalk.RevWalk(repository).use { walk ->
                    val branchCommit = walk.parseCommit(branchId)
                    val baseCommit = walk.parseCommit(baseId)

                    // Check if branch has commits not in base
                    // count(base..branch) > 0
                    walk.setRevFilter(org.eclipse.jgit.revwalk.filter.RevFilter.MERGE_BASE)
                    walk.markStart(branchCommit)
                    walk.markStart(baseCommit)
                    val mergeBase = walk.next()

                    // Reset walk for counting
                    walk.reset()
                    walk.setRevFilter(org.eclipse.jgit.revwalk.filter.RevFilter.ALL)
                    walk.markStart(branchCommit)
                    if (mergeBase != null) {
                        walk.markUninteresting(mergeBase)
                    }

                    // Simple check: does the walk return anything?
                    walk.iterator().hasNext()
                }
            }
        } catch (e: Exception) {
            Platform.logWarn("GitManager", "isAhead($branch, $base) failed", e)
            false
        }
    }

    /**
     * Local branches whose commits are not all on `origin`: no
     * `refs/remotes/origin/<name>` at all, or ahead of it. Empty means deleting
     * the local copy loses no commit.
     */
    fun unpushedBranches(): List<String> {
        val local = Git.open(projectDir).use { git ->
            git.branchList().call().map { it.name }
        }
        return local.mapNotNull { ref ->
            val name = ref.removePrefix("refs/heads/")
            val remote = "refs/remotes/origin/$name"
            val hasRemote = Git.open(projectDir).use { it.repository.findRef(remote) != null }
            if (!hasRemote || isAhead(ref, remote)) name else null
        }
    }

    /**
     * Initializes a new Git repository in the project directory.
     */
    fun init() {
        if (!projectDir.exists()) {
            projectDir.mkdirs()
        }
        Git.init().setDirectory(projectDir).call().close()
        configureUser()
    }

    private fun configureUser() {
        try {
            Git.open(projectDir).use { git ->
                val config = git.repository.config
                val userName = config.getString("user", null, "name")
                val userEmail = config.getString("user", null, "email")

                var changed = false
                if (userName.isNullOrBlank()) {
                    config.setString("user", null, "name", "IDEaz User")
                    changed = true
                }
                if (userEmail.isNullOrBlank()) {
                    config.setString("user", null, "email", "ideaz@localhost")
                    changed = true
                }

                if (changed) {
                    config.save()
                }
            }
        } catch (e: Exception) {
            // Ignore if we can't set config (e.g. repo not valid yet, though unlikely if called after init/open)
        }
    }

    /**
     * Checks if the current directory is a valid Git repository.
     */
    fun isRepo(): Boolean {
        return File(projectDir, ".git").exists()
    }

    /**
     * The configured URL of remote [name], or null when no such remote exists.
     *
     * Used to decide whether a project has ever been published: a locally
     * created project has no `origin` until the first Deploy creates one.
     */
    fun remoteUrl(name: String): String? {
        if (!isRepo()) return null
        return Git.open(projectDir).use { git ->
            git.repository.config.getString("remote", name, "url")?.takeIf { it.isNotBlank() }
        }
    }

    /**
     * Adds a remote to the repository configuration, and makes it the upstream
     * of the current branch (same name) when that branch has none yet, so the
     * link Deploy creates is recorded the way `git push -u` records it (JGit's
     * own pull/push fall back to the same name without it; other git clients
     * and ahead/behind counts do not).
     */
    fun addRemote(name: String, url: String) {
        Git.open(projectDir).use { git ->
            val config = git.repository.config
            config.setString("remote", name, "url", url)
            config.setString("remote", name, "fetch", "+refs/heads/*:refs/remotes/$name/*")
            val branch = git.repository.fullBranch?.takeIf { it.startsWith("refs/heads/") }
                ?.removePrefix("refs/heads/")
            if (branch != null && config.getString("branch", branch, "remote") == null) {
                config.setString("branch", branch, "remote", name)
                config.setString("branch", branch, "merge", "refs/heads/$branch")
            }
            config.save()
        }
    }

    /**
     * Renames the current branch.
     *
     * @param newName The new name for the current branch.
     * @return `true` if successful, `false` otherwise.
     */
    fun renameCurrentBranch(newName: String): Boolean {
        return try {
            Git.open(projectDir).use { git ->
                git.branchRename().setNewName(newName).call()
                true
            }
        } catch (e: Exception) {
            // Log the error (if we had a logger) or at least don't swallow it silently without a trace.
            // Since this class doesn't have a logger, we rely on the caller to handle the false return.
            // But we should print stack trace for debugging purposes as requested.
            Platform.logWarn("GitManager", "Git operation failed", e)
            false
        }
    }

    /**
     * Applies a Git patch to the repository.
     *
     * @param patch The content of the unified diff patch.
     */
    fun applyPatch(patch: String) {
        Git.open(projectDir).use { git ->
            val patchInputStream = ByteArrayInputStream(patch.toByteArray())
            git.apply().setPatch(patchInputStream).call()
        }
    }

    /**
     * Stashes current changes to tracked files (untracked files stay put).
     *
     * @param message The optional message for the stash entry.
     * @return true when a stash entry was created; false when there was nothing
     *   to stash (JGit returns no commit then).
     */
    fun stash(message: String? = null): Boolean {
        Git.open(projectDir).use { git ->
            val cmd = git.stashCreate()
            if (message != null) cmd.setWorkingDirectoryMessage(message)
            return cmd.call() != null
        }
    }

    /**
     * Applies the latest stash to the working directory.
     */
    fun unstash() {
        Git.open(projectDir).use { git ->
            git.stashApply().call()
        }
    }

    /**
     * Retrieves the SHA-1 hash of the current HEAD commit.
     *
     * @return The 40-character SHA string, or null on error.
     */
    fun getHeadSha(): String? {
        return try {
            Git.open(projectDir).use { git ->
                val head = git.repository.resolve("HEAD")
                head?.name
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Retrieves the name of the currently checked-out branch.
     *
     * @return The branch name (e.g., "main"), or null on error.
     */
    fun getCurrentBranch(): String? {
        return try {
            Git.open(projectDir).use { git ->
                git.repository.branch
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Attempts to determine the default branch of the remote repository (e.g., "main" or "master").
     *
     * It checks `refs/remotes/origin/HEAD`, which should point to the default branch if
     * the clone was successful and symbolic refs were fetched.
     *
     * @return The default branch name, or null if not found.
     */
    fun getDefaultBranch(): String? {
        return try {
            Git.open(projectDir).use { git ->
                val remoteHead = git.repository.findRef("refs/remotes/origin/HEAD")
                if (remoteHead != null && remoteHead.isSymbolic) {
                    // The target is refs/remotes/origin/main, we want the last part
                    remoteHead.target.name.substringAfterLast('/')
                } else {
                    null // Fallback if not found or not symbolic
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Retrieves the commit history of the current branch.
     *
     * @return A list of formatted commit strings ("shortSha - message (author)").
     */
    fun getCommitHistory(): List<String> {
        Git.open(projectDir).use { git ->
            return try {
                git.log().call().map { commit ->
                    val author = commit.authorIdent.name
                    val message = commit.shortMessage
                    "${commit.name.substring(0, 7)} - $message ($author)"
                }
            } catch (e: NoHeadException) {
                // A repository with no commits yet is not an error, it is a new
                // repository. JGit's log() throws NoHeadException for it, and
                // GitDelegate.refreshGitData catches everything silently and in
                // order - so this used to take branches and status down with it,
                // leaving the Git screen blank with no indication why.
                emptyList()
            }
        }
    }

    /**
     * Retrieves a list of all known branches (local and remote).
     *
     * @return A sorted list of unique branch names.
     */
    fun getBranches(): List<String> {
        try {
            Git.open(projectDir).use { git ->
                return git.branchList().setListMode(org.eclipse.jgit.api.ListBranchCommand.ListMode.ALL).call().map {
                    it.name.substringAfter("refs/heads/").substringAfter("refs/remotes/origin/")
                }.distinct().sorted()
            }
        } catch (e: Exception) {
            throw e
        }
    }

    /**
     * Retrieves the current status of the working directory.
     *
     * @return A list of status messages (e.g., "Added: filename", "Modified: filename").
     */
    fun getStatus(): List<String> {
        try {
            Git.open(projectDir).use { git ->
                val status = git.status().call()
                val result = mutableListOf<String>()
                result.addAll(status.added.map { "Added: $it" })
                result.addAll(status.changed.map { "Changed: $it" })
                result.addAll(status.removed.map { "Removed: $it" })
                result.addAll(status.missing.map { "Missing: $it" })
                result.addAll(status.modified.map { "Modified: $it" })
                result.addAll(status.untracked.map { "Untracked: $it" })
                return result
            }
        } catch (e: Exception) {
            throw e
        }
    }

    /**
     * A simple implementation of [ProgressMonitor] to bridge JGit progress to the UI callback.
     */
    private class SimpleProgressMonitor(private val callback: (Int, String) -> Unit) : ProgressMonitor {
        private var totalWork = 0
        private var currentWork = 0
        private var currentTask = ""

        override fun start(totalTasks: Int) {}

        override fun beginTask(title: String, totalWork: Int) {
            this.currentTask = title
            this.totalWork = totalWork
            this.currentWork = 0
            callback(0, title)
        }

        override fun update(completed: Int) {
            currentWork += completed
            val percent = if (totalWork > 0) (currentWork * 100 / totalWork) else 0
            callback(percent, currentTask)
        }

        override fun endTask() {
            callback(100, currentTask)
        }

        override fun isCancelled(): Boolean = false
        override fun showDuration(enabled: Boolean) {}
    }

    companion object {
        /** An index.lock younger than this may belong to a live git process. */
        const val STALE_LOCK_MS = 60_000L

        private val addLocks = ConcurrentHashMap<String, ReentrantLock>()

        /** True when a lock file last touched at [lastModifiedMs] is old enough to be abandoned. */
        fun isStaleLock(lastModifiedMs: Long, nowMs: Long): Boolean =
            lastModifiedMs > 0 && nowMs - lastModifiedMs >= STALE_LOCK_MS
    }
}
