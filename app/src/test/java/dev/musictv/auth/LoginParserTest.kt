package dev.musictv.auth

import io.ktor.client.HttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginParserTest {
    private val raw = "VISITOR_INFO1_LIVE=abc; SID=sid1; HSID=h; SSID=s; APISID=ap; SAPISID=sap/123; __Secure-3PAPISID=sap/123; PREF=f6=40000000"

    @Test fun rawCookieString() {
        val p = LoginParser.parse(raw)!!
        assertEquals("sap/123", LoginParser.cookieMap(p.cookie)["SAPISID"])
        assertEquals("f6=40000000", LoginParser.cookieMap(p.cookie)["PREF"])
        assertNull(p.visitorData)
    }

    @Test fun cookiePrefixAndWrappedLines() {
        assertEquals("SID=1; SAPISID=x", LoginParser.parse("Cookie: SID=1; SAPISID=x;")!!.cookie)
        val p = LoginParser.parse("SID=1; SAPISID=x;\n PREF=hl=de")!!
        assertEquals("SID=1; SAPISID=x; PREF=hl=de", p.cookie)
    }

    @Test fun headerBlockWithAuthUserAndVisitor() {
        val text = """
            :authority: music.youtube.com
            accept: */*
            cookie: SID=1; __Secure-3PAPISID=abc
            x-goog-authuser: 2
            x-goog-visitor-id: CgtWaXNpdG9y%3D%3D
            user-agent: Mozilla/5.0 (X11; Linux x86_64)
        """.trimIndent()
        val p = LoginParser.parse(text)!!
        assertEquals("SID=1; __Secure-3PAPISID=abc", p.cookie)
        assertEquals("2", p.authUser)
        assertEquals("CgtWaXNpdG9y%3D%3D", p.visitorData)
    }

    @Test fun chromeTableCopyCookieOnNextLine() {
        val p = LoginParser.parse("accept\n*/*\ncookie\nSID=1; SAPISID=z\nx-goog-authuser\n0")!!
        assertEquals("SID=1; SAPISID=z", p.cookie)
    }

    @Test fun curlWithHeaderAndCookieArg() {
        val curl1 = "curl 'https://music.youtube.com/youtubei/v1/browse?prettyPrint=false' \\\n" +
            "  -H 'accept: */*' \\\n  -H 'cookie: SID=1; SAPISID=q' \\\n  -H 'x-goog-authuser: 1' \\\n  --data-raw '{}'"
        val p1 = LoginParser.parse(curl1)!!
        assertEquals("SID=1; SAPISID=q", p1.cookie)
        assertEquals("1", p1.authUser)

        val curl2 = "curl 'https://music.youtube.com/youtubei/v1/browse' \\\n  -H 'accept: */*' \\\n  -b 'SID=2; SAPISID=w' \\\n  --data-raw '{}'"
        assertEquals("SID=2; SAPISID=w", LoginParser.parse(curl2)!!.cookie)
    }

    @Test fun metrolistToken() {
        val token = """
            ***INNERTUBE COOKIE*** =SID=1; SAPISID=tok
            ***VISITOR DATA*** =Cgt3
            ab==
            ***DATASYNC ID*** =page123||user456
            ***AUTH USER*** =1
            ***ACCOUNT NAME*** =Max Mustermann
            ***ACCOUNT EMAIL*** =max@example.com
            ***ACCOUNT CHANNEL HANDLE*** =
        """.trimIndent()
        val p = LoginParser.parse(token)!!
        assertEquals("SID=1; SAPISID=tok", p.cookie)
        assertEquals("Cgt3ab==", p.visitorData)
        assertEquals("page123", p.dataSyncId)
        assertEquals("1", p.authUser)
        assertEquals("Max Mustermann", p.accountName)
        assertEquals("max@example.com", p.accountEmail)
        assertNull(p.accountHandle)
    }

    @Test fun netscapeCookiesTxtFiltersDomains() {
        val txt = "# Netscape HTTP Cookie File\n" +
            ".youtube.com\tTRUE\t/\tTRUE\t1999999999\tSAPISID\tnet1\n" +
            "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1999999999\tSID\tnet2\n" +
            ".google.com\tTRUE\t/\tTRUE\t1999999999\tSAPISID\tgoogle\n"
        val p = LoginParser.parse(txt)!!
        assertEquals("SAPISID=net1; SID=net2", p.cookie)
    }

    @Test fun jsonCookieExport() {
        val json = """[{"domain":".youtube.com","name":"SAPISID","value":"j1"},{"domain":"accounts.google.com","name":"SID","value":"g"}]"""
        assertEquals("SAPISID=j1", LoginParser.parse(json)!!.cookie)
    }

    @Test fun rejectsInputWithoutAuthCookie() {
        assertNull(LoginParser.parse(""))
        assertNull(LoginParser.parse("SID=1; HSID=2"))
        assertNull(LoginParser.parse("hello world"))
        assertNull(LoginParser.parse("***INNERTUBE COOKIE*** =SID=1"))
        assertFalse(LoginParser.hasAuthCookie("SAPISID="))
        assertTrue(LoginParser.hasAuthCookie("__Secure-1PAPISID=x"))
    }

    @Test fun dataSyncIdHelpers() {
        assertEquals("page", LoginParser.pageIdFromDataSyncId("page||user"))
        assertNull(LoginParser.pageIdFromDataSyncId("user||"))
        assertNull(LoginParser.pageIdFromDataSyncId("||user"))
        assertEquals("user", LoginParser.sanitizeDataSyncId("||user"))
        assertEquals("user", LoginParser.sanitizeDataSyncId("user||"))
    }

    @Test fun htmlEscape() {
        assertEquals("&lt;b a=&quot;x&quot;&gt;&amp;&#39;", LoginParser.htmlEscape("<b a=\"x\">&'"))
    }

    @Test fun formParsing() {
        val f = LanLoginServer.parseForm("pin=1234&data=SID%3D1%3B+SAPISID%3Dx&bad")
        assertEquals("1234", f["pin"])
        assertEquals("SID=1; SAPISID=x", f["data"])
    }

    @Test fun parsesAccountMenuAndAccountsList() {
        val v = LoginValidator(HttpClient())
        val menu = """{"responseContext":{},"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":
            {"activeAccountHeaderRenderer":{"accountName":{"runs":[{"text":"Max"}]},"email":{"runs":[{"text":"m@x.de"}]},
            "accountPhoto":{"thumbnails":[{"url":"https://a/1"},{"url":"https://a/2"}]}}}}}}}]}"""
        val info = v.parseAccountMenu(menu)!!
        assertEquals("Max", info.name)
        assertEquals("m@x.de", info.email)
        assertEquals("https://a/2", info.photo)

        val loggedOut = """{"responseContext":{"mainAppWebResponseContext":{"loggedOut":true}},"actions":[]}"""
        assertNull(v.parseAccountMenu(loggedOut))
        assertNull(v.parseAccountMenu("not json"))
        assertNotNull(v.parseAccountsList("{}"))
    }

    @Test fun toAuthStateChoosesBrandAccount() {
        val personal = LoginAccount("Max", null, null, true, "user1||", null)
        val brand = LoginAccount("Band", "@band", "//img", false, "page9||user1", "page9")
        val valid = LoginCheck.Valid(
            ParsedLogin(cookie = "SAPISID=x"), "vis", "Max", "m@x.de", null, "https://p", listOf(personal, brand),
        )
        assertTrue(valid.needsAccountChoice)
        val def = valid.toAuthState()
        assertEquals("user1", def.dataSyncId)
        assertNull(def.pageId)
        assertEquals("Max", def.accountName)
        val b = valid.toAuthState(brand)
        assertEquals("page9", b.dataSyncId)
        assertEquals("page9", b.pageId)
        assertEquals("Band", b.accountName)
        assertEquals("https://img", b.accountPhoto)
        assertTrue(b.isLoggedIn)
    }
}
