package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import com.hereliesaz.ideaz.ui.theme.DarkColorScheme
import com.hereliesaz.ideaz.ui.theme.LightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import com.hereliesaz.ideaz.ui.delegates.EditReviewStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The tallest the inline review card gets on a log tab before it scrolls. */
private val REVIEW_MAX_HEIGHT = 280.dp

/** The sheet's tabs, in order. */
internal enum class SheetTab(val title: String) { Ai("AI"), Git("Git"), Log("Log"), Termux("Termux") }

/** Every icon in the sheet's header is this big, so three chips and four icons fit a phone. */
private val HEADER_ICON_SIZE = 40.dp

/**
 * The console sheet: AI, Git and Log, in that order, with no text input of its own (the orb's
 * Prompt is the input). Hidden it is a handle at the bottom edge; peeking it is the latest line
 * and what needs the person; open it is the tabs, and Copy and Clear at the top right.
 */
@Composable
fun BoxScope.IdeBottomSheet(
    controller: IdeSheetController,
    viewModel: MainViewModel,
    screenHeight: Dp,
) {
    val logMessages by viewModel.filteredLog.collectAsState(initial = emptyList())
    val gitLog by viewModel.stateDelegate.gitLog.collectAsState()
    val chatMessages by viewModel.stateDelegate.chatMessages.collectAsState()
    val chatFailure by viewModel.stateDelegate.chatFailure.collectAsState()
    val editReview by viewModel.stateDelegate.editReview.collectAsState()
    val isChatLoading by viewModel.stateDelegate.isChatLoading.collectAsState()
    val detent by controller.detentFlow.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(SheetTab.Ai.ordinal) }
    // Only what this sheet can show counts: an edit awaiting review. The Deploy Offer has its own layer.
    val needsYou = if (editReview?.status == EditReviewStatus.PENDING) 1 else 0

    // Theming
    val themeMode by viewModel.settingsViewModel.themeMode.collectAsState()
    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        SettingsViewModel.THEME_DARK -> true
        SettingsViewModel.THEME_LIGHT -> false
        else -> isSystemDark
    }
    // The app's own palette (theme/Theme.kt), not a private copy that drifts from it.
    val customColorScheme = if (isDark) DarkColorScheme else LightColorScheme

    MaterialTheme(colorScheme = customColorScheme) {
        IdeSheetHost(controller = controller, screenHeight = screenHeight) { current ->
            when (current) {
                IdeSheetDetent.HIDDEN -> Unit
                IdeSheetDetent.PEEK -> PeekStatus(
                    latest = logMessages.lastOrNull(),
                    needsYou = needsYou,
                    onOpen = {
                        if (needsYou > 0) selectedTab = SheetTab.Ai.ordinal
                        controller.snapTo(IdeSheetDetent.HALF)
                    },
                )
                IdeSheetDetent.HALF, IdeSheetDetent.FULL -> ExpandedContent(
                    tab = SheetTab.entries[selectedTab],
                    onSelectTab = { selectedTab = it.ordinal },
                    allLog = logMessages,
                    gitLog = gitLog,
                    chatMessages = chatMessages,
                    chatFailure = chatFailure,
                    editReview = editReview,
                    isChatLoading = isChatLoading,
                    viewModel = viewModel,
                    screenHeight = screenHeight,
                )
            }
        }
    }
}

/**
 * The peeking sheet: the latest line, and a chip saying how many things wait on the person.
 * Tapping either opens the sheet (to what waits, if anything does).
 */
@Composable
private fun PeekStatus(latest: String?, needsYou: Int, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open console", onClick = onOpen)
            // The live region lets a screen reader announce the newest status text as it arrives.
            .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = latest ?: "No activity yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (needsYou > 0) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
            ) {
                Text(
                    "$needsYou need you",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun HeaderIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(HEADER_ICON_SIZE)) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ExpandedContent(
    tab: SheetTab,
    onSelectTab: (SheetTab) -> Unit,
    allLog: List<String>,
    gitLog: List<String>,
    chatMessages: List<com.hereliesaz.ideaz.ai.ChatMessage>,
    chatFailure: String?,
    editReview: com.hereliesaz.ideaz.ui.delegates.EditReviewState?,
    isChatLoading: Boolean,
    viewModel: MainViewModel,
    screenHeight: Dp
) {
    val platform = LocalPlatform.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // Multi-select (Log): indices into the visible lines. Reset on tab change.
    var selectedIndices by remember(tab) { mutableStateOf<Set<Int>>(emptySet()) }
    val selectionMode = selectedIndices.isNotEmpty()

    // Pause/resume (Log). While paused, render the snapshot taken at pause-time.
    var paused by remember(tab) { mutableStateOf(false) }
    var pausedSnapshot by remember(tab) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(paused, tab) { pausedSnapshot = if (paused) allLog else null }
    val logLines = pausedSnapshot ?: allLog

    // What Copy and Clear mean on this tab: the transcript, the git lines, the log.
    val copyText = {
        when (tab) {
            SheetTab.Ai -> chatMessages.joinToString("\n\n") { "${it.role}: ${it.content}" }
            SheetTab.Git -> gitLog.joinToString("\n")
            SheetTab.Log ->
                if (selectionMode) selectedIndices.sorted().mapNotNull { logLines.getOrNull(it) }.joinToString("\n")
                else logLines.joinToString("\n")
            SheetTab.Termux -> viewModel.termux?.text?.value.orEmpty()
        }
    }

    val saveLauncher = rememberCreateDocumentLauncher("text/plain") { uri ->
        if (uri != null) {
            coroutineScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { platform.hooks.writeUri(uri, logLines.joinToString("\n").toByteArray()) }
                }
            }
        }
    }

    // Auto-scroll the log: only when at bottom; instant scroll, no animation.
    var autoScrollEnabled by remember { mutableStateOf(true) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            val layoutInfo = listState.layoutInfo
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()
            autoScrollEnabled = lastVisibleItem != null &&
                lastVisibleItem.index >= layoutInfo.totalItemsCount - 2
        }
    }
    LaunchedEffect(logLines.size) {
        if (tab == SheetTab.Log && !paused && autoScrollEnabled && logLines.isNotEmpty()) {
            listState.scrollToItem(logLines.size - 1)
        }
    }

    val bottomBufferHeight = screenHeight * 0.075f

    // No imePadding here: IdeSheetHost already raises the sheet by the keyboard and pads its content by
    // the same inset, so the keyboard is accounted for exactly once.
    Column(modifier = Modifier.fillMaxSize()) {
        // Tabs at the left; Copy and Clear (with Save and Pause on the Log) at the top right.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SheetTab.entries.filter { it != SheetTab.Termux || viewModel.termux != null }.forEach { entry ->
                    FilterChip(
                        selected = tab == entry,
                        onClick = { onSelectTab(entry) },
                        label = { Text(entry.title) },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                }
            }
            if (tab == SheetTab.Log) {
                HeaderIcon(Icons.Default.Save, "Save Log") {
                    saveLauncher.launch("ideaz-log-${System.currentTimeMillis()}.log")
                }
                HeaderIcon(
                    if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    if (paused) "Resume Streaming" else "Pause Streaming",
                ) { paused = !paused }
            }
            HeaderIcon(
                Icons.Default.ContentCopy,
                if (selectionMode) "Copy ${selectedIndices.size} selected" else "Copy ${tab.title}",
            ) {
                // Logs can hold tokens and pairing codes; never put them on the clipboard raw.
                val payload = com.hereliesaz.ideaz.utils.LogSanitizer.sanitize(copyText())
                coroutineScope.launch { platform.clipboard.setText(payload, tab.title) }
                if (selectionMode) selectedIndices = emptySet()
            }
            HeaderIcon(Icons.Default.Clear, if (selectionMode) "Clear selection" else "Clear ${tab.title}") {
                when {
                    selectionMode -> selectedIndices = emptySet()
                    tab == SheetTab.Ai -> viewModel.stateDelegate.clearChatHistory()
                    tab == SheetTab.Termux -> viewModel.termux?.clear()
                    else -> viewModel.clearLog()
                }
            }
        }

        // An edit awaiting a decision is a row in the AI transcript; on the other tabs it is a card
        // here, so approvals stay inline wherever the person is looking.
        if (tab != SheetTab.Ai) {
            editReview?.let { state ->
                // Bounded and scrollable: a long diff must not push Approve/Reject and the content off the sheet.
                Box(
                    Modifier.fillMaxWidth().heightIn(max = REVIEW_MAX_HEIGHT)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) { EditReviewCard(state, viewModel) }
            }
        }

        when (tab) {
            SheetTab.Termux -> TermuxTab(viewModel, Modifier.weight(1f))
            SheetTab.Ai -> AiChatTab(
                messages = chatMessages,
                failure = chatFailure,
                editReview = editReview,
                isLoading = isChatLoading,
                viewModel = viewModel,
                modifier = Modifier.weight(1f),
            )
            SheetTab.Git -> GitPanel(
                viewModel = viewModel,
                settingsViewModel = viewModel.settingsViewModel,
                modifier = Modifier.weight(1f),
            )
            SheetTab.Log -> {
                if (logLines.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            Text(
                                text = "No logs available",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        itemsIndexed(items = logLines, key = { index, _ -> index }) { index, message ->
                            LogRow(
                                text = message,
                                selected = index in selectedIndices,
                                selectionMode = selectionMode,
                                onToggle = {
                                    selectedIndices = if (index in selectedIndices) selectedIndices - index else selectedIndices + index
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(bottomBufferHeight))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogRow(
    text: String,
    selected: Boolean,
    selectionMode: Boolean,
    onToggle: () -> Unit
) {
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggle() },
                onLongClick = onToggle
            )
            .then(if (selected) Modifier.background(highlight) else Modifier)
            .padding(vertical = 2.dp)
    )
}
