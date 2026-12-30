package com.hereliesaz.ideaz.ui

import com.hereliesaz.conveyance.ActState
import compose.conveyance.foundation.ConveyOfferPhase

/**
 * The seam between the two libraries (see `docs/plans/2026-12-01-ideaz-orb-redesign-spec.md`):
 * an action is declared once, in conveyance, as an `Act`; convey only renders it.
 *
 * `Blocked` renders as [ConveyOfferPhase.Invite]: phase and gating are separate concerns. When the
 * action is rendered with Convey 0.10.1's `ConveyOffer(act = ...)`, the overload reads the core Act's
 * Gates and automatically refuses/escorts to `Gate.livesAt`; do not replace it with the phase-only
 * overload, which would lose that semantic contract.
 *
 * `Refused` renders as [ConveyOfferPhase.Failure] for every refusal, including
 * `Refusal.Interrupted` ("stopped part-way through no decision of anyone's");
 * [ConveyOfferPhase.Interrupted] means the person cancelled via `onInterrupt`, so the two are not
 * the same event. `Failure` is always re-invocable, so a non-retryable refusal (`Denied`,
 * `Expired`, `Invalid`) is not distinguished here; the caller must not re-engage on
 * `!ActState.Refused.retryable`.
 */
fun ActState.toOfferPhase(): ConveyOfferPhase = when (this) {
    ActState.Ready -> ConveyOfferPhase.Invite
    is ActState.Blocked -> ConveyOfferPhase.Invite
    is ActState.Yielding -> ConveyOfferPhase.Progress
    ActState.Settled -> ConveyOfferPhase.Success
    is ActState.Refused -> ConveyOfferPhase.Failure
}
