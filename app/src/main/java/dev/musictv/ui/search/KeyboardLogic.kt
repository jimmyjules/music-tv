package dev.musictv.ui.search

import androidx.compose.runtime.Immutable

/** One key of the on-screen search keyboard. Instances are shared constants, so they are cheap and stable in Compose. */
@Immutable
sealed interface KbKey {
    /** Stable identity for focus restoring / item keys. */
    val id: String

    @Immutable
    data class Char(val c: kotlin.Char) : KbKey {
        override val id: String get() = "c$c"
    }

    data object Space : KbKey { override val id = "space" }
    data object Backspace : KbKey { override val id = "bksp" }
    data object Clear : KbKey { override val id = "clear" }
    data object SystemKeyboard : KbKey { override val id = "ime" }
    data object Search : KbKey { override val id = "search" }
}

/** Pure text editing of the search query; no Android dependencies so it is unit-testable. */
object QueryEditor {
    const val MAX_LENGTH = 100

    fun apply(text: String, key: KbKey): String = when (key) {
        is KbKey.Char -> type(text, key.c.toString())
        KbKey.Space -> space(text)
        KbKey.Backspace -> backspace(text)
        KbKey.Clear -> ""
        KbKey.SystemKeyboard, KbKey.Search -> text
    }

    /** Appends [s] (one or more characters), respecting [MAX_LENGTH]. Characters are lower-cased (locale-independent, keeps ß). */
    fun type(text: String, s: String): String {
        if (s.isEmpty()) return text
        val add = s.replace('\n', ' ').map { if (it == 'ẞ') 'ß' else it.lowercaseChar() }.joinToString("")
        val room = MAX_LENGTH - text.length
        if (room <= 0) return text
        return text + add.take(room)
    }

    /** A space is only added after a non-space character: no leading or double spaces. */
    fun space(text: String): String =
        if (text.isEmpty() || text.last() == ' ' || text.length >= MAX_LENGTH) text else "$text "

    /** Removes the last character (a whole surrogate pair, if any). */
    fun backspace(text: String): String {
        if (text.isEmpty()) return text
        val cut = if (text.length >= 2 && text[text.length - 1].isLowSurrogate() && text[text.length - 2].isHighSurrogate()) 2 else 1
        return text.substring(0, text.length - cut)
    }

    /** Normalizes text that comes from the system IME (or voice input): single line, capped. */
    fun fromIme(text: String): String = text.replace('\n', ' ').take(MAX_LENGTH)
}

/** Keyboard layout: rows of keys. Letter rows are a–z in order (like YouTube on TV), then German umlauts. */
object KeyboardLayout {
    const val COLUMNS = 10

    private fun chars(s: String) = s.map { KbKey.Char(it) }

    val charRows: List<List<KbKey>> = listOf(
        chars("abcdefghij"),
        chars("klmnopqrst"),
        chars("uvwxyzäöüß"),
        chars("1234567890"),
        chars("-'&.,!?+/#"),
    )

    /** Bottom action row with column spans (sum = [COLUMNS]). */
    val actionRow: List<Pair<KbKey, Int>> = listOf(
        KbKey.Space to 3,
        KbKey.Backspace to 2,
        KbKey.Clear to 2,
        KbKey.SystemKeyboard to 1,
        KbKey.Search to 2,
    )

    val defaultKey: KbKey = charRows[0][0]
}
