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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.input.ImeAction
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

/** Index of "Needs you" in the filter chips: what is waiting on the person, and only that. */
private const val NEEDS_TAB = 5

/** Index of Chat in the filter chips. */
private const val CHAT_TAB = 6

/**
 * The console sheet, to the redesign: collapsed it is the latest line and what needs the person;
 * open it is filter chips, the log with its approval card inline, and the prompt input last.
 */
@Composable
fun BoxScope.IdeBottomSheet(
    controller: IdeSheetController,
    viewModel: MainViewModel,
    screenHeight: Dp,
) {
    // Collect specific log streams directly to avoid filtering on every recomposition.
    val logMessages by viewModel.filteredLog.collectAsState(initial = emptyList()) // "All"
    val gitLog by viewModel.stateDelegate.gitLog.collectAsState()
    val aiLog by viewModel.stateDelegate.aiLog.collectAsState()
    val pureBuildLog by viewModel.stateDelegate.pureBuildLog.collectAsState()
    val systemLogMessages by viewModel.stateDelegate.systemLog.collectAsState()
    val chatMessages by viewModel.stateDelegate.chatMessages.collectAsState()
    val chatFailure by viewModel.stateDelegate.chatFailure.collectAsState()
    val editReview by viewModel.stateDelegate.editReview.collectAsState()
    val isChatLoading by viewModel.stateDelegate.isChatLoading.collectAsState()
    val detent by controller.detentFlow.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // Only what this sheet can show counts: an edit awaiting review. The Deploy Offer has its own layer.
    val needsYou = if (editReview?.status == EditReviewStatus.PENDING) 1 else 0
    val tabs = listOf("All", "Build", "Git", "AI", "System", if (needsYou > 0) "Needs you $needsYou" else "Needs you", "Chat")
    // The sheet grows until chat takes the screen: arriving at FULL lands on Chat. The chips stay
    // switchable, so the log is one tap away.
    LaunchedEffect(detent == IdeSheetDetent.FULL) {
        if (detent == IdeSheetDetent.FULL) selectedTab = CHAT_TAB
    }

    val baseMessages = when (selectedTab) {
        1 -> pureBuildLog
        2 -> gitLog
        3 -> aiLog
        4 -> systemLogMessages
        else -> logMessages
    }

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
                IdeSheetDetent.COLLAPSED -> CollapsedStatus(
                    latest = logMessages.lastOrNull(),
                    needsYou = needsYou,
                    onOpen = { selectedTab = if (needsYou > 0) NEEDS_TAB else selectedTab; controller.snapTo(IdeSheetDetent.HALF) },
                )
                IdeSheetDetent.HALF, IdeSheetDetent.FULL -> ExpandedContent(
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    tabs = tabs,
                    baseMessages = baseMessages,
                    chatMessages = chatMessages,
                    chatFailure = chatFailure,
                    editReview = editReview,
                    isChatLoading = isChatLoading,
                    onClearLog = { viewModel.clearLog() },
                    viewModel = viewModel,
                    screenHeight = screenHeight,
                )
            }
        }
    }
}

/**
 * The collapsed sheet: the latest line, and a chip saying how many things wait on the person.
 * Tapping either opens the sheet (to what waits, if anything does).
 */
@Composable
private fun CollapsedStatus(latest: String?, needsYou: Int, onOpen: () -> Unit) {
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
private fun ExpandedContent(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    tabs: List<String>,
    baseMessages: List<String>,
    chatMessages: List<com.hereliesaz.ideaz.ai.ChatMessage>,
    chatFailure: String?,
    editReview: com.hereliesaz.ideaz.ui.delegates.EditReviewState?,
    isChatLoading: Boolean,
    onClearLog: () -> Unit,
    viewModel: MainViewModel,
    screenHeight: Dp
) {
    val clipboard = LocalClipboard.current
    val platform = LocalPlatform.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // LogKitty UX: per-tab filter, reset when tab changes.
    var filterQuery by remember(selectedTab) { mutableStateOf("") }

    // Multi-select: indices into filteredMessages. Reset on tab/filter change.
    var selectedIndices by remember(selectedTab) { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(filterQuery) { selectedIndices = emptySet() }
    val selectionMode = selectedIndices.isNotEmpty()

    // LogKitty UX: pause/resume. While paused, render the snapshot taken at pause-time.
    var paused by remember(selectedTab) { mutableStateOf(false) }
    var pausedSnapshot by remember(selectedTab) { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(paused, selectedTab) {
        pausedSnapshot = if (paused) baseMessages else null
    }

    val visibleSource = pausedSnapshot ?: baseMessages
    val filteredMessages = remember(visibleSource, filterQuery) {
        if (filterQuery.isBlank()) visibleSource
        else visibleSource.filter { it.contains(filterQuery, ignoreCase = true) }
    }

    // LogKitty UX: save current tab to file via SAF.
    val tabName = tabs.getOrNull(selectedTab) ?: "log"
    val saveLauncher = rememberCreateDocumentLauncher("text/plain") { uri ->
        if (uri != null) {
            coroutineScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        platform.hooks.writeUri(uri, filteredMessages.joinToString("\n").toByteArray())
                    }
                }
            }
        }
    }

    // Optimized auto-scroll: only when at bottom; instant scroll, no animation.
    var autoScrollEnabled by remember { mutableStateOf(true) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            val layoutInfo = listState.layoutInfo
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()
            autoScrollEnabled = lastVisibleItem != null &&
                lastVisibleItem.index >= layoutInfo.totalItemsCount - 2
        }
    }
    LaunchedEffect(filteredMessages.size) {
        if (!paused && autoScrollEnabled && filteredMessages.isNotEmpty()) {
            listState.scrollToItem(filteredMessages.size - 1)
        }
    }

    val bottomBufferHeight = screenHeight * 0.075f

    // No imePadding here: IdeSheetHost already raises the sheet by the keyboard and pads its content by
    // the same inset, so the keyboard is accounted for exactly once.
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEachIndexed { index, title ->
                FilterChip(
                    selected = selectedTab == index,
                    onClick = { onSelectTab(index) },
                    label = { Text(title) },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                        selectedLabelColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }
        }

        if (selectedTab == CHAT_TAB) {
            AiChatTab(
                messages = chatMessages,
                failure = chatFailure,
                editReview = editReview,
                isLoading = isChatLoading,
                viewModel = viewModel,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.height(bottomBufferHeight))
            return@Column
        }

        if (selectedTab == NEEDS_TAB) {
            if (editReview != null && editReview.status == EditReviewStatus.PENDING) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) { EditReviewCard(editReview, viewModel) }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        "Nothing needs you.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(bottomBufferHeight))
            return@Column
        }

        // An edit awaiting a decision is a row in the log, not only in Chat: approvals are inline.
        editReview?.let { state ->
            // Bounded and scrollable: a long diff must not push Approve/Reject and the log off the sheet.
            Box(
                Modifier.fillMaxWidth().heightIn(max = REVIEW_MAX_HEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                EditReviewCard(state, viewModel)
            }
        }

        // Filter + action row for log tabs.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Filter…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                val rawPayload = if (selectionMode) {
                    selectedIndices.sorted()
                        .mapNotNull { filteredMessages.getOrNull(it) }
                        .joinToString("\n")
                } else {
                    filteredMessages.joinToString("\n")
                }
                // Logs can hold tokens and pairing codes; never put them on the clipboard raw.
                val payload = com.hereliesaz.ideaz.utils.LogSanitizer.sanitize(rawPayload)
                coroutineScope.launch {
                    platform.clipboard.setText(payload, "Log")
                }
                if (selectionMode) selectedIndices = emptySet()
            }) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = if (selectionMode) {
                        "Copy ${selectedIndices.size} selected"
                    } else "Copy Log",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            if (selectionMode) {
                IconButton(onClick = { selectedIndices = emptySet() }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear selection",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            IconButton(onClick = {
                saveLauncher.launch("ideaz-${tabName.lowercase()}-${System.currentTimeMillis()}.log")
            }) {
                Icon(
                    imageVector = Icons.Default.Save,
                    contentDescription = "Save Log",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = { paused = !paused }) {
                Icon(
                    imageVector = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (paused) "Resume Streaming" else "Pause Streaming",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = onClearLog) {
                Icon(
                    imageVector = Icons.Default.Clear,
                    contentDescription = "Clear Log",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (paused) {
            val newSinceSnapshot = (baseMessages.size - (pausedSnapshot?.size ?: baseMessages.size))
                .coerceAtLeast(0)
            Text(
                text = "Paused — $newSinceSnapshot new line${if (newSinceSnapshot == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        if (filteredMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    Text(
                        text = when {
                            filterQuery.isNotBlank() -> "No matches for \"$filterQuery\""
                            selectedTab == 1 -> "No build logs yet"
                            selectedTab == 2 -> "No git activity recorded"
                            selectedTab == 3 -> "No AI interactions yet"
                            selectedTab == 4 -> "No system events"
                            else -> "No logs available"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                itemsIndexed(
                    items = filteredMessages,
                    key = { index, _ -> index }
                ) { index, message ->
                    LogRow(
                        text = message,
                        selected = index in selectedIndices,
                        selectionMode = selectionMode,
                        onToggle = {
                            selectedIndices = if (index in selectedIndices) {
                                selectedIndices - index
                            } else {
                                selectedIndices + index
                            }
                        }
                    )
                }
            }
        }

        ContextlessChatInput(
            modifier = Modifier.fillMaxWidth(),
            viewModel = viewModel,
            // This input renders under every tab, not just Chat (the Chat chip) -
            // but replies only ever render there (see the `selectedTab == 5`
            // branch above). Sending from, say, the Build tab previously left
            // the reply invisible: the user saw their prompt box do nothing
            // and had no way to know a message-shaped input box beneath a log
            // view controls a completely different tab's content. Switch to
            // Chat automatically so the reply the user just asked for is
            // actually where they're looking.
            onMessageSent = { if (selectedTab != CHAT_TAB) onSelectTab(CHAT_TAB) },
        )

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
