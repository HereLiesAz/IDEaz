package com.hereliesaz.ideaz.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hereliesaz.conveyance.Refusal
import com.hereliesaz.ideaz.platform.PlatformServices
import com.hereliesaz.ideaz.api.GitHubApiClient
import com.hereliesaz.ideaz.api.GitHubRepoResponse
import com.hereliesaz.ideaz.api.WebDeployClient
import com.hereliesaz.ideaz.git.GitManager
import com.hereliesaz.ideaz.ui.delegates.*
import com.hereliesaz.ideaz.ui.web.WebProjectUrlUtils
import com.hereliesaz.ideaz.utils.ProjectAnalyzer
import com.hereliesaz.ideaz.ai.AiAdapterFactory
import com.hereliesaz.ideaz.ai.AiEditApproval
import com.hereliesaz.ideaz.ai.AiEditApprovalRequiredException
import com.hereliesaz.ideaz.ai.ChatMessage
import com.hereliesaz.ideaz.ai.IdeTools
import com.hereliesaz.ideaz.ai.aive.AiveRunStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hereliesaz.ideaz.blood.BloodToolchain
import com.hereliesaz.ideaz.blood.checkReport
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The central ViewModel for the IDEaz application.
 *
 * **Role:**
 * This class serves as the "Brain" of the IDE. It orchestrates the interaction between:
 * - The UI layer (Screens, Composables).
 * - The background build system ([BuildService]).
 * - The AI agent ([AIDelegate]).
 * - The Version Control System ([GitDelegate]).
 * - The Host Environment (WebView).
 *
 * **Architecture:**
 * To avoid a "God Class" anti-pattern, logic is split into specialized [Delegates]:
 * - [AIDelegate]: Manages AI sessions and Jules API calls.
 * - [BuildDelegate]: Manages the connection to the remote BuildService and build execution.
 * - [GitDelegate]: Manages local Git operations (clone, commit, push).
 * - [RepoDelegate]: Manages remote repository operations (GitHub API).
 * - [OverlayDelegate]: Manages the visual overlay and selection mode.
 * - [StateDelegate]: Centralizes shared UI state (logs, progress).
 * - [SystemEventDelegate]: Handles system broadcasts (screen on/off, package changes).
 * - [UpdateDelegate]: Handles self-updates.
 *
 * @param platform Host services (storage, notifications, AI extras) for this target.
 * @param settingsViewModel The ViewModel for accessing and modifying user settings.
 */
class MainViewModel(
    val settingsViewModel: SettingsViewModel,
    val platform: PlatformServices = settingsViewModel.platform,
) : ViewModel() {

    // --- Core Infrastructure ---

    /**
     * Shared State Delegate. Holds all StateFlows used by the UI.
     */
    val stateDelegate = StateDelegate(viewModelScope)

    init {
        // Start observing system logs (logcat) immediately.
        viewModelScope.launch {
            platform.hooks.systemLog.collect {
                stateDelegate.appendSystemLog(it)
            }
        }
        settingsViewModel.getAppName()?.let { appName ->
            viewModelScope.launch {
                val recovered = withContext(Dispatchers.IO) {
                    IdeTools(settingsViewModel.getProjectPath(appName)).reconcileEditCheckpoints()
                }
                recovered.firstOrNull()?.let { review ->
                    // createEditCheckpoint's caller-supplied message (persisted as
                    // message.txt alongside the snapshot) already records which
                    // adapter opened it - e.g. "IDEaz: checkpoint before Claude
                    // edit" - reading it back gives an honest source instead of
                    // hardcoding "on-device" for every recovered edit regardless
                    // of which provider actually made it.
                    val message = runCatching {
                        java.io.File(review.checkpoint.snapshotPath, "message.txt").readText()
                    }.getOrNull()
                    val source = message
                        ?.substringAfter("checkpoint before ", missingDelimiterValue = "")
                        ?.removeSuffix(" edit")
                        ?.takeIf { it.isNotBlank() }
                        ?: "an interrupted session"
                    stateDelegate.setEditReview(
                        EditReviewState(
                            AiEditApproval(
                                review,
                                "Recovered an edit from $source for review.",
                                source = source,
                            )
                        )
                    )
                    if (recovered.size > 1) {
                        // The review UI only has one pending-review slot; the rest
                        // aren't lost (they stay in `review` status and will
                        // resurface here once this one is resolved and the app is
                        // relaunched) but were previously dropped with no
                        // indication anything else needed attention.
                        stateDelegate.appendAiLog(
                            "[AI] ${recovered.size - 1} more interrupted edit(s) are pending review " +
                                "for this project - they'll appear after this one is resolved."
                        )
                    }
                }
            }
        }
    }

    // --- Delegation Glue ---

    /**
     * Anonymous implementation of [LogHandler] to pass to delegates.
     * This acts as the "bridge" allowing delegates to push logs/progress back to the [StateDelegate]
     * without knowing about the specific implementation details or coupling directly to [MainViewModel].
     */
    private val logHandler = object : LogHandler {
        override fun onBuildLog(msg: String) { stateDelegate.appendBuildLog(msg) }

        // Was also re-broadcasting every line as ACTION_AI_LOG "for the Overlay UI
        // (which runs in a separate Service process)". It never ran in another
        // process, and SystemEventDelegate received the broadcast in-process and
        // appended it a second time - so every AI line appeared twice and also
        // leaked into the Build tab. One append, one destination.
        override fun onAiLog(msg: String) { stateDelegate.appendAiLog(msg) }

        override fun onProgress(p: Int?) { stateDelegate.setLoadingProgress(p) }

        override fun onGitProgress(p: Int, t: String) {
            stateDelegate.setLoadingProgress(if (p >= 100) null else p)
            stateDelegate.appendBuildLog("[GIT] $t\n")
        }

        override fun onOverlayLog(msg: String) {
             stateDelegate.appendAiLog(msg) // Fallback to AI log for now
        }
    }

    // --- Delegate Initialization ---

    fun sendChatMessage(text: String) = sendChatMessage(text, emptyList())


    fun sendChatMessage(
        text: String,
        referenceParts: List<com.hereliesaz.ideaz.ai.ChatPart>,
        taskKey: String = SettingsViewModel.KEY_AI_ASSIGNMENT_DEFAULT,
    ) {
        // An edit is waiting on the user. Previously this returned silently, so the
        // send button kept working and kept doing nothing - the single worst bug in
        // the visual-select loop. Say so instead, in the conversation, where the
        // user is already looking.
        val editStatus = stateDelegate.editReview.value?.status
        if (editStatus == EditReviewStatus.PENDING || editStatus == EditReviewStatus.PROCESSING) {
            stateDelegate.setChatFailure(
                "There's an edit waiting for your review. Approve or reject it, then send this."
            )
            return
        }
        // A bare "/aive" is a request for help, not a prompt for the model.
        if (isBareAiveCommand(text)) {
            stateDelegate.appendChatMessage(ChatMessage("model", AIVE_USAGE, AIVE_LABEL))
            return
        }
        val appName = settingsViewModel.getAppName()
        if (appName == null) {
            stateDelegate.appendChatMessage(ChatMessage.error("Error: No project open."))
            return
        }

        AIVE_WORKFLOW_COMMAND.matchEntire(text.trim())?.let { match ->
            launchAiveWorkflow(appName, match.groupValues[1].trim())
            return
        }

        // Route through the AI provider factory so the user's chosen default
        // model (Gemini, Nano, Groq, Cerebras, HF, Mistral, etc.) backs the
        // chat tab the same way it backs contextual prompts.
        val modelId = settingsViewModel.getAiAssignment(taskKey)
        val model = AiModels.findById(modelId) ?: AiModels.GEMINI
        val projectDir = settingsViewModel.getProjectPath(appName)
        val tools = IdeTools(
            projectDir,
            imageGenerator = com.hereliesaz.ideaz.ai.AiHordeImageGenerator(),
            bloodCheck = bloodCheckFor(projectDir),
        )
        val client = AiAdapterFactory.create(
            model = model,
            tools = tools,
            settings = settingsViewModel,
        )
        if (client == null) {
            stateDelegate.appendChatMessage(
                ChatMessage.error(
                    "Error: No API key set for ${model.displayName}. Open Settings and add it under " +
                        "\"API Keys\", \"Free Providers\" or \"Paid Providers\", or pick a free model that needs no key " +
                        "under \"AI Assignments\"."
                )
            )
            return
        }

        // A quota or rate-limit failure moves this same request to the next provider (keyless
        // ones first, then any the user has a key for); see ProviderFailover.
        com.hereliesaz.ideaz.ai.ProviderCooldowns.process.attachStore(settingsViewModel.providerCooldownStore())
        val failover = if (AiModels.defaultRanking.any { it.id == model.id }) {
            AiAdapterFactory.withFailover(
                model = model,
                existing = client,
                tools = tools,
                settings = settingsViewModel,
                needsImages = referenceParts.any { it is com.hereliesaz.ideaz.ai.ChatPart.Image },
                onSwitch = { notice -> stateDelegate.appendChatMessage(ChatMessage.notice(notice)) },
            )
        } else null
        val chatClient: com.hereliesaz.ideaz.ai.ConversationalAiClient = failover ?: client

        val userParts = buildList {
            add(com.hereliesaz.ideaz.ai.ChatPart.Text(text))
            addAll(referenceParts)
        }
        stateDelegate.appendChatMessage(ChatMessage("user", userParts))
        stateDelegate.setChatFailure(null)
        stateDelegate.setChatLoading(true)

        viewModelScope.launch {
            try {
                // Status notices are for the user; they are not part of the conversation.
                val response = chatClient.chat(stateDelegate.chatMessages.value.filterNot { it.isNotice })
                // chat() signals a handled failure (network error, unexpected
                // response shape) by returning an "Error: " string rather than
                // throwing - see IdeTools' class doc for the same contract on
                // tool results. Without this check every such failure rendered
                // as an ordinary assistant reply instead of an error bubble.
                val message = if (response.startsWith("Error: ")) {
                    ChatMessage.error(response)
                } else {
                    ChatMessage("model", response, failover?.activeLabel ?: model.displayName)
                }
                stateDelegate.appendChatMessage(message)
                // chat() only returns here (rather than throwing
                // AiEditApprovalRequiredException) when no mutating tool ran
                // this turn, or one ran but produced zero net file changes -
                // see each adapter's complete(). Either way nothing on disk
                // changed, so there is nothing for the WebView to reload;
                // approveEdit/restoreEdit below reload after a real change.
            } catch (e: AiEditApprovalRequiredException) {
                stateDelegate.editReview.value
                    ?.takeIf { it.status == EditReviewStatus.APPROVED }
                    ?.approval?.review?.checkpoint
                    ?.let { previous ->
                        withContext(Dispatchers.IO) {
                            runCatching {
                                IdeTools(File(previous.projectPath)).discardEditCheckpoint(previous)
                            }
                        }
                    }
                stateDelegate.setEditReview(EditReviewState(e.approval))
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.hereliesaz.ideaz.ai.AllProvidersExhaustedException) {
                // Plain one-liner with the reset time; the raw provider error sits behind "Details".
                stateDelegate.appendChatMessage(ChatMessage.error(e.userMessage, details = e.details.ifBlank { null }))
            } catch (e: Exception) {
                stateDelegate.appendChatMessage(
                    ChatMessage.error("Error: ${e.message}")
                )
            } finally {
                stateDelegate.setChatLoading(false)
            }
        }
    }


    /**
     * `/aive <objective>`: queues [objective] as an orchestrated workflow in The Aive, opens it,
     * and reports the run's milestones (waiting on you, finished) back into the chat.
     */
    private fun launchAiveWorkflow(appName: String, objective: String) {
        stateDelegate.appendChatMessage(ChatMessage("user", "/aive $objective"))
        stateDelegate.setChatFailure(null)
        val client = platform.ai.aive(settingsViewModel)
        aiveWatch?.cancel()
        aiveWatch = viewModelScope.launch {
            try {
                val repositoryUrl = withContext(Dispatchers.IO) {
                    gitHubOriginUrl(settingsViewModel.getProjectPath(appName))
                }
                val runId = client.launchWorkflow(projectName = appName, objective = objective, repositoryUrl = repositoryUrl)
                // The Aive starts a queued workflow only when it shows its UI.
                val message = if (client.isRemote) {
                    // The Aive is on another device: nothing to open from here.
                    "Queued on your Aive device. It starts when you open The Aive there."
                } else if (client.openAive()) {
                    "Sent to The Aive and opened it. It plans and runs the workflow there."
                } else {
                    "Queued in The Aive, but IDEaz could not open it. The workflow starts when you open The Aive."
                }
                stateDelegate.appendChatMessage(ChatMessage("model", message, AIVE_LABEL))
                var reported: String? = null
                val tracker = AiveRunTracker(objective, runId)
                client.watchRun()
                    .filter { tracker.accept(it) }
                    .collect { run ->
                        val milestone = when {
                            run.isFinished -> "The Aive's workflow ${run.status.lowercase()} (${run.tasksDone}/${run.tasksTotal} tasks)."
                            run.status == "AwaitingHuman" -> "The Aive's workflow is waiting for your approval in The Aive."
                            else -> null
                        }
                        if (milestone != null && milestone != reported) {
                            reported = milestone
                            stateDelegate.appendChatMessage(ChatMessage("model", milestone, AIVE_LABEL))
                        }
                        if (run.isFinished) cancel()
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stateDelegate.appendChatMessage(ChatMessage.error("Error: ${e.message}"))
            } finally {
                client.close()
            }
        }
    }

    /** Approves validated local changes, records the model response, then reloads. */
    fun approveEdit(checkpointId: String) {
        val state = stateDelegate.editReview.value ?: return
        if (state.status != EditReviewStatus.PENDING ||
            state.approval.review.checkpoint.checkpointId != checkpointId
        ) return
        stateDelegate.setEditReview(state.copy(status = EditReviewStatus.PROCESSING))
        stateDelegate.setChatLoading(true)
        viewModelScope.launch {
            try {
                val reviewed = state.approval.review
                val current = withContext(Dispatchers.IO) {
                    IdeTools(File(reviewed.checkpoint.projectPath)).reviewEdits(reviewed.checkpoint)
                }
                if (reviewed.validationErrors.isNotEmpty()) {
                    stateDelegate.setEditReview(
                        state.copy(
                            approval = state.approval.copy(review = reviewed.refreshedFrom(current)),
                            status = EditReviewStatus.PENDING,
                        )
                    )
                    return@launch
                }
                if (current.validationErrors.isNotEmpty()) {
                    stateDelegate.setEditReview(
                        state.copy(
                            approval = state.approval.copy(review = reviewed.refreshedFrom(current)),
                            status = EditReviewStatus.PENDING,
                        )
                    )
                    return@launch
                }
                if (current.changedFiles != reviewed.changedFiles ||
                    current.contentFingerprint != reviewed.contentFingerprint
                ) {
                    // Previously a bare check() here threw into the generic catch
                    // below, which just restored the review to its stale PENDING
                    // state verbatim - every future Approve attempt hit the exact
                    // same mismatch forever, since nothing about the review ever
                    // changed. Refreshing against `current` (as the validation-error
                    // branches above already do) means a second Approve tap now
                    // succeeds cleanly once the user has seen the updated diff,
                    // instead of the card being permanently stuck.
                    stateDelegate.setEditReview(
                        state.copy(
                            approval = state.approval.copy(review = reviewed.refreshedFrom(current)),
                            status = EditReviewStatus.PENDING,
                        )
                    )
                    stateDelegate.appendChatMessage(
                        ChatMessage.error("The project changed after this edit was reviewed - re-approve to continue.")
                    )
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    IdeTools(File(reviewed.checkpoint.projectPath))
                        .markEditCheckpointApproved(reviewed.checkpoint)
                }
                stateDelegate.setEditReview(state.copy(status = EditReviewStatus.APPROVED))
                stateDelegate.appendChatMessage(ChatMessage("model", state.approval.response, state.approval.source))
                stateDelegate.triggerFileTreeReload()
                stateDelegate.triggerWebHardReload()
            } catch (_: Exception) {
                stateDelegate.setEditReview(state)
                stateDelegate.appendChatMessage(
                    ChatMessage.error("Approval stopped: the project changed after review.")
                )
            } finally {
                stateDelegate.setChatLoading(false)
            }
        }
    }

    /** Rejects pending changes and restores their pre-edit checkpoint. */
    fun rejectEdit(checkpointId: String) {
        restoreEdit(checkpointId, EditReviewStatus.REJECTED)
    }

    /** Undoes an approved edit only while its changed-file set remains untouched. */
    fun undoEdit(checkpointId: String) {
        restoreEdit(checkpointId, EditReviewStatus.UNDONE)
    }

    /**
     * After a Reject/Undo hit [EditReviewState.restoreConflict]: restores the
     * pre-edit files anyway, overwriting the changes made since review.
     */
    fun forceRestoreEdit(checkpointId: String) {
        val state = stateDelegate.editReview.value ?: return
        if (!state.restoreConflict) return
        val target = if (state.status == EditReviewStatus.APPROVED) EditReviewStatus.UNDONE else EditReviewStatus.REJECTED
        restoreEdit(checkpointId, target, force = true)
    }

    /**
     * After a Reject/Undo hit [EditReviewState.restoreConflict]: keeps the
     * files as they are now and retires the checkpoint. Writes nothing.
     */
    fun keepCurrentFiles(checkpointId: String) {
        val state = stateDelegate.editReview.value ?: return
        if (!state.restoreConflict || state.approval.review.checkpoint.checkpointId != checkpointId) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    IdeTools(File(state.approval.review.checkpoint.projectPath))
                        .discardEditCheckpoint(state.approval.review.checkpoint)
                }
            }
            stateDelegate.setEditReview(null)
            stateDelegate.appendChatMessage(
                ChatMessage.error("Kept the current files; the edit was not rolled back.")
            )
        }
    }

    private fun restoreEdit(
        checkpointId: String,
        targetStatus: EditReviewStatus,
        force: Boolean = false,
    ) {
        val state = stateDelegate.editReview.value ?: return
        val approval = state.approval
        if (approval.review.checkpoint.checkpointId != checkpointId) return
        if (targetStatus == EditReviewStatus.REJECTED && state.status != EditReviewStatus.PENDING) return
        if (targetStatus == EditReviewStatus.UNDONE && state.status != EditReviewStatus.APPROVED) return
        if (!approval.review.rollbackAllowed) return
        stateDelegate.setEditReview(state.copy(status = EditReviewStatus.PROCESSING))
        stateDelegate.setChatLoading(true)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    IdeTools(File(approval.review.checkpoint.projectPath)).restoreEditCheckpoint(
                        approval.review.checkpoint,
                        // null skips the fingerprint check: the user confirmed
                        // overwriting what changed since review.
                        if (force) null else approval.review.contentFingerprint,
                    )
                }
                stateDelegate.setEditReview(state.copy(status = targetStatus, restoreConflict = false))
                stateDelegate.triggerFileTreeReload()
                stateDelegate.triggerWebHardReload()
            } catch (e: CancellationException) {
                // CancellationException is an IllegalStateException; it must not be reported as
                // "files changed after review".
                stateDelegate.setEditReview(state)
                throw e
            } catch (e: IllegalStateException) {
                // restoreEditCheckpoint's fingerprint check throws exactly this
                // when the files changed since review (protecting against
                // clobbering an intervening manual edit). Retrying can never
                // succeed, and this used to discard the checkpoint and clear the
                // card - leaving a *rejected* edit in the working tree with no
                // way back. Keep the checkpoint and let the user decide:
                // forceRestoreEdit() or keepCurrentFiles().
                stateDelegate.setEditReview(state.copy(restoreConflict = true))
                stateDelegate.appendChatMessage(
                    ChatMessage.error(
                        "Nothing was restored: the files changed after review. Restore anyway " +
                            "(overwrites those later changes) or keep the current files."
                    )
                )
            } catch (_: Exception) {
                stateDelegate.setEditReview(state)
                stateDelegate.appendChatMessage(
                    ChatMessage.error("Restore stopped: the project changed after review.")
                )
            } finally {
                stateDelegate.setChatLoading(false)
            }
        }
    }

    val selectionDelegate = SelectionDelegate(logHandler::onAiLog)

    val gitDelegate = GitDelegate(settingsViewModel, viewModelScope, logHandler::onBuildLog, logHandler::onProgress)

    val repoDelegate = RepoDelegate(
        platform.dirs.projectsDir,
        settingsViewModel,
        viewModelScope,
        logHandler::onBuildLog,
        logHandler::onAiLog,
        logHandler::onProgress,
        logHandler::onGitProgress
    )


    // --- Public State Exposure (Delegated) ---

    // Expose StateFlows directly from delegates to avoid boilerplate duplication
    val loadingProgress = stateDelegate.loadingProgress
    val isTargetAppVisible = stateDelegate.isTargetAppVisible
    val currentWebUrl = stateDelegate.currentWebUrl
    val currentWebProjectDir = stateDelegate.currentWebProjectDir
    val buildLog = stateDelegate.buildLog
    val filteredLog = stateDelegate.filteredLog
    val pendingRoute = stateDelegate.pendingRoute
    val webReloadTrigger = stateDelegate.webReloadTrigger

    /** What the Deploy Offer shows; see [DeployUi]. Replaces the old dialog and snackbar flows. */
    private val _deployUi = MutableStateFlow<DeployUi>(DeployUi.Hidden)
    val deployUi = _deployUi.asStateFlow()

    private fun postDeploy(ui: DeployUi) {
        _deployUi.value = ui
    }

    /**
     * A finished-with-success result. The URL comes from a commit status on the user's repository,
     * which a collaborator or the build service controls, so it is only offered as "Open" when it
     * is plain https on GitHub or Cloudflare Pages.
     */
    private fun postDeploySettled(message: String, url: String? = null) =
        postDeploy(DeployUi.Settled(message, url?.takeIf { isSafeDeployUrl(it) }))

    private fun postDeployFailed(message: String, refusal: Refusal, url: String? = null) =
        postDeploy(DeployUi.Failed(message, refusal, url?.takeIf { isSafeDeployUrl(it) }))

    /** One-shot "open the Settings screen" requests from chat error messages. */
    private val _openSettingsRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val openSettingsRequests = _openSettingsRequests.asSharedFlow()
    fun requestOpenSettings() {
        _openSettingsRequests.tryEmit(Unit)
    }

    /**
     * Entry point for the rail's Deploy item. The first deploy shows the Offer with its disclosure,
     * because it creates a GitHub repository and publishes a public site, and waits for the tap on
     * it; once confirmed it runs directly.
     */
    fun requestDeploy() {
        if (settingsViewModel.isDeployConfirmed()) deployWebProject() else postDeploy(DeployUi.Disclosure)
    }

    /** The tap on the Offer's Invite: the disclosure was in front of the person, so this is consent. */
    fun confirmDeploy() {
        settingsViewModel.setDeployConfirmed(true)
        deployWebProject()
    }

    /** Hides the Offer. Ignored while a deploy is running: its status has nowhere else to live. */
    fun dismissDeploy() {
        if (_deployUi.value !is DeployUi.Working) _deployUi.value = DeployUi.Hidden
    }
    val webHardReloadTrigger = stateDelegate.webHardReloadTrigger

    val isSelectMode = selectionDelegate.isSelectMode
    val isContextualChatVisible = selectionDelegate.isContextualChatVisible
    val selectionMark = selectionDelegate.mark

    /** Null where there is no bridge, which hides the Termux tab. */
    val termux = platform.commandBridge?.let {
        com.hereliesaz.ideaz.blood.TermuxConsole(it, viewModelScope) {
            // Show a Blood build's web output as soon as it is back.
            val built = bloodProjectDir()?.let { dir -> File(dir, "dist/index.html").isFile } == true
            if (built) {
                openPreview()
                // The URL may be unchanged, so a mounted preview needs telling.
                stateDelegate.triggerWebHardReload()
            }
        }
    }

    /** Runs [line] against the open project's copy in Termux, or feeds it to what is running. */
    fun submitToTermux(line: String) {
        termux?.submit(line, openProjectDir()?.absolutePath.orEmpty())
    }

    /** The open project's path when it is a Blood project, else null. */
    fun bloodProjectDir(): String? = openProjectDir()
        ?.takeIf { com.hereliesaz.ideaz.utils.ProjectAnalyzer.isBloodProject(it) }?.absolutePath

    // A blank name resolves to the projects root, which is all of IDEaz's private storage.
    private fun openProjectDir(): File? = settingsViewModel.getAppName()?.takeIf { it.isNotBlank() }
        ?.let { settingsViewModel.getProjectPath(it) }

    /** Backs the AI's `blood_check`, echoed to the log so the person sees what it saw. */
    private fun bloodCheckFor(projectDir: File): (suspend () -> String)? {
        val bridge = platform.commandBridge ?: return null
        if (!com.hereliesaz.ideaz.utils.ProjectAnalyzer.isBloodProject(projectDir)) return null
        return {
            BloodToolchain(bridge).checkReport(projectDir)
                .also { stateDelegate.appendAiLog("[blood check] $it") }
        }
    }

    // Track the last user prompt to restore context after an app restart
    private var lastPrompt: String? = null

    val ownedRepos = repoDelegate.ownedRepos
    val repoFetchError = repoDelegate.repoFetchError
    val commitHistory = gitDelegate.commitHistory
    val branches = gitDelegate.branches
    val gitStatus = gitDelegate.gitStatus

    /**
     * Hides the global "Working..." dialog without cancelling whatever
     * operation is actually running - that operation has no cancellation
     * handle exposed to the UI today. This previously had no dismiss path at
     * all: opening the Clone tab on a slow or offline connection locked the
     * entire app behind an unresponsive modal until the underlying network
     * call timed out on its own. The operation still completes (or fails) in
     * the background and updates its own state normally; this just stops
     * blocking the screen while it does.
     */
    fun dismissLoadingDialog() = stateDelegate.setLoadingProgress(null)

    // --- File Observation ---

    private var fileObserver: AutoCloseable? = null

    /**
     * Starts watching the project directory for file changes.
     * Currently used to trigger WebView reloads for Web projects.
     */
    private fun startFileObservation(projectDir: File) {
        fileObserver?.close()
        fileObserver = platform.hooks.watchProject(projectDir) {
            stateDelegate.triggerWebReload()
        }
    }

    // --- Lifecycle ---

    override fun onCleared() {
        super.onCleared()
        fileObserver?.close()
    }

    /**
     * Public entry point for releasing this ViewModel's resources.
     *
     * This ViewModel is deliberately Application-scoped - constructed once
     * directly in [com.hereliesaz.ideaz.MainApplication.onCreate], not
     * through a [androidx.lifecycle.ViewModelProvider] - so the framework
     * never calls [onCleared] (that's `protected`, and only a
     * `ViewModelStore` invokes it). Exposed here, and called from
     * `MainApplication.onTerminate()`, so the release path is at least
     * reachable rather than permanently dead code.
     */
    fun releaseResources() {
        onCleared()
    }

    // --- Proxy Methods (Forwarding calls to Delegates) ---

    // PREVIEW

    /**
     * Rail "Run" action: mount the current project in the WebView preview.
     *
     * For a web project there is nothing to build - the working tree *is* the
     * app. Previously this went through a BuildDelegate that also owned the
     * remote-APK pipeline and an on-device Wasm compiler; both are gone, and
     * what is left is what actually happened for the only supported project
     * type: point the preview at the project and show it.
     */
    fun openPreview() {
        val appName = settingsViewModel.getAppName()
        if (appName.isNullOrBlank()) {
            logHandler.onBuildLog("[IDE] No project loaded. Open or create one first.\n")
            return
        }
        val projectDir = settingsViewModel.getProjectPath(appName)
        // Ask ProjectAnalyzer, not `File(projectDir, "index.html")`. This used to
        // check the repo root only, so a project whose entry point lives at
        // public/index.html or src/index.html - which the load gate admits and
        // launchTargetApp mounts happily - was refused right here. Build and App
        // View disagreed about the same project.
        val entryPoint = ProjectAnalyzer.findWebEntryPoint(projectDir)
        if (entryPoint == null) {
            logHandler.onBuildLog(
                "[IDE] $appName has no index.html, so there is nothing to preview.\n"
            )
            clearPreview()
            return
        }
        stateDelegate.setCurrentWebProjectDir(projectDir)
        // Navigate to the entry point that was actually found, not always the
        // root's own index.html - a project whose entry lives at
        // public/index.html passed the check above but WebProjectPathHandler
        // has no root-level index.html to serve, so it used to show its "no
        // index.html" diagnostic despite the gate having just admitted it.
        stateDelegate.setCurrentWebUrl(WebProjectUrlUtils.localProjectUrl(entryPoint))
        stateDelegate.setTargetAppVisible(true)
    }

    /** Unmounts whatever the preview holds, so it never shows under another project's name. */
    private fun clearPreview() {
        fileObserver?.close()
        fileObserver = null
        stateDelegate.setCurrentWebUrl(null)
        stateDelegate.setCurrentWebProjectDir(null)
        stateDelegate.setTargetAppVisible(false)
    }

    // GIT Operations
    fun refreshGitData(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            gitDelegate.refreshGitData()
            onComplete()
        }
    }
    fun gitFetch() { viewModelScope.launch { gitDelegate.fetch() } }
    fun gitPull() { viewModelScope.launch { gitDelegate.pull() } }
    fun gitPush() { viewModelScope.launch(Dispatchers.IO) { gitDelegate.push() } }
    fun gitStash(m: String?) { viewModelScope.launch { gitDelegate.stash(m) } }
    fun gitUnstash() { viewModelScope.launch { gitDelegate.unstash() } }
    fun switchBranch(b: String) { viewModelScope.launch { gitDelegate.switchBranch(b) } }
    fun gitCommit(message: String) {
        if (message.isBlank()) return
        viewModelScope.launch { gitDelegate.commit(message) }
    }

    /**
     * Publishes the open project.
     *
     * Commits and pushes to the project's own (private) repository, then asks
     * the central HereLiesAz/workflows Worker to build exactly that commit and
     * publish only its build output ([WebDeployClient]). The project carries no
     * workflow, and its repository is never what gets served - which is what
     * used to put `.env` files and `.ideaz/` history on GitHub Pages.
     */
    fun deployWebProject() {
        // A double tap used to run two commit/addAll/push sequences on the same repository.
        if (!deployInFlight.compareAndSet(false, true)) {
            logHandler.onBuildLog("A deploy is already running.")
            return
        }
        // A previous deploy's poller must not post its result over this one's state.
        pollingJob?.cancel()
        postDeploy(DeployUi.Working())
        val appName = settingsViewModel.getAppName()
        viewModelScope.launch {
            logHandler.onBuildLog("Deploying: push to GitHub, then build and publish centrally...")
            try {
                if (appName.isNullOrBlank()) {
                    logHandler.onBuildLog("Deploy failed: no project is open.")
                    postDeployFailed("Deploy failed: no project is open.", Refusal.Invalid)
                    return@launch
                }
                if (ProjectAnalyzer.isBloodOnly(settingsViewModel.getProjectPath(appName))) {
                    logHandler.onBuildLog("Deploy failed: Blood projects cannot be deployed yet.")
                    postDeployFailed("Deploy failed: Blood projects cannot be deployed yet.", Refusal.Invalid)
                    return@launch
                }
                // Publishing is the one step that needs an account, so it is the
                // one step that asks for a token - and it creates the repository
                // if this project has never been published. Everything before
                // this point works offline.
                if (!repoDelegate.ensureRemoteRepository(appName)) {
                    postDeployFailed("Deploy needs a GitHub token. Add one in Settings under \"API Keys\", then try again.", Refusal.Invalid)
                    return@launch
                }

                // The token is only ever sent to https://github.com. A project's
                // .git/config can point origin anywhere, so refuse before any push
                // (including the init-files push below) rather than after it.
                withContext(Dispatchers.IO) {
                    GitManager(settingsViewModel.getProjectPath(appName)).requireGitHubRemote("origin")
                }

                // Write .gitignore / AGENTS_SETUP.md / version.properties and
                // untrack anything secret-shaped before the commit below, whose
                // addAll() would otherwise sweep it up.
                repoDelegate.forceUpdateInitFiles()
                // Both commit() and push() return Boolean and never throw - they
                // catch every failure internally and log it via onLog - so their
                // result must be checked explicitly. The specific reason is
                // already in the build log from gitDelegate's own onLog calls.
                if (!gitDelegate.commit("Deploy: ${System.currentTimeMillis()}")) {
                    logHandler.onBuildLog("Deploy failed: could not commit changes. See the log above for details.")
                    postDeployFailed("Deploy failed: could not commit your changes. Check the log for the reason, then try again.", Refusal.Unreachable)
                    return@launch
                }
                if (!gitDelegate.push()) {
                    logHandler.onBuildLog("Deploy failed: push did not complete. See the log above for details.")
                    postDeployFailed(
                        "Deploy failed: could not push to GitHub" +
                            (gitDelegate.lastPushError?.let { ": $it" } ?: ". Check your connection and that your token can write to the repository."),
                        Refusal.Unreachable,
                    )
                    return@launch
                }

                val token = settingsViewModel.getGithubToken()
                val projectDir = settingsViewModel.getProjectPath(appName)
                val repository = withContext(Dispatchers.IO) { gitHubOriginUrl(projectDir) }
                    ?.removePrefix("https://github.com/")
                val sha = gitDelegate.getHeadSha()
                if (token.isNullOrBlank() || repository == null || sha == null) {
                    logHandler.onBuildLog("Pushed, but could not request a build: no token, GitHub origin or commit.")
                    postDeployFailed("Pushed, but the build could not be requested: the GitHub token, repository or commit is missing.", Refusal.Invalid)
                    return@launch
                }

                logHandler.onBuildLog("Pushed $sha to $repository. Requesting a central build...")
                when (val result = WebDeployClient().requestDeploy(token, repository, sha)) {
                    is WebDeployClient.Result.Accepted -> {
                        logHandler.onBuildLog("Build requested. The site will be served at ${result.siteUrl}")
                        postDeploy(DeployUi.Working("The build is running; the site will be at ${result.siteUrl}"))
                        startWebDeploymentPolling(token, repository, sha, result.statusContext)
                    }
                    is WebDeployClient.Result.Refused -> {
                        // 403 for a repository the central owner does not hold:
                        // the push still happened, only publishing is unavailable.
                        logHandler.onBuildLog(
                            "Pushed, but the central build was refused (${result.httpCode}): ${result.message}"
                        )
                        postDeployFailed("Pushed to your private repository, but publishing was refused: ${result.message}", refusalForHttp(result.httpCode))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logHandler.onBuildLog("Deploy failed: ${e.message}")
                postDeployFailed("Deploy failed: ${e.message ?: "unexpected error"}. See the log for details.", Refusal.Unreachable)
            } finally {
                deployInFlight.set(false)
            }
        }
    }

    private val deployInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    private var pollingJob: Job? = null
    private var aiveWatch: Job? = null

    /**
     * Follows the commit status the central build reports on [sha]. Keyed to
     * the pushed commit, so a site built from an earlier push never reads as
     * this deploy's success.
     */
    private fun startWebDeploymentPolling(token: String, repository: String, sha: String, context: String) {
        pollingJob?.cancel()
        val (owner, repo) = repository.split("/", limit = 2).let { it[0] to it[1] }
        pollingJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            val timeout = 15 * 60 * 1000L
            var lastState: String? = null

            while (System.currentTimeMillis() - startTime < timeout) {
                try {
                    val service = GitHubApiClient.createService(token)
                    // Newest first; the first entry for the context is current.
                    val status = service.listCommitStatuses(owner, repo, sha).firstOrNull { it.context == context }
                    when (status?.state) {
                        "success" -> {
                            // Don't swap the WebView to the public URL automatically — the user
                            // is likely still iterating on local edits (userflow audit #11).
                            val url = status?.targetUrl.orEmpty()
                            logHandler.onBuildLog("Deployment successful: $url")
                            logHandler.onAiLog("Deployment successful: $url (open in browser to verify the live site)")
                            postDeploySettled("Deployment successful.", url.takeIf { it.isNotBlank() })
                            return@launch
                        }
                        "failure", "error" -> {
                            logHandler.onBuildLog(
                                "Deployment failed: ${status?.description.orEmpty()} ${status?.targetUrl.orEmpty()}".trim()
                            )
                            postDeployFailed(
                                "Deployment failed: ${status?.description.orEmpty().ifBlank { "the central build reported an error" }}. " +
                                    "Fix the problem and Deploy again; the build log has details.",
                                Refusal.Invalid,
                                status?.targetUrl?.takeIf { it.isNotBlank() },
                            )
                            return@launch
                        }
                        else -> {
                            val state = status?.state ?: "queued"
                            if (state != lastState) logHandler.onBuildLog("Deployment status: $state...")
                            lastState = state
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    logHandler.onBuildLog("Error polling deployment status: ${e.message}")
                    com.hereliesaz.ideaz.platform.Log.w("MainViewModel", "Operation failed", e)
                }
                delay(15_000)
            }
            logHandler.onBuildLog("Stopped waiting for the deployment after 15 minutes; it may still finish.")
            postDeployFailed("Stopped waiting for the deployment after 15 minutes; it may still finish.", Refusal.Expired)
        }
    }

    // AI Operations
    //
    // Phase 1 default: every prompt entry point routes through [sendChatMessage] so
    // the GeminiAdapter conversational/tool-use path drives all AI work. The legacy
    // [AIDelegate.startContextualAITask] (Jules + Gemini one-shot) is invoked only
    fun sendPrompt(p: String?) = sendPrompt(p, emptyList())

    fun sendPrompt(p: String?, referenceParts: List<com.hereliesaz.ideaz.ai.ChatPart>) {
        if (p.isNullOrBlank() && referenceParts.isEmpty()) return
        val text = p.orEmpty()
        lastPrompt = text
        sendChatMessage(text, referenceParts, SettingsViewModel.KEY_AI_ASSIGNMENT_CONTEXTLESS)
    }

    fun submitContextualPrompt(p: String) {
        lastPrompt = p
        val context = selectionDelegate.pendingContextInfo
        val richPrompt = if (context != null) {
            // Labelled, so the model can tell the element apart from the request.
            // AiRepoContext.systemPreamble tells it how to read this block - in
            // particular to jump straight to `source` when the bridge resolved one.
            "ELEMENT CONTEXT:\n$context\n\nREQUEST:\n$p"
        } else p
        sendChatMessage(richPrompt, emptyList(), SettingsViewModel.KEY_AI_ASSIGNMENT_OVERLAY)
    }


    // SELECT MODE

    fun toggleSelectMode(b: Boolean) = selectionDelegate.toggleSelectMode(b)

    /**
     * The user tapped at [x],[y] (device px, relative to the preview) while in
     * select mode. Asks the WebView to identify the element there; the answer
     * comes back through [handleWebElementContext].
     */
    fun handleSelection(x: Float, y: Float) {
        if (stateDelegate.currentWebUrl.value == null) {
            selectionDelegate.onSelectionMissed()
            return
        }
        platform.hooks.requestInspect(x, y)
    }

    /**
     * Receives DOM context JSON from the web bridge when the user taps an element
     * in Select Mode while a PWA/Web project is shown.
     *
     * Routes it to [SelectionDelegate] so the prompt panel opens with the
     * element attached.
     *
     * @param json  Raw JSON from [WebViewBridge.onElementTapped].
     */
    fun handleWebElementContext(json: String) {
        stateDelegate.appendAiLog(summarizeWebElement(json))
        selectionDelegate.onWebElementContext(json)
    }

    fun clearSelection() = selectionDelegate.clearContext()

    /** Before/after text preview of one reviewed file; blocking file IO, call off the main thread. */
    fun editDiff(checkpoint: com.hereliesaz.ideaz.ai.IdeEditCheckpoint, relativePath: String): String =
        IdeTools(File(checkpoint.projectPath)).editDiff(checkpoint, relativePath)
    fun closeContextualChat() = selectionDelegate.dismissContextualChat()
    fun setPendingRoute(r: String?) = stateDelegate.setPendingRoute(r)

    /** Triggers a soft reload of the WebView (no cache bust). */
    fun triggerWebReload() = stateDelegate.triggerWebReload()

    /** Clears the WebView cache and triggers a hard reload. */
    fun triggerWebHardReload() = stateDelegate.triggerWebHardReload()

    // REPO Operations
    fun fetchGitHubRepos() = repoDelegate.fetchGitHubRepos()
    fun scanLocalProjects() = repoDelegate.scanLocalProjects()
    fun getLocalProjectsWithMetadata() = repoDelegate.getLocalProjectsWithMetadata()
    // forceUpdateInitFiles() is now suspend (see RepoDelegate for why); this
    // proxy is called from a plain Compose onClick, not a coroutine, so it
    // needs its own launch. Callers already inside a coroutine (deployWebProject,
    // etc.) call repoDelegate.forceUpdateInitFiles() directly to actually await it.
    fun forceUpdateInitFiles() {
        viewModelScope.launch { repoDelegate.forceUpdateInitFiles() }
    }
    /** Toast from any thread. */
    private fun showToast(message: String) {
        viewModelScope.launch(Dispatchers.Main) {
            platform.notifier.show(message, long = true)
        }
    }

    /**
     * Creates a new project. Entirely local and offline: no GitHub account, no
     * token, no network.
     *
     * This used to be `createGitHubRepository`, which made the remote first and
     * cloned it back down, so the Create button was hard-gated on a token. The
     * repository is now created by the first Deploy
     * ([RepoDelegate.ensureRemoteRepository]), which is where a token has an
     * obvious purpose.
     */
    fun createProject(
        appName: String,
        description: String,
        githubUser: String = "",
        branchName: String = "",
        initialPrompt: String? = null,
        blood: Boolean = false,
        onSuccess: () -> Unit,
    ) {
        val nameError = com.hereliesaz.ideaz.utils.ProjectNames.validate(appName)
        if (nameError != null) {
            logHandler.onOverlayLog(nameError)
            showToast(nameError)
            return
        }
        // Held for the first Deploy - there is no repository to attach it to yet.
        settingsViewModel.saveRepoDescription(description)
        // SetupTab's "GitHub User" and "Branch" fields are editable in Create
        // mode but weren't wired to anything - typing a custom value there
        // was silently discarded in favor of whatever was previously saved
        // (or "main"), regardless of what the form actually showed.
        val owner = githubUser.takeIf { it.isNotBlank() } ?: settingsViewModel.getGithubUser().orEmpty()
        val branch = branchName.takeIf { it.isNotBlank() } ?: "main"
        saveAndInitialize(appName, owner, branch, initialPrompt, blood)
        onSuccess()
    }

    /** Selects a repo and prepares it for use. */
    fun selectRepositoryForSetup(repo: GitHubRepoResponse, onSuccess: () -> Unit) {
        repoDelegate.selectRepositoryForSetup(repo) { owner, branch ->
            // The callback itself isn't a suspend lambda even though
            // RepoDelegate invokes it from inside a coroutine - needs its
            // own scope to call the now-suspend forceUpdateInitFiles().
            viewModelScope.launch { repoDelegate.forceUpdateInitFiles() }
            onSuccess()
        }
    }

    /**
     * Saves configuration and opens the preview.
     * Common exit path for Setup/Clone/Load flows.
     */
    fun saveAndInitialize(appName: String, user: String, branch: String, initialPrompt: String? = null, blood: Boolean = false) {
        // Projects made before names were validated may contain spaces; keep them openable as
        // long as the name is a plain existing directory name (never a path).
        val legacyExisting = com.hereliesaz.ideaz.utils.ProjectNames.safeFileName(appName) != null &&
            !appName.startsWith(".") && platform.dirs.projectsDir.resolve(appName).isDirectory
        val nameError = com.hereliesaz.ideaz.utils.ProjectNames.validate(appName)
        if (nameError != null && !legacyExisting) {
            logHandler.onOverlayLog("Cannot open '$appName': $nameError")
            showToast(nameError)
            return
        }
        viewModelScope.launch {
            settingsViewModel.saveProjectConfig(appName, user, branch)

            // Scaffold the project directory from the bundled React starter if
            // it doesn't already contain something previewable. Makes Save &
            // Initialize work for brand-new projects without the user having to
            // write an index.html first.
            val projectDir = platform.dirs.projectsDir.resolve(appName)
            withContext(Dispatchers.IO) {
                projectDir.mkdirs()
                // Before ensureTemplate, which adds the web starter only to a directory it cannot open.
                if (blood && !com.hereliesaz.ideaz.blood.BloodTemplate.write(projectDir, appName)) {
                    logHandler.onOverlayLog("$appName already has files; opened it without the Blood template.")
                }
                com.hereliesaz.ideaz.utils.TemplateManager.ensureTemplate(platform.assets, projectDir)

                // "Every project is a git repository and git is the source of
                // truth" - but nothing initialised one on the local path. Only
                // forceUpdateInitFiles did, and that runs on Deploy, so a project
                // created and edited offline had no history to inspect, no undo
                // below the AI's own checkpoints, and nothing to push when the
                // user finally did connect an account.
                //
                // The initial commit is not gated on whether the
                // starter was just scaffolded. An imported folder is the case
                // that gating broke: files present, nothing scaffolded, so it got
                // `init` and no commit - a repository with no HEAD, which is a
                // worse state than either alternative. An empty directory commits
                // fine (verified in GitManagerTest), so there is nothing to guard.
                val git = GitManager(projectDir)
                if (!git.isRepo()) {
                    // Before the first `git add`: an imported folder can hold a
                    // .env or a keystore, and nothing may ever commit it.
                    val ignored = runCatching { com.hereliesaz.ideaz.utils.DeployIgnore.ensure(projectDir) }
                        .onFailure { logHandler.onBuildLog("[GIT] No initial commit: could not write .gitignore: ${it.message}\n") }
                        .isSuccess
                    git.init()
                    if (ignored) {
                        runCatching { git.addAll(); git.commit("Initial commit") }
                            .onFailure { logHandler.onBuildLog("[GIT] Initial commit failed: ${it.message}\n") }
                    }
                }
            }

            // Projects live entirely on-device for the edit loop. No GitHub
            // upload, no Actions workflow scaffold, no Pages deploy - the user
            // explicitly triggers remote hosting via the rail's Deploy item
            // (deployWebProject). This used to be an `if (!type.isWebLike())`
            // guard around forceUpdateInitFiles(); with one project type the
            // guard is always true, so the call is simply gone.

            openPreview()

            // Dispatch the initial prompt only now - the project is scaffolded,
            // so the AI runs against real files (fixes the race where the prompt
            // fired before scaffolding finished).
            if (!initialPrompt.isNullOrBlank()) {
                sendPrompt(initialPrompt)
            }
        }
    }

    fun loadProject(name: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            stateDelegate.clearChatHistory()
            settingsViewModel.setAppName(name)
            // Sync the saved branch name to whatever the local repo is actually on.
            // Previously, KEY_BRANCH_NAME stayed at whatever the prior project used
            // (or the literal "main" default), so loading a "master"-default repo
            // would commit/push to the wrong branch.
            gitDelegate.getCurrentBranch()?.let { actualBranch ->
                settingsViewModel.saveBranchName(actualBranch)
            }

            // Whether a project is previewable is a property of what is on
            // disk, so re-derive it on every load. This used to also re-derive a
            // ProjectType and a target Java package into global settings, then
            // refuse anything outside `ProjectType.selectable` - a list with one
            // entry on it.
            val projectDir = settingsViewModel.getProjectPath(name)
            val openable = withContext(Dispatchers.IO) { ProjectAnalyzer.isOpenable(projectDir) }
            if (!openable) {
                stateDelegate.setCurrentWebUrl(null)
                stateDelegate.setTargetAppVisible(false)
                logHandler.onOverlayLog(
                    "$name has no index.html, package.json or package.blood, so IDEaz cannot open it. " +
                        "The project was not modified."
                )
                onSuccess()
                return@launch
            }

            val user = settingsViewModel.getGithubUser()
            if (!user.isNullOrBlank()) {
                // (selectRepositoryForSetup) does this; loading a local project
            }

            // Re-mount only after the previewable check above has passed.
            stateDelegate.setCurrentWebUrl(null)
            launchTargetApp()
            onSuccess()
        }
    }

    fun forkRepository(u: String, onSuccess: () -> Unit = {}) {
        val parts = u.removePrefix("https://github.com/")
            .removeSuffix(".git")
            .split("/")
            .filter { it.isNotBlank() }

        if (parts.size < 2) {
            logHandler.onOverlayLog("Invalid repository format. Use 'owner/repo'.")
            return
        }

        val owner = parts[0]
        val repo = parts[1]

        repoDelegate.forkRepository(owner, repo) { newOwner, newRepo, _ ->
            viewModelScope.launch {
                repoDelegate.forceUpdateInitFiles()
                onSuccess()
            }
        }
    }

    /**
     * Imports an external project folder via Storage Access Framework URI.
     * Copies the folder to the app's internal storage (`filesDir`) for read/write access.
     * This is necessary because direct in-place editing of `content://` URIs is limited/unreliable for build tools.
     */
    fun registerExternalProject(u: String) {
        viewModelScope.launch(Dispatchers.IO) {
            // Set once the copy exists; cleared only when the import succeeds. A failure or a
            // cancellation mid-copy would otherwise leave a half-copied folder that
            // scanLocalProjects lists as a project.
            var partialDir: File? = null
            var keepDir = false
            try {
                // Convert to DocumentFile
                val documentFile = platform.hooks.openExternalTree(u)

                if (documentFile == null || !documentFile.isDirectory) {
                    logHandler.onOverlayLog("Invalid project directory selected.")
                    return@launch
                }

                // Handle Name Collision
                // The provider supplies the folder name: make it a valid project name.
                val baseName = com.hereliesaz.ideaz.utils.ProjectNames.sanitize(
                    documentFile.name, "Imported_${System.currentTimeMillis()}"
                )
                var projectName = baseName
                var destDir = platform.dirs.projectsDir.resolve(projectName)

                var counter = 1
                while (destDir.exists()) {
                    projectName = "${baseName}_$counter"
                    destDir = platform.dirs.projectsDir.resolve(projectName)
                    counter++
                }
                partialDir = destDir

                logHandler.onOverlayLog("Importing project '$projectName'...")
                logHandler.onProgress(0)

                // Copy files
                copyDocumentFileToLocal(documentFile, destDir)

                logHandler.onOverlayLog("Import complete.")
                logHandler.onProgress(null)

                // Same check loadProject() enforces. Without it, importing a
                // folder IDEaz cannot preview used to fully initialize it anyway -
                // pushing CI workflows and injecting crash-reporting code for a
                // project type this app no longer edits.
                if (!com.hereliesaz.ideaz.utils.ProjectAnalyzer.isOpenable(destDir)) {
                    destDir.deleteRecursively()
                    partialDir = null
                    val message = "$projectName has no index.html, package.json or package.blood, so IDEaz " +
                        "cannot open it. The imported folder was not kept."
                    logHandler.onOverlayLog(message)
                    // The log line alone previously landed only in the AI Log
                    // tab of a collapsed bottom sheet - from the user's seat,
                    // "Add External Project" appeared to silently do nothing
                    // (no dialog, no toast, the Load tab list unchanged) while
                    // it had actually copied, inspected, and then deleted
                    // their folder.
                    withContext(Dispatchers.Main) {
                        platform.notifier.show(message, long = true)
                    }
                    return@launch
                }

                val owner = settingsViewModel.getGithubUser() ?: "local"
                val branch = "main"

                keepDir = true
                withContext(Dispatchers.Main) {
                    saveAndInitialize(projectName, owner, branch)
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logHandler.onOverlayLog("Failed to import project: ${e.message}")
                com.hereliesaz.ideaz.platform.Log.w("MainViewModel", "Operation failed", e)
            } finally {
                if (!keepDir) runCatching { partialDir?.deleteRecursively() }
                logHandler.onProgress(null)
            }
        }
    }

    private fun copyDocumentFileToLocal(src: com.hereliesaz.ideaz.platform.ExternalTree, dest: File) {
        if (src.isDirectory) {
            if (!dest.exists()) dest.mkdirs()
            val root = dest.canonicalFile
            src.children().forEach { file ->
                // A hostile provider can return names like "../x": skip anything that is not a
                // plain file name or that would resolve outside the destination.
                val safeName = com.hereliesaz.ideaz.utils.ProjectNames.safeFileName(file.name)
                if (safeName == null) {
                    logHandler.onBuildLog("[IMPORT] Skipped an entry with an unsafe name: ${file.name}\n")
                    return@forEach
                }
                val destFile = File(dest, safeName)
                if (!destFile.canonicalPath.startsWith(root.path + File.separator)) return@forEach
                copyDocumentFileToLocal(file, destFile)
            }
        } else {
            if (src.name != null) {
                src.openInput()?.use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    /**
     * Commits and pushes a project, then deletes the local copy - but only when
     * nothing would be lost. When the project has no GitHub remote, no token is
     * set, the push fails, or any local branch has commits GitHub lacks, nothing
     * is deleted and [onConfirmNeeded] receives the reason; the UI asks the user
     * and calls back with [force] = true only after an explicit confirmation.
     *
     * Previously a missing token only logged a warning and deleted anyway, so a
     * local-only project (every project until its first Deploy) lost all its
     * commits, and one with a token but no remote could not be deleted at all.
     */
    fun syncAndDeleteProject(n: String, force: Boolean = false, onConfirmNeeded: (String) -> Unit = {}) {
        if (n.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val projectDir = settingsViewModel.getProjectPath(n)
                if (projectDir.exists() && !force) {
                    logHandler.onBuildLog("Syncing project '$n' before deletion...\n")
                    val risk = syncBeforeDelete(n, projectDir)
                    if (risk != null) {
                        logHandler.onBuildLog("Not deleted: $risk\n")
                        withContext(Dispatchers.Main) { onConfirmNeeded(risk) }
                        return@launch
                    }
                    logHandler.onBuildLog("Project synced successfully.\n")
                }
                performLocalDeletion(n)
                logHandler.onBuildLog("Project '$n' deleted.\n")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logHandler.onBuildLog("Error syncing/deleting project: ${e.message}\n")
            }
        }
    }

    /** Commits and pushes [projectDir]; returns why deleting it would lose work, or null when it would not. */
    private fun syncBeforeDelete(name: String, projectDir: File): String? {
        val git = GitManager(projectDir)
        if (!git.isRepo()) return "'$name' is not a git repository, so none of it is on GitHub."
        try {
            if (git.hasChanges()) {
                git.addAll()
                git.commit("Sync before delete")
            }
        } catch (e: Exception) {
            return "its changes could not be committed (${e.message})."
        }
        if (git.remoteUrl("origin") == null) {
            return "'$name' has never been deployed, so this device holds the only copy."
        }
        val token = settingsViewModel.getGithubToken()
        if (token.isNullOrBlank()) return "no GitHub token is set, so local commits could not be pushed."
        val user = settingsViewModel.getGithubUser() ?: "git"
        try {
            git.push(user, token) { p, t -> logHandler.onGitProgress(p, t) }
        } catch (e: Exception) {
            return "the push failed (${e.message}), so local commits may exist only on this device."
        }
        val unpushed = runCatching { git.unpushedBranches() }
            .getOrElse { return "could not check for unpushed branches (${it.message})." }
        if (unpushed.isNotEmpty()) {
            return "these branches have commits that are not on GitHub: ${unpushed.joinToString(", ")}."
        }
        return null
    }

    private suspend fun performLocalDeletion(n: String) {
        val projectDir = settingsViewModel.getProjectPath(n)
        if (projectDir.exists()) {
            if (!projectDir.deleteRecursively()) {
                if (projectDir.exists()) {
                    throw java.io.IOException("Failed to delete project directory: ${projectDir.absolutePath}")
                }
            }
        }
        withContext(Dispatchers.Main) {
            settingsViewModel.removeProject(n)
            settingsViewModel.removeProjectPath(n)
            if (settingsViewModel.getAppName() == n) {
                settingsViewModel.setAppName("")
                stateDelegate.clearChatHistory()
            }
            scanLocalProjects()
        }
    }

    // UPDATE Operations

    // MISC

    fun clearLog() = stateDelegate.clearLog()

    /**
     * Shows the project running: mounts it at the asset-loader root and
     * switches to App View.
     *
     * Took a `Context` until the Android branch went away - it resolved a
     * target package name and handed off to the launcher for an installed APK.
     */
    fun launchTargetApp() {
        val appName = settingsViewModel.getAppName() ?: return
        val projectDir = settingsViewModel.getProjectPath(appName)
        if (stateDelegate.currentWebUrl.value == null) {
            // Mount the project at the asset-loader root (same-origin,
            // service-worker safe; resolves root-absolute references).
            val entryPoint = ProjectAnalyzer.findWebEntryPoint(projectDir)
            if (entryPoint == null) {
                // App View mounting is gated on currentWebUrl being set, so
                // setTargetAppVisible(true) with no URL used to fall through to
                // MainScreen's Android placeholder - "Android target host arrives
                // in Phase 2" - for a web project that was simply missing its
                // entry file. Surface the real problem and stay put.
                logHandler.onOverlayLog(
                    if (ProjectAnalyzer.isBloodProject(projectDir)) {
                        "Blood project: there is no preview for it yet."
                    } else {
                        "Can't launch: this project has no index.html. Add one to preview it."
                    }
                )
                clearPreview()
                return
            }
            stateDelegate.setCurrentWebProjectDir(projectDir)
            // See openPreview() for why this must be the entry point that was
            // actually found, not always the root's own index.html.
            stateDelegate.setCurrentWebUrl(WebProjectUrlUtils.localProjectUrl(entryPoint))
        }
        startFileObservation(projectDir)
        stateDelegate.setTargetAppVisible(true)
    }

    /**
     * Returns the list of credentials the user still needs to configure before any
     * project flow (Create / Open project / Clone-select) can succeed.
     *
     * The AI credential checked here follows whichever model the "Default" AI
     * Assignment actually resolves to (SettingsViewModel.getAiAssignment ranks
     * providers by which key the user has saved - see AiModels.defaultRanking),
     * not a hardcoded Gemini assumption. A model with no required key (on-device,
     * the Gemini app bridge) needs nothing here at all. Previously this always
     * demanded a Google AI Studio key even for a user who'd configured a
     * different provider entirely (or none, and only wanted GitHub/manual use).
     * The Jules API key is only required if the user has explicitly assigned
     * Jules to one of the AI task slots (Phase 2 territory).
     */
    fun checkRequiredKeys(assignment: String = SettingsViewModel.KEY_AI_ASSIGNMENT_DEFAULT): List<String> {
        val missing = mutableListOf<String>()
        // A GitHub token is deliberately NOT required here. You can scaffold a
        // project, edit it with the AI, and see it running with no GitHub account
        // at all; the token is only needed to publish (see deployWebProject).

        val defaultModel = AiModels.findById(settingsViewModel.getAiAssignment(assignment))
        if (defaultModel != null &&
            defaultModel.requiredKey.isNotEmpty() &&
            settingsViewModel.getApiKey(defaultModel.requiredKey).isNullOrBlank()
        ) {
            missing.add("${defaultModel.displayName} API Key")
        }

        return missing
    }

    private suspend fun applyUnidiffPatchInternal(diff: String): Boolean {
        return gitDelegate.applyUnidiffPatch(diff)
    }
}

/**
 * Interface for handling log events from delegates.
 * Decouples delegates from MainViewModel implementation details.
 */
interface LogHandler {
    fun onBuildLog(msg: String)
    fun onAiLog(msg: String)
    fun onProgress(p: Int?)
    fun onGitProgress(p: Int, t: String)
    fun onOverlayLog(msg: String)
}

/**
 * Picks out the run a `/aive` command started from The Aive's status stream:
 * by [runId] when The Aive returned one; otherwise the first run with this
 * objective seen while still unfinished. A finished run before that is an
 * earlier run with the same objective (a re-sent command, or one The Aive is
 * still showing), and used to end the watch at once with its result.
 */
internal class AiveRunTracker(private val objective: String, private var runId: String?) {
    fun accept(run: AiveRunStatus): Boolean {
        runId?.let { return run.runId == it }
        if (run.objective.trim() != objective.trim() || run.isFinished) return false
        if (run.runId.isNotEmpty()) runId = run.runId
        return true
    }
}

/** `/aive <objective>` in the chat sends the objective to The Aive as a workflow. */
private val AIVE_WORKFLOW_COMMAND = Regex("""(?s)^/aive\s+(\S.*)$""")
private const val AIVE_LABEL = "The Aive"
private const val AIVE_USAGE = "Usage: /aive <objective>. It queues the objective as a workflow in The Aive, " +
    "for example: /aive add a dark mode toggle."

/** True for "/aive" with nothing after it. */
internal fun isBareAiveCommand(text: String): Boolean = text.trim().equals("/aive", ignoreCase = true)

/** The project's `origin` as `https://github.com/owner/name`, or null when it is not on GitHub. */
internal fun gitHubOriginUrl(projectDir: java.io.File): String? = runCatching {
    org.eclipse.jgit.api.Git.open(projectDir).use { git ->
        git.repository.config.getString("remote", "origin", "url")
    }
}.getOrNull()?.let(::normalizeGitHubUrl)

/** `git@github.com:o/n.git`, `https://user:token@github.com/o/n` and similar, without credentials. */
internal fun normalizeGitHubUrl(url: String): String? {
    val match = Regex("""^(?:https://(?:[^@/]+@)?github\.com/|git@github\.com:|ssh://git@github\.com/)([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?$""")
        .find(url.trim()) ?: return null
    return "https://github.com/${match.groupValues[1]}/${match.groupValues[2]}"
}

/** True for an `https` URL on github.com or a `*.pages.dev` host, with no user-info. */
internal fun isSafeDeployUrl(url: String): Boolean {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
    if (!"https".equals(uri.scheme, ignoreCase = true) || uri.rawUserInfo != null) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "github.com" || host.endsWith(".pages.dev")
}
