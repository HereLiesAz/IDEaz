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
        placesOpen: Boolean = false,
        reviewPending: Boolean = false,
        canReject: Boolean = true,
        elementSelected: Boolean = false,
        missingKey: Boolean = false,
        sheetExpanded: Boolean = false,
    ) = OrbContext(
        hasPreview, previewShown, selecting, promptOpen,
        placesOpen, reviewPending, canReject, elementSelected, missingKey, sheetExpanded,
    )

    @Test
    fun atRestOnThePreviewTheOrbOffersPromptSelectReload() {
        assertEquals(
            listOf(OrbAction.Prompt, OrbAction.Select, OrbAction.Reload, OrbAction.Places),
            orbActions(ctx()),
        )
    }

    @Test
    fun withTheInputOpenTheOrbIsThePromptSoItOffersTheRestWithoutPrompt() {
        assertEquals(
            listOf(OrbAction.Select, OrbAction.Reload, OrbAction.Places),
            orbActions(ctx(promptOpen = true)),
        )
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
    fun withNoPreviewTheOrbOffersOnlyPlacesSoFilesAndGitStayReachable() {
        assertEquals(listOf(OrbAction.Places), orbActions(ctx(hasPreview = false)))
        assertEquals(listOf(OrbAction.Places), orbActions(ctx(hasPreview = false, previewShown = false)))
        assertEquals(
            listOf(OrbAction.PlaceProject, OrbAction.PlaceGit, OrbAction.PlaceFiles, OrbAction.PlaceSettings, OrbAction.Deploy),
            orbActions(ctx(hasPreview = false, placesOpen = true)),
        )
    }

    @Test
    fun theHeroComesFirstAndThereIsNeverMoreThanOne() {
        val contexts = listOf(
            ctx(), ctx(promptOpen = true), ctx(selecting = true), ctx(previewShown = false),
            ctx(placesOpen = true), ctx(reviewPending = true), ctx(reviewPending = true, canReject = false),
            ctx(elementSelected = true), ctx(missingKey = true), ctx(sheetExpanded = true),
            ctx(sheetExpanded = true, elementSelected = true),
        )
        for (c in contexts) {
            val offered = orbActions(c)
            assertTrue(offered.count { it.emphasis == OrbEmphasis.Hero } <= 1)
            val heroAt = offered.indexOfFirst { it.emphasis == OrbEmphasis.Hero }
            assertTrue(heroAt <= 0)
        }
    }

    @Test
    fun aPendingEditOwnsTheAmberButtonAndMayBeRejectedWhenRollbackIsAllowed() {
        assertEquals(listOf(OrbAction.ApproveReload, OrbAction.Reject), orbActions(ctx(reviewPending = true)))
        assertEquals(
            listOf(OrbAction.ApproveReload),
            orbActions(ctx(reviewPending = true, canReject = false)),
        )
    }

    @Test
    fun aPendingEditOutranksAMissingKeyAndASelection() {
        assertEquals(
            listOf(OrbAction.ApproveReload, OrbAction.Reject),
            orbActions(ctx(reviewPending = true, missingKey = true, elementSelected = true)),
        )
    }

    @Test
    fun aMissingKeyOffersTheWayToItAndPlaces() {
        assertEquals(listOf(OrbAction.GoToKey, OrbAction.Places), orbActions(ctx(missingKey = true)))
        assertEquals(listOf(OrbAction.GoToKey, OrbAction.Places), orbActions(ctx(missingKey = true, promptOpen = true)))
    }

    @Test
    fun aSelectedElementOffersPromptReselectClear() {
        assertEquals(
            listOf(OrbAction.Prompt, OrbAction.Reselect, OrbAction.Clear),
            orbActions(ctx(elementSelected = true)),
        )
        // With the input open the orb is the prompt, so only Prompt leaves the row.
        assertEquals(
            listOf(OrbAction.Reselect, OrbAction.Clear),
            orbActions(ctx(elementSelected = true, promptOpen = true)),
        )
    }

    @Test
    fun placesListsTheFourDestinationsThenDeployAndNoHero() {
        val offered = orbActions(ctx(placesOpen = true))
        assertEquals(
            listOf(OrbAction.PlaceProject, OrbAction.PlaceGit, OrbAction.PlaceFiles, OrbAction.PlaceSettings, OrbAction.Deploy),
            offered,
        )
        assertEquals(0, offered.count { it.emphasis == OrbEmphasis.Hero })
    }

    @Test
    fun anExpandedSheetDropsPromptAndOffersSelectAndPlaces() {
        assertEquals(listOf(OrbAction.Select, OrbAction.Places), orbActions(ctx(sheetExpanded = true)))
        assertEquals(
            listOf(OrbAction.Reselect, OrbAction.Clear),
            orbActions(ctx(sheetExpanded = true, elementSelected = true)),
        )
    }

    @Test
    fun anExpandedSheetDoesNotHideAPendingEditOrAMissingKey() {
        assertEquals(
            listOf(OrbAction.ApproveReload, OrbAction.Reject),
            orbActions(ctx(sheetExpanded = true, reviewPending = true)),
        )
        assertEquals(listOf(OrbAction.GoToKey, OrbAction.Places), orbActions(ctx(sheetExpanded = true, missingKey = true)))
    }

    @Test
    fun onlyReloadHasALongPressAndItIsHardReload() {
        assertEquals(OrbAction.HardReload, OrbAction.Reload.longPress)
        for (a in OrbAction.entries.filter { it != OrbAction.Reload }) assertEquals(null, a.longPress)
        assertFalse(orbActions(ctx()).contains(OrbAction.HardReload))
    }

    @Test
    fun theOrbStateOpensPlacesAndCollapseClosesThem() {
        val state = OrbState()
        state.openPlaces()
        assertTrue(state.expanded)
        assertTrue(state.placesOpen)
        state.collapse()
        assertFalse(state.expanded)
        assertFalse(state.placesOpen)
    }

    @Test
    fun aDraggedRegionIsAnsweredByItsCentreInEitherDirection() {
        // Corners (10,20) and (110,60): centre (60,40). Reversed corners give the same centre.
        assertEquals(Offset(60f, 40f), selectionPoint(Offset(10f, 20f), Offset(110f, 60f)))
        assertEquals(Offset(60f, 40f), selectionPoint(Offset(110f, 60f), Offset(10f, 20f)))
        // A tap is a zero-size region: its own centre.
        assertEquals(Offset(7f, 9f), selectionPoint(Offset(7f, 9f), Offset(7f, 9f)))
    }

    @Test
    fun aDragInAnyDirectionYieldsAnUprightRectangle() {
        // Dragged up and left from (110,60) to (10,20): left 10, top 20, right 110, bottom 60.
        val r = selectionRect(Offset(110f, 60f), Offset(10f, 20f))
        assertEquals(10f, r.left); assertEquals(20f, r.top)
        assertEquals(110f, r.right); assertEquals(60f, r.bottom)
        assertEquals(100f, r.width); assertEquals(40f, r.height)
        // Down-left: (110,20) to (10,60) gives the same rectangle.
        assertEquals(r, selectionRect(Offset(110f, 20f), Offset(10f, 60f)))
    }

    @Test
    fun theMissingKeyCheckAsksAboutTheAssignmentPromptWillUse() {
        assertEquals("ai_assignment_overlay", orbPromptAssignment(elementSelected = true))
        assertEquals("ai_assignment_contextless", orbPromptAssignment(elementSelected = false))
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

    @Test
    fun promptWithFilesIsReachedByLongPressAndNeverListed() {
        val contexts = listOf(ctx(), ctx(promptOpen = true), ctx(placesOpen = true), ctx(elementSelected = true), ctx(sheetExpanded = true))
        for (c in contexts) {
            assertFalse(OrbAction.PromptWithFiles in orbActions(c))
            assertFalse(OrbAction.Deploy in orbActions(c) && !c.placesOpen)
        }
    }
}
