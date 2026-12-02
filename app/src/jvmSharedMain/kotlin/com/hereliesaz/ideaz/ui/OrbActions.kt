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
}

/**
 * What the orb's offer depends on.
 *
 * @param hasPreview a project has a preview URL, so there is something to go back to or act on.
 * @param previewShown the preview is the screen being shown.
 * @param selecting tap-to-select is on.
 * @param promptOpen the orb's prompt input is open.
 */
internal data class OrbContext(
    val hasPreview: Boolean,
    val previewShown: Boolean,
    val selecting: Boolean,
    val promptOpen: Boolean,
)

/**
 * The orb's buttons for [context], Hero first, or none: an empty list means the orb has nothing
 * pertinent to offer and is not drawn.
 *
 * Implements these rows of the spec's context table: Rest, Prompt input open, and "In Projects /
 * Source / Keys". "Stop selecting" is not in the spec (inferred). Places, region selection, edit
 * review, missing key and build rows are not built yet.
 */
internal fun orbActions(context: OrbContext): List<OrbAction> = when {
    !context.hasPreview -> emptyList()
    !context.previewShown -> listOf(OrbAction.BackToPreview)
    context.selecting -> listOf(OrbAction.StopSelecting)
    context.promptOpen -> listOf(OrbAction.Select)
    else -> listOf(OrbAction.Prompt, OrbAction.Select, OrbAction.Reload)
}
