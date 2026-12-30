package com.wisperlow.mobile.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic checks for a rare word learned through an explicit correction. */
class RareWordPersonalizationTest {
    private fun engine() = KeyboardEngine.fromWordList(listOf("the" to 10_000L), emptyList())

    @Test
    fun `a taught rare name becomes available by typo and prefix and survives reload`() {
        val original = engine()
        val beforePrefix = original.suggest("zorv").words
        val beforeTypo = original.suggest("zovella").autoCorrect
        assertFalse("baseline unexpectedly knew the synthetic name", "Zorvella" in beforePrefix)
        assertNull("baseline unexpectedly repaired the synthetic typo", beforeTypo)

        original.learnFix("zovella", "Zorvella")
        val afterTypo = original.suggest("zovella").autoCorrect
        val afterPrefix = original.suggest("zorv").words
        assertEquals("Zorvella", afterTypo)
        assertTrue("learned target missing from prefix completions: $afterPrefix", "Zorvella" in afterPrefix)

        val restored = engine()
        restored.importLearned(original.exportLearned())
        assertEquals("Zorvella", restored.suggest("zovella").autoCorrect)
        assertTrue(restored.suggest("zorv").words.contains("Zorvella"))
    }

    @Test
    fun `a correction target taught once does not overwrite a different real word`() {
        val lexicon = Lexicon(listOf("form" to 5_000L, "from" to 50_000L))
        lexicon.learnFix("form", "from")
        assertNull(lexicon.suggest("form").autoCorrect)
        assertTrue(lexicon.suggest("form").words.contains("from"))
        lexicon.learnFix("form", "from")
        assertEquals("from", lexicon.suggest("form").autoCorrect)
    }
}
