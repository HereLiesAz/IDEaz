package com.hereliesaz.ideaz.ui

import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.Gate
import com.hereliesaz.conveyance.ElementId
import compose.conveyance.toConveyGate
import com.hereliesaz.conveyance.Refusal
import compose.conveyance.foundation.ConveyOfferPhase
import org.junit.Assert.assertEquals
import org.junit.Test

class ConveyAdapterTest {

    @Test
    fun readyIsInvite() {
        assertEquals(ConveyOfferPhase.Invite, ActState.Ready.toOfferPhase())
    }

    @Test
    fun blockedRemainsInviteBecauseTheActOverloadOwnsGateRefusalAndEscort() {
        val gate = Gate("g", ElementId("x")) { false }
        assertEquals(ConveyOfferPhase.Invite, ActState.Blocked(gate).toOfferPhase())
    }


    @Test
    fun coreGateRetainsItsResolverIdentityAndLiveConditionInConvey() {
        var ready = false
        val gate = Gate("composer.ready", ElementId("provider.composer")) { ready }
        val conveyed = gate.toConveyGate()
        assertEquals("provider.composer", conveyed.identity)
        assertEquals(false, conveyed.isSatisfied())
        ready = true
        assertEquals(true, conveyed.isSatisfied())
    }

    @Test
    fun yieldingIsProgressWhetherOrNotTheExtentIsKnown() {
        assertEquals(ConveyOfferPhase.Progress, ActState.Yielding().toOfferPhase())
        assertEquals(ConveyOfferPhase.Progress, ActState.Yielding(0.4f).toOfferPhase())
    }

    @Test
    fun settledIsSuccess() {
        assertEquals(ConveyOfferPhase.Success, ActState.Settled.toOfferPhase())
    }

    @Test
    fun everyRefusalIsFailureNeverInterrupted() {
        // Refusal.Interrupted is "stopped through no decision of anyone's"; the Offer's own
        // Interrupted phase is a person's cancel, so no refusal may map to it.
        for (refusal in Refusal.values()) {
            assertEquals("$refusal", ConveyOfferPhase.Failure, ActState.Refused(refusal).toOfferPhase())
        }
    }
}
