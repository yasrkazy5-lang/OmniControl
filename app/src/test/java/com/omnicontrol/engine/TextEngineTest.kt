package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEngineTest {
    @Test
    fun `arabic and english text is chunked without splitting surrogate pairs`() {
        val text = "مرحبا بالعالم OmniControl 😀😀"
        val chunks = TextEngine.chunk(text, chunkSize = 5)
        assertEquals(text, chunks.joinToString(""))
        chunks.forEach { chunk ->
            assertTrue(chunk.isNotEmpty())
            assertFalse(Character.isLowSurrogate(chunk[0]))
        }
    }

    @Test
    fun `empty text has no chunks`() {
        assertTrue(TextEngine.chunk("").isEmpty())
    }

    @Test
    fun `display length counts code points`() {
        assertEquals(3, TextEngine.displayLength("abc"))
        assertEquals(2, TextEngine.displayLength("😀a"))
    }

    @Test
    fun `backspace removes one grapheme`() {
        assertEquals("abc", TextEngine.deleteLast("abcd"))
        assertEquals("a", TextEngine.deleteLast("a😀"))
        assertNull(TextEngine.deleteLast(""))
    }

    @Test
    fun `keys are normalised and mapped`() {
        assertEquals("ENTER", TextEngine.normalizeKey("return"))
        assertEquals(KeyCommand.SUBMIT, TextEngine.commandFor("Enter"))
        assertEquals(KeyCommand.DELETE_LAST, TextEngine.commandFor("backspace"))
        assertEquals(KeyCommand.NEXT_FIELD, TextEngine.commandFor("tab"))
        assertEquals(KeyCommand.GLOBAL_BACK, TextEngine.commandFor("esc"))
        assertEquals(KeyCommand.INSERT_SPACE, TextEngine.commandFor("space"))
        assertNull(TextEngine.normalizeKey("hyper"))
        assertNull(TextEngine.commandFor("hyper"))
    }

    @Test
    fun `append and replace respect the maximum length`() {
        assertEquals("ab", TextEngine.append("a", "b", replace = false))
        assertEquals("b", TextEngine.append("a", "b", replace = true))
        val long = "x".repeat(TextEngine.MAX_LENGTH + 50)
        assertEquals(TextEngine.MAX_LENGTH, TextEngine.append("", long, replace = true).length)
    }

    @Test
    fun `secrets are never returned in clear text`() {
        assertEquals("••••", TextEngine.redact("secret", secret = true))
        assertEquals("secret", TextEngine.redact("secret", secret = false))
    }

    @Test
    fun `unicode text uses the unicode path`() {
        assertTrue(TextEngine.needsUnicodePath("مرحبا"))
        assertFalse(TextEngine.needsUnicodePath("hello"))
    }
}
