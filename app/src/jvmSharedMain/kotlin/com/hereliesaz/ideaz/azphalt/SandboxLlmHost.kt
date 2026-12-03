package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** What an install needs beyond the verified package. */
class SandboxInstallRequest(
    val manifest: AzphaltManifest,
    /** The signed manifest's exact bytes, committed to the sandbox as `manifest.json`. */
    val manifestBytes: ByteArray,
    val payload: Map<String, ByteArray>,
    /** Values for `llm.inputs`, by id. Required inputs must be present. */
    val inputs: Map<String, String> = emptyMap(),
    /** Owner of the sandbox repository; the token's own user when null. */
    val owner: String? = null,
    val repo: String = DEFAULT_SANDBOX_REPO,
    /**
     * The user has been shown [llmConsent] for this package and agreed. Required: installing commits
     * a workflow into the user's repository and hands it their secrets, so it must never happen on a
     * path that skipped the consent screen.
     */
    val consented: Boolean,
    /** Payload path of the runner workflow. First-party packages ship `setup/workflow.yml`. */
    val workflowPath: String = "setup/workflow.yml",
    /** Run the one-time smoke test after committing (default true). */
    val runSetup: Boolean = true,
    val onProgress: (LlmProgress) -> Unit = {},
) {
    companion object {
        const val DEFAULT_SANDBOX_REPO = "azphalt-llm-sandbox"
    }
}

class SandboxInstallResult(val install: LlmInstall, val setup: LlmResult?)

/** What the run needs. [resume] skips the dispatch and follows the run already named by [task]'s id. */
class SandboxRunRequest(
    val install: LlmInstall,
    val task: LlmTask,
    val onProgress: (LlmProgress) -> Unit = {},
    val resume: Boolean = false,
    val pollMs: Long = 5_000,
    val timeoutMs: Long = 45L * 60 * 1000,
)

/**
 * Install and run a `sandbox-weights` package in a private GitHub Actions repository
 * (azphalt spec/llm.md, "Setup" and "Sandbox"), ported from the reference host's `install.ts` and
 * `run.ts`. The package must already be verified (signature, digests, trust) by the caller: this
 * class trusts [SandboxInstallRequest.manifest] and [SandboxInstallRequest.payload] and checks the
 * workflow it is about to commit. Nothing in the package runs on the device.
 */
class SandboxLlmHost(
    private val github: SandboxGitHub,
    /** Overridable so tests need not wait; production delays on the coroutine clock. */
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun install(request: SandboxInstallRequest): SandboxInstallResult {
        require(request.consented) { "installing requires the user's consent (show llmConsent(manifest) first)" }
        require(SEGMENT.matches(request.repo)) { "invalid repo name" }
        request.owner?.let { require(SEGMENT.matches(it)) { "invalid owner name" } }
        val manifest = request.manifest
        // The id becomes a directory and a workflow file name, so it is held to a stricter shape
        // than the repository API accepts.
        require(PACKAGE_ID.matches(manifest.id)) { "invalid package id for an install path: ${manifest.id}" }
        require(request.manifestBytes.isNotEmpty()) { "the package's manifest bytes are missing" }
        val llm = requireNotNull(manifest.llm) { "${manifest.id} is not a kind:\"llm\" package" }
        llm.sandboxProblem()?.let { throw IllegalArgumentException("${manifest.name} $it") }
        val setup = requireNotNull(llm.setup)

        for (input in llm.inputs) {
            require(input.optional || !request.inputs[input.id].isNullOrEmpty()) { "input \"${input.id}\" is required" }
        }

        require(isSafePackagePath(request.workflowPath)) { "unsafe workflowPath: ${request.workflowPath}" }
        val workflow = requireNotNull(request.payload[request.workflowPath]) {
            "the package has no runner workflow at ${request.workflowPath}"
        }
        val problems = auditWorkflow(workflow.decodeToString(), setup.secrets.map { it.name })
        require(problems.isEmpty()) { "the runner workflow was refused: ${problems.joinToString("; ")}" }

        val owner = request.owner ?: github.login()
        val branch = ensurePrivateRepo(owner, request.repo, createIfMissing = true)
        val dir = "llm/${manifest.id}"
        val workflowFile = "azphalt-llm-${manifest.id}.yml"
        val files = linkedMapOf<String, ByteArray>("$dir/manifest.json" to request.manifestBytes)
        for ((path, bytes) in request.payload) files["$dir/$path"] = bytes
        files[".github/workflows/$workflowFile"] = workflow
        github.commitFiles(owner, request.repo, branch, files, "Install ${manifest.id} ${manifest.version}")

        // The value goes to Actions as a sealed secret, never into the repository or a workflow input.
        for (secret in setup.secrets) {
            val value = request.inputs[secret.input]?.takeIf(String::isNotEmpty) ?: continue
            github.putSecret(owner, request.repo, secret.name, value)
        }

        val install = LlmInstall(owner, request.repo, branch, manifest.id, manifest.version, workflowFile)
        if (!request.runSetup) return SandboxInstallResult(install, null)
        val result = run(
            SandboxRunRequest(install, LlmTask(correlationId = SandboxProtocol.newCorrelationId(), op = "setup"), request.onProgress),
        )
        return SandboxInstallResult(install, result)
    }

    /** The default branch of the private sandbox repository, created private when missing. */
    private suspend fun ensurePrivateRepo(owner: String, repo: String, createIfMissing: Boolean): String {
        github.repo(owner, repo)?.let { existing ->
            check(existing.isPrivate) { "$owner/$repo is public; an llm sandbox must be a private repository" }
            return existing.defaultBranch
        }
        check(createIfMissing) { "$owner/$repo does not exist" }
        val login = github.login()
        return github.createPrivateRepo(
            owner = owner,
            name = repo,
            description = "azphalt llm sandbox. Holds nothing but llm packages and their runs.",
            asUser = login.equals(owner, ignoreCase = true),
        ).defaultBranch
    }

    /** Dispatch (unless resuming), follow, and return the run's result. */
    suspend fun run(request: SandboxRunRequest): LlmResult {
        val install = request.install
        val task = request.task
        val deadline = nowMillis() + request.timeoutMs
        val tags = task.sessionKey?.let { LlmDelimiters.sessionTags(it, task.turn ?: 0) }.orEmpty()

        if (!request.resume) dispatch(install, task)

        var found: SandboxWorkflowRun? = null
        var lastSeq = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            check(nowMillis() <= deadline) { "run ${task.correlationId} did not finish in time" }
            found = findRun(install, task.correlationId)
            if (found != null) {
                val text = github.checkRunText(install.owner, install.repo, found.headSha, task.correlationId)
                for (line in SandboxProtocol.freshProgress(text, lastSeq)) {
                    lastSeq = line.seq
                    request.onProgress(line)
                }
                if (found.status == "completed") break
            }
            pause(request.pollMs)
        }

        val result = readResult(install, found!!)
        return SandboxProtocol.rejectTagged(result, tags)
    }

    /** The run whose `run-name` is [correlationId], if it has started. */
    suspend fun findRun(install: LlmInstall, correlationId: String): SandboxWorkflowRun? =
        github.dispatchRuns(install.owner, install.repo, install.workflowFile).firstOrNull { it.displayTitle == correlationId }

    /** Sends [task] to the runner workflow. A caller that dispatches itself follows the run later with [SandboxRunRequest.resume]. */
    suspend fun dispatch(install: LlmInstall, task: LlmTask) {
        val input = task.toInputString()
        require(input.length <= SandboxProtocol.MAX_TASK_INPUT_CHARS) { "the conversation is too long to send to the sandbox in one task" }
        // A just-committed workflow takes a few seconds to register; until then dispatch answers 404/422.
        var attempt = 0
        while (true) {
            try {
                github.dispatch(install.owner, install.repo, install.workflowFile, install.branch, input)
                return
            } catch (e: SandboxGitHubException) {
                if ((e.status != 404 && e.status != 422) || attempt >= DISPATCH_RETRIES) throw e
                attempt += 1
                pause(3_000L * attempt)
            }
        }
    }

    private suspend fun readResult(install: LlmInstall, run: SandboxWorkflowRun): LlmResult {
        val artifact = github.artifacts(install.owner, install.repo, run.id)
            .firstOrNull { it.name == SandboxProtocol.RESULT_ARTIFACT_NAME && !it.expired }
            ?: return LlmResult("failed", "the run ended ${run.conclusion ?: "without a conclusion"} and left no result")
        if (artifact.sizeInBytes > SandboxProtocol.MAX_ARTIFACT_BYTES) return LlmResult("failed", "result artifact exceeds 4 MB")
        val zip = github.downloadArtifact(install.owner, install.repo, artifact.id, SandboxProtocol.MAX_ARTIFACT_BYTES)
        return SandboxProtocol.resultFromZip(zip)
    }

    companion object {
        private const val DISPATCH_RETRIES = 5
        private val PACKAGE_ID = Regex("^[a-z0-9]+(\\.[a-z0-9-]+)+$")
        private val SEGMENT = Regex("^[A-Za-z0-9._-]+$")
    }
}
