package com.hereliesaz.ideaz.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected lists and coordinates are written out by hand from the spec's context table, not derived. */
class OrbActionsTest {

    private fun ctx(
        hasPreview: Boolean = true,
        previewShown: Boolean = true,
        selecting: Boolean = false,
        promptOpen: Boolean = false,
    ) = OrbContext(hasPreview, previewShown, selecting, promptOpen)

    @Test
    fun atRestOnThePreviewTheOrbOffersPromptSelectReload() {
        assertEquals(
            listOf(OrbAction.Prompt, OrbAction.Select, OrbAction.Reload),
            orbActions(ctx()),
        )
    }

    @Test
    fun withTheKeyboardInputOpenItOffersOnlySelect() {
        assertEquals(listOf(OrbAction.Select), orbActions(ctx(promptOpen = true)))
    }

    @Test
    fun whileSelectingItOffersOnlyToStop() {
        assertEquals(listOf(OrbAction.StopSelecting), orbActions(ctx(selecting = true)))
        assertEquals(listOf(OrbAction.StopSelecting), orbActions(ctx(selecting = true, promptOpen = true)))
    }

    @Test
    fun offThePreviewItOffersOnlyTheWayBack() {
        assertEquals(listOf(OrbAction.BackToPreview), orbActions(ctx(previewShown = false)))
        assertEquals(
            listOf(OrbAction.BackToPreview),
            orbActions(ctx(previewShown = false, selecting = true, promptOpen = true)),
        )
    }

    @Test
    fun withNoPreviewThereIsNothingToOfferSoTheOrbIsNotDrawn() {
        assertTrue(orbActions(ctx(hasPreview = false)).isEmpty())
        assertTrue(orbActions(ctx(hasPreview = false, previewShown = false)).isEmpty())
    }

    @Test
    fun theHeroComesFirstAndThereIsNeverMoreThanOne() {
        val contexts = listOf(
            ctx(), ctx(promptOpen = true), ctx(selecting = true), ctx(previewShown = false),
        )
        for (c in contexts) {
            val offered = orbActions(c)
            assertTrue(offered.count { it.emphasis == OrbEmphasis.Hero } <= 1)
            val heroAt = offered.indexOfFirst { it.emphasis == OrbEmphasis.Hero }
            assertTrue(heroAt <= 0)
        }
    }

    @Test
    fun theOrbStateOpensAndClosesItsPanel() {
        val state = OrbState()
        assertFalse(state.expanded)
        state.toggle()
        assertTrue(state.expanded)
        assertFalse(state.promptOpen)
        state.openPrompt()
        assertTrue(state.promptOpen)
        state.toggle()
        assertFalse(state.expanded)
        assertFalse(state.promptOpen)
        state.openPrompt()
        assertTrue(state.expanded)
        state.collapse()
        assertFalse(state.expanded)
        assertFalse(state.promptOpen)
    }

    // Layer 1000 wide, orb 100, panel 300x400, gap 10, margin 20, lowest y 1800.

    private fun origin(orb: Offset, panelH: Float = 400f) =
        panelOrigin(orb, 100f, 300f, panelH, 1000f, 1800f, 10f, 20f)

    @Test
    fun theBottomEndOrbPutsItsPanelAboveItRightAligned() {
        // x = 880 + 100 - 300 = 680 (limit 1000 - 300 - 20 = 680); y = 1680 - 10 - 400 = 1270.
        assertEquals(Offset(680f, 1270f), origin(Offset(880f, 1680f)))
    }

    @Test
    fun aTopStartOrbPutsItsPanelBelowItAndInsideTheMargin() {
        // x = 20 + 100 - 300 = -180 -> 20; above = 20 - 10 - 400 < 20; below = 20 + 100 + 10 = 130.
        assertEquals(Offset(20f, 130f), origin(Offset(20f, 20f)))
    }

    @Test
    fun aPanelThatFitsNeitherWayIsPinnedToTheTopMargin() {
        // above = 500 - 10 - 1500 < 20; below = 610 + 1500 > 1800; x = 500 + 100 - 300 = 300.
        assertEquals(Offset(300f, 20f), origin(Offset(500f, 500f), panelH = 1500f))
    }

    @Test
    fun thePanelMayNotReachTheSheetOrTheMargins() {
        // 2000 - 200 - 2 * 20 = 1760; a clearance bigger than the layer leaves nothing, not a negative.
        assertEquals(1760f, panelMaxHeight(2000f, 200f, 20f))
        assertEquals(0f, panelMaxHeight(300f, 400f, 20f))
    }
}
