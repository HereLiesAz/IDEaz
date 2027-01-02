package com.hereliesaz.ideaz.ui

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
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
import com.hereliesaz.ideaz.platform.Log
import compose.conveyance.ConveySystem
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

    val sheetController = rememberIdeSheetController()

    val isIdeVisible by viewModel.isTargetAppVisible.collectAsState()
    val currentWebUrl by viewModel.currentWebUrl.collectAsState()
    val currentWebProjectDir by viewModel.currentWebProjectDir.collectAsState()
    val webReloadTrigger by viewModel.webReloadTrigger.collectAsState()
    val webHardReloadTrigger by viewModel.webHardReloadTrigger.collectAsState()

    val isContextualChatVisible by viewModel.isContextualChatVisible.collectAsState()
    val isSelectMode by viewModel.isSelectMode.collectAsState()
    val selectionMark by viewModel.selectionMark.collectAsState()

    var isPromptPopupVisible by remember { mutableStateOf(false) }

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
        if (disclosureShown && (sheetDetent == IdeSheetDetent.HALF || sheetDetent == IdeSheetDetent.FULL)) {
            sheetController.snapTo(IdeSheetDetent.PEEK)
        }
    }

    // A hidden console comes up by itself when something needs the person: an edit to review, or a
    // Deploy that asks or failed. Otherwise it stays out of the way until swiped up.
    val needsYou = editReview?.status == EditReviewStatus.PENDING || deployUi == DeployUi.Disclosure || deployUi is DeployUi.Failed
    LaunchedEffect(needsYou) {
        if (needsYou && sheetDetent == IdeSheetDetent.HIDDEN) sheetController.snapTo(IdeSheetDetent.PEEK)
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

    val bottomInset = rememberBottomInset()

    // convey's enforcement root. A hierarchy violation is logged, not thrown: the default handler
    // throws on desktop and on debuggable Android builds, and an IDE must not crash on a design lint.
    ConveySystem(onViolation = { message -> Log.w("Convey", message) }) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
        ) {
            // Content, the contextual-chat overlay and the prompt popup stack in one Box. It watches (and
            // never consumes) touches, so the orb can fade while the user works in the app.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(orbState) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.pressed }) orbState.appTouched()
                            }
                        }
                    },
            ) {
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
                                    modifier = Modifier.fillMaxSize().ideazOrbBackdrop(orbState)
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

            // Selection overlay lives in its own layer, inside the Scaffold's
            // inner padding, so the system bars stay reachable while
            // drag-to-select is active.
            Box(Modifier.fillMaxSize()) {
                if (isSelectMode) {
                    // Tap, hold or drag: each answers with one point to inspect.
                    SelectionOverlay(onSelect = { x, y, mark ->
                        viewModel.selectionDelegate.setMark(mark)
                        viewModel.handleSelection(x, y)
                        // The orb was out of the way of the selection; now the act is over, it goes home.
                        orbState.returnHome()
                    })
                }
                // Takes no input, so it never blocks the preview or the prompt panel.
                if (isSelectMode || isContextualChatVisible) {
                    selectionMark?.let { SelectionMarkLayer(it) }
                }
            }

            // Deploy, offered: replaces the old confirmation dialog and result snackbar. Its own
            // layer, declared after the selection overlay, so Select mode's tap-catcher cannot
            // sit on top of it; the Box has no click handling, so it only catches taps on the Offer.
            Box(Modifier.fillMaxSize()) {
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
                            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + orbReservation(orbHidden = sheetDetent == IdeSheetDetent.FULL || orbOffer.isEmpty()) + sheetClearance(sheetDetent, screenHeight) + bottomInset)
                            .ideazDeployBackdrop(orbState),
                    )
                }
            }

            // The orb (spec steps 4-5): last onscreen layer so it draws above the selection overlay and
            // the Deploy Offer; the layer handles no taps, so only the orb itself catches touches.
            Box(Modifier.fillMaxSize()) {
                OrbShell(
                    state = orbState,
                    sheetClearance = sheetClearance(sheetDetent, screenHeight) + bottomInset,
                    atFullHeight = sheetDetent == IdeSheetDetent.FULL,
                    actions = orbOffer,
                    onAction = { action ->
                        when (action) {
                            OrbAction.Prompt -> orbState.openPrompt()
                            OrbAction.PromptWithFiles -> { isPromptPopupVisible = true; orbState.collapse() }
                            OrbAction.Deploy -> { viewModel.requestDeploy(); orbState.collapse() }
                            OrbAction.Select -> { viewModel.toggleSelectMode(true); orbState.collapse() }
                            OrbAction.StopSelecting -> { viewModel.toggleSelectMode(false); orbState.collapse() }
                            OrbAction.Reload -> { viewModel.triggerWebReload(); orbState.collapse() }
                            OrbAction.HardReload -> { viewModel.triggerWebHardReload(); orbState.collapse() }
                            OrbAction.BackToPreview -> { viewModel.stateDelegate.setTargetAppVisible(true); orbState.collapse() }
                            OrbAction.Places -> orbState.openPlaces()
                            OrbAction.PlaceProject -> { goToPlace("project_settings"); orbState.collapse() }
                            OrbAction.PlaceFiles -> { goToPlace("file_explorer"); orbState.collapse() }
                            OrbAction.PlaceStore -> { goToPlace("azphalt_store"); orbState.collapse() }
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

            // The console sheet: last, so it draws over the content. Its bottom edge rides the keyboard.
            IdeBottomSheet(
                controller = sheetController,
                viewModel = viewModel,
                screenHeight = screenHeight,
            )
        }
    }
    }
}
