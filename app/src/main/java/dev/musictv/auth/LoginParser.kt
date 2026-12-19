package dev.musictv.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Login data extracted from whatever the user pasted. Never log [cookie]. */
data class ParsedLogin(
    val cookie: String,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val authUser: String? = null,
    val accountName: String? = null,
    val accountEmail: String? = null,
    val accountHandle: String? = null,
) {
    override fun toString(): String =
        "ParsedLogin(cookie=${if (cookie.isBlank()) "missing" else "present"}, visitorData=${visitorData != null}, " +
            "dataSyncId=${dataSyncId != null}, authUser=$authUser)"
}

/**
 * Pure (offline) parser for login data pasted by the user. Accepts:
 * - a raw `Cookie` header value copied from music.youtube.com (DevTools → Network → youtubei request → cookie)
 * - a block of request headers ("cookie: …", "x-goog-authuser: 1", "x-goog-visitor-id: …") or "Copy as cURL"
 * - a Metrolist login token (`***INNERTUBE COOKIE*** =…`, `***VISITOR DATA*** =…`, `***DATASYNC ID*** =…`, …)
 * - a Netscape cookies.txt export or a JSON cookie export (only *.youtube.com cookies are used)
 *
 * Token format and cookie normalisation adapted from Metrolist (GPL-3.0), shared/ui/TokenLoginScreen.kt.
 */
object LoginParser {
    /** Hard limit for pasted input; real cookie headers are ~3–6 KB, full cookies.txt exports can be larger. */
    const val MAX_INPUT_CHARS = 1024 * 1024

    private val AUTH_COOKIE_NAMES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

    private fun tokenField(name: String) =
        Regex("""\*\*\*$name\*\*\*[ \t]*=?[ \t]*(.*?)(?=\r?\n\*\*\*|$)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    private val TOKEN_COOKIE = tokenField("INNERTUBE COOKIE")
    private val TOKEN_VISITOR = tokenField("VISITOR DATA")
    private val TOKEN_DATASYNC = tokenField("DATASYNC ID")
    private val TOKEN_AUTH_USER = tokenField("AUTH USER")
    private val TOKEN_NAME = tokenField("ACCOUNT NAME")
    private val TOKEN_EMAIL = tokenField("ACCOUNT EMAIL")
    private val TOKEN_HANDLE = tokenField("ACCOUNT CHANNEL HANDLE")

    private val cookieNamePattern = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

    /** One header line, optionally wrapped like a curl `-H 'name: value'` argument. */
    private val headerLine = Regex("""^\s*(?:-H\s+|--header\s+)?\$?['"]?([A-Za-z0-9-]+)\s*:\s*(.*?)['"]?\s*\\?\s*$""")
    private val curlCookieArg = Regex("""(?:^|\s)(?:-b|--cookie)\s+\$?(['"])(.*?)\1""", RegexOption.DOT_MATCHES_ALL)

    /** Returns null if the input contains no usable YouTube auth cookie. */
    fun parse(input: String): ParsedLogin? {
        val text = input.take(MAX_INPUT_CHARS).replace("\r\n", "\n").trim()
        if (text.isEmpty()) return null
        val parsed = if (text.contains("***")) parseToken(text) else parseFree(text)
        return parsed?.takeIf { hasAuthCookie(it.cookie) }
    }

    fun hasAuthCookie(cookie: String): Boolean {
        val map = cookieMap(cookie)
        return AUTH_COOKIE_NAMES.any { !map[it].isNullOrBlank() }
    }

    fun cookieMap(cookie: String): Map<String, String> =
        cookie.split(';').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else part.substring(0, idx).trim() to part.substring(idx + 1).trim()
        }.toMap()

    private fun parseToken(text: String): ParsedLogin? {
        val cookie = TOKEN_COOKIE.field(text)?.let(::sanitizeCookie) ?: return null
        return ParsedLogin(
            cookie = cookie,
            visitorData = TOKEN_VISITOR.field(text)?.let(::sanitizeVisitorData)?.ifBlank { null },
            dataSyncId = TOKEN_DATASYNC.field(text)?.let(::sanitizeDataSyncId)?.ifBlank { null },
            authUser = TOKEN_AUTH_USER.field(text)?.let(::sanitizeAuthUser),
            accountName = TOKEN_NAME.field(text)?.ifBlank { null },
            accountEmail = TOKEN_EMAIL.field(text)?.ifBlank { null },
            accountHandle = TOKEN_HANDLE.field(text)?.ifBlank { null },
        )
    }

    private fun Regex.field(text: String): String? = find(text)?.groupValues?.get(1)?.trim()

    private fun parseFree(text: String): ParsedLogin? {
        parseJsonCookies(text)?.let { return ParsedLogin(cookie = it) }

        var authUser: String? = null
        var visitorData: String? = null
        val headerCookies = mutableListOf<String>()
        val netscape = mutableListOf<String>()
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trim()
            i++
            if (line.isEmpty() || (line.startsWith("#") && !line.startsWith("#HttpOnly_"))) continue
            if (raw.count { it == '\t' } >= 6) {
                val fields = raw.split('\t')
                val domain = fields.first().trim().removePrefix("#HttpOnly_")
                if (isYouTubeDomain(domain)) {
                    cookieEntry(fields[fields.lastIndex - 1].trim(), fields.last().trim())?.let(netscape::add)
                }
                continue
            }
            // Chrome's header table copies "cookie" and its value on separate lines.
            if (line.equals("cookie", ignoreCase = true) || line.equals("cookie:", ignoreCase = true)) {
                lines.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }?.let { headerCookies += it; i++ }
                continue
            }
            val m = headerLine.find(line) ?: continue
            val name = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim()
            when (name) {
                "cookie" -> if (value.isNotEmpty()) headerCookies += value
                "set-cookie" -> value.substringBefore(';').trim().takeIf { it.isNotEmpty() }?.let(headerCookies::add)
                "x-goog-authuser" -> authUser = sanitizeAuthUser(value)
                "x-goog-visitor-id" -> visitorData = sanitizeVisitorData(value).ifBlank { null }
            }
        }
        if (headerCookies.isEmpty()) {
            curlCookieArg.findAll(text).forEach { headerCookies += it.groupValues[2] }
        }
        val cookie = when {
            headerCookies.isNotEmpty() -> headerCookies.joinToString("; ")
            netscape.isNotEmpty() -> netscape.joinToString("; ")
            else -> text.removePrefix("Cookie:").removePrefix("cookie:").trim()
        }
        return ParsedLogin(cookie = sanitizeCookie(cookie), visitorData = visitorData, authUser = authUser)
    }

    private fun parseJsonCookies(text: String): String? {
        if (!text.startsWith("[") && !text.startsWith("{")) return null
        return runCatching {
            val root = Json.parseToJsonElement(text)
            val arr = when (root) {
                is JsonArray -> root
                is JsonObject -> root["cookies"] as? JsonArray ?: return null
                else -> return null
            }
            arr.mapNotNull { el ->
                val o = el.jsonObject
                val domain = o["domain"]?.jsonPrimitive?.contentOrNull
                if (!isYouTubeDomain(domain)) return@mapNotNull null
                cookieEntry(o["name"]?.jsonPrimitive?.contentOrNull?.trim(), o["value"]?.jsonPrimitive?.contentOrNull)
            }.joinToString("; ").ifBlank { null }
        }.getOrNull()
    }

    private fun cookieEntry(name: String?, value: String?): String? {
        if (name.isNullOrBlank() || !cookieNamePattern.matches(name) || value == null) return null
        if (value.any { it <= '\u001F' || it == '\u007F' || it == ';' }) return null
        return "$name=$value"
    }

    private fun isYouTubeDomain(domain: String?): Boolean {
        val d = domain?.trim()?.removePrefix(".")?.lowercase() ?: return false
        return d == "youtube.com" || d.endsWith(".youtube.com")
    }

    /** Joins wrapped lines, drops empty / duplicate entries (last one wins, like a browser). */
    fun sanitizeCookie(cookie: String): String {
        val entries = LinkedHashMap<String, String>()
        cookie.replace("\n", "").replace("\t", "").split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (cookieNamePattern.matches(name)) entries[name] = value
        }
        return entries.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun sanitizeVisitorData(v: String): String = v.filterNot(Char::isWhitespace).removePrefix("=")

    fun sanitizeDataSyncId(v: String): String =
        v.trim().substringBefore("||").ifBlank { v.trim().substringAfter("||", "").trim() }

    fun sanitizeAuthUser(v: String): String = v.filter(Char::isDigit).ifBlank { "0" }

    /** Page id of a brand-account `DATASYNC_ID` (`<page>||<user>`); null for a personal account. */
    fun pageIdFromDataSyncId(raw: String?): String? {
        val r = raw?.trim() ?: return null
        if ("||" !in r) return null
        val page = r.substringBefore("||").trim()
        return page.takeIf { it.isNotEmpty() && r.substringAfter("||").isNotBlank() }
    }

    /** Escapes text for safe inclusion in HTML. */
    fun htmlEscape(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '<' -> append("&lt;"); '>' -> append("&gt;"); '&' -> append("&amp;")
            '"' -> append("&quot;"); '\'' -> append("&#39;")
            else -> append(c)
        }
    }
}
