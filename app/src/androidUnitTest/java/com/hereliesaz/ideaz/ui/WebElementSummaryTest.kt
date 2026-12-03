package com.hereliesaz.ideaz.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WebElementSummaryTest {
    private val bridge = """{"tagName":"button","id":"","selector":"div#root > div > button:nth-of-type(1)","source":{"fileName":"/src/App.jsx","lineNumber":47,"columnNumber":9},"outerHtml":"<button>increment</button>","computedStyles":{"color":"rgb(255, 255, 255)"}}"""

    @Test
    fun theLineNamesTheSelectorAndSourceNotTheWholePayload() {
        val line = summarizeWebElement(bridge)
        assertEquals("[WEB-ELEMENT] div#root > div > button:nth-of-type(1) (/src/App.jsx:47)", line)
        assertFalse(line.contains("computedStyles"))
    }

    @Test
    fun withoutASourceOrSelectorItFallsBack() {
        assertEquals("[WEB-ELEMENT] p", summarizeWebElement("""{"tagName":"p"}"""))
        assertEquals("[WEB-ELEMENT] element selected", summarizeWebElement("not json"))
    }
}
