package com.hereliesaz.ideaz.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class IdeSheetControllerTest {
    @Test
    fun theSheetStartsPeeking() = assertEquals(IdeSheetDetent.PEEK, IdeSheetController().detentFlow.value)

    @Test
    fun collapsingWalksDownToHiddenAndStopsThere() {
        val c = IdeSheetController(IdeSheetDetent.FULL)
        val seen = buildList { repeat(4) { c.collapse(); add(c.detentFlow.value) } }
        assertEquals(listOf(IdeSheetDetent.HALF, IdeSheetDetent.PEEK, IdeSheetDetent.HIDDEN, IdeSheetDetent.HIDDEN), seen)
    }

    @Test
    fun expandingWalksUpFromHiddenToFullAndStopsThere() {
        val c = IdeSheetController(IdeSheetDetent.HIDDEN)
        val seen = buildList { repeat(4) { c.expand(); add(c.detentFlow.value) } }
        assertEquals(listOf(IdeSheetDetent.PEEK, IdeSheetDetent.HALF, IdeSheetDetent.FULL, IdeSheetDetent.FULL), seen)
    }

    @Test
    fun aHiddenSheetLeavesOnlyItsHandle() = assertEquals(SHEET_HANDLE_HEIGHT, sheetClearance(IdeSheetDetent.HIDDEN, 800.dp))
}
