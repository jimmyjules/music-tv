package dev.musictv.auth

import fi.iki.elonen.NanoHTTPD
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tiny LAN web server that lets the user paste login data from a phone/PC.
 * Started only while the login screen is visible; protected by a short random PIN shown on the TV.
 *
 * Endpoints: `GET /` → static page, `POST /login` (form-urlencoded: pin, data) → JSON `{"code": "..."}`.
 * Codes: ok, choose_on_tv, bad_pin, locked, no_cookie, rejected, network, busy, too_large, bad_request.
 * The response never echoes user input.
 */
class LanLoginServer private constructor(
    host: String,
    port: Int,
    private val page: String,
    private val onSubmit: (String) -> String,
) : NanoHTTPD(host, port) {

    @Volatile var pin: String = newPin()
        private set
    private val failedPins = AtomicInteger(0)
    private val busy = AtomicBoolean(false)

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        return when {
            session.method == Method.GET && (uri == "/" || uri == "/index.html") ->
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page).noCache()
            session.method == Method.POST && uri == "/login" -> handleLogin(session)
            session.method == Method.GET && uri == "/favicon.ico" -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        }
    }

    private fun handleLogin(session: IHTTPSession): Response {
        val length = session.headers["content-length"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            ?: return json(Response.Status.LENGTH_REQUIRED, "bad_request").apply { closeConnection(true) }
        // The body is left unread: close the connection so its bytes are not parsed as a next request.
        if (length > MAX_BODY_BYTES) return json(Response.Status.PAYLOAD_TOO_LARGE, "too_large").apply { closeConnection(true) }
        val bytes = ByteArray(length.toInt())
        var read = 0
        try {
            val input = session.inputStream
            while (read < bytes.size) {
                val n = input.read(bytes, read, bytes.size - read)
                if (n < 0) break
                read += n
            }
        } catch (_: IOException) {
            return json(Response.Status.BAD_REQUEST, "bad_request").apply { closeConnection(true) }
        }
        val form = parseForm(String(bytes, 0, read, Charsets.UTF_8))
        if (failedPins.get() >= MAX_PIN_FAILURES) return json(Response.Status.FORBIDDEN, "locked")
        if (form["pin"]?.trim() != pin) {
            if (failedPins.incrementAndGet() >= MAX_PIN_FAILURES) onLocked?.invoke()
            return json(Response.Status.FORBIDDEN, "bad_pin")
        }
        val data = form["data"].orEmpty()
        if (data.isBlank()) return json(Response.Status.BAD_REQUEST, "no_cookie")
        if (!busy.compareAndSet(false, true)) return json(Response.Status.CONFLICT, "busy")
        return try {
            val code = onSubmit(data)
            json(if (code == "ok" || code == "choose_on_tv") Response.Status.OK else Response.Status.BAD_REQUEST, code)
        } finally {
            busy.set(false)
        }
    }

    /** Called (from a server thread) once too many wrong PINs were sent; the server then refuses all logins. */
    @Volatile var onLocked: (() -> Unit)? = null

    private fun json(status: Response.Status, code: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", "{\"code\":\"$code\"}").noCache()

    private fun Response.noCache(): Response = apply {
        addHeader("Cache-Control", "no-store")
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("Referrer-Policy", "no-referrer")
    }

    companion object {
        const val MAX_BODY_BYTES = 1024L * 1024
        const val MAX_PIN_FAILURES = 10
        private const val FIRST_PORT = 8765
        private val random = SecureRandom()

        private fun newPin(): String = (random.nextInt(9000) + 1000).toString()

        internal fun parseForm(body: String): Map<String, String> =
            body.split('&').mapNotNull { kv ->
                val idx = kv.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                runCatching {
                    URLDecoder.decode(kv.substring(0, idx), "UTF-8") to URLDecoder.decode(kv.substring(idx + 1), "UTF-8")
                }.getOrNull()
            }.toMap()

        /** First site-local IPv4 address (Wi-Fi or Ethernet), or null when offline. */
        fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()

        /** Binds to [host] on the first free port starting at 8765. [onSubmit] runs on a server thread and may block. */
        fun start(host: String, page: String, onSubmit: (String) -> String): LanLoginServer {
            var last: IOException? = null
            for (port in FIRST_PORT until FIRST_PORT + 20) {
                val server = LanLoginServer(host, port, page, onSubmit)
                try {
                    server.start(SOCKET_READ_TIMEOUT, true)
                    return server
                } catch (e: IOException) {
                    last = e
                }
            }
            throw last ?: IOException("No free port")
        }
    }
}
