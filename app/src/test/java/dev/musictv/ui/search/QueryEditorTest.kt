package dev.musictv.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryEditorTest {
    private fun keys(text: String, vararg k: KbKey) = k.fold(text) { t, key -> QueryEditor.apply(t, key) }
    private fun c(ch: Char) = KbKey.Char(ch)

    @Test fun typesCharacters() {
        assertEquals("abc", keys("", c('a'), c('b'), c('c')))
    }

    @Test fun umlautsAndSharpS() {
        assertEquals("über ß", keys("", c('ü'), c('b'), c('e'), c('r'), KbKey.Space, c('ß')))
        assertEquals("öäü", QueryEditor.type("", "ÖÄÜ"))
        assertEquals("ß", QueryEditor.type("", "ẞ"))
    }

    @Test fun spaceRules() {
        assertEquals("", keys("", KbKey.Space))
        assertEquals("a ", keys("a", KbKey.Space, KbKey.Space))
        assertEquals("a b", keys("a", KbKey.Space, c('b')))
    }

    @Test fun backspace() {
        assertEquals("", keys("", KbKey.Backspace))
        assertEquals("ab", keys("abc", KbKey.Backspace))
        assertEquals("a", QueryEditor.backspace("a\uD83C\uDFB5")) // emoji = surrogate pair
    }

    @Test fun clear() {
        assertEquals("", keys("hello", KbKey.Clear))
    }

    @Test fun nonEditingKeysKeepText() {
        assertEquals("x", keys("x", KbKey.Search, KbKey.SystemKeyboard))
    }

    @Test fun maxLength() {
        val full = "a".repeat(QueryEditor.MAX_LENGTH)
        assertEquals(full, keys(full, c('b')))
        assertEquals(full, keys(full, KbKey.Space))
        assertEquals(QueryEditor.MAX_LENGTH, QueryEditor.type("a".repeat(98), "xyz").length)
        assertEquals(QueryEditor.MAX_LENGTH, QueryEditor.fromIme("z".repeat(500)).length)
    }

    @Test fun imeNewlinesBecomeSpaces() {
        assertEquals("a b", QueryEditor.fromIme("a\nb"))
    }

    @Test fun layoutRowsAreFullAndUnique() {
        KeyboardLayout.charRows.forEach { assertEquals(KeyboardLayout.COLUMNS, it.size) }
        assertEquals(KeyboardLayout.COLUMNS, KeyboardLayout.actionRow.sumOf { it.second })
        val ids = (KeyboardLayout.charRows.flatten() + KeyboardLayout.actionRow.map { it.first }).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue("ä" in KeyboardLayout.charRows.flatten().map { (it as KbKey.Char).c.toString() })
    }
}
