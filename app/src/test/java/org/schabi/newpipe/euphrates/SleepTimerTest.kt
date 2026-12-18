package org.schabi.newpipe.euphrates

import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.euphrates.network.EuphratesNetworkHelper
import org.schabi.newpipe.euphrates.playback.PlayerGestureEnhancer
import org.schabi.newpipe.euphrates.playback.SleepTimerManager

class SleepTimerTest {
    @Test
    fun computesSmoothFadeOutGainCurve() {
        assertEquals(1.0f, SleepTimerManager.computeFadeGain(15_000L, 10_000L), 0.001f)
        assertEquals(0.5f, SleepTimerManager.computeFadeGain(5_000L, 10_000L), 0.001f)
        assertEquals(0.0f, SleepTimerManager.computeFadeGain(0L, 10_000L), 0.001f)
    }

    @Test
    fun computesSwipeSeekDeltaAndNetworkSpecs() {
        val delta = PlayerGestureEnhancer.computeSeekDeltaMs(250f, 1_000, 120_000L)
        assertEquals(30_000L, delta)
        assertEquals("+30s (1:30)", PlayerGestureEnhancer.formatSeekDelta(30_000L, 90_000L))

        val cf = EuphratesNetworkHelper.resolveDohSpec("CLOUDFLARE", "")
        assertNotNull(cf)
        assertEquals("https://cloudflare-dns.com/dns-query", cf!!.url)
        assertNull(EuphratesNetworkHelper.resolveDohSpec("CUSTOM", "http://insecure.example"))

        val socks = EuphratesNetworkHelper.buildProxy("SOCKS5", "127.0.0.1", 1080)
        assertNotNull(socks)
        assertEquals(Proxy.Type.SOCKS, socks!!.type())
    }
}
