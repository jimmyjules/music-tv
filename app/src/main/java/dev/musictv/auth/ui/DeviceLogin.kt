package dev.musictv.auth.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import dev.musictv.R
import dev.musictv.auth.QrCode
import dev.musictv.auth.oauth.DeviceCode
import dev.musictv.auth.oauth.OAuthSession
import dev.musictv.auth.oauth.PollResult
import dev.musictv.data.TvApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

sealed interface DeviceLoginState {
    data object Requesting : DeviceLoginState
    data class ShowCode(val code: DeviceCode, val expiresAtMs: Long) : DeviceLoginState
    data object Finishing : DeviceLoginState
    data class Success(val name: String?) : DeviceLoginState
    data class Error(@StringRes val message: Int) : DeviceLoginState
}

/**
 * Google device-code sign-in: shows a code, polls until the user confirmed it at google.com/device (renewing the code
 * when it expires), then fetches the account info and stores the login. [run] runs until done; cancel it to stop.
 */
class DeviceLoginController(private val session: OAuthSession, private val okHttp: OkHttpClient) {
    private val _state = MutableStateFlow<DeviceLoginState>(DeviceLoginState.Requesting)
    val state: StateFlow<DeviceLoginState> = _state.asStateFlow()

    suspend fun run() {
        val client = session.client
        _state.value = DeviceLoginState.Requesting
        try {
            while (true) {
                val code = client.requestCode()
                _state.value = DeviceLoginState.ShowCode(code, System.currentTimeMillis() + code.expiresInSeconds * 1000L)
                when (val r = client.poll(code)) {
                    PollResult.Expired -> continue // show a fresh code
                    PollResult.Denied -> {
                        _state.value = DeviceLoginState.Error(R.string.oauth_err_denied)
                        return
                    }
                    is PollResult.Authorized -> {
                        _state.value = DeviceLoginState.Finishing
                        val token = r.tokens.accessToken
                        val account = try {
                            TvApiClient(okHttp, accessToken = { token }).accountInfo()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (r.tokens.refreshToken == null) {
                            _state.value = DeviceLoginState.Error(R.string.oauth_err_failed)
                            return
                        }
                        session.storeLogin(r.tokens, account)
                        _state.value = DeviceLoginState.Success(account?.name)
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: dev.musictv.auth.oauth.OAuthException) {
            _state.value = DeviceLoginState.Error(R.string.oauth_err_failed)
        } catch (e: Exception) {
            _state.value = DeviceLoginState.Error(R.string.login_err_network)
        }
    }
}

/** "Go to google.com/device and enter XXXX-XXXX" screen with QR code and countdown. */
@Composable
internal fun DeviceLoginContent(
    state: DeviceLoginState,
    onRetry: () -> Unit,
    onOtherMethods: () -> Unit,
    onCancel: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(state is DeviceLoginState.Error) { runCatching { firstFocus.requestFocus() } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val code = (state as? DeviceLoginState.ShowCode)?.code
    val url = code?.verificationUrl ?: dev.musictv.auth.oauth.DeviceAuthClient.DEFAULT_VERIFICATION_URL
    val qr = remember(url) { runCatching { QrCode.bitmap(url).asImageBitmap() }.getOrNull() }

    Row(
        Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.oauth_subtitle), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.oauth_step_open), style = MaterialTheme.typography.titleMedium)
            Text(displayUrl(url), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.oauth_step_enter), style = MaterialTheme.typography.titleMedium)
            when (state) {
                is DeviceLoginState.ShowCode -> {
                    Text(state.code.userCode, fontSize = 56.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        letterSpacing = 6.sp)
                    val left = ((state.expiresAtMs - now) / 1000).coerceAtLeast(0)
                    Text(stringResource(R.string.oauth_code_valid, left / 60, left % 60), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.oauth_waiting), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeviceLoginState.Requesting -> Text(stringResource(R.string.oauth_requesting), style = MaterialTheme.typography.titleMedium)
                DeviceLoginState.Finishing -> Text(stringResource(R.string.login_checking), style = MaterialTheme.typography.titleMedium)
                is DeviceLoginState.Error -> Text(stringResource(state.message), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error)
                is DeviceLoginState.Success -> {}
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state is DeviceLoginState.Error) {
                    Button(onClick = onRetry, modifier = Modifier.focusRequester(firstFocus)) { Text(stringResource(R.string.login_retry)) }
                    OutlinedButton(onClick = onOtherMethods) { Text(stringResource(R.string.oauth_other_methods)) }
                } else {
                    Button(onClick = onOtherMethods, modifier = Modifier.focusRequester(firstFocus)) {
                        Text(stringResource(R.string.oauth_other_methods))
                    }
                }
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.login_cancel)) }
            }
        }
        if (qr != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(
                    bitmap = qr,
                    contentDescription = url,
                    filterQuality = FilterQuality.None,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                )
                Text(stringResource(R.string.oauth_scan), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private fun displayUrl(url: String): String = url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
