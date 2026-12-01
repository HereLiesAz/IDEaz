package com.hereliesaz.ideaz.ui

import com.hereliesaz.conveyance.ActState
import androidx.compose.ui.unit.dp
import com.hereliesaz.aznavrail.model.AzSheetDetent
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

    @Test
    fun aServiceOutageStaysRetryableButARefusalDoesNot() {
        assertEquals(Refusal.Unreachable, refusalForHttp(502))
        assertEquals(Refusal.Unreachable, refusalForHttp(503))
        assertEquals(Refusal.Unreachable, refusalForHttp(429))
        assertEquals(Refusal.Unreachable, refusalForHttp(408))
        assertEquals(Refusal.Denied, refusalForHttp(403))
        assertEquals(Refusal.Denied, refusalForHttp(401))
        assertEquals(Refusal.Denied, refusalForHttp(400))
    }

    @Test
    fun theOfferClearsTheSheetAtEveryDetent() {
        assertEquals(28.dp, sheetClearance(AzSheetDetent.HIDDEN, 800.dp))
        assertEquals(56.dp, sheetClearance(AzSheetDetent.PEEK, 800.dp))
        assertEquals(400.dp, sheetClearance(AzSheetDetent.HALF, 800.dp))
        assertEquals(720.dp, sheetClearance(AzSheetDetent.FULL, 800.dp))
    }
}
