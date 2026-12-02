package com.hereliesaz.ideaz.ui

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import com.hereliesaz.ideaz.ui.project.ProjectCloneTab
import com.hereliesaz.ideaz.ui.project.ProjectLoadTab
import com.hereliesaz.ideaz.ui.project.ProjectSetupTab

@Composable
fun ProjectScreen(
    viewModel: MainViewModel,
    settingsViewModel: SettingsViewModel,
    navController: NavController
) {
    val platform = LocalPlatform.current
    val loadingProgress by viewModel.loadingProgress.collectAsState()

    // --- MODE ---
    // One screen, one collection. The projects list is the screen; creating, cloning and
    // configuring are modes of it, entered from it and left by "Projects". This replaces the tab
    // row and the second row of Create/Clone/Load buttons that duplicated it.
    var mode by remember { mutableStateOf(ProjectMode.Collection) }

    // --- SCREEN STATE ---
    var isCreateMode by remember { mutableStateOf(false) }

    // --- REPO HEADER STATE ---
    val currentAppName by settingsViewModel.currentAppName.collectAsState()
    var displayAppName by remember { mutableStateOf("") }
    var displayUser by remember { mutableStateOf("") }
    var displayBranch by remember { mutableStateOf("") }

    LaunchedEffect(currentAppName, mode) {
        displayAppName = settingsViewModel.getAppName() ?: ""
        displayUser = settingsViewModel.getGithubUser() ?: ""
        displayBranch = settingsViewModel.getBranchName()
    }

    // --- REQUIREMENTS LOGIC ---
    var showRequirementDialog by remember { mutableStateOf(false) }
    var requirementTitle by remember { mutableStateOf("") }
    var requirementMessage by remember { mutableStateOf("") }
    var requirementBtnText by remember { mutableStateOf("") }
    var requirementAction by remember { mutableStateOf<() -> Unit>({}) }
    var requirementAltText by remember { mutableStateOf("") }
    var requirementAltAction by remember { mutableStateOf<() -> Unit>({}) }

    fun checkKeys(): Boolean {
        val missing = viewModel.checkRequiredKeys()
        if (missing.isNotEmpty()) {
            requirementTitle = "Configuration Missing"
            requirementMessage = "The AI model you picked needs a key you have not added yet:\n\n" +
                "${missing.joinToString("\n")}\n\n" +
                "Add it in Settings, or switch to a free model that needs no key."
            requirementBtnText = "Open Settings"
            requirementAltText = "Use a free model"
            requirementAltAction = {
                viewModel.settingsViewModel.saveAiAssignment(
                    SettingsViewModel.KEY_AI_ASSIGNMENT_DEFAULT,
                    AiModels.KILO.id,
                )
                showRequirementDialog = false
            }
            requirementAction = {
                showRequirementDialog = false
                navController.navigate("settings")
            }
            showRequirementDialog = true
            return false
        }
        return true
    }

    fun checkLoadRequirements(): Boolean {
        if (!checkKeys()) return false
        // Overlay and Accessibility permissions are requested lazily when needed
        // (e.g. OverlayDelegate.toggleSelectMode); project storage lives in
        // context.filesDir, which needs no storage permission at all.
        return true
    }

    // Permission probes (keys check) used to fire on first composition via
    // LaunchedEffect(Unit). That meant first-launch users got a system dialog
    // before they'd done anything. checkLoadRequirements/checkKeys are still
    // invoked at action time — Load
    // tab project-pick, SetupTab Open project / Create project — so the
    // user is prompted only when a path actually needs the permission/keys.

    // --- UI ---
    if (showRequirementDialog) {
        AlertDialog(
            onDismissRequest = { showRequirementDialog = false },
            title = { Text(requirementTitle) },
            text = { Text(requirementMessage) },
            confirmButton = { IdeButton(onClick = requirementAction, text = requirementBtnText, shape = IdeButtonShape.RECTANGLE) },
            dismissButton = {
                if (requirementAltText.isNotEmpty()) {
                    IdeButton(onClick = requirementAltAction, text = requirementAltText, shape = IdeButtonShape.RECTANGLE)
                } else {
                    IdeButton(onClick = { showRequirementDialog = false }, text = "Cancel", shape = IdeButtonShape.RECTANGLE)
                }
            }
        )
    }

    if (loadingProgress != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissLoadingDialog() },
            title = { Text("Working...") },
            text = { Column { LinearProgressIndicator(progress = { (loadingProgress ?: 0) / 100f }); Text("$loadingProgress%") } },
            confirmButton = {},
            // Previously this dialog had no dismiss path at all (empty
            // onDismissRequest, no buttons) - a slow or offline network call
            // (e.g. the Clone tab's initial repo fetch) locked the entire
            // screen behind it until the request timed out on its own.
            // Dismissing only hides the dialog; the operation keeps running
            // and still updates its own state when it finishes.
            dismissButton = { IdeButton(onClick = { viewModel.dismissLoadingDialog() }, text = "Dismiss", shape = IdeButtonShape.RECTANGLE) }
        )
    }


    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (displayAppName.isNotBlank()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Current Repository",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (displayUser.isNotBlank()) "$displayUser/$displayAppName" else displayAppName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Branch: $displayBranch",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (mode == ProjectMode.Collection) {
                        IdeButton(onClick = { mode = ProjectMode.Configure }, text = "Configure", shape = IdeButtonShape.NONE)
                    }
                }
            }
        }

        if (mode != ProjectMode.Collection) {
            IdeButton(
                onClick = { mode = ProjectMode.Collection },
                text = "Projects",
                shape = IdeButtonShape.NONE,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (mode) {
                ProjectMode.Collection -> Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IdeButton(
                            modifier = Modifier.weight(1f),
                            onClick = { isCreateMode = true; mode = ProjectMode.Create },
                            text = "New project",
                            shape = IdeButtonShape.RECTANGLE,
                            enabled = loadingProgress == null,
                        )
                        IdeButton(
                            modifier = Modifier.weight(1f),
                            onClick = { mode = ProjectMode.Clone },
                            text = "Clone",
                            shape = IdeButtonShape.RECTANGLE,
                            enabled = loadingProgress == null,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ProjectLoadTab(viewModel, settingsViewModel, platform) {
                            if (checkLoadRequirements()) {
                                // loadProject re-derives the type, re-mounts the preview, and
                                // shows the project (web -> live preview, Android -> host).
                                viewModel.loadProject(it) {
                                    isCreateMode = false
                                }
                            }
                        }
                    }
                }
                ProjectMode.Create, ProjectMode.Configure -> ProjectSetupTab(
                    viewModel,
                    settingsViewModel,
                    platform,
                    onCheckRequirements = { checkLoadRequirements() },
                    isCreateMode = mode == ProjectMode.Create,
                    onCreateModeChanged = { creating ->
                        isCreateMode = creating
                        mode = if (creating) ProjectMode.Create else ProjectMode.Configure
                    },
                )
                ProjectMode.Clone -> ProjectCloneTab(
                    viewModel,
                    settingsViewModel,
                    platform,
                    onRepoSelected = { repo ->
                        if (checkKeys()) {
                            viewModel.selectRepositoryForSetup(repo) {
                                isCreateMode = false // Default to View/Init mode
                                mode = ProjectMode.Configure
                            }
                        }
                    },
                    onForkRepo = { url ->
                        val parts = url.removePrefix("https://github.com/")
                            .removeSuffix(".git")
                            .split("/")
                            .filter { it.isNotBlank() }
                        if (parts.size < 2) {
                            platform.notifier.show("Invalid repository format. Use 'owner/repo'.")
                        } else if (checkKeys()) {
                            platform.notifier.show("Forking...")
                            viewModel.forkRepository(url) {
                                isCreateMode = false
                                mode = ProjectMode.Configure
                            }
                        }
                    },
                    onCreateNewSelected = {
                        if (checkKeys()) {
                            isCreateMode = true // Enable Create mode
                            mode = ProjectMode.Create
                        }
                    },
                    onNavigateToSettings = { navController.navigate("settings") }
                )
            }
        }
    }
}

/** What the Project screen is showing: the collection, or one of the things done from it. */
private enum class ProjectMode { Collection, Create, Clone, Configure }
