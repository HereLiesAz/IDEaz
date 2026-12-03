package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.ideaz.azphalt.AzphaltPackageSummary
import com.hereliesaz.ideaz.azphalt.AzphaltModelAsset
import com.hereliesaz.ideaz.azphalt.AzphaltModelLicense
import com.hereliesaz.ideaz.azphalt.AzphaltPreparedLlmInstall
import com.hereliesaz.ideaz.azphalt.AzphaltPreparedModelInstall
import com.hereliesaz.ideaz.azphalt.AzphaltStore
import com.hereliesaz.ideaz.azphalt.ACTIONS_CACHE_LIMIT_BYTES
import com.hereliesaz.ideaz.azphalt.InstalledModel
import com.hereliesaz.ideaz.azphalt.InstalledStoreLlm
import com.hereliesaz.ideaz.azphalt.ModelInstallProgress
import com.hereliesaz.ideaz.azphalt.NO_MODEL_LICENSE_DECLARED
import com.hereliesaz.ideaz.azphalt.OkHttpSandboxGitHub
import com.hereliesaz.ideaz.azphalt.describePromptHandling
import com.hereliesaz.ideaz.azphalt.formatBytes
import com.hereliesaz.ideaz.azphalt.isA2a
import com.hereliesaz.ideaz.azphalt.isSandboxRunner
import com.hereliesaz.ideaz.azphalt.modelSummary
import com.hereliesaz.ideaz.azphalt.summary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Azphalt store. Two tabs: language models (search, inspect a verified package's disclosure, install
 * it as an AI provider, remove installed ones; keys are set in Settings) and on-device models
 * (install and store only, license first; IDEaz has no runtime for them).
 */
@Composable
fun AzphaltStoreScreen(settingsViewModel: SettingsViewModel) {
    // 0 = language models (the default), 1 = on-device models.
    var tab by rememberSaveable { mutableStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Heading("Azphalt store")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Language models") })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Models") })
            }
            Spacer(Modifier.height(8.dp))
            if (tab == 0) LlmStoreTab(settingsViewModel) else ModelStoreTab()
        }
    }
}

/** The language-model half of the store: LLM packages only. */
@Composable
private fun LlmStoreTab(settingsViewModel: SettingsViewModel) {
    val scope = rememberCoroutineScope()
    val service = remember { AzphaltStore.service() }
    val installed by remember { AzphaltStore.llms().installed }.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AzphaltPackageSummary>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf<AzphaltPreparedLlmInstall?>(null) }
    var confirmRemove by remember { mutableStateOf<InstalledStoreLlm?>(null) }
    // The latest line of a sandbox install's progress (setup runs for minutes on a cold runner).
    var progress by remember { mutableStateOf<String?>(null) }

    fun run(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            error = null
            notice = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "$label failed: ${e.message ?: e::class.simpleName}"
            } finally {
                busy = null
                progress = null
            }
        }
    }

    fun search() = run("Search") {
        results = service.search(query)
        searched = true
    }

    LaunchedEffect(Unit) {
        runCatching { service.recheckRevocations() }
        search()
    }

    confirmRemove?.let { llm ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${llm.name}?") },
            text = {
                Text(
                "It stops being an AI provider, its saved key is deleted, and any AI assignment using it falls back to the default." +
                    (llm.sandbox?.let { " Its private sandbox repository ${it.owner}/${it.repo} is left on GitHub; delete it there if you no longer want it." } ?: ""),
            )
            },
            confirmButton = {
                IdeButton(
                    onClick = {
                        confirmRemove = null
                        service.removeLlm(llm.packageId)
                        settingsViewModel.saveString(llm.providerId, "")
                        notice = "Removed ${llm.name}"
                    },
                    text = "Remove",
                    shape = IdeButtonShape.NONE,
                )
            },
            dismissButton = {
                IdeButton(onClick = { confirmRemove = null }, text = "Cancel", shape = IdeButtonShape.NONE)
            },
        )
    }

    Column {
        Muted(
            "Language models published on ${com.hereliesaz.ideaz.azphalt.AZPHALT_STORE_URL}. " +
                "Only models IDEaz can use are listed: an HTTPS endpoint speaking the OpenAI chat API, a remote agent, " +
                "or open weights that run in a private repository on your GitHub account. " +
                "Installing one adds it as an AI provider; it is never used automatically as a fallback.",
        )
        Spacer(Modifier.height(12.dp))
        IdeTextBox(
            modifier = Modifier.fillMaxWidth(),
            value = query,
            onValueChange = { query = it },
            hint = "Search language models",
            onSubmit = { search() },
            submitLabel = "Search",
        )

        busy?.let {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("$it…", color = MaterialTheme.colorScheme.onBackground)
            }
            progress?.let { Muted(it.take(200)) }
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        notice?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }

        prepared?.let { p ->
            Spacer(Modifier.height(16.dp))
            if (p.isSandbox) {
                SandboxPreparedPanel(
                    prepared = p,
                    githubTokenSaved = remember(p) { !settingsViewModel.getGithubToken().isNullOrBlank() },
                    enabled = busy == null,
                    onCancel = { prepared = null },
                    onInstall = { inputs, allowUntrusted, allowPublisherChange ->
                        // The token is read here, used for this install, and not kept by the install.
                        val token = settingsViewModel.getGithubToken().orEmpty()
                        run("Install") {
                            val llm = service.installSandboxLlm(
                                p,
                                nowEpochMillis = System.currentTimeMillis(),
                                github = OkHttpSandboxGitHub(token),
                                // The panel only enables Install once the user ticked the confirmation.
                                consented = true,
                                inputValues = inputs,
                                allowUntrustedSigner = allowUntrusted,
                                allowPublisherChange = allowPublisherChange,
                                onProgress = { line -> progress = line.message },
                            )
                            prepared = null
                            notice = "Installed ${llm.name} ${llm.version} in ${llm.sandbox?.owner}/${llm.sandbox?.repo}. " +
                                "Pick it in Settings → AI Assignments; it uses your GitHub token from Settings on every run."
                        }
                    },
                )
            } else PreparedLlmPanel(
                prepared = p,
                enabled = busy == null,
                onCancel = { prepared = null },
                onInstall = { inputs, allowUntrusted, allowPublisherChange ->
                    run("Install") {
                        val llm = service.installLlm(
                            p,
                            nowEpochMillis = System.currentTimeMillis(),
                            inputValues = inputs,
                            allowUntrustedSigner = allowUntrusted,
                            allowPublisherChange = allowPublisherChange,
                        )
                        prepared = null
                        notice = "Installed ${llm.name} ${llm.version}. " +
                            if (llm.acceptsKey) "Add its key under Settings → API Keys, then pick it in AI Assignments."
                            else "Pick it in Settings → AI Assignments."
                    }
                },
            )
        }

        Spacer(Modifier.height(24.dp))
        Heading("Installed")
        if (installed.isEmpty()) {
            Muted("No language models installed from the store.")
        }
        installed.forEach { llm ->
            Spacer(Modifier.height(8.dp))
            Text("${llm.name} ${llm.version}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Muted(
                when {
                    llm.isAgent -> "Agent at ${llm.baseUrl}"
                    llm.isSandbox -> "${llm.defaultModel} in your private sandbox ${llm.sandbox?.owner}/${llm.sandbox?.repo}"
                    else -> "${llm.defaultModel} at ${llm.baseUrl}"
                },
            )
            Muted(llm.promptHandling)
            llm.revokedReason?.let { Muted("Switched off: the store revoked this version ($it). Remove it or install a newer one.") }
            IdeButton(
                onClick = { confirmRemove = llm },
                text = "Remove",
                shape = IdeButtonShape.NONE,
                enabled = busy == null,
            )
        }

        Spacer(Modifier.height(24.dp))
        Heading("Results")
        if (searched && results.isEmpty() && busy == null) {
            Muted("No language models IDEaz can call directly match this search.")
        }
        results.forEach { item ->
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            StoreLlmResult(
                item = item,
                installed = installed.firstOrNull { it.packageId == item.id },
                enabled = busy == null,
                onInspect = {
                    run("Verify ${item.name}") {
                        prepared = null
                        prepared = service.prepareLlmInstall(item.id)
                    }
                },
            )
        }
    }
}

@Composable
private fun StoreLlmResult(
    item: AzphaltPackageSummary,
    installed: InstalledStoreLlm?,
    enabled: Boolean,
    onInspect: () -> Unit,
) {
    val endpoint = item.llm?.endpoint
    val keyless = endpoint?.auth != "required-bearer"
    Text(item.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
    Muted(
        listOfNotNull(
            if (item.llm?.isSandboxRunner() == true) "Runs in your private GitHub sandbox" else null,
            if (keyless) "No key needed" else "Needs a key",
            item.llm?.dataHandling?.operator?.takeIf(String::isNotBlank),
            item.author?.takeIf(String::isNotBlank),
            item.latest,
        ).joinToString(" · "),
    )
    item.description?.takeIf(String::isNotBlank)?.let { Muted(it) }
    item.llm?.dataHandling?.let { Muted(describePromptHandling(it.operator, it.prompts, it.modelPinned)) }
    IdeButton(
        onClick = onInspect,
        text = when {
            installed == null -> "Inspect & install"
            installed.version == item.latest -> "Reinstall"
            else -> "Update to ${item.latest}"
        },
        shape = IdeButtonShape.NONE,
        enabled = enabled,
    )
}

/** The disclosure shown before install: who gets prompts, trust, inputs, and explicit approvals. */
@Composable
private fun PreparedLlmPanel(
    prepared: AzphaltPreparedLlmInstall,
    enabled: Boolean,
    onCancel: () -> Unit,
    onInstall: (inputs: Map<String, String>, allowUntrusted: Boolean, allowPublisherChange: Boolean) -> Unit,
) {
    val verification = prepared.verification
    val endpoint = prepared.endpoint
    val handling = prepared.llm.dataHandling
    val inputValues = remember(prepared) { mutableStateMapOf<String, String>() }
    var allowUntrusted by remember(prepared) { mutableStateOf(false) }
    var allowPublisherChange by remember(prepared) { mutableStateOf(false) }

    Heading("${prepared.detail.name} ${prepared.version}")
    Text(
        when {
            verification.trusted -> "Trusted"
            verification.packageContents.signed -> "Unknown signer"
            else -> "Unsigned"
        } + " — " + verification.trustReason,
        style = MaterialTheme.typography.bodyMedium,
        color = if (verification.trusted) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.error,
    )
    if (prepared.llm.isA2a()) {
        Muted(
            "A remote agent at ${endpoint.baseUrl}, not a model. IDEaz sends it your prompt and the conversation so far, " +
                "and nothing else: it cannot read or edit your project. Its Agent Card is fetched live on every use, " +
                "and nothing is sent if it has moved off this address. Signed metadata does not certify who runs the agent.",
        )
    } else Muted(
        listOfNotNull(endpoint.defaultModel?.takeIf(String::isNotBlank), endpoint.baseUrl?.takeIf(String::isNotBlank))
            .joinToString(" at ") + ". IDEaz calls this endpoint directly with your prompts, project file tree and the files the model reads.",
    )
    handling?.let {
        Label("Where prompts go")
        Muted(describePromptHandling(it.operator, it.prompts, it.modelPinned))
        it.operator?.takeIf(String::isNotBlank)?.let { op -> Muted("Operator: $op") }
        it.terms?.takeIf(String::isNotBlank)?.let { terms -> Muted("Terms: $terms") }
    }
    Label("Key")
    Muted(
        when (endpoint.auth) {
            "required-bearer" -> "Needs a key" + (prepared.keyInput?.description?.let { ": $it" } ?: ".")
            "optional-bearer" -> "No key needed" + (prepared.keyInput?.description?.let { "; $it" } ?: ".")
            else -> "No key needed."
        } + if (endpoint.auth != "none") " A key you add in Settings is stored encrypted and sent only to this endpoint." else "",
    )
    prepared.configurationInputs.forEach { input ->
        Spacer(Modifier.height(8.dp))
        IdeTextBox(
            modifier = Modifier.fillMaxWidth(),
            value = inputValues[input.id].orEmpty(),
            onValueChange = { inputValues[input.id] = it },
            hint = (input.description ?: input.id) + if (input.optional) " (optional)" else "",
            onSubmit = {},
        )
    }
    if (!verification.trusted) {
        ConfirmRow(
            checked = allowUntrusted,
            onChange = { allowUntrusted = it },
            text = if (verification.packageContents.signed) "Install despite an unrecognized signing key"
            else "Install this unsigned package",
        )
    }
    if (verification.publisherChanged) {
        ConfirmRow(
            checked = allowPublisherChange,
            onChange = { allowPublisherChange = it },
            text = "Approve the publisher key change for this package",
        )
    }
    val trustReady = verification.trusted || allowUntrusted
    val publisherReady = !verification.publisherChanged || allowPublisherChange
    val inputsReady = prepared.configurationInputs.all { it.optional || inputValues[it.id]?.isNotBlank() == true }
    if (!publisherReady) {
        Muted("The publisher key changed since you last installed this package; approve it to continue.")
    } else if (!trustReady) {
        Muted("The store does not vouch for this publisher; confirm above to install anyway.")
    } else if (!inputsReady) {
        Muted("Fill in the required fields above.")
    }
    Row {
        IdeButton(
            onClick = { onInstall(inputValues.toMap(), allowUntrusted, allowPublisherChange) },
            text = "Install",
            shape = IdeButtonShape.NONE,
            enabled = enabled && trustReady && publisherReady && inputsReady,
        )
        Spacer(Modifier.width(8.dp))
        IdeButton(onClick = onCancel, text = "Cancel", shape = IdeButtonShape.NONE)
    }
}

/**
 * The disclosure for a `sandbox-weights` package (azphalt spec/llm.md, "Setup"): where prompts go,
 * the weights' licence and size, what the one-time setup token may do, what is downloaded, which
 * inputs become sandbox secrets, and what the runner needs. Install stays disabled until the user
 * ticks the explicit confirmation. Nothing here runs on the device.
 */
@Composable
private fun SandboxPreparedPanel(
    prepared: AzphaltPreparedLlmInstall,
    githubTokenSaved: Boolean,
    enabled: Boolean,
    onCancel: () -> Unit,
    onInstall: (inputs: Map<String, String>, allowUntrusted: Boolean, allowPublisherChange: Boolean) -> Unit,
) {
    val verification = prepared.verification
    val consent = remember(prepared) { prepared.consent }
    val inputValues = remember(prepared) { mutableStateMapOf<String, String>() }
    var allowUntrusted by remember(prepared) { mutableStateOf(false) }
    var allowPublisherChange by remember(prepared) { mutableStateOf(false) }
    var confirmed by remember(prepared) { mutableStateOf(false) }

    Heading("${prepared.detail.name} ${prepared.version}")
    Text(
        when {
            verification.trusted -> "Trusted"
            verification.packageContents.signed -> "Unknown signer"
            else -> "Unsigned"
        } + " — " + verification.trustReason,
        style = MaterialTheme.typography.bodyMedium,
        color = if (verification.trusted) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.error,
    )
    Muted(
        "This model runs on GitHub Actions in a private repository on your GitHub account, not on this device and not " +
            "on a third-party server. Installing creates that repository if it is missing, commits this package's runner " +
            "workflow to it, and runs a short test. Nothing from the package runs on this device.",
    )

    Label("Where prompts go")
    Muted("Your prompts and the conversation are sent to GitHub's runners for that repository, and the reply comes back through it.")
    consent.dataHandling?.let { Muted(describePromptHandling(it.operator, it.prompts, it.modelPinned)) }
    consent.dataHandling?.terms?.takeIf(String::isNotBlank)?.let { Muted("Terms: $it") }

    Label("Model licence")
    val licence = consent.modelLicense
    if (licence == null) {
        Muted("The package declares no licence for the weights.")
    } else {
        Muted(
            listOfNotNull(
                licence.spdx?.takeIf(String::isNotBlank) ?: "Licence not named",
                when (licence.commercialUse) {
                    true -> "commercial use allowed"
                    false -> "no commercial use"
                    null -> "commercial use not stated"
                },
            ).joinToString(" · "),
        )
        licence.attribution?.takeIf(String::isNotBlank)?.let { Muted(it) }
        licence.url?.takeIf(String::isNotBlank)?.let { Muted("Full text: $it") }
        licence.sourceUrl?.takeIf(String::isNotBlank)?.let { Muted("Weights from: $it") }
    }

    Label("Download")
    Muted(
        "${formatBytes(consent.weightsBytes)} of weights, downloaded into the sandbox and cached between runs." +
            if (consent.weightsBytes > ACTIONS_CACHE_LIMIT_BYTES) {
                " They are larger than GitHub's 10 GB Actions cache, so every run downloads them again."
            } else "",
    )
    consent.requirements?.summary()?.let { Muted("Needs a runner with: $it. The standard GitHub runner meets this.") }
    if (consent.fetches.isNotEmpty()) {
        Muted("Fetched from:")
        consent.fetches.forEach { Muted("  $it") }
    }

    Label("Your GitHub token")
    Muted(
        "Set-up uses the GitHub token saved in Settings once, and needs: " +
            (consent.setupTokenPermissions.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "no listed permissions") +
            ". IDEaz keeps using that token to start and follow runs. The job itself gets only GitHub's short-lived job token" +
            (consent.runPermissions.takeIf { it.isNotEmpty() }
                ?.entries?.joinToString(", ", prefix = " (", postfix = ")") { "${it.key}: ${it.value}" } ?: "") + ".",
    )
    if (!githubTokenSaved) {
        Text(
            "Add a GitHub token in Settings first; set-up cannot start without one.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    prepared.sandboxInputs.forEach { input ->
        val secret = consent.inputs.firstOrNull { it.id == input.id }?.secretName
        Spacer(Modifier.height(8.dp))
        IdeTextBox(
            modifier = Modifier.fillMaxWidth(),
            value = inputValues[input.id].orEmpty(),
            onValueChange = { inputValues[input.id] = it },
            hint = (input.description ?: input.id) + if (input.optional) " (optional)" else "",
            secret = input.password,
            onSubmit = {},
        )
        secret?.let { Muted("Stored on GitHub as the Actions secret $it; it never enters the repository's files.") }
    }

    if (!verification.trusted) {
        ConfirmRow(
            checked = allowUntrusted,
            onChange = { allowUntrusted = it },
            text = if (verification.packageContents.signed) "Install despite an unrecognized signing key"
            else "Install this unsigned package",
        )
    }
    if (verification.publisherChanged) {
        ConfirmRow(
            checked = allowPublisherChange,
            onChange = { allowPublisherChange = it },
            text = "Approve the publisher key change for this package",
        )
    }
    ConfirmRow(
        checked = confirmed,
        onChange = { confirmed = it },
        text = "I understand this creates a private repository on my GitHub account and runs this package's workflow there with the permissions above.",
    )
    val trustReady = verification.trusted || allowUntrusted
    val publisherReady = !verification.publisherChanged || allowPublisherChange
    val inputsReady = prepared.sandboxInputs.all { it.optional || inputValues[it.id]?.isNotBlank() == true }
    if (!publisherReady) {
        Muted("The publisher key changed since you last installed this package; approve it to continue.")
    } else if (!trustReady) {
        Muted("The store does not vouch for this publisher; confirm above to install anyway.")
    } else if (!inputsReady) {
        Muted("Fill in the required fields above.")
    }
    Row {
        IdeButton(
            onClick = { onInstall(inputValues.toMap(), allowUntrusted, allowPublisherChange) },
            text = "Install",
            shape = IdeButtonShape.NONE,
            enabled = enabled && githubTokenSaved && confirmed && trustReady && publisherReady && inputsReady,
        )
        Spacer(Modifier.width(8.dp))
        IdeButton(onClick = onCancel, text = "Cancel", shape = IdeButtonShape.NONE)
    }
}

@Composable
private fun ConfirmRow(checked: Boolean, onChange: (Boolean) -> Unit, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Checkbox),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Text(text, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun Label(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Muted(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
}

/**
 * The on-device model half of the store (azphalt `kind: "asset"` model packages): install and store
 * only. The license is shown first and must be ticked before Install enables; the files are fetched
 * with resume and a checksum check. IDEaz has no runtime for them, so nothing here runs a model.
 */
@Composable
private fun ModelStoreTab() {
    val scope = rememberCoroutineScope()
    val service = remember { runCatching { AzphaltStore.modelService() }.getOrNull() }
    if (service == null) {
        Muted("On-device model storage is not available in this build.")
        return
    }
    val installed by remember { AzphaltStore.models().installed }.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AzphaltPackageSummary>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf<AzphaltPreparedModelInstall?>(null) }
    var confirmRemove by remember { mutableStateOf<InstalledModel?>(null) }
    var progress by remember { mutableStateOf<ModelInstallProgress?>(null) }
    var installJob by remember { mutableStateOf<Job?>(null) }

    fun run(label: String, block: suspend () -> Unit): Job = scope.launch {
        busy = label
        error = null
        notice = null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "$label failed: ${e.message ?: e::class.simpleName}"
        } finally {
            busy = null
            progress = null
        }
    }

    fun search() {
        run("Search") {
            results = service.searchModels(query)
            searched = true
        }
    }

    LaunchedEffect(Unit) {
        runCatching { service.recheckRevocations() }
        search()
    }

    confirmRemove?.let { model ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${model.name}?") },
            text = { Text("Its files (${formatBytes(model.totalBytes)}) are deleted from this device. You can install it again later.") },
            confirmButton = {
                IdeButton(
                    onClick = {
                        confirmRemove = null
                        service.removeModel(model.packageId)
                        notice = "Removed ${model.name}"
                    },
                    text = "Remove",
                    shape = IdeButtonShape.NONE,
                )
            },
            dismissButton = {
                IdeButton(onClick = { confirmRemove = null }, text = "Cancel", shape = IdeButtonShape.NONE)
            },
        )
    }

    Column {
        Muted(
            "On-device models published on ${com.hereliesaz.ideaz.azphalt.AZPHALT_STORE_URL}: ONNX, TFLite, LiteRT and " +
                "Sherpa bundles. IDEaz downloads and keeps the files and lists them here. It does not run them: " +
                "there is no model runtime in IDEaz yet.",
        )
        Spacer(Modifier.height(12.dp))
        IdeTextBox(
            modifier = Modifier.fillMaxWidth(),
            value = query,
            onValueChange = { query = it },
            hint = "Search models",
            onSubmit = { search() },
            submitLabel = "Search",
        )

        busy?.let {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("$it…", color = MaterialTheme.colorScheme.onBackground)
                if (installJob?.isActive == true) {
                    Spacer(Modifier.width(8.dp))
                    IdeButton(
                        onClick = {
                            installJob?.cancel()
                            installJob = null
                            notice = "Download stopped. Install again to resume where it left off."
                        },
                        text = "Cancel",
                        shape = IdeButtonShape.NONE,
                    )
                }
            }
            progress?.let { p ->
                Muted("File ${p.fileIndex} of ${p.fileCount}: ${p.file.take(80)}")
                if (p.total > 0) {
                    LinearProgressIndicator(
                        progress = { (p.bytes.toFloat() / p.total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Muted("${formatBytes(p.bytes)} of ${formatBytes(p.total)}")
                } else {
                    Muted(formatBytes(p.bytes))
                }
            }
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        notice?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }

        prepared?.let { p ->
            Spacer(Modifier.height(16.dp))
            PreparedModelPanel(
                prepared = p,
                enabled = busy == null,
                onCancel = { prepared = null },
                onInstall = { allowUntrusted, allowPublisherChange ->
                    installJob = run("Install") {
                        val model = service.installModel(
                            p,
                            nowEpochMillis = System.currentTimeMillis(),
                            // The panel only enables Install once the user ticked the license confirmation.
                            licenseAccepted = true,
                            allowUntrustedSigner = allowUntrusted,
                            allowPublisherChange = allowPublisherChange,
                            onProgress = { line -> progress = line },
                        )
                        prepared = null
                        notice = "Installed ${model.name} ${model.version} (${formatBytes(model.totalBytes)}). " +
                            "IDEaz keeps the files but does not run the model."
                    }
                },
            )
        }

        Spacer(Modifier.height(24.dp))
        Heading("Installed")
        if (installed.isEmpty()) {
            Muted("No models installed from the store.")
        }
        installed.forEach { model ->
            Spacer(Modifier.height(8.dp))
            Text("${model.name} ${model.version}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Muted(
                model.assets.joinToString("; ") { asset ->
                    listOfNotNull(asset.type, asset.role?.takeIf(String::isNotBlank), "${asset.files.size} files").joinToString(" · ")
                } + " · " + formatBytes(model.totalBytes),
            )
            model.assets.forEach { asset ->
                Muted(licenseLine(asset.modelLicense))
            }
            model.revokedReason?.let { Muted("The store revoked this version ($it). Remove it or install a newer one.") }
            IdeButton(
                onClick = { confirmRemove = model },
                text = "Remove",
                shape = IdeButtonShape.NONE,
                enabled = busy == null,
            )
        }

        Spacer(Modifier.height(24.dp))
        Heading("Results")
        if (searched && results.isEmpty() && busy == null) {
            Muted("No on-device models match this search.")
        }
        results.forEach { item ->
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(item.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Muted(listOfNotNull(item.author?.takeIf(String::isNotBlank), item.latest).joinToString(" · "))
            item.description?.takeIf(String::isNotBlank)?.let { Muted(it) }
            val current = installed.firstOrNull { it.packageId == item.id }
            IdeButton(
                onClick = {
                    run("Verify ${item.name}") {
                        prepared = null
                        prepared = service.prepareModelInstall(item.id)
                    }
                },
                text = when {
                    current == null -> "Inspect & install"
                    current.version == item.latest -> "Reinstall"
                    else -> "Update to ${item.latest}"
                },
                shape = IdeButtonShape.NONE,
                enabled = busy == null,
            )
        }
    }
}

/** One line of an asset's license for lists: the SPDX id and the commercial-use flag, or that none is declared. */
private fun licenseLine(license: AzphaltModelLicense?): String =
    if (license == null) NO_MODEL_LICENSE_DECLARED
    else listOfNotNull(
        license.spdx?.takeIf(String::isNotBlank) ?: "License not named",
        when (license.commercialUse) {
            true -> "commercial use allowed"
            false -> "no commercial use"
            null -> "commercial use not stated"
        },
    ).joinToString(" · ")

/**
 * The disclosure shown before a model install, license first: each asset's license terms, then size and
 * where the files come from, requirements (informational), trust, and the two confirmations. Install
 * stays disabled until the license is acknowledged. Nothing here runs on the device.
 */
@Composable
private fun PreparedModelPanel(
    prepared: AzphaltPreparedModelInstall,
    enabled: Boolean,
    onCancel: () -> Unit,
    onInstall: (allowUntrusted: Boolean, allowPublisherChange: Boolean) -> Unit,
) {
    val verification = prepared.verification
    var allowUntrusted by remember(prepared) { mutableStateOf(false) }
    var allowPublisherChange by remember(prepared) { mutableStateOf(false) }
    var licenseRead by remember(prepared) { mutableStateOf(false) }

    Heading("${prepared.detail.name} ${prepared.version}")

    Label("Model license")
    prepared.assets.forEach { asset ->
        ModelAssetLicense(asset, prepared.assets.size)
    }

    Label("Download")
    val hosts = prepared.assets.flatMap { it.members }.filter { it.isRemote }
        .mapNotNull { runCatching { java.net.URI(it.remoteUrl).host }.getOrNull() }.distinct()
    Muted(
        "${prepared.fileCount} files, " +
            (if (prepared.totalBytes > 0) formatBytes(prepared.totalBytes) else "size not declared") +
            (if (prepared.downloadSizeKnown) "" else " or more") + "." +
            (if (hosts.isNotEmpty()) " Downloaded from ${hosts.joinToString(", ")}, over HTTPS, and checked against the checksum in the signed package before they are kept." else "") +
            " An interrupted download resumes where it stopped.",
    )
    Muted("IDEaz stores this model on your device but does not run it. The files stay until you remove them.")

    prepared.assets.mapNotNull { it.requirements?.modelSummary() }.takeIf { it.isNotEmpty() }?.let {
        Label("Declared requirements")
        Muted(it.joinToString("; ") + ". For information only: IDEaz does not run the model.")
    }
    prepared.requirementsProblem?.let {
        Text("This model $it.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }

    Label("Package")
    Text(
        when {
            verification.trusted -> "Trusted"
            verification.packageContents.signed -> "Unknown signer"
            else -> "Unsigned"
        } + " — " + verification.trustReason,
        style = MaterialTheme.typography.bodyMedium,
        color = if (verification.trusted) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.error,
    )
    if (!verification.trusted) {
        ConfirmRow(
            checked = allowUntrusted,
            onChange = { allowUntrusted = it },
            text = if (verification.packageContents.signed) "Install despite an unrecognized signing key"
            else "Install this unsigned package",
        )
    }
    if (verification.publisherChanged) {
        ConfirmRow(
            checked = allowPublisherChange,
            onChange = { allowPublisherChange = it },
            text = "Approve the publisher key change for this package",
        )
    }
    ConfirmRow(
        checked = licenseRead,
        onChange = { licenseRead = it },
        text = "I have read the license" +
            if (prepared.allLicensesDeclared) "" else " (the package declares none for some files)",
    )
    val trustReady = verification.trusted || allowUntrusted
    val publisherReady = !verification.publisherChanged || allowPublisherChange
    if (!licenseRead) {
        Muted("Read the license above, then tick the box to install.")
    } else if (!publisherReady) {
        Muted("The publisher key changed since you last installed this package; approve it to continue.")
    } else if (!trustReady) {
        Muted("The store does not vouch for this publisher; confirm above to install anyway.")
    }
    Row {
        IdeButton(
            onClick = { onInstall(allowUntrusted, allowPublisherChange) },
            text = "Install",
            shape = IdeButtonShape.NONE,
            enabled = enabled && licenseRead && trustReady && publisherReady,
        )
        Spacer(Modifier.width(8.dp))
        IdeButton(onClick = onCancel, text = "Cancel", shape = IdeButtonShape.NONE)
    }
}

/** The weights' license for one asset, as the signed manifest declares it, or that it declares none. */
@Composable
private fun ModelAssetLicense(asset: AzphaltModelAsset, assetCount: Int) {
    if (assetCount > 1) {
        Muted("${asset.type}${asset.role?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""} (${asset.members.size} files)")
    }
    val license = asset.modelLicense
    if (license == null) {
        Text(NO_MODEL_LICENSE_DECLARED, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        return
    }
    Text(licenseLine(license), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyMedium)
    license.attributionRequired?.let { Muted(if (it) "Attribution is required." else "Attribution is not required.") }
    license.attribution?.takeIf(String::isNotBlank)?.let { Muted(it) }
    license.url?.takeIf(String::isNotBlank)?.let { Muted("Full text: $it") }
    license.sourceUrl?.takeIf(String::isNotBlank)?.let { Muted("Weights from: $it") }
}
