package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.auth.YouTubeAuthManager

class YouTubeAuthTest {
    @Test
    fun generatesDeterministicSapisidHash() {
        val cookieHeader = "PREF=tz=UTC; SAPISID=secret_val_123; __Secure-3PAPISID=secret_val_123"
        val hash1 = YouTubeAuthManager.buildSapisidHash(
            cookieHeader,
            "https://www.youtube.com",
            1_700_000_000L
        )
        val hash2 = YouTubeAuthManager.buildSapisidHash(
            cookieHeader,
            "https://www.youtube.com",
            1_700_000_000L
        )
        assertNotNull(hash1)
        assertEquals(hash1, hash2)
        assertTrue(hash1!!.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals(62, hash1.length)
        assertNull(YouTubeAuthManager.buildSapisidHash("PREF=tz=UTC"))
    }

    @Test
    fun formatsNetscapeCookiesFileForYtDlp() {
        val netscape = YouTubeAuthManager.toNetscapeCookies("SAPISID=abc; __Secure-3PSID=xyz")
        assertTrue(netscape.startsWith("# Netscape HTTP Cookie File"))
        assertTrue(netscape.contains(".youtube.com\tTRUE\t/\tFALSE\t"))
        assertTrue(netscape.contains(".youtube.com\tTRUE\t/\tTRUE\t"))
        assertTrue(netscape.contains("\tSAPISID\tabc"))
        assertTrue(netscape.contains("\t__Secure-3PSID\txyz"))
    }
}
