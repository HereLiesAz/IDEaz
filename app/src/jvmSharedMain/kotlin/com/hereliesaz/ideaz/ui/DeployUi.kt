package com.hereliesaz.ideaz.ui

import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal

/**
 * What the Deploy Offer shows. One value replaces the former confirmation dialog and result
 * snackbar: the disclosure is the Offer's own Invite, and the outcome stays on the Offer.
 *
 * Deploy is declared once, as a conveyance `Send` act; [toActState] is how this screen state
 * reports where that act is, and [toOfferPhase] (ConveyAdapter) turns that into what convey draws.
 */
sealed interface DeployUi {
    /** No Offer on screen. */
    data object Hidden : DeployUi

    /** First deploy only: the Offer is shown with its disclosure, awaiting the person's tap. */
    data object Disclosure : DeployUi

    /** A deploy is running; [message] is the latest thing worth saying about it. */
    data class Working(val message: String? = null) : DeployUi

    /** Live. [url] is set only when it passed the https allow-list (`isSafeDeployUrl`). */
    data class Settled(val message: String, val url: String? = null) : DeployUi

    /** Did not finish. [refusal] decides whether the Offer may be pressed again. */
    data class Failed(val message: String, val refusal: Refusal, val url: String? = null) : DeployUi
}

/** The conveyance state of the Deploy act that this screen state stands for. */
fun DeployUi.toActState(): ActState = when (this) {
    DeployUi.Hidden, DeployUi.Disclosure -> ActState.Ready
    is DeployUi.Working -> ActState.Yielding()
    is DeployUi.Settled -> ActState.Settled
    is DeployUi.Failed -> ActState.Refused(refusal)
}

/**
 * How a refused build request should be offered again. The build service answers 403 for a
 * repository it does not publish and 401 for a bad token; retrying those cannot succeed. A 5xx,
 * 408 or 429 is the service being unavailable, which a retry may outlast, so it stays retryable.
 */
internal fun refusalForHttp(httpCode: Int): Refusal =
    if (httpCode >= 500 || httpCode == 408 || httpCode == 429) Refusal.Unreachable else Refusal.Denied
