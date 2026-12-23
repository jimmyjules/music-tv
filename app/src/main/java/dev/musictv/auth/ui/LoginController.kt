package dev.musictv.auth.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.auth.AuthStore
import dev.musictv.auth.LanLoginServer
import dev.musictv.auth.LoginAccount
import dev.musictv.auth.LoginCheck
import dev.musictv.auth.LoginParser
import dev.musictv.auth.LoginValidator
import dev.musictv.auth.ParsedLogin
import dev.musictv.auth.QrCode
import dev.musictv.auth.toAuthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface PhoneServerState {
    data object Starting : PhoneServerState
    data class Ready(val url: String, val pin: String, val qr: ImageBitmap) : PhoneServerState
    data class Failed(@StringRes val message: Int) : PhoneServerState
    data object Stopped : PhoneServerState
}

sealed interface LoginStatus {
    data object Idle : LoginStatus
    data object Checking : LoginStatus
    data class Error(@StringRes val message: Int) : LoginStatus
    data class ChooseAccount(val check: LoginCheck.Valid) : LoginStatus
    data class Success(val name: String) : LoginStatus
}

/**
 * State holder of the login screen: runs the LAN sign-in server, validates submitted data and stores the result.
 * Bound to the screen's lifetime – call [dispose] when the screen leaves (stops the server).
 */
class LoginController(
    context: Context,
    private val scope: CoroutineScope,
    private val authStore: AuthStore = AppGraph.get(context).authStore,
    private val validator: LoginValidator = LoginValidator(AppGraph.get(context).httpClient),
) {
    private val appContext = context.applicationContext
    private val page: String by lazy {
        appContext.resources.openRawResource(R.raw.login_page).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private val _server = MutableStateFlow<PhoneServerState>(PhoneServerState.Stopped)
    val server: StateFlow<PhoneServerState> = _server.asStateFlow()

    private val _status = MutableStateFlow<LoginStatus>(LoginStatus.Idle)
    val status: StateFlow<LoginStatus> = _status.asStateFlow()

    private val checkMutex = Mutex()
    @Volatile private var lan: LanLoginServer? = null

    /** Bumped by [stopServer]; a start that finishes after a stop (or after the screen left) closes its server again. */
    private val serverGeneration = java.util.concurrent.atomic.AtomicInteger()
    private var startingGeneration = -1

    fun startServer() {
        val generation = serverGeneration.get()
        if (lan != null || startingGeneration == generation) return
        startingGeneration = generation
        _server.value = PhoneServerState.Starting
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val host = LanLoginServer.lanAddress() ?: return@withContext PhoneServerState.Failed(R.string.login_no_network)
                try {
                    val srv = LanLoginServer.start(host, page) { text -> onWebSubmit(text) }
                    srv.onLocked = {
                        _server.value = PhoneServerState.Failed(R.string.login_err_locked)
                        stopServerSoon()
                    }
                    val stale = synchronized(serverGeneration) {
                        (serverGeneration.get() != generation || lan != null).also { if (!it) lan = srv }
                    }
                    if (stale) {
                        // Stopped (or the screen was left) while we were starting: don't leave the port open.
                        runCatching { srv.stop() }
                        return@withContext null
                    }
                    val url = "http://$host:${srv.listeningPort}/"
                    PhoneServerState.Ready(url, srv.pin, QrCode.bitmap(url).asImageBitmap())
                } catch (e: Exception) {
                    PhoneServerState.Failed(R.string.login_server_failed)
                }
            }
            if (result != null && serverGeneration.get() == generation) _server.value = result
        }
    }

    fun stopServer() {
        synchronized(serverGeneration) {
            serverGeneration.incrementAndGet()
            lan?.let { runCatching { it.stop() } }
            lan = null
        }
        if (_server.value !is PhoneServerState.Failed) _server.value = PhoneServerState.Stopped
    }

    fun restartServer() {
        stopServer()
        if (_status.value is LoginStatus.Error) _status.value = LoginStatus.Idle
        _server.value = PhoneServerState.Stopped
        startServer()
    }

    /** Runs on a NanoHTTPD worker thread; returns the JSON code for the web page. */
    private fun onWebSubmit(text: String): String {
        if (_status.value is LoginStatus.Success) return "ok"
        val parsed = LoginParser.parse(text) ?: run {
            _status.value = LoginStatus.Error(R.string.login_err_no_cookie)
            return "no_cookie"
        }
        return runBlocking { withTimeoutOrNull(45_000) { submit(parsed) } } ?: run {
            _status.value = LoginStatus.Error(R.string.login_err_network)
            "network"
        }
    }

    /** Validates [parsed] and stores it (or asks for a channel). Returns a web-page result code. */
    suspend fun submit(parsed: ParsedLogin): String = checkMutex.withLock {
        _status.value = LoginStatus.Checking
        when (val check = validator.check(parsed)) {
            is LoginCheck.Invalid -> {
                val (res, code) = when (check.reason) {
                    LoginCheck.Reason.NO_AUTH_COOKIE -> R.string.login_err_no_cookie to "no_cookie"
                    LoginCheck.Reason.REJECTED -> R.string.login_err_rejected to "rejected"
                    LoginCheck.Reason.NETWORK -> R.string.login_err_network to "network"
                }
                _status.value = LoginStatus.Error(res)
                code
            }
            is LoginCheck.Valid -> {
                if (check.needsAccountChoice) {
                    _status.value = LoginStatus.ChooseAccount(check)
                    "choose_on_tv"
                } else {
                    finish(check, null)
                    "ok"
                }
            }
        }
    }

    fun choose(check: LoginCheck.Valid, account: LoginAccount) = finish(check, account)

    fun reportError(@StringRes message: Int) {
        _status.value = LoginStatus.Error(message)
    }

    private fun finish(check: LoginCheck.Valid, account: LoginAccount?) {
        val state = check.toAuthState(account)
        authStore.update { state }
        _status.value = LoginStatus.Success(state.accountName ?: check.name)
        stopServerSoon()
    }

    /** Lets an in-flight HTTP response reach the phone before the server socket closes. */
    private fun stopServerSoon() {
        scope.launch {
            delay(1_500)
            stopServer()
        }
    }

    fun dispose() {
        stopServer()
    }
}
