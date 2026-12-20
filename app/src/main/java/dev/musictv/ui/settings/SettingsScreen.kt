package dev.musictv.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Switch
import androidx.tv.material3.SwitchDefaults
import androidx.tv.material3.Text
import dev.musictv.AppGraph
import dev.musictv.BuildConfig
import dev.musictv.R
import dev.musictv.data.AudioQualitySetting
import dev.musictv.data.HomeKeyBehavior
import dev.musictv.data.Settings
import dev.musictv.ui.common.InitialFocus
import dev.musictv.ui.common.SectionTitle
import dev.musictv.ui.common.rememberScreenFocus
import dev.musictv.ui.common.restorableFocus
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.launch
import java.util.Locale

private val languages = listOf("de", "en", "fr", "es", "it", "nl", "pl", "pt", "tr", "sv", "da", "cs", "ru", "ja", "ko")
private val countries = listOf("DE", "AT", "CH", "US", "GB", "FR", "ES", "IT", "NL", "PL", "TR", "SE", "BR", "JP", "KR")

private data class Choice(val value: String?, val label: String)

@Composable
fun SettingsScreen() {
    val graph = AppGraph.get(LocalContext.current)
    val store = graph.settings
    val s by store.settings.collectAsStateWithLifecycle(initialValue = Settings())
    val scope = rememberCoroutineScope()
    val sf = rememberScreenFocus()
    var dialog by remember { mutableStateOf<String?>(null) }
    val systemLabel = stringResource(R.string.system_default)

    val languageChoices = remember(systemLabel) {
        listOf(Choice(null, systemLabel)) + languages.map { Choice(it, Locale.forLanguageTag(it).let { l -> l.getDisplayLanguage(l).replaceFirstChar(Char::titlecase) }) }
    }
    val countryChoices = remember(systemLabel) {
        listOf(Choice(null, systemLabel)) + countries.map { Choice(it, Locale.Builder().setRegion(it).build().displayCountry) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(horizontal = Dims.ScreenPaddingH, vertical = Dims.ScreenPaddingV),
    ) {
        item {
            Text(stringResource(R.string.nav_settings), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(bottom = 16.dp))
        }
        item { SectionTitle(stringResource(R.string.settings_playback), horizontalPadding = 0.dp) }
        item {
            SettingRow(
                title = stringResource(R.string.audio_quality),
                value = stringResource(qualityLabel(s.audioQuality)),
                onClick = {
                    val next = AudioQualitySetting.entries[(s.audioQuality.ordinal + 1) % AudioQualitySetting.entries.size]
                    scope.launch { store.setAudioQuality(next) }
                },
                modifier = Modifier.restorableFocus(sf, "quality", isDefault = true),
            )
        }
        item {
            SettingRow(
                title = stringResource(R.string.autoplay_radio),
                value = stringResource(R.string.autoplay_radio_desc),
                onClick = { scope.launch { store.setAutoplayRadio(!s.autoplayRadio) } },
                trailing = {
                    Switch(
                        checked = s.autoplayRadio,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(checkedTrackColor = MusicColors.Accent),
                    )
                },
                modifier = Modifier.restorableFocus(sf, "autoplay"),
            )
        }
        item {
            SettingRow(
                title = stringResource(R.string.home_key_behavior),
                value = stringResource(homeKeyLabel(s.homeKeyBehavior)),
                onClick = {
                    val next = HomeKeyBehavior.entries[(s.homeKeyBehavior.ordinal + 1) % HomeKeyBehavior.entries.size]
                    scope.launch { store.setHomeKeyBehavior(next) }
                },
                modifier = Modifier.restorableFocus(sf, "homekey"),
            )
        }
        item { SectionTitle(stringResource(R.string.settings_content), Modifier.padding(top = 16.dp), horizontalPadding = 0.dp) }
        item {
            SettingRow(
                title = stringResource(R.string.content_language),
                value = languageChoices.firstOrNull { it.value == s.contentLanguage }?.label ?: s.contentLanguage ?: systemLabel,
                onClick = { dialog = "hl" },
                modifier = Modifier.restorableFocus(sf, "hl"),
            )
        }
        item {
            SettingRow(
                title = stringResource(R.string.content_country),
                value = countryChoices.firstOrNull { it.value == s.contentCountry }?.label ?: s.contentCountry ?: systemLabel,
                onClick = { dialog = "gl" },
                modifier = Modifier.restorableFocus(sf, "gl"),
            )
        }
        item { dev.musictv.update.UpdateSettingsItem() }
        item { SectionTitle(stringResource(R.string.settings_about), Modifier.padding(top = 16.dp), horizontalPadding = 0.dp) }
        item {
            SettingRow(
                title = stringResource(R.string.app_name),
                value = stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                onClick = {},
                modifier = Modifier.restorableFocus(sf, "about"),
            )
        }
        item {
            Text(
                stringResource(R.string.about_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MusicColors.OnSurfaceDim,
                modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            )
        }
    }
    InitialFocus(sf, ready = true)

    when (dialog) {
        "hl" -> ChoiceDialog(stringResource(R.string.content_language), languageChoices, s.contentLanguage, onPick = { v -> scope.launch { store.setContentLanguage(v) } }, onDismiss = { dialog = null })
        "gl" -> ChoiceDialog(stringResource(R.string.content_country), countryChoices, s.contentCountry, onPick = { v -> scope.launch { store.setContentCountry(v) } }, onDismiss = { dialog = null })
    }
}

private fun homeKeyLabel(b: HomeKeyBehavior) = when (b) {
    HomeKeyBehavior.CONTINUE -> R.string.home_key_continue
    HomeKeyBehavior.PAUSE -> R.string.home_key_pause
    HomeKeyBehavior.STOP -> R.string.home_key_stop
}

private fun qualityLabel(q: AudioQualitySetting) = when (q) {
    AudioQualitySetting.HIGH -> R.string.quality_high
    AudioQualitySetting.MEDIUM -> R.string.quality_medium
    AudioQualitySetting.LOW -> R.string.quality_low
}

@Composable
private fun SettingRow(
    title: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.widthIn(max = 820.dp).fillMaxWidth().padding(vertical = 4.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(Dims.FocusBorder, MusicColors.Focus), shape = shape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MusicColors.Surface,
            focusedContainerColor = MusicColors.SurfaceVariant,
            contentColor = MusicColors.OnSurface,
            focusedContentColor = Color.White,
        ),
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!value.isNullOrBlank()) Text(value, style = MaterialTheme.typography.bodyMedium, color = MusicColors.OnSurfaceDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) {
                Spacer(Modifier.width(16.dp))
                trailing()
            }
        }
    }
}

@Composable
private fun ChoiceDialog(title: String, choices: List<Choice>, current: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val fr = remember { FocusRequester() }
    val selectedIdx = choices.indexOfFirst { it.value == current }.coerceAtLeast(0)
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(12.dp), colors = SurfaceDefaults.colors(containerColor = MusicColors.Surface, contentColor = MusicColors.OnSurface)) {
            Column(Modifier.width(420.dp).padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(choices) { i, c ->
                        val shape = RoundedCornerShape(8.dp)
                        Surface(
                            onClick = { onPick(c.value); onDismiss() },
                            modifier = Modifier.fillMaxWidth().then(if (i == selectedIdx) Modifier.focusRequester(fr) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(shape),
                            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MusicColors.Focus), shape = shape)),
                            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = MusicColors.SurfaceVariant, focusedContentColor = Color.White),
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(c.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (c.value == current) Icon(Icons.Filled.Check, null, tint = MusicColors.Accent)
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { fr.safeRequest() }
}
