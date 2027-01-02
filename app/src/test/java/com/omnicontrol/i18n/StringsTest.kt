package com.omnicontrol.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StringsTest {
    private val arabicLetters = Regex("[\\u0600-\\u06FF]")

    /** Every zero-argument String getter, read the same way the UI reads it. */
    private fun stringGetters(): List<Pair<String, String>> {
        val instance = Strings(AppLanguage.ARABIC)
        return Strings::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType == String::class.java && it.declaringClass == Strings::class.java }
            .mapNotNull { method ->
                val value = runCatching { method.invoke(instance) as? String }.getOrNull()
                if (value == null) null else method.name to value
            }
            .sortedBy { it.first }
    }

    @Test
    fun `every arabic string really is arabic`() {
        val values = stringGetters()
        assertTrue("no strings found", values.size > 100)
        val untranslated = values.filterNot { (_, value) -> arabicLetters.containsMatchIn(value) }
        assertTrue(
            "these values are still English in Arabic mode: " + untranslated.joinToString { it.first },
            untranslated.isEmpty()
        )
    }

    @Test
    fun `english mode stays left to right`() {
        val instance = Strings(AppLanguage.ENGLISH)
        val withArabic = Strings::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType == String::class.java && it.declaringClass == Strings::class.java }
            .mapNotNull { runCatching { it.invoke(instance) as? String }.getOrNull() }
            .filter { arabicLetters.containsMatchIn(it) }
        assertTrue("english mode leaked Arabic: $withArabic", withArabic.isEmpty())
    }

    @Test
    fun `language tags parse safely and Arabic is right to left`() {
        assertEquals(AppLanguage.ARABIC, AppLanguage.fromTag("ar"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("de"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag(null))
        assertTrue(AppLanguage.ARABIC.isRtl)
        assertFalse(AppLanguage.ENGLISH.isRtl)
    }

    @Test
    fun `the bubble is translated too`() {
        val ar = Strings(AppLanguage.ARABIC)
        val en = Strings(AppLanguage.ENGLISH)
        assertTrue(arabicLetters.containsMatchIn(ar.bubbleWaitingApproval))
        assertTrue(arabicLetters.containsMatchIn(ar.bubbleApprove))
        assertTrue(arabicLetters.containsMatchIn(ar.bubbleStopAll))
        assertTrue(arabicLetters.containsMatchIn(ar.stepOf(2, 5)))
        assertTrue(arabicLetters.containsMatchIn(ar.failure("ELEMENT_NOT_FOUND")))
        assertFalse(ar.bubbleStopAll == en.bubbleStopAll)
    }
}
