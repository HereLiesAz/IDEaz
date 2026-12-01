package com.hereliesaz.ideaz.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hereliesaz.conveyance.Act
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.SubjectId
import compose.conveyance.foundation.ConveyOffer
import compose.conveyance.foundation.ConveyOfferPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Debug-only probe for step 1 of the orb redesign plan: proves that an `Act` declared in
 * conveyance renders through convey's [ConveyOffer] inside the real app, on the toolchain this
 * project builds with. It has no product function and is shown only when
 * `Platform.isDebugBuild`; step 3 of the plan replaces it with the real Deploy Offer.
 */
@Composable
fun ConveySpikeOffer(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val act = remember {
        Act.send(
            id = "ideaz.spike",
            subject = SubjectId("spike"),
            to = ElementId("spike.target"),
            perform = {
                delay(SPIKE_WORK_MILLIS)
                Outcome.Done
            },
        )
    }
    var state by remember { mutableStateOf<ActState>(act.state()) }

    ConveyOffer(
        purpose = "Probe: an Act declared in conveyance renders through convey",
        phase = state.toOfferPhase(),
        onInvoke = { scope.launch { act.engage { state = it } } },
        modifier = modifier,
    ) { phase ->
        Text(
            when (phase) {
                ConveyOfferPhase.Invite -> "Probe"
                ConveyOfferPhase.Progress -> "Working"
                ConveyOfferPhase.Success -> "Done"
                ConveyOfferPhase.Failure -> "Retry"
                ConveyOfferPhase.Interrupted -> "Stopped"
            }
        )
    }
}

private const val SPIKE_WORK_MILLIS = 900L
