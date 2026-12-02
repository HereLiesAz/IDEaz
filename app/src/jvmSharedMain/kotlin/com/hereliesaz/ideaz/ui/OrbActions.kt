package com.hereliesaz.ideaz.ui

/** How loudly an orb button speaks. One Heroic button at a time (orb redesign spec, "The orb"). */
internal enum class OrbEmphasis { Hero, Primary, Secondary }

/** What the orb can offer. Each is offered only where its precondition holds: see [orbActions]. */
internal enum class OrbAction(val label: String, val emphasis: OrbEmphasis) {
    /** Opens the prompt input in the orb's panel. */
    Prompt("Prompt", OrbEmphasis.Hero),

    /** Starts tap-to-select on the live preview. */
    Select("Select", OrbEmphasis.Primary),

    /** Leaves tap-to-select. */
    StopSelecting("Stop selecting", OrbEmphasis.Hero),

    /** Reloads the live preview. */
    Reload("Reload", OrbEmphasis.Secondary),

    /** Returns from a settings/project screen to the live preview. */
    BackToPreview("Back to preview", OrbEmphasis.Hero),

    /** Hard reload (cache-bypassing). Reached by long-pressing [Reload], never listed itself. */
    HardReload("Hard reload", OrbEmphasis.Secondary),

    /** Opens the destinations list ([PlaceProject], [PlaceGit], [PlaceFiles], [PlaceSettings], [Deploy]). */
    Places("Places", OrbEmphasis.Secondary),

    /** Destination: the Project screen. */
    PlaceProject("Project", OrbEmphasis.Primary),

    /** Destination: Git. */
    PlaceGit("Git", OrbEmphasis.Primary),

    /** Destination: the file explorer. */
    PlaceFiles("Files", OrbEmphasis.Primary),

    /** Destination: Settings. */
    PlaceSettings("Settings", OrbEmphasis.Primary),

    /** Starts a deploy (the Offer). Listed with the destinations: it is where the rail's Deploy went. */
    Deploy("Deploy", OrbEmphasis.Primary),

    /** The prompt input with attachments. Reached by long-pressing the orb, never listed itself. */
    PromptWithFiles("Prompt with files", OrbEmphasis.Hero),

    /** Approves the pending edit and reloads. */
    ApproveReload("Approve & reload", OrbEmphasis.Hero),

    /** Rejects the pending edit, restoring the files. */
    Reject("Reject", OrbEmphasis.Secondary),

    /** Starts a fresh selection, replacing the current one. */
    Reselect("Reselect", OrbEmphasis.Primary),

    /** Drops the current selection. */
    Clear("Clear", OrbEmphasis.Secondary),

    /** Goes to Settings, where the missing API key is entered. */
    GoToKey("Go to key", OrbEmphasis.Hero);

    /** What a long press on this button does instead, or `null`. */
    val longPress: OrbAction? get() = if (this == Reload) HardReload else null
}

/**
 * What the orb's offer depends on.
 *
 * @param hasPreview a project has a preview URL, so there is something to go back to or act on.
 * @param previewShown the preview is the screen being shown.
 * @param selecting tap-to-select is on.
 * @param promptOpen the orb's prompt input is open.
 * @param placesOpen the orb's destinations list is open.
 * @param reviewPending an edit is awaiting approval.
 * @param canReject the pending edit can be rolled back.
 * @param elementSelected an element in the preview is selected.
 * @param missingKey the AI model in use has no API key, so Prompt would be refused.
 * @param sheetExpanded the console sheet is open to its chat input (HALF), which is where prompting
 *   happens then, so the orb drops Prompt. A collapsed sheet (HIDDEN, PEEK) does not count (the
 *   spec leaves this open; inferred), and at FULL the orb is not drawn at all.
 */
internal data class OrbContext(
    val hasPreview: Boolean,
    val previewShown: Boolean,
    val selecting: Boolean,
    val promptOpen: Boolean,
    val placesOpen: Boolean = false,
    val reviewPending: Boolean = false,
    val canReject: Boolean = true,
    val elementSelected: Boolean = false,
    val missingKey: Boolean = false,
    val sheetExpanded: Boolean = false,
)

/**
 * The orb's buttons for [context], Hero first. Never empty: with no preview the orb offers only Places.
 *
 * Rows of the spec's context table, in precedence order: off the preview ("In Projects / Source /
 * Keys"), selecting (inferred), the destinations list, edit awaiting review, missing key, region
 * selected, sheet expanded, and Rest; an open prompt input only drops Prompt from whichever of the last three applies. A selected element stands for the spec's "region": the web
 * bridge identifies an element, not a rectangle. Not built: "Build failed" and "Build current and
 * unshipped" (no such build state exists to key on), and full-screen chat's orb (the orb is hidden at FULL).
 */
internal fun orbActions(context: OrbContext): List<OrbAction> = when {
    // No preview to act on, but the destinations stay reachable (the rail's job): a project with no
    // index.html must still reach Files, Git and Settings to be inspected or repaired.
    !context.hasPreview ->
        if (context.placesOpen) {
            listOf(OrbAction.PlaceProject, OrbAction.PlaceGit, OrbAction.PlaceFiles, OrbAction.PlaceSettings, OrbAction.Deploy)
        } else listOf(OrbAction.Places)
    !context.previewShown -> listOf(OrbAction.BackToPreview)
    context.selecting -> listOf(OrbAction.StopSelecting)
    context.placesOpen -> listOf(OrbAction.PlaceProject, OrbAction.PlaceGit, OrbAction.PlaceFiles, OrbAction.PlaceSettings, OrbAction.Deploy)
    context.reviewPending ->
        if (context.canReject) listOf(OrbAction.ApproveReload, OrbAction.Reject) else listOf(OrbAction.ApproveReload)
    // Places stays reachable: an optional AI provider's missing key must not lock navigation.
    context.missingKey -> listOf(OrbAction.GoToKey, OrbAction.Places)
    // The orb itself is the prompt input while it is open, so Prompt is not offered beside it.
    else -> orbRestActions(context).filter { !(context.promptOpen && it == OrbAction.Prompt) }
}

private fun orbRestActions(context: OrbContext): List<OrbAction> = when {
    context.elementSelected ->
        if (context.sheetExpanded) listOf(OrbAction.Reselect, OrbAction.Clear)
        else listOf(OrbAction.Prompt, OrbAction.Reselect, OrbAction.Clear)
    context.sheetExpanded -> listOf(OrbAction.Select, OrbAction.Places)
    else -> listOf(OrbAction.Prompt, OrbAction.Select, OrbAction.Reload, OrbAction.Places)
}

/**
 * The AI assignment the orb's Prompt will use: with an element selected it is the Overlay Chat
 * assignment (`submitContextualPrompt`, which carries the element), else the Prompt Popup one
 * (`sendPrompt`). The missing-key check must ask about the same one.
 */
internal fun orbPromptAssignment(elementSelected: Boolean): String =
    if (elementSelected) SettingsViewModel.KEY_AI_ASSIGNMENT_OVERLAY
    else SettingsViewModel.KEY_AI_ASSIGNMENT_CONTEXTLESS
