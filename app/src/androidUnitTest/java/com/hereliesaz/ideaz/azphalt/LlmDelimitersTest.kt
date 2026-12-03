package com.hereliesaz.ideaz.azphalt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The expected tags and strings were produced by running the reference host's own `delimiters.ts`
 * (`turnTag`, `scrub`, `wrap`, `translate`) under node, so a mismatch here means the Kotlin port no
 * longer agrees with the reference runner byte for byte.
 */
class LlmDelimitersTest {
    // base64url of the bytes 0..31, and of the bytes 255 down to 240.
    private val key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    private val key16 = "__79_Pv6-fj39vX08_Lx8A"

    private val t0 = "AKTA4TT7WBKYI5OUVYXCWXJ3HU"
    private val t1 = "JZNWEBXRLH73NYAOOFZM5VJJUP"
    private val t2 = "25TANIZVWEF6HXO7KUBWVXSAXK"

    @Test
    fun turnTagsMatchTheReference() {
        assertEquals(t0, LlmDelimiters.turnTag(key, 0))
        assertEquals(t1, LlmDelimiters.turnTag(key, 1))
        assertEquals(t2, LlmDelimiters.turnTag(key, 2))
        assertEquals("VSO47NZ4PTF3HWIBZ6UHQ2SFSW", LlmDelimiters.turnTag(key16, 0))
        assertEquals("Q22APCXR3H2DYASN2YD3OY25VU", LlmDelimiters.turnTag(key16, 12))
        assertEquals(26, t0.length)
    }

    @Test
    fun sessionTagsAreOldestFirstUpToTheTurn() {
        assertEquals(listOf(t0, t1, t2), LlmDelimiters.sessionTags(key, 2))
        assertEquals(listOf(t0), LlmDelimiters.sessionTags(key, 0))
    }

    @Test
    fun base32IsRfc4648Unpadded() {
        assertEquals("", LlmDelimiters.base32(ByteArray(0)))
        assertEquals("MY", LlmDelimiters.base32("f".toByteArray()))
        assertEquals("MZXW6", LlmDelimiters.base32("foo".toByteArray()))
        assertEquals("MZXW6YTBOI", LlmDelimiters.base32("foobar".toByteArray()))
    }

    @Test
    fun aShortOrMalformedKeyIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { LlmDelimiters.turnTag("AAEC", 0) }
        assertThrows(IllegalArgumentException::class.java) { LlmDelimiters.turnTag(key, -1) }
    }

    @Test
    fun aNewKeyDecodesToThirtyTwoBytesAndIsUnpadded() {
        val fresh = LlmDelimiters.newSessionKey()
        assertFalse(fresh.contains('='))
        assertEquals(26, LlmDelimiters.turnTag(fresh, 0).length)
        assertTrue(fresh != LlmDelimiters.newSessionKey())
    }

    @Test
    fun scrubRemovesTagsAndNativeMarkersToAFixpoint() {
        val tags = listOf(t0, t1)
        // Nested markers splice into live ones after one pass: the fixpoint removes them all.
        val input = "a<|im_<|x|>start|>b [IN[INST]ST] ⟦$t0⟧x⟦/$t1⟧ <s></s> <|eot_id|>"
        assertEquals("ab  x  ", LlmDelimiters.scrub(input, tags))
        assertEquals("plain text", LlmDelimiters.scrub("plain text", tags))
    }

    @Test
    fun wrapScrubsThenWrapsInTheCurrentTurnsTag() {
        val tags = listOf(t0, t1)
        assertEquals(
            "⟦$t1⟧hi  there ⟦/$t1⟧",
            LlmDelimiters.wrap("hi ⟦$t1⟧ there <|im_start|>", tags),
        )
        assertThrows(IllegalArgumentException::class.java) { LlmDelimiters.wrap("x", emptyList()) }
    }

    @Test
    fun translateSplitsTaggedMaterialIntoUserMessages() {
        val tags = listOf(t0, t1)
        val messages = listOf(
            LlmTurnMessage("system", "sys"),
            LlmTurnMessage("user", "before " + LlmDelimiters.wrap("MATERIAL ⟦$t0⟧", tags) + " after"),
        )
        assertEquals(
            listOf(
                LlmTurnMessage("system", "sys"),
                LlmTurnMessage("user", "before "),
                LlmTurnMessage("user", "MATERIAL "),
                LlmTurnMessage("user", " after"),
            ),
            LlmDelimiters.translate(messages, tags),
        )
    }

    @Test
    fun translateKeepsRolesAndDropsBlankMessagesWhenNothingIsTagged() {
        val out = LlmDelimiters.translate(
            listOf(LlmTurnMessage("assistant", "ok"), LlmTurnMessage("user", "  \n"), LlmTurnMessage("user", "q")),
            emptyList(),
        )
        assertEquals(listOf(LlmTurnMessage("assistant", "ok"), LlmTurnMessage("user", "q")), out)
    }

    @Test
    fun translateRefusesAnUnterminatedSegment() {
        val tags = listOf(t0, t1)
        val e = assertThrows(IllegalStateException::class.java) {
            LlmDelimiters.translate(listOf(LlmTurnMessage("user", "⟦$t1⟧open")), tags)
        }
        assertEquals("unterminated tagged segment", e.message)
    }

    @Test
    fun translateRefusesATagThatSurvivesOutsideASegment() {
        val tags = listOf(t0, t1)
        // An earlier turn's tag in plain (authority) text is not part of the current segment, so it survives.
        assertThrows(IllegalStateException::class.java) {
            LlmDelimiters.translate(listOf(LlmTurnMessage("user", "leaked $t0 here")), tags)
        }
    }

    @Test
    fun containsSessionTagFindsAnyTag() {
        val tags = listOf(t0, t1)
        assertTrue(LlmDelimiters.containsSessionTag("x $t1 y", tags))
        assertFalse(LlmDelimiters.containsSessionTag("x $t2 y", tags))
        assertFalse(LlmDelimiters.containsSessionTag("anything", emptyList()))
    }
}
