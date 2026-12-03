package com.hereliesaz.ideaz.azphalt

/**
 * What a host must show before installing a `kind: "llm"` package (azphalt spec/llm.md, "Discovery"
 * and "Setup"), ported from the reference host's `consent.ts`: where prompts go and what the
 * operator does with them, the weights' licence, the setup token's permissions, which inputs become
 * sandbox secrets, and every URL setup downloads.
 */
data class LlmConsent(
    val packageId: String,
    val name: String,
    val tier: String,
    /** `sandbox`: prompts stay in the user's private runner. `third-party`: they go to [endpointHost]. */
    val runs: String,
    val endpointHost: String?,
    val defaultModel: String?,
    val dataHandling: AzphaltLlmDataHandling?,
    val modelLicense: AzphaltModelLicense?,
    /** Total bytes of weights the sandbox downloads and caches. */
    val weightsBytes: Long,
    /** Permissions the one-time setup token needs. */
    val setupTokenPermissions: List<String>,
    /** Inputs the host prompts for, and the sandbox secret each becomes, if any. */
    val inputs: List<LlmConsentInput>,
    /** Every URL setup downloads, weights included. */
    val fetches: List<String>,
    /** The runner job's permission block. */
    val runPermissions: Map<String, String>,
    /** What the sandbox runner must provide, for the "can this runner take it" line. */
    val requirements: AzphaltLlmRequirements?,
)

data class LlmConsentInput(
    val id: String,
    val description: String?,
    val optional: Boolean,
    val secretName: String?,
)

private val INPUT_REF = Regex("""^\$\{input:([^}]{1,128})\}$""")

private fun hostOf(baseUrl: String): String {
    INPUT_REF.matchEntire(baseUrl)?.let { return "(supplied by you: ${it.groupValues[1]})" }
    val uri = runCatching { java.net.URI(baseUrl) }.getOrNull()
    val host = uri?.host ?: return baseUrl
    return if (uri.port != -1) "$host:${uri.port}" else host
}

/** The consent facts of a verified `kind: "llm"` manifest. Throws unless it is one. */
fun llmConsent(manifest: AzphaltManifest): LlmConsent {
    val llm = manifest.llm
    require(manifest.kind == "llm" && llm != null) { "${manifest.id} is not a kind:\"llm\" package" }
    val secretFor = llm.setup?.secrets.orEmpty().associate { it.input to it.name }
    val weights = llm.weights
    return LlmConsent(
        packageId = manifest.id,
        name = manifest.name,
        tier = llm.tier,
        runs = if (llm.tier == "sandbox-weights") "sandbox" else "third-party",
        // A `${input:…}` base URL is not a URL until the user supplies it; show the placeholder
        // instead of failing the mandatory consent screen on exactly the packages that need it.
        endpointHost = llm.endpoint?.baseUrl?.takeIf(String::isNotEmpty)?.let(::hostOf),
        defaultModel = llm.endpoint?.defaultModel,
        dataHandling = llm.dataHandling,
        modelLicense = weights?.modelLicense,
        weightsBytes = weights?.files.orEmpty().sumOf { it.byteSize },
        setupTokenPermissions = llm.setup?.requires?.githubToken.orEmpty(),
        inputs = llm.inputs.map { LlmConsentInput(it.id, it.description, it.optional, secretFor[it.id]) },
        fetches = llm.setup?.fetches.orEmpty().map { it.url } + weights?.files.orEmpty().map { it.remoteUrl },
        runPermissions = llm.run?.permissions.orEmpty(),
        requirements = weights?.requirements,
    )
}

/** Highest level the run-time token may hold for each scope (spec/llm.md); anything else is `none`. */
private val WRITE_ALLOWED = setOf("contents", "checks")

private val SECRET_REFERENCE = Regex("""secrets\.([A-Za-z_][A-Za-z0-9_]*)""")
private val ENUMERATES_SECRETS = Regex("""\bsecrets\s*\[|toJSON\s*\(\s*secrets\s*\)|\bsecrets:\s*inherit\b""")
private val WRITE_PERMISSION = Regex("""^[ \t]+([a-z-]+):[ \t]*write[ \t]*$""", RegexOption.MULTILINE)

/**
 * Defense-in-depth check of a runner workflow before it is committed next to the user's secrets
 * (the reference host's `auditWorkflow`). It is textual (no YAML parser), so it is a tripwire for
 * the obvious abuses, not a proof: the workflow may reference only the secrets the manifest
 * declared, never run on `pull_request_target`, and never ask for write on a scope beyond the
 * manifest's ceiling. Returns the problems found; empty means it passed.
 */
fun auditWorkflow(workflow: String, declaredSecrets: List<String>): List<String> {
    val problems = mutableListOf<String>()
    val allowed = declaredSecrets.toSet() + "GITHUB_TOKEN"
    for (m in SECRET_REFERENCE.findAll(workflow)) {
        val name = m.groupValues[1]
        if (name !in allowed) problems.add("references undeclared secret $name")
    }
    if (ENUMERATES_SECRETS.containsMatchIn(workflow)) problems.add("enumerates or forwards all secrets")
    if (workflow.contains("pull_request_target")) problems.add("uses the pull_request_target trigger")
    if (Regex("""permissions:\s*write-all""").containsMatchIn(workflow)) problems.add("requests write-all permissions")
    for (m in WRITE_PERMISSION.findAll(workflow)) {
        val scope = m.groupValues[1]
        if (scope !in WRITE_ALLOWED) problems.add("requests write on \"$scope\"")
    }
    return problems
}

/** What the sandbox runner offers: a standard hosted runner for a private repository. */
data class SandboxRunner(val cpuCores: Int, val ramMB: Long, val diskMB: Long, val gpu: Boolean) {
    companion object {
        // GitHub's documented standard Linux runner for private repositories (2 vCPU, 7 GB RAM,
        // 14 GB SSD). IDEaz does not let the user pick a larger runner, so this is the one to check.
        val STANDARD = SandboxRunner(cpuCores = 2, ramMB = 7 * 1024, diskMB = 14 * 1024, gpu = false)
    }
}

/**
 * Why [runner] cannot meet [requirements] (spec/llm.md, "Runner requirements"), or null when it can
 * or nothing is required. A host must not offer the install when this is non-null.
 * `contextTokens` only explains the RAM figure, so it is not checked on its own.
 */
fun runnerProblem(requirements: AzphaltLlmRequirements?, runner: SandboxRunner = SandboxRunner.STANDARD): String? {
    requirements ?: return null
    val accelerator = requirements.accelerator?.lowercase()
    return when {
        accelerator != null && accelerator != "cpu" && !(accelerator == "gpu" && runner.gpu) ->
            "needs a $accelerator accelerator; the sandbox runner has only a CPU"
        requirements.minRamMB != null && requirements.minRamMB > runner.ramMB ->
            "needs ${requirements.minRamMB} MB of memory; the sandbox runner has ${runner.ramMB} MB"
        requirements.minDiskMB != null && requirements.minDiskMB > runner.diskMB ->
            "needs ${requirements.minDiskMB} MB of disk; the sandbox runner has ${runner.diskMB} MB"
        requirements.minCpuCores != null && requirements.minCpuCores > runner.cpuCores ->
            "needs ${requirements.minCpuCores} CPU cores; the sandbox runner has ${runner.cpuCores}"
        else -> null
    }
}

/** The requirements in one line for the consent screen, or null when nothing is declared. */
fun AzphaltLlmRequirements.summary(): String? = listOfNotNull(
    accelerator?.let { if (it.equals("cpu", ignoreCase = true)) "CPU only" else it.uppercase() },
    minRamMB?.let { "$it MB memory" },
    minDiskMB?.let { "$it MB disk" },
    minCpuCores?.let { "$it CPU cores" },
    contextTokens?.let { "$it-token context" },
).takeIf { it.isNotEmpty() }?.joinToString(", ")

/** The Actions cache is bounded at 10 GB per repository; weights above it are downloaded afresh by every run. */
const val ACTIONS_CACHE_LIMIT_BYTES: Long = 10L * 1024 * 1024 * 1024

/** `1_120_000_000` as `1.1 GB`, for the consent screen. */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
    bytes >= 1_000_000L -> "%.0f MB".format(java.util.Locale.ROOT, bytes / 1e6)
    bytes > 0 -> "$bytes bytes"
    else -> "unknown size"
}
