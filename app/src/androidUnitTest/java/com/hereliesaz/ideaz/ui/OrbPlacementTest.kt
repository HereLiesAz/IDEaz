package com.hereliesaz.ideaz.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Expected values are worked out by hand from the bounds below, not computed with the code under
 * test: a 1000x2000 layer, a 100px orb, a 20px margin, so x runs 20..880 and y runs
 * 20..(2000 - 100 - 20 - clearance).
 */
class OrbPlacementTest {

    private fun bounds(clearance: Float = 200f) = OrbBounds(
        widthPx = 1000f,
        heightPx = 2000f,
        orbPx = 100f,
        marginPx = 20f,
        bottomClearancePx = clearance,
    )

    @Test
    fun homeIsTheBottomEndCornerAboveTheClearance() {
        assertEquals(Offset(880f, 1680f), bounds().home())
    }

    @Test
    fun aPointInsideTheRoomIsUntouched() {
        assertEquals(Offset(500f, 500f), bounds().clamp(Offset(500f, 500f)))
    }

    @Test
    fun overflowOnEverySideIsPulledToTheMargin() {
        assertEquals(Offset(20f, 20f), bounds().clamp(Offset(-50f, -50f)))
        assertEquals(Offset(880f, 1680f), bounds().clamp(Offset(5000f, 5000f)))
    }

    @Test
    fun aTallerClearanceLowersTheFloor() {
        // 2000 - 100 - 20 - 1000 = 880
        assertEquals(Offset(500f, 880f), bounds(clearance = 1000f).clamp(Offset(500f, 1500f)))
    }

    @Test
    fun aClearanceTallerThanTheLayerPinsTheOrbToTheTopMargin() {
        assertEquals(Offset(880f, 20f), bounds(clearance = 5000f).home())
        assertEquals(Offset(500f, 20f), bounds(clearance = 5000f).clamp(Offset(500f, 900f)))
    }

    @Test
    fun anUntouchedOrbIsAtHomeAndHasNoDropPoint() {
        val state = OrbState()

        assertNull(state.dropPoint)
        assertEquals(Offset(880f, 1680f), state.position(bounds()))
    }

    @Test
    fun draggingMovesTheOrbFromWhereItIs() {
        val state = OrbState()

        state.dragBy(Offset(-100f, -100f), bounds())

        assertEquals(Offset(780f, 1580f), state.position(bounds()))
    }

    @Test
    fun draggingPastAnEdgeStopsAtTheMargin() {
        val state = OrbState()

        state.dragBy(Offset(-5000f, -5000f), bounds())

        assertEquals(Offset(20f, 20f), state.position(bounds()))
    }

    @Test
    fun returnHomeForgetsTheDropPoint() {
        val state = OrbState()
        state.dragBy(Offset(-100f, -100f), bounds())

        state.returnHome()

        assertNull(state.dropPoint)
        assertEquals(Offset(880f, 1680f), state.position(bounds()))
    }

    @Test
    fun aRisingKeyboardPushesTheOrbUpAndItSettlesBackWhenTheKeyboardLeaves() {
        val state = OrbState()
        state.dragBy(Offset(-380f, -80f), bounds())   // drop at (500, 1600), inside the room

        assertEquals(Offset(500f, 880f), state.position(bounds(clearance = 1000f)))
        assertEquals(Offset(500f, 1600f), state.position(bounds(clearance = 200f)))
    }

    @Test
    fun theOrbFitsWhenTheRoomAboveTheClearanceHoldsItAndBothMargins() {
        // 2000 - 200 = 1800 of room, against 100 + 2 * 20 = 140 needed.
        assertTrue(bounds().fits())
        // Exactly 140 of room fits; 139 does not.
        assertTrue(bounds(clearance = 1860f).fits())
        assertFalse(bounds(clearance = 1861f).fits())
    }

    @Test
    fun theOrbIsHiddenAtFullHeightEvenWhenThereIsRoom() {
        assertTrue(bounds().shown(atFullHeight = false))
        assertFalse(bounds().shown(atFullHeight = true))
    }

    @Test
    fun theOrbIsHiddenWhenItCannotFitEvenBelowFullHeight() {
        assertFalse(bounds(clearance = 1900f).shown(atFullHeight = false))
    }

    @Test
    fun aRightToLeftDragFlipsOnlyTheHorizontalDelta() {
        assertEquals(Offset(-30f, 40f), Offset(30f, 40f).toLayoutDelta(rtl = true))
        assertEquals(Offset(30f, 40f), Offset(30f, 40f).toLayoutDelta(rtl = false))
    }

    @Test
    fun theOfferReservesRoomForTheOrbUnlessTheOrbIsHidden() {
        assertEquals(64.dp, orbReservation(orbHidden = false))
        assertEquals(0.dp, orbReservation(orbHidden = true))
    }

    @Test
    fun touchingTheAppFadesTheClosedOrb() {
        val state = OrbState()
        assertFalse(state.faded)
        state.appTouched()
        assertTrue(state.faded)
    }

    @Test
    fun anOpenPanelDoesNotFade() {
        val state = OrbState()
        state.toggle()
        state.appTouched()
        assertFalse(state.faded)
    }

    @Test
    fun draggingMakesAFadedOrbSolid() {
        val state = OrbState()
        state.appTouched()
        state.dragBy(Offset(-10f, -10f), bounds())
        assertFalse(state.faded)
    }

    @Test
    fun openingByOtherMeansMakesItSolid() {
        val a = OrbState().apply { appTouched(); openPrompt() }
        val b = OrbState().apply { appTouched(); openPlaces() }
        assertFalse(a.faded)
        assertFalse(b.faded)
    }

    @Test
    fun onlyAFadedOrbAnswersADoubleTap() {
        val state = OrbState()
        assertFalse(state.doubleTapOpens())
        state.appTouched()
        assertTrue(state.doubleTapOpens())
    }
}
