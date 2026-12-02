package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.hereliesaz.ideaz.ui.delegates.EditReviewStatus
import com.hereliesaz.ideaz.ui.theme.railActiveColor
import com.hereliesaz.ideaz.ui.theme.railItemColor
import com.hereliesaz.ideaz.ui.theme.railScrimColor
import com.hereliesaz.aznavrail.AzHostActivityLayout
import com.hereliesaz.ideaz.platform.Log
import compose.conveyance.ConveySystem
import com.hereliesaz.aznavrail.bottomsheet.rememberAzSheetController
import com.hereliesaz.aznavrail.model.AzSheetDetent
import kotlinx.coroutines.launch

const val Z_INDEX_WEB_VIEW = 0f
const val Z_INDEX_OVERLAY = 200f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides viewModel.platform) {
        MainScreenContent(viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreenContent(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val screenHeight = screenHeightDp().dp

    val currentDestination by navController.currentBackStackEntryAsState()

    val sheetController = rememberAzSheetController(initial = AzSheetDetent.PEEK)

    val isIdeVisible by viewModel.isTargetAppVisible.collectAsState()
    val currentWebUrl by viewModel.currentWebUrl.collectAsState()
    val currentWebProjectDir by viewModel.currentWebProjectDir.collectAsState()
    val webReloadTrigger by viewModel.webReloadTrigger.collectAsState()
    val webHardReloadTrigger by viewModel.webHardReloadTrigger.collectAsState()

    val isContextualChatVisible by viewModel.isContextualChatVisible.collectAsState()
    val isSelectMode by viewModel.isSelectMode.collectAsState()

    var isPromptPopupVisible by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }

    val settingsViewModel = viewModel.settingsViewModel
    val platform = LocalPlatform.current
    val coroutineScope = rememberCoroutineScope()

    val deployUi by viewModel.deployUi.collectAsState()
    val sheetDetent by sheetController.detentFlow.collectAsState()
    val orbState = remember { OrbState() }
    val editReview by viewModel.stateDelegate.editReview.collectAsState()
    // Settings is where a key is entered, and the preview coming back is when it may have been.
    // Of the assignment the orb's Prompt would actually call, not the project-flow Default.
    val missingKey = remember(isIdeVisible, orbState.expanded, isContextualChatVisible) {
        viewModel.checkRequiredKeys(orbPromptAssignment(isContextualChatVisible)).isNotEmpty()
    }
    val orbOffer = orbActions(
        OrbContext(
            hasPreview = currentWebUrl != null,
            previewShown = isIdeVisible,
            selecting = isSelectMode,
            promptOpen = orbState.promptOpen,
            placesOpen = orbState.placesOpen,
            reviewPending = editReview?.status == EditReviewStatus.PENDING,
            canReject = editReview?.approval?.review?.rollbackAllowed ?: true,
            elementSelected = isContextualChatVisible,
            missingKey = missingKey,
            sheetExpanded = sheetDetent == AzSheetDetent.HALF,
        )
    )
    // The rail's own navigation: leave the preview, drop any selection, then go.
    val goToPlace = { route: String ->
        viewModel.clearSelection()
        viewModel.stateDelegate.setTargetAppVisible(false)
        navController.navigate(route) {
            launchSingleTop = true
            restoreState = true
        }
    }
    // A change of context (leaving the preview, entering or leaving Select, a selection made or
    // cleared, an edit arriving) makes an open panel stale.
    LaunchedEffect(isIdeVisible, isSelectMode, isContextualChatVisible, editReview?.status) { orbState.collapse() }

    // The first-deploy disclosure is what the tap consents to, so it must be readable: bring a
    // tall console down to PEEK when it appears, rather than leave it above a sliver of room.
    val disclosureShown = deployUi == DeployUi.Disclosure
    LaunchedEffect(disclosureShown) {
        if (disclosureShown && (sheetDetent == AzSheetDetent.HALF || sheetDetent == AzSheetDetent.FULL)) {
            sheetController.snapTo(AzSheetDetent.PEEK)
        }
    }

    LaunchedEffect(Unit) {
        // "Open Settings" from a chat error message.
        viewModel.openSettingsRequests.collect {
            viewModel.clearSelection()
            viewModel.stateDelegate.setTargetAppVisible(false)
            navController.navigate("settings") {
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // Resolved here: the rail DSL scope below is not composable.
    val railItem = railItemColor()
    val railActive = railActiveColor()
    val railScrim = railScrimColor()

    // convey's enforcement root. A hierarchy violation is logged, not thrown: the default handler
    // throws on desktop and on debuggable Android builds, and an IDE must not crash on a design lint.
    ConveySystem(onViolation = { message -> Log.w("Convey", message) }) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        AzHostActivityLayout(
            navController = navController,
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            currentDestination = currentDestination?.destination?.route,
            isLandscape = isLandscape()
        ) {
            ideNavRail(
                viewModel = viewModel,
                onShowPromptPopup = {
                    isPromptPopupVisible = true
                },
                handleActionClick = { it() },
                sheetController = sheetController,
                activeRoute = currentDestination?.destination?.route,
                itemColor = railItem,
                activeColor = railActive,
                scrimColor = railScrim,
                showHelp = showHelp,
                onDismissHelp = { showHelp = false },
                onNavigateToMainApp = { route ->
                    viewModel.clearSelection()
                    viewModel.stateDelegate.setTargetAppVisible(false)
                    navController.navigate(route) {
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )

            // The Box stacks three siblings (content layer, contextual-chat
            // overlay, prompt popup) — it draws nothing itself but is the only
            // way to layer composables inside an onscreen { } slot.
            onscreen {
                Box(modifier = Modifier.fillMaxSize()) {
                    // LAYER 1: Content
                    if (isIdeVisible) {
                        if (currentWebUrl != null) {
                            currentWebUrl?.let { webUrl ->
                                PreviewHost(
                                    url = webUrl,
                                    projectDir = currentWebProjectDir,
                                    reloadTrigger = webReloadTrigger,
                                    hardReloadTrigger = webHardReloadTrigger,
                                    selectMode = isSelectMode,
                                    onElementContext = { viewModel.handleWebElementContext(it) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        } else {
                            // App View with no URL means the project has no entry
                            // point. launchTargetApp() refuses to get here and says
                            // so; this branch is the belt to that suspenders.
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Nothing to preview: this project has no index.html.")
                            }
                        }
                    } else {
                        IdeNavHost(
                            modifier = Modifier.fillMaxSize(),
                            navController = navController,
                            viewModel = viewModel,
                            settingsViewModel = viewModel.settingsViewModel,
                            // The live theme comes from settingsViewModel.themeMode,
                            // which MainActivity collects at the root; this callback
                            // has always been a no-op and stays one.
                            onThemeToggle = {},
                        )
                    }

                    // LAYER 3: Contextual Chat Overlay
                    if (isContextualChatVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(Z_INDEX_OVERLAY),
                            contentAlignment = androidx.compose.ui.Alignment.BottomCenter,
                        ) {
                            ContextualChatOverlay(
                                viewModel = viewModel,
                                onClose = { viewModel.closeContextualChat() }
                            )
                        }
                    }

                    if (isPromptPopupVisible) {
                        PromptPopup(
                            onDismiss = { isPromptPopupVisible = false },
                            viewModel = viewModel,
                        )
                    }

                    // Google AI Mode's human check / consent wall, when it hits one.
                    GoogleAiModeCheckDialog()
                }
            }

            // Selection overlay lives in its own onscreen layer so AzNavRail's
            // safe-zone padding applies natively — the rail strip and system
            // bars stay reachable while drag-to-select is active.
            onscreen {
                if (isSelectMode) {
                    // A tap is the whole gesture. The old drag-to-select produced a
                    // rect that was immediately collapsed to its centre point anyway,
                    // and a horizontal drag was silently discarded because the
                    // threshold required movement on both axes.
                    SelectionOverlay(onSelect = { x, y ->
                        viewModel.handleSelection(x, y)
                        // The orb was out of the way of the selection; now the act is over, it goes home.
                        orbState.returnHome()
                    })
                }
            }

            // Deploy, offered: replaces the old confirmation dialog and result snackbar. Its own
            // layer, declared after the selection overlay, so Select mode's tap-catcher cannot
            // sit on top of it; the Box has no click handling, so it only catches taps on the Offer.
            onscreen {
                Box(Modifier.fillMaxSize()) {
                    DeployOffer(
                        ui = deployUi,
                        onConfirm = { viewModel.confirmDeploy() },
                        onRetry = { viewModel.requestDeploy() },
                        onOpen = { platform.urlOpener.open(it) },
                        onDismiss = { viewModel.dismissDeploy() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            // Above the orb's home corner (unless the orb is hidden), so the orb does not cover the buttons.
                            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + orbReservation(orbHidden = sheetDetent == AzSheetDetent.FULL || orbOffer.isEmpty()) + sheetClearance(sheetDetent, screenHeight)),
                    )
                }
            }

            // The orb (spec steps 4-5): last onscreen layer so it draws above the selection overlay and
            // the Deploy Offer; the layer handles no taps, so only the orb itself catches touches.
            onscreen {
                OrbShell(
                    state = orbState,
                    sheetClearance = sheetClearance(sheetDetent, screenHeight),
                    atFullHeight = sheetDetent == AzSheetDetent.FULL,
                    actions = orbOffer,
                    onAction = { action ->
                        when (action) {
                            OrbAction.Prompt -> orbState.openPrompt()
                            OrbAction.Select -> { viewModel.toggleSelectMode(true); orbState.collapse() }
                            OrbAction.StopSelecting -> { viewModel.toggleSelectMode(false); orbState.collapse() }
                            OrbAction.Reload -> { viewModel.triggerWebReload(); orbState.collapse() }
                            OrbAction.HardReload -> { viewModel.triggerWebHardReload(); orbState.collapse() }
                            OrbAction.BackToPreview -> { viewModel.stateDelegate.setTargetAppVisible(true); orbState.collapse() }
                            OrbAction.Places -> orbState.openPlaces()
                            OrbAction.PlaceProject -> { goToPlace("project_settings"); orbState.collapse() }
                            OrbAction.PlaceGit -> { goToPlace("git"); orbState.collapse() }
                            OrbAction.PlaceFiles -> { goToPlace("file_explorer"); orbState.collapse() }
                            OrbAction.PlaceSettings -> { goToPlace("settings"); orbState.collapse() }
                            OrbAction.GoToKey -> { viewModel.requestOpenSettings(); orbState.collapse() }
                            OrbAction.ApproveReload -> {
                                editReview?.let { viewModel.approveEdit(it.approval.review.checkpoint.checkpointId) }
                                orbState.collapse()
                            }
                            OrbAction.Reject -> {
                                editReview?.let { viewModel.rejectEdit(it.approval.review.checkpoint.checkpointId) }
                                orbState.collapse()
                            }
                            OrbAction.Reselect -> {
                                viewModel.clearSelection()
                                viewModel.toggleSelectMode(true)
                                orbState.collapse()
                            }
                            OrbAction.Clear -> { viewModel.clearSelection(); orbState.collapse() }
                        }
                    },
                    onSubmitPrompt = { text ->
                        // With an element selected the prompt must carry it (selector, HTML, source).
                        if (isContextualChatVisible) viewModel.submitContextualPrompt(text) else viewModel.sendPrompt(text)
                        orbState.collapse()
                    },
                )
            }

            // Console bottom sheet uses the AzNavHostScope DSL form. Per
            // AZNAVRAIL_COMPLETE_GUIDE.md §10.2 it draws at zIndex(2f) above
            // the rail's onscreen layers, spans full screen width edge-to-edge,
            // and extends to the bottom of the screen so the HIDDEN-detent
            // strip remains touch-targetable from the system-nav-bar area.
            // AzNavRail's expanded menu still composes above the sheet,
            // preserving: system nav > AzNavRail menu > bottom sheet >
            // onscreen layers.
            azBottomSheet(controller = sheetController) {
                IdeBottomSheet(
                    controller = sheetController,
                    viewModel = viewModel,
                    screenHeight = screenHeight,
                )
            }
        }
    }
    }
}
