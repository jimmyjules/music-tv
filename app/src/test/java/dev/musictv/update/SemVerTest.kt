package dev.musictv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerTest {
    @Test fun parse() {
        assertEquals(SemVer(1, 2, 3), SemVer.parse("v1.2.3"))
        assertEquals(SemVer(0, 1, 0, listOf("dev")), SemVer.parse("0.1.0-dev"))
        assertEquals(SemVer(2, 0, 0), SemVer.parse("2"))
        assertNull(SemVer.parse("latest"))
    }

    @Test fun newer() {
        assertTrue(SemVer.isNewer("v0.2.0", "0.1.9"))
        assertTrue(SemVer.isNewer("v0.10.0", "0.9.0"))
        assertTrue(SemVer.isNewer("v0.1.0", "0.1.0-dev"))
        assertTrue(SemVer.isNewer("1.0.0-beta.2", "1.0.0-beta.1"))
        assertTrue(SemVer.isNewer("1.0.0-beta.11", "1.0.0-beta.2"))
        assertFalse(SemVer.isNewer("v0.1.0", "0.1.0"))
        assertFalse(SemVer.isNewer("v0.1.0", "0.2.0"))
        assertFalse(SemVer.isNewer("garbage", "0.1.0"))
    }
}
