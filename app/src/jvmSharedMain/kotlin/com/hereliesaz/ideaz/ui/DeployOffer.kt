package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.Act
import com.hereliesaz.conveyance.ActEmphasis
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.SubjectId
import com.hereliesaz.conveyance.ActState
import compose.conveyance.ConveyWeight
import compose.conveyance.foundation.ConveyOffer
import compose.conveyance.foundation.ConveyOfferPhase

/**
 * What Deploy does, said before the tap rather than in a dialog that gates it. The first Deploy
 * creates a repository and publishes a public site, so the Offer carries this text in its
 * [DeployUi.Disclosure] state and the tap on it is the consent.
 */
internal const val DEPLOY_DISCLOSURE =
    "Deploy will create a private GitHub repository for this project if it has none, " +
        "push your changes to it, and publish the built site to a public web address. " +
        "It sends your GitHub token, the repository name and the commit to the IDEaz " +
        "build service. Only repositories owned by HereLiesAz can be published today; " +
        "for any other account the push still happens and publishing is refused."

/** What pressing the Offer does in [ui]: `null` when pressing does nothing useful. */
internal enum class DeployPress { Confirm, Retry, Close }

/** Pure so it can be tested: a retryable failure retries; one that cannot succeed just closes. */
internal fun DeployUi.pressAction(): DeployPress = when (this) {
    is DeployUi.Failed -> if (ActState.Refused(refusal).retryable) DeployPress.Retry else DeployPress.Close
    else -> DeployPress.Confirm
}

/**
 * The Deploy act, offered: Invite -> Progress -> Settled (or Refused) in one place, replacing the
 * confirmation dialog and result snackbar. Draws nothing while [ui] is [DeployUi.Hidden].
 *
 * @param onConfirm the tap on Invite (also consent for the first deploy).
 * @param onRetry the tap on a retryable failure.
 * @param onOpen opens the live site; offered only when [DeployUi.Settled.url] is set.
 * @param onDismiss hides the Offer; unavailable while a deploy is running.
 */
@Composable
fun DeployOffer(
    ui: DeployUi,
    onConfirm: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (ui == DeployUi.Hidden) return

    val press = ui.pressAction()
    // Deploy is a network-crossing send. The same Act supplies its declared emphasis and consequence
    // to Convey 0.10.1; the UI phase remains owned by DeployUi.
    val deployAct = remember {
        Act.send(
            id = "project.deploy",
            subject = SubjectId("open-project"),
            to = ElementId("published-site"),
            emphasis = ActEmphasis.Primary,
        )
    }
    val note = when (ui) {
        DeployUi.Hidden -> null
        DeployUi.Disclosure -> DEPLOY_DISCLOSURE
        is DeployUi.Working -> ui.message
        is DeployUi.Settled -> ui.message
        is DeployUi.Failed -> ui.message
    }
    val url = (ui as? DeployUi.Settled)?.url ?: (ui as? DeployUi.Failed)?.url

    // An opaque card: the Offer floats over whichever screen is showing, and bare text on top of
    // Settings or Project content read as part of it.
    Surface(
        modifier = modifier.widthIn(max = 320.dp),
        color = MaterialTheme.colorScheme.background,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
    Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.End) {
        if (note != null) {
            // Weighted, so the action row below is measured first and keeps its height; a long
            // message scrolls inside whatever room is left rather than pushing the controls out.
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (url != null) IdeButton(onClick = { onOpen(url) }, text = "Open", shape = IdeButtonShape.NONE)
            if (ui !is DeployUi.Working) IdeButton(onClick = onDismiss, text = "Dismiss", shape = IdeButtonShape.NONE)
            ConveyOffer(
                act = deployAct,
                purpose = "Deploy the open project: push it and publish the built site",
                phase = ui.toActState().toOfferPhase(),
                onInvoke = { _ ->
                    when (press) {
                        DeployPress.Confirm -> onConfirm()
                        DeployPress.Retry -> onRetry()
                        DeployPress.Close -> onDismiss()
                    }
                },
            ) { phase ->
                Text(
                    when (phase) {
                        ConveyOfferPhase.Invite -> "Deploy"
                        ConveyOfferPhase.Progress -> "Deploying"
                        ConveyOfferPhase.Success -> "Deployed"
                        ConveyOfferPhase.Failure -> if (press == DeployPress.Retry) "Try again" else "Close"
                        ConveyOfferPhase.Interrupted -> "Stopped"
                    }
                )
            }
        }
    }
    }
}
