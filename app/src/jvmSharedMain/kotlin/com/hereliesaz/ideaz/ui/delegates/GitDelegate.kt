package com.hereliesaz.ideaz.ui.delegates

import com.hereliesaz.ideaz.git.GitManager
import com.hereliesaz.ideaz.ui.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Delegate responsible for Git operations (fetch, pull, push, stash)
 * and managing Git state (history, branches, status).
 *
 * This delegate acts as a high-level wrapper around [GitManager] (which wraps JGit),
 * ensuring all disk I/O and network operations are performed off the main thread.
 *
 * @param settingsViewModel ViewModel to access Git credentials and project path.
 * @param scope CoroutineScope (unused in suspend functions, kept for compatibility if needed).
 * @param onLog Callback to pipe Git logs to the UI (usually prefixed with `[GIT]`).
 * @param onProgress Callback to report operation progress (0-100, or null when done).
 */
class GitDelegate(
    private val settingsViewModel: SettingsViewModel,
    private val scope: CoroutineScope,
    private val onLog: (String) -> Unit,
    private val onProgress: (Int?) -> Unit
) {

    // --- StateFlows ---

    private val _commitHistory = MutableStateFlow<List<String>>(emptyList())
    /** List of recent commits in the current branch (SHA + Message). */
    val commitHistory = _commitHistory.asStateFlow()

    private val _branches = MutableStateFlow<List<String>>(emptyList())
    /** List of available local and remote branches. */
    val branches = _branches.asStateFlow()

    private val _gitStatus = MutableStateFlow<List<String>>(emptyList())
    /** Current status of the working directory (list of modified/untracked files). */
    val gitStatus = _gitStatus.asStateFlow()

    // --- Helper Methods ---

    /**
     * Resolves the [GitManager] instance for the currently active project.
     * Returns null if no project is loaded.
     */
    private fun getGitManager(): GitManager? {
        val appName = settingsViewModel.getAppName() ?: return null
        val projectDir = settingsViewModel.getProjectPath(appName)
        return GitManager(projectDir)
    }

    private fun reportProgress(percent: Int, task: String) {
        onProgress(if (percent >= 100) null else percent)
        onLog("[GIT] $task\n")
    }

    // --- Public Operations ---

    /**
     * Refreshes the Git data (history, branches, status) from the repository.
     * Should be called after any operation that modifies the repo state.
     */
    suspend fun refreshGitData() = withContext(Dispatchers.IO) {
        val git = getGitManager() ?: return@withContext

        // Each call is independent: getBranches()/getStatus() can still
        // throw (getCommitHistory() catches its own NoHeadException, but
        // these don't), and a single try/catch around all of them meant one
        // exception from an earlier call silently left every later
        // StateFlow at its stale previous value - "likely just not a repo
        // yet" doesn't hold once an earlier call in the same batch already
        // succeeded, so this was never just the empty-repo case it assumed.
        runCatching {
            // Sync current branch to settings so the UI knows what we are on
            val currentBranch = git.getCurrentBranch()
            if (currentBranch != null) {
                settingsViewModel.saveBranchName(currentBranch)
            }
        }
        runCatching { _commitHistory.value = git.getCommitHistory() }
        runCatching { _branches.value = git.getBranches() }
        runCatching { _gitStatus.value = git.getStatus() }
    }

    /**
     * Applies a unified diff patch to the local repository using JGit's patching mechanism.
     * This is the primary way the AI agent modifies code.
     *
     * @param diff The Unified Diff string.
     * @return True if applied successfully, False otherwise.
     */
    suspend fun applyUnidiffPatch(diff: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                getGitManager()?.applyPatch(diff)
                refreshGitData()
                onLog("[GIT] Unidiff patch applied successfully.\n")
                true
            } catch (e: Exception) {
                onLog("[GIT] Unidiff patch failed: ${e.message}\n")
                false
            }
        }
    }


    /**
     * Fetches changes from the remote repository.
     * Uses credentials from [SettingsViewModel].
     */
    suspend fun fetch() = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: return@withContext
            val token = settingsViewModel.getGithubToken()
            val user = settingsViewModel.getGithubUser()
            git.fetch(user, token) { p, t -> reportProgress(p, t) }
            refreshGitData()
        } catch (e: Exception) {
            onLog("[GIT] Fetch Error: ${e.message}\n")
        }
    }

    /**
     * Pulls changes from the remote repository (Fetch + Merge).
     */
    suspend fun pull() = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: return@withContext
            val token = settingsViewModel.getGithubToken()
            val user = settingsViewModel.getGithubUser()
            git.pull(user, token) { p, t -> reportProgress(p, t) }
            refreshGitData()
        } catch (e: Exception) {
            onLog("[GIT] Pull Error: ${e.message}\n")
        }
    }

    /**
     * Commits all current changes with the specified message.
     * Automatically performs `git add .` before committing.
     *
     * @param message The commit message.
     * @return true if successful or no changes to commit, false if failed.
     */
    suspend fun commit(message: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: return@withContext false
            if (git.hasChanges()) {
                git.addAll()
                git.commit(message)
                onLog("[GIT] Committed: $message\n")
            } else {
                onLog("[GIT] No changes to commit.\n")
            }
            refreshGitData()
            true
        } catch (e: Exception) {
            onLog("[GIT] Commit Error: ${e.message}\n")
            com.hereliesaz.ideaz.platform.Log.w("GitDelegate", "Git delegate operation failed", e)
            false
        }
    }

    /** Why the last [push] failed, in a sentence a person can act on; `null` after a success. */
    @Volatile
    var lastPushError: String? = null
        private set

    /**
     * Pushes local changes to the remote repository. When the remote is ahead (a bot's commit on the
     * same branch: `REJECTED_NONFASTFORWARD`) the local commits are rebased onto it and the push is
     * tried once more. A conflict stops there and says so; [lastPushError] holds the reason.
     */
    suspend fun push(): Boolean = withContext(Dispatchers.IO) {
        lastPushError = null
        try {
            val git = getGitManager() ?: return@withContext false
            val token = settingsViewModel.getGithubToken()
            val user = settingsViewModel.getGithubUser()
            if (token == null) {
                lastPushError = "no GitHub token"
                onLog("[GIT] Error: Missing Auth.\n")
                return@withContext false
            }
            try {
                git.push(user, token) { p, t -> reportProgress(p, t) }
            } catch (e: com.hereliesaz.ideaz.git.GitOperationRejectedException) {
                if (e.message?.contains("REJECTED_NONFASTFORWARD") != true) throw e
                onLog("[GIT] The remote has commits this project lacks; rebasing onto them.\n")
                git.pull(user, token, { p, t -> reportProgress(p, t) }, rebase = true)
                git.push(user, token) { p, t -> reportProgress(p, t) }
            }
            onLog("[GIT] Push successful.\n")
            refreshGitData()
            true
        } catch (e: Exception) {
            lastPushError = e.message ?: e::class.simpleName
            onLog("[GIT] Push Error: ${e.message}\n")
            false
        }
    }

    /**
     * Stashes current changes to a temporary storage stack.
     *
     * @return true if a stash was actually created, false if there was no project
     *   loaded or the underlying stash call failed.
     */
    suspend fun stash(message: String?): Boolean = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: run {
                onLog("[GIT] Stash Error: no project loaded.\n")
                return@withContext false
            }
            val created = git.stash(message)
            refreshGitData()
            // Untracked files are never stashed, so "nothing to stash" can be
            // true while the status list still shows them.
            onLog(if (created) "[GIT] Stashed changes.\n" else "[GIT] Nothing to stash (untracked files are not stashed).\n")
            created
        } catch (e: Exception) {
            onLog("[GIT] Stash Error: ${e.message}\n")
            false
        }
    }

    /**
     * Applies the latest stash from the stack.
     *
     * @return true if a stash was actually applied, false if there was no project
     *   loaded, no stash to apply, or a conflict/error occurred.
     */
    suspend fun unstash(): Boolean = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: run {
                onLog("[GIT] Unstash Error: no project loaded.\n")
                return@withContext false
            }
            git.unstash()
            refreshGitData()
            onLog("[GIT] Unstashed changes.\n")
            true
        } catch (e: Exception) {
            onLog("[GIT] Unstash Error: ${e.message}\n")
            false
        }
    }

    /**
     * Switches to the specified branch.
     *
     * @return true if the checkout actually ran, false if there was no project
     *   loaded or the checkout failed (in which case the branch-name preference
     *   is left untouched rather than optimistically updated).
     */
    suspend fun switchBranch(branch: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val git = getGitManager() ?: run {
                onLog("[GIT] Switch Branch Error: no project loaded.\n")
                return@withContext false
            }
            git.checkout(branch)
            settingsViewModel.saveBranchName(branch)
            refreshGitData()
            onLog("[GIT] Switched to $branch.\n")
            true
        } catch (e: Exception) {
            onLog("[GIT] Switch Branch Error: ${e.message}\n")
            false
        }
    }

    /**
     * Retrieves the current HEAD SHA. Useful for version comparisons and build tracking.
     */
    suspend fun getHeadSha(): String? = withContext(Dispatchers.IO) {
        getGitManager()?.getHeadSha()
    }

    /**
     * Returns the branch currently checked out in the local repository, or null
     * if the project directory isn't a git repo. Used to sync KEY_BRANCH_NAME
     * when loading an existing local project (avoids defaulting to "main" when
     * the user's repo is on "master" or any other branch).
     */
    suspend fun getCurrentBranch(): String? = withContext(Dispatchers.IO) {
        getGitManager()?.getCurrentBranch()
    }
}
