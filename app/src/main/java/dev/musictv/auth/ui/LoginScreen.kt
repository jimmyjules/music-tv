package dev.musictv.auth.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.auth.LoginAccount
import dev.musictv.auth.LoginCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class LoginMethod { DEVICE, PHONE, TV_WARNING, TV_WEBVIEW }

/**
 * Sign-in screen. Default: Google device code (the TV shows a code, the user enters it at google.com/device);
 * "Other sign-in methods": cookies via a LAN page for phone/PC (URL + QR + PIN) or Google sign-in in a WebView on
 * the TV. Without an OAuth client in this build the phone/PC method is the default.
 * Calls [onDone] after a successful login or when the user cancels / goes back.
 */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = remember { AppGraph.get(context) }
    val controller = remember { LoginController(context, scope) }
    val server by controller.server.collectAsStateWithLifecycle()
    val status by controller.status.collectAsStateWithLifecycle()
    val deviceAvailable = remember { graph.oauth.client.isConfigured }
    var method by remember { mutableStateOf(if (deviceAvailable) LoginMethod.DEVICE else LoginMethod.PHONE) }
    var webLoading by remember { mutableStateOf(false) }
    val device = remember { DeviceLoginController(graph.oauth, graph.okHttp) }
    val deviceState by device.state.collectAsStateWithLifecycle()
    var deviceRun by remember { mutableIntStateOf(0) }

    // The device-code flow only polls while its screen is shown; leaving it cancels the polling.
    if (method == LoginMethod.DEVICE) {
        LaunchedEffect(deviceRun) { device.run() }
    }
    LaunchedEffect(deviceState) {
        if (deviceState is DeviceLoginState.Success) {
            delay(1_800)
            onDone()
        }
    }

    // The LAN server only runs while the phone method is on screen.
    DisposableEffect(method) {
        if (method == LoginMethod.PHONE && status !is LoginStatus.Success) controller.startServer()
        onDispose { controller.stopServer() }
    }
    DisposableEffect(Unit) { onDispose { controller.dispose() } }

    LaunchedEffect(status) {
        if (status is LoginStatus.Success) {
            delay(1_800)
            onDone()
        }
    }

    val current = status
    val dev = deviceState
    when {
        method == LoginMethod.DEVICE && dev is DeviceLoginState.Success ->
            CenterMessage(stringResource(R.string.login_success, dev.name ?: stringResource(R.string.oauth_generic_account)))
        method == LoginMethod.DEVICE -> {
            BackHandler { onDone() }
            DeviceLoginContent(
                state = dev,
                onRetry = { deviceRun++ },
                onOtherMethods = { method = LoginMethod.PHONE },
                onCancel = onDone,
            )
        }
        current is LoginStatus.ChooseAccount -> {
            BackHandler { onDone() }
            AccountChooser(current.check) { account -> controller.choose(current.check, account) }
        }
        current is LoginStatus.Success || current is LoginStatus.Checking && method == LoginMethod.TV_WEBVIEW ->
            CenterMessage(
                if (current is LoginStatus.Success) stringResource(R.string.login_success, current.name)
                else stringResource(R.string.login_checking),
            )
        method == LoginMethod.TV_WARNING -> {
            BackHandler { method = LoginMethod.PHONE }
            TvWarning(onContinue = { method = LoginMethod.TV_WEBVIEW }, onBack = { method = LoginMethod.PHONE })
        }
        method == LoginMethod.TV_WEBVIEW -> Box(Modifier.fillMaxSize()) {
            TvWebLogin(
                onExtracted = { parsed ->
                    scope.launch {
                        val code = controller.submit(parsed)
                        // Show validation errors on the main screen (the WebView session is already cleared).
                        if (code != "ok" && code != "choose_on_tv") method = LoginMethod.PHONE
                    }
                },
                onFailed = { msg ->
                    when (msg) {
                        null -> controller.reportError(R.string.login_err_extract)
                        WEBVIEW_UNAVAILABLE -> controller.reportError(R.string.login_tv_unavailable)
                        else -> controller.reportError(R.string.login_tv_page_error)
                    }
                    if (msg != null) method = LoginMethod.PHONE
                },
                onLoading = { webLoading = it },
                onExit = { method = LoginMethod.PHONE },
            )
            if (webLoading) {
                Text(
                    stringResource(R.string.login_tv_loading),
                    Modifier.align(Alignment.TopEnd).padding(16.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = Color.White,
                )
            }
        }
        else -> {
            BackHandler { if (deviceAvailable) method = LoginMethod.DEVICE else onDone() }
            PhoneLogin(
                server = server,
                status = current,
                onRetry = { controller.restartServer() },
                onUseTv = { method = LoginMethod.TV_WARNING },
                onUseCode = if (deviceAvailable) ({ method = LoginMethod.DEVICE }) else null,
                onCancel = onDone,
            )
        }
    }
}

@Composable
private fun PhoneLogin(
    server: PhoneServerState,
    status: LoginStatus,
    onRetry: () -> Unit,
    onUseTv: () -> Unit,
    onUseCode: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.login_phone_title), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            when (server) {
                is PhoneServerState.Ready -> {
                    Text(stringResource(R.string.login_phone_open), style = MaterialTheme.typography.titleMedium)
                    Text(server.url, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.login_pin_label), style = MaterialTheme.typography.titleLarge)
                        Text(server.pin, fontSize = 44.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                            letterSpacing = 8.sp)
                    }
                    Text(stringResource(R.string.login_phone_hint), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is PhoneServerState.Failed -> Text(stringResource(server.message), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error)
                else -> Text(stringResource(R.string.login_tv_loading), style = MaterialTheme.typography.titleMedium)
            }
            if (onUseCode == null) {
                Text(stringResource(R.string.oauth_not_available), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            StatusLine(status, waiting = server is PhoneServerState.Ready)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (server is PhoneServerState.Failed) {
                    Button(onClick = onRetry, modifier = Modifier.focusRequester(firstFocus)) {
                        Text(stringResource(R.string.login_retry))
                    }
                    OutlinedButton(onClick = onUseTv) { Text(stringResource(R.string.login_use_tv)) }
                } else {
                    Button(onClick = onUseTv, modifier = Modifier.focusRequester(firstFocus)) {
                        Text(stringResource(R.string.login_use_tv))
                    }
                }
                if (onUseCode != null) {
                    OutlinedButton(onClick = onUseCode) { Text(stringResource(R.string.oauth_use_code)) }
                }
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.login_cancel)) }
            }
        }
        if (server is PhoneServerState.Ready) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(
                    bitmap = server.qr,
                    contentDescription = server.url,
                    filterQuality = FilterQuality.None,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(300.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                )
                Text(stringResource(R.string.login_phone_scan), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun StatusLine(status: LoginStatus, waiting: Boolean) {
    when (status) {
        is LoginStatus.Checking -> Text(stringResource(R.string.login_checking), style = MaterialTheme.typography.titleMedium)
        is LoginStatus.Error -> Text(stringResource(status.message), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error)
        else -> if (waiting) {
            Text(stringResource(R.string.login_waiting), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TvWarning(onContinue: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 760.dp).padding(32.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.login_tv_warning_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.login_tv_warning), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = onContinue, modifier = Modifier.focusRequester(focus)) {
                    Text(stringResource(R.string.login_tv_continue))
                }
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.login_use_phone)) }
            }
        }
    }
}

@Composable
private fun AccountChooser(check: LoginCheck.Valid, onChoose: (LoginAccount) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.login_choose_account), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.login_choose_account_hint), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxWidth().widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(check.accounts, key = { it.dataSyncId ?: it.name }) { account ->
                val first = account == check.accounts.first()
                ListItem(
                    selected = account.isSelected,
                    onClick = { onChoose(account) },
                    modifier = if (first) Modifier.focusRequester(focus) else Modifier,
                    headlineContent = { Text(account.name) },
                    supportingContent = account.handle?.let { { Text(it) } },
                    leadingContent = { AccountAvatar(account.photo, 40) },
                )
            }
        }
    }
}

@Composable
internal fun AccountAvatar(url: String?, sizeDp: Int) {
    val m = Modifier.size(sizeDp.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
    if (url != null) {
        AsyncImage(model = url, contentDescription = stringResource(R.string.account_photo), modifier = m, contentScale = ContentScale.Crop)
    } else {
        Box(m)
    }
}

@Composable
private fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.headlineMedium)
    }
}

/** Shows the signed-in account (photo, name, email) with "Sign out", or a "Sign in" button calling [onLogin]. */
@Composable
fun AccountScreen(onLogin: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { AppGraph.get(context) }
    val authStore = graph.authStore
    val auth by authStore.state.collectAsStateWithLifecycle()
    val sessionExpired by graph.oauth.sessionExpired.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(auth.isLoggedIn) { runCatching { focus.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.account_title), style = MaterialTheme.typography.headlineLarge)
        if (auth.isLoggedIn) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                AccountAvatar(auth.accountPhoto, 96)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        auth.accountName ?: if (auth.isOAuthLogin) stringResource(R.string.oauth_generic_account) else "YouTube Music",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    auth.accountEmail?.let {
                        Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    auth.accountHandle?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        stringResource(if (auth.isOAuthLogin) R.string.oauth_login_type_oauth else R.string.oauth_login_type_cookie),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(
                    onClick = {
                        if (auth.isOAuthLogin) graph.oauth.signOut() else authStore.logout()
                        clearWebViewCookies()
                    },
                    modifier = Modifier.focusRequester(focus),
                ) { Text(stringResource(R.string.account_sign_out)) }
                OutlinedButton(onClick = onLogin) { Text(stringResource(R.string.account_switch)) }
            }
        } else {
            Text(stringResource(R.string.account_signed_out), style = MaterialTheme.typography.titleLarge)
            if (sessionExpired) {
                Text(stringResource(R.string.oauth_session_expired), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.account_signed_out_hint), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = {
                    graph.oauth.clearExpiredHint()
                    onLogin()
                },
                modifier = Modifier.focusRequester(focus),
            ) { Text(stringResource(R.string.account_sign_in)) }
        }
    }
}
