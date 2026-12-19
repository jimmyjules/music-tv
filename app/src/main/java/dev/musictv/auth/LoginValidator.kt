package dev.musictv.auth

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.AccountsListResponse
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.pluginOrNull
import io.ktor.serialization.kotlinx.json.json
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A channel / brand account the Google login can act as. */
data class LoginAccount(
    val name: String,
    val handle: String?,
    val photo: String?,
    val isSelected: Boolean,
    /** Raw datasync token from accounts_list (`<page>||<user>` or `<user>||`). */
    val dataSyncToken: String?,
    val pageId: String?,
) {
    /** Identity used as InnerTube dataSyncId. */
    val dataSyncId: String?
        get() = dataSyncToken?.let(LoginParser::sanitizeDataSyncId)?.ifBlank { null } ?: pageId?.ifBlank { null }

    /** X-Goog-PageId for brand accounts, null for the personal channel. */
    val delegatedPageId: String?
        get() = if (dataSyncToken?.contains("||") == true) LoginParser.pageIdFromDataSyncId(dataSyncToken) else pageId?.ifBlank { null }
}

sealed interface LoginCheck {
    data class Valid(
        val parsed: ParsedLogin,
        val visitorData: String?,
        val name: String,
        val email: String?,
        val handle: String?,
        val photo: String?,
        /** All channels of this Google account (may be empty if the list could not be loaded). */
        val accounts: List<LoginAccount>,
    ) : LoginCheck {
        val needsAccountChoice: Boolean get() = accounts.size > 1 && parsed.dataSyncId == null
    }

    enum class Reason { NO_AUTH_COOKIE, REJECTED, NETWORK }

    data class Invalid(val reason: Reason) : LoginCheck
}

/**
 * Checks login data against YouTube Music on an isolated InnerTube session (the app session is untouched).
 * Adapted in spirit from Metrolist's AuthManager / YouTubeRepository.getAccountInfo (GPL-3.0).
 * Never logs cookies.
 */
class LoginValidator(httpClient: HttpClient) {
    // InnerTubeX sends authenticated POSTs through the caller's client, which therefore needs JSON body support.
    private val httpClient: HttpClient =
        if (httpClient.pluginOrNull(ContentNegotiation) != null) httpClient
        else httpClient.config { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun check(parsed: ParsedLogin): LoginCheck = withContext(Dispatchers.IO) {
        if (!LoginParser.hasAuthCookie(parsed.cookie)) return@withContext LoginCheck.Invalid(LoginCheck.Reason.NO_AUTH_COOKIE)
        try {
            val tube = InnerTube(httpClient = httpClient)
            tube.replaceSession(
                cookie = parsed.cookie,
                visitorData = parsed.visitorData,
                dataSyncId = parsed.dataSyncId,
                authUser = parsed.authUser ?: "0",
                useLoginForBrowse = true,
                delegatedSessionId = LoginParser.pageIdFromDataSyncId(parsed.dataSyncId),
            )
            val visitorData = parsed.visitorData ?: runCatching { tube.fetchFreshVisitorData() }.getOrNull()
            if (visitorData != null) tube.visitorData = visitorData

            val menu = tube.accountMenu(YouTubeClient.WEB_REMIX)
            if (!menu.status.isSuccess()) {
                val code = menu.status.value
                return@withContext LoginCheck.Invalid(
                    if (code == 401 || code == 403 || code in 300..399) LoginCheck.Reason.REJECTED else LoginCheck.Reason.NETWORK,
                )
            }
            val info = parseAccountMenu(menu.bodyAsText()) ?: return@withContext LoginCheck.Invalid(LoginCheck.Reason.REJECTED)

            val accounts = runCatching {
                val res = tube.accountsList(YouTubeClient.WEB)
                if (res.status.isSuccess()) parseAccountsList(res.bodyAsText()) else emptyList()
            }.getOrElse { if (it is CancellationException) throw it else emptyList() }

            LoginCheck.Valid(
                parsed = parsed,
                visitorData = visitorData,
                name = info.name,
                email = info.email,
                handle = info.handle,
                photo = info.photo,
                accounts = accounts,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoginCheck.Invalid(LoginCheck.Reason.NETWORK)
        }
    }

    internal data class MenuInfo(val name: String, val email: String?, val handle: String?, val photo: String?)

    /** Returns null if the response says logged out or has no active account header. */
    internal fun parseAccountMenu(raw: String): MenuInfo? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        if (root.isLoggedOut()) return null
        val header = root.findObject("activeAccountHeaderRenderer") ?: return null
        val name = header.runsText("accountName")?.takeIf(String::isNotBlank) ?: return null
        return MenuInfo(name, header.runsText("email"), header.runsText("channelHandle"), header.thumbnail("accountPhoto"))
    }

    internal fun parseAccountsList(raw: String): List<LoginAccount> = runCatching {
        json.decodeFromString<AccountsListResponse>(raw).extractAccounts()
            .map {
                LoginAccount(
                    name = it.displayName,
                    handle = it.channelHandle,
                    photo = it.thumbnailUrl,
                    isSelected = it.isSelected,
                    dataSyncToken = it.dataSyncId,
                    pageId = it.pageId,
                )
            }
            .filter { it.dataSyncId != null }
            .distinctBy { it.dataSyncId }
    }.getOrDefault(emptyList())

    private fun JsonObject.isLoggedOut(): Boolean {
        val ctx = this["responseContext"] as? JsonObject ?: return false
        ((ctx["mainAppWebResponseContext"] as? JsonObject)?.get("loggedOut") as? JsonPrimitive)?.booleanOrNull?.let { return it }
        return (ctx["serviceTrackingParams"] as? JsonArray).orEmpty().any { svc ->
            val o = svc as? JsonObject ?: return@any false
            (o["service"] as? JsonPrimitive)?.contentOrNull == "GFEEDBACK" &&
                (o["params"] as? JsonArray).orEmpty().any { p ->
                    val po = p as? JsonObject
                    (po?.get("key") as? JsonPrimitive)?.contentOrNull == "logged_in" &&
                        (po["value"] as? JsonPrimitive)?.contentOrNull == "0"
                }
        }
    }

    private fun JsonElement.findObject(key: String): JsonObject? = when (this) {
        is JsonObject -> (this[key] as? JsonObject) ?: values.firstNotNullOfOrNull { it.findObject(key) }
        is JsonArray -> firstNotNullOfOrNull { it.findObject(key) }
        else -> null
    }

    private fun JsonObject.runsText(key: String): String? {
        val o = this[key] as? JsonObject ?: return null
        (o["simpleText"] as? JsonPrimitive)?.contentOrNull?.let { return it }
        return (o["runs"] as? JsonArray)?.joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }
            ?.ifBlank { null }
    }

    private fun JsonObject.thumbnail(key: String): String? =
        ((this[key] as? JsonObject)?.get("thumbnails") as? JsonArray)?.lastOrNull()
            ?.let { ((it as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull }
}

private fun String?.absoluteUrl(): String? = this?.let { if (it.startsWith("//")) "https:$it" else it }

/** Builds the persisted state for the chosen channel ([account] null = keep the default/active one). */
fun LoginCheck.Valid.toAuthState(account: LoginAccount? = null): AuthState {
    val chosen = account
        ?: accounts.firstOrNull { it.isSelected }.takeIf { parsed.dataSyncId == null }
        ?: accounts.singleOrNull().takeIf { parsed.dataSyncId == null }
    val dataSyncId = parsed.dataSyncId ?: chosen?.dataSyncId
    val pageId = if (chosen != null) chosen.delegatedPageId else LoginParser.pageIdFromDataSyncId(parsed.dataSyncId)
    val brand = account != null && !account.isSelected
    return AuthState(
        cookie = parsed.cookie,
        visitorData = visitorData,
        dataSyncId = dataSyncId,
        accountName = if (brand) account!!.name else name,
        accountEmail = email,
        accountPhoto = (if (brand) account!!.photo else photo).absoluteUrl(),
        authUser = parsed.authUser ?: "0",
        pageId = pageId,
        accountHandle = if (brand) account!!.handle else handle,
    )
}
