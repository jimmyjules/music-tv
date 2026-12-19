package dev.musictv.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import dev.musictv.R

/** Text for the current updater state, or null when there is nothing to say. */
@Composable
private fun statusText(state: UpdateState): String? = when (state) {
    UpdateState.Idle -> null
    UpdateState.Checking -> stringResource(R.string.update_checking)
    UpdateState.UpToDate -> stringResource(R.string.update_up_to_date)
    is UpdateState.Available -> stringResource(R.string.update_available, state.info.version)
    is UpdateState.Downloading -> state.progress
        ?.let { stringResource(R.string.update_downloading_percent, (it * 100).toInt()) }
        ?: stringResource(R.string.update_downloading)
    is UpdateState.ReadyToInstall -> stringResource(R.string.update_ready, state.info.version)
    is UpdateState.Failed -> when (state.reason) {
        UpdateState.Reason.NOT_FOUND -> stringResource(R.string.update_error_not_found)
        UpdateState.Reason.NO_APK -> stringResource(R.string.update_error_no_apk)
        UpdateState.Reason.INSTALL -> stringResource(R.string.update_error_install)
        UpdateState.Reason.NETWORK -> stringResource(R.string.update_error_network)
    }
}

@Composable
private fun ProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(track),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress?.coerceIn(0f, 1f) ?: 1f)
                .height(6.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = if (progress == null) 0.5f else 1f)),
        )
    }
}

/** Re-reads "install unknown apps" whenever the screen is resumed (the user may come back from Settings). */
@Composable
private fun rememberCanInstall(checker: UpdateChecker): Boolean {
    var allowed by remember { mutableStateOf(checker.canInstall()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { allowed = checker.canInstall() }
    }
    return allowed
}

/**
 * Shared action buttons: check / download / install / permission.
 * [firstFocus] is attached to the primary button (used by the dialog to grab D-pad focus).
 */
@Composable
private fun UpdateActions(
    checker: UpdateChecker,
    state: UpdateState,
    firstFocus: FocusRequester? = null,
    secondary: (@Composable () -> Unit)? = null,
) {
    val canInstall = rememberCanInstall(checker)
    val primaryModifier = if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            is UpdateState.Available -> Button(onClick = { checker.download(state.info) }, modifier = primaryModifier) {
                Text(stringResource(R.string.update_action_install))
            }
            is UpdateState.ReadyToInstall ->
                if (canInstall) {
                    Button(onClick = { checker.install(state.apk) }, modifier = primaryModifier) {
                        Text(stringResource(R.string.update_action_install))
                    }
                } else {
                    Button(onClick = { checker.openUnknownSourcesSettings() }, modifier = primaryModifier) {
                        Text(stringResource(R.string.update_action_open_settings))
                    }
                }
            is UpdateState.Downloading, UpdateState.Checking -> Button(onClick = {}, enabled = false, modifier = primaryModifier) {
                Text(stringResource(R.string.update_action_check))
            }
            else -> Button(onClick = { checker.check() }, modifier = primaryModifier) {
                Text(stringResource(R.string.update_action_check))
            }
        }
        secondary?.invoke()
    }
    if (state is UpdateState.ReadyToInstall && !canInstall) {
        Text(
            stringResource(R.string.update_permission_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * Settings entry: shows the installed version, a "Check for updates" button, download progress
 * and the install button. Place it inside the settings screen; it is D-pad focusable.
 */
@Composable
fun UpdateSettingsItem(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val checker = remember { UpdateChecker.get(context) }
    val state by checker.state.collectAsState()

    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.update_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.update_current_version, checker.currentVersion),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        statusText(state)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (state is UpdateState.Downloading) ProgressBar((state as UpdateState.Downloading).progress, Modifier.widthIn(max = 480.dp))
        UpdateActions(checker, state)
    }
}

/**
 * Call once near the root of the UI (e.g. in MainActivity's content). At most once per day it
 * checks GitHub in the background and, if a newer version exists, shows
 * "Update available: x.y.z – Install / Later". Install downloads with progress and opens the
 * system installer; Later hides it until the next daily check.
 */
@Composable
fun UpdateOnStartupDialog() {
    val context = LocalContext.current
    val checker = remember { UpdateChecker.get(context) }
    val state by checker.state.collectAsState()
    // Only show a dialog for states that came from this startup flow, not from the settings screen.
    var active by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (checker.isAutoCheckDue() && checker.state.value == UpdateState.Idle) {
            active = true
            checker.check(auto = true)
        }
    }

    val current = state
    val info = when (current) {
        is UpdateState.Available -> current.info.takeUnless { checker.wasDismissed(it) }
        is UpdateState.Downloading -> current.info
        is UpdateState.ReadyToInstall -> current.info
        else -> null
    }
    if (!active || (info == null && current !is UpdateState.Failed) || current is UpdateState.Failed && current.reason != UpdateState.Reason.INSTALL) {
        return
    }

    val dismiss = {
        active = false
        if (current is UpdateState.Available) checker.dismiss(current.info)
    }
    val focus = remember { FocusRequester() }

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.widthIn(min = 420.dp, max = 640.dp),
        ) {
            Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    info?.let { stringResource(R.string.update_available, it.version) } ?: stringResource(R.string.update_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    stringResource(R.string.update_current_version, checker.currentVersion),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!info?.notes.isNullOrBlank()) {
                    Text(
                        info!!.notes,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 8,
                        modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                    )
                }
                if (current is UpdateState.Downloading) {
                    statusText(current)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    ProgressBar(current.progress)
                }
                if (current is UpdateState.Failed) {
                    statusText(current)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                UpdateActions(checker, current, firstFocus = focus) {
                    OutlinedButton(onClick = dismiss) { Text(stringResource(R.string.update_action_later)) }
                }
                // Give the primary button D-pad focus whenever the state (and thus the button) changes.
                LaunchedEffect(current::class) { runCatching { focus.requestFocus() } }
            }
        }
    }
}
