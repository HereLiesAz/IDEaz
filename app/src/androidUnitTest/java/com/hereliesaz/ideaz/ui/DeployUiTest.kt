package com.hereliesaz.ideaz.ui

import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployUiTest {

    @Test
    fun hiddenAndDisclosureAreReady() {
        assertEquals(ActState.Ready, DeployUi.Hidden.toActState())
        assertEquals(ActState.Ready, DeployUi.Disclosure.toActState())
    }

    @Test
    fun workingIsYielding() {
        assertTrue(DeployUi.Working().toActState() is ActState.Yielding)
        assertTrue(DeployUi.Working("the build is running").toActState() is ActState.Yielding)
    }

    @Test
    fun settledIsSettled() {
        assertEquals(ActState.Settled, DeployUi.Settled("live", "https://x.pages.dev").toActState())
    }

    @Test
    fun failedCarriesItsRefusal() {
        val state = DeployUi.Failed("no", Refusal.Denied).toActState()
        assertTrue(state is ActState.Refused)
        assertEquals(Refusal.Denied, (state as ActState.Refused).refusal)
    }

    @Test
    fun pressingTheInviteConfirms() {
        assertEquals(DeployPress.Confirm, DeployUi.Disclosure.pressAction())
    }

    @Test
    fun aFailureThatMayWorkNextTimeRetries() {
        assertEquals(DeployPress.Retry, DeployUi.Failed("x", Refusal.Unreachable).pressAction())
        assertEquals(DeployPress.Retry, DeployUi.Failed("x", Refusal.Conflicted).pressAction())
    }

    @Test
    fun aFailureThatCannotWorkJustCloses() {
        assertEquals(DeployPress.Close, DeployUi.Failed("x", Refusal.Denied).pressAction())
        assertEquals(DeployPress.Close, DeployUi.Failed("x", Refusal.Expired).pressAction())
        assertEquals(DeployPress.Close, DeployUi.Failed("x", Refusal.Invalid).pressAction())
    }
}
