package com.hereliesaz.ideaz.ui

import androidx.compose.ui.geometry.Offset
import compose.conveyance.orb.OrbIcon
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
    ) = OrbContext(
        hasPreview, previewShown, selecting, promptOpen,
        placesOpen, reviewPending, canReject, elementSelected, missingKey,
    )


    @Test
    fun appIdentityIsTheDefaultAndContextualActionsSupplyMorphIcons() {
        assertEquals(null, orbCenterIcon(listOf(OrbAction.Prompt)))
        assertTrue(orbCenterIcon(listOf(OrbAction.Select)) is OrbIcon.Draw)
    }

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
    fun withNoPreviewTheOrbOffersOnlyPlacesSoFilesAndSettingsStayReachable() {
        assertEquals(listOf(OrbAction.Places), orbActions(ctx(hasPreview = false)))
        assertEquals(listOf(OrbAction.Places), orbActions(ctx(hasPreview = false, previewShown = false)))
        assertEquals(
            listOf(OrbAction.PlaceProject, OrbAction.PlaceFiles, OrbAction.PlaceStore, OrbAction.PlaceSettings, OrbAction.Deploy),
            orbActions(ctx(hasPreview = false, placesOpen = true)),
        )
    }

    @Test
    fun theHeroComesFirstAndThereIsNeverMoreThanOne() {
        val contexts = listOf(
            ctx(), ctx(promptOpen = true), ctx(selecting = true), ctx(previewShown = false),
            ctx(placesOpen = true), ctx(reviewPending = true), ctx(reviewPending = true, canReject = false),
            ctx(elementSelected = true), ctx(missingKey = true),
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
    fun placesListsTheThreeDestinationsThenDeployAndNoHero() {
        val offered = orbActions(ctx(placesOpen = true))
        assertEquals(
            listOf(OrbAction.PlaceProject, OrbAction.PlaceFiles, OrbAction.PlaceStore, OrbAction.PlaceSettings, OrbAction.Deploy),
            offered,
        )
        assertEquals(0, offered.count { it.emphasis == OrbEmphasis.Hero })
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

    @Test
    fun thePanelMayNotReachTheSheetOrTheMargins() {
        // 2000 - 200 - 2 * 20 = 1760; a clearance bigger than the layer leaves nothing, not a negative.
        assertEquals(1760f, panelMaxHeight(2000f, 200f, 20f))
        assertEquals(0f, panelMaxHeight(300f, 400f, 20f))
    }

    @Test
    fun promptWithFilesIsReachedByLongPressAndNeverListed() {
        val contexts = listOf(ctx(), ctx(promptOpen = true), ctx(placesOpen = true), ctx(elementSelected = true))
        for (c in contexts) {
            assertFalse(OrbAction.PromptWithFiles in orbActions(c))
            assertFalse(OrbAction.Deploy in orbActions(c) && !c.placesOpen)
        }
    }

    @Test fun selectionOutlineDotsRepeatWithOneDotOfDaylight() {
        val (dash, gap) = com.hereliesaz.ideaz.ui.dottedIntervals(8f)
        assertTrue(dash < 1f)
        assertEquals(16f, gap, 0f)
    }

    @Test fun heldMarkStaysTouchSizedUntilALongPressThenGrows() {
        assertEquals(24f, com.hereliesaz.ideaz.ui.markRadiusDp(100, 500), 0f)
        assertEquals(24f, com.hereliesaz.ideaz.ui.markRadiusDp(500, 500), 0f)
        assertEquals(144f, com.hereliesaz.ideaz.ui.markRadiusDp(1500, 500), 0.01f)
    }

    @Test fun onlyAHeldCircleIsDescribedToTheModelAndItClearsWithThePanel() {
        val delegate = com.hereliesaz.ideaz.ui.delegates.SelectionDelegate {}
        delegate.setMark(com.hereliesaz.ideaz.ui.delegates.SelectionMark(1f, 1f, 60f, 24f, held = false))
        delegate.onWebElementContext("{}")
        assertEquals("{}", delegate.pendingContextInfo)
        delegate.setMark(com.hereliesaz.ideaz.ui.delegates.SelectionMark(1f, 1f, 250f, 100f, held = true))
        delegate.onWebElementContext("{}")
        assertTrue(delegate.pendingContextInfo!!.contains("radius 100 CSS px"))
        delegate.dismissContextualChat()
        assertEquals(null, delegate.mark.value)
    }
}
