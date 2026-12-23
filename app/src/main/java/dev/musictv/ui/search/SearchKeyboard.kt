package dev.musictv.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.musictv.R
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private val KeyShape = RoundedCornerShape(6.dp)
private val KeyHeight = 40.dp
private val KeyGap = 6.dp

/**
 * On-screen keyboard (a–z, umlauts, digits, a few symbols, action row) for D-pad use, so the
 * system IME is not needed. Keys are cheap, skippable composables: they never read the query.
 * Focus is restored to the last used key whenever focus re-enters the keyboard.
 */
@Composable
fun SearchKeyboard(
    onKey: (KbKey) -> Unit,
    defaultKeyRequester: FocusRequester,
    imeKeyRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.focusRestorer(defaultKeyRequester).focusGroup(),
        verticalArrangement = Arrangement.spacedBy(KeyGap),
    ) {
        KeyboardLayout.charRows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                row.forEach { k ->
                    val m = Modifier.weight(1f)
                    KeyButton(k, onKey, if (k == KeyboardLayout.defaultKey) m.focusRequester(defaultKeyRequester) else m)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
            KeyboardLayout.actionRow.forEach { (k, span) ->
                val m = Modifier.weight(span.toFloat())
                KeyButton(k, onKey, if (k == KbKey.SystemKeyboard) m.focusRequester(imeKeyRequester) else m)
            }
        }
    }
}

@Composable
private fun KeyButton(key: KbKey, onKey: (KbKey) -> Unit, modifier: Modifier = Modifier) {
    val isSearch = key == KbKey.Search
    Surface(
        onClick = { onKey(key) },
        // Holding OK on delete clears the whole query.
        onLongClick = if (key == KbKey.Backspace) ({ onKey(KbKey.Clear) }) else null,
        modifier = modifier.height(KeyHeight),
        shape = ClickableSurfaceDefaults.shape(KeyShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.12f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MusicColors.Focus), shape = KeyShape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSearch) MusicColors.AccentDark else MusicColors.Surface,
            contentColor = MusicColors.OnSurface,
            focusedContainerColor = if (isSearch) MusicColors.Accent else Color.White,
            focusedContentColor = if (isSearch) Color.White else Color.Black,
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when (key) {
                is KbKey.Char -> Text(key.c.toString(), style = MaterialTheme.typography.titleMedium)
                KbKey.Space -> Icon(Icons.Filled.SpaceBar, stringResource(R.string.search_key_space), Modifier.size(22.dp))
                KbKey.Backspace -> Icon(Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.search_key_backspace), Modifier.size(20.dp))
                KbKey.Clear -> Text(stringResource(R.string.search_key_clear), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                KbKey.SystemKeyboard -> Icon(Icons.Filled.Keyboard, stringResource(R.string.search_key_ime), Modifier.size(20.dp))
                KbKey.Search -> Icon(Icons.Filled.Search, stringResource(R.string.search_key_search), Modifier.size(22.dp))
            }
        }
    }
}

/**
 * The query line above the keyboard: big text with a blinking cursor. While [imeEditing] it turns into a
 * real text field that opens the system keyboard (for people who prefer it, or for voice input).
 * Only this composable (and the result pane) read the query, so typing does not recompose the keys.
 */
@Composable
fun QueryDisplay(
    text: StateFlow<String>,
    imeEditing: Boolean,
    onImeText: (String) -> Unit,
    onImeSearch: () -> Unit,
    /** refocus = true: put focus back on the keyboard; false: the D-pad already moved it. */
    onImeDone: (refocus: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val value by text.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(MusicColors.Surface, shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, tint = MusicColors.OnSurfaceDim, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        val style = MaterialTheme.typography.headlineSmall
        if (imeEditing) {
            val field = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            var hadFocus by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (field.safeRequest()) keyboard?.show()
            }
            BasicTextField(
                value = value,
                onValueChange = onImeText,
                singleLine = true,
                textStyle = style.copy(color = Color.White),
                cursorBrush = SolidColor(MusicColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    onImeSearch()
                }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(field)
                    .onFocusChanged {
                        // D-pad moved away (or the field left): back to the on-screen keyboard mode.
                        if (it.isFocused) hadFocus = true else if (hadFocus) onImeDone(false)
                    }
                    .onPreviewKeyEvent { e ->
                        // Back after the IME is hidden: leave the field instead of leaving the screen.
                        if (e.key == Key.Back) {
                            if (e.type == KeyEventType.KeyUp) onImeDone(true)
                            true
                        } else false
                    },
            )
        } else {
            if (value.isEmpty()) {
                Cursor(Modifier)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.search_placeholder), style = style, color = MusicColors.OnSurfaceDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                // Long queries show their end, where the user is typing.
                Text(value, style = style, color = Color.White, maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false))
                Cursor(Modifier)
            }
        }
    }
}

/** Blinking cursor; the blink only touches the draw layer, it never recomposes. */
@Composable
private fun Cursor(modifier: Modifier) {
    val visible = remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(530)
            visible.value = !visible.value
        }
    }
    Box(
        modifier
            .padding(start = 2.dp)
            .width(2.dp)
            .height(30.dp)
            .graphicsLayer { alpha = if (visible.value) 1f else 0f }
            .background(MusicColors.Accent),
    )
}
