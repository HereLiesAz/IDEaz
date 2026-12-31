package com.hereliesaz.ideaz.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.hereliesaz.ideaz.ui.theme.railActiveColor
import compose.conveyance.ConveyWeight
import compose.conveyance.orb.OrbButton
import compose.conveyance.orb.OrbIcon
import compose.conveyance.orb.OrbIcons
import compose.conveyance.orb.orbColors
import compose.conveyance.orb.OrbShell as ConveyOrbShell
import compose.conveyance.orb.orbBackdrop

/*
 * The orb itself (drag, fade, placement, the prompt pill, the panel) is convey's: compose.conveyance.orb.
 * What stays here is IDEaz's: which actions exist ([OrbAction]), when each is pertinent ([orbActions]),
 * and how each is drawn (below).
 */

/** The orb's state, placement math and reservation are convey's; these names stay for IDEaz's callers. */
internal typealias OrbState = compose.conveyance.orb.OrbState

internal fun orbReservation(orbHidden: Boolean): Dp = compose.conveyance.orb.orbReservation(orbHidden)

internal fun panelMaxHeight(areaH: Float, bottomClearancePx: Float, marginPx: Float): Float =
    compose.conveyance.orb.panelMaxHeight(areaH, bottomClearancePx, marginPx)

/** The live preview names the icon the orb wears while it is over the app. */
internal fun Modifier.ideazOrbBackdrop(state: OrbState): Modifier =
    orbBackdrop(state, OrbIcon.Vector(Icons.Filled.Code))

/** Deploy is a distinct surface: the orb wears its consequence while crossing this card. */
internal fun Modifier.ideazDeployBackdrop(state: OrbState): Modifier =
    orbBackdrop(state, OrbIcon.Vector(Icons.Filled.RocketLaunch))

private fun OrbEmphasis.toWeight(): ConveyWeight = when (this) {
    OrbEmphasis.Hero -> ConveyWeight.Heroic
    OrbEmphasis.Primary -> ConveyWeight.Primary
    OrbEmphasis.Secondary -> ConveyWeight.Secondary
}

private fun OrbAction.icon(): OrbIcon = if (this == OrbAction.Select) OrbIcons.DottedSquare else OrbIcon.Vector(
    when (this) {
        OrbAction.Prompt -> Icons.Filled.Chat
        OrbAction.PromptWithFiles -> Icons.Filled.AttachFile
        OrbAction.StopSelecting, OrbAction.Clear -> Icons.Filled.Close
        OrbAction.Reload -> Icons.Filled.Refresh
        OrbAction.HardReload -> Icons.Filled.RestartAlt
        OrbAction.BackToPreview -> Icons.AutoMirrored.Filled.ArrowBack
        OrbAction.Places -> Icons.Filled.Menu
        OrbAction.PlaceProject -> Icons.Filled.Folder
        OrbAction.PlaceFiles -> Icons.Filled.Description
        OrbAction.PlaceStore -> Icons.Filled.Store
        OrbAction.PlaceSettings -> Icons.Filled.Settings
        OrbAction.Deploy -> Icons.Filled.RocketLaunch
        OrbAction.ApproveReload -> Icons.Filled.Check
        OrbAction.Reject -> Icons.Filled.Block
        OrbAction.Reselect -> Icons.Filled.Autorenew
        OrbAction.GoToKey -> Icons.Filled.VpnKey
        OrbAction.Select -> error("drawn by the library")
    },
)

/** One button per action, built once: the library compares them by value, and a long press points at another button. */
private val BUTTONS: Map<OrbAction, OrbButton> = run {
    val built = HashMap<OrbAction, OrbButton>()
    fun build(a: OrbAction): OrbButton = built.getOrPut(a) {
        OrbButton(a.name, a.label, a.emphasis.toWeight(), a.icon(), a.longPress?.let(::build), destructive = a == OrbAction.Reject)
    }
    OrbAction.entries.forEach(::build)
    built
}

internal fun orbCenterIcon(actions: List<OrbAction>): OrbIcon? =
    actions.firstOrNull()?.takeIf { it != OrbAction.Prompt }?.let { BUTTONS.getValue(it).icon }

/**
 * IDEaz's orb: [actions] (from [orbActions], hero first) drawn by convey's orb in IDEaz's palette.
 * Same contract as before the lift: a tap with Prompt on offer goes straight to typing, and a long
 * press then opens Prompt with files.
 */
@Composable
internal fun OrbShell(
    state: OrbState,
    sheetClearance: Dp,
    atFullHeight: Boolean,
    actions: List<OrbAction>,
    onAction: (OrbAction) -> Unit,
    onSubmitPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttons = remember(actions) { actions.map { BUTTONS.getValue(it) } }
    ConveyOrbShell(
        state = state,
        sheetClearance = sheetClearance,
        atFullHeight = atFullHeight,
        actions = buttons,
        onAction = { b -> onAction(OrbAction.valueOf(b.id)) },
        onSubmitPrompt = onSubmitPrompt,
        modifier = modifier,
        prompt = BUTTONS.getValue(OrbAction.Prompt),
        promptLongPress = BUTTONS.getValue(OrbAction.PromptWithFiles),
        colors = orbColors(hero = railActiveColor()),
        // The leading pertinent action is the orb's identity; 0.10.1 morphs between its silhouettes.
        icon = orbCenterIcon(actions),
        face = { ink -> Icon(Icons.Filled.Code, contentDescription = null, tint = ink) },
        fillOpacity = 0.88f,
    )
}
