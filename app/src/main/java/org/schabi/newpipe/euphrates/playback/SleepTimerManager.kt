package org.schabi.newpipe.euphrates.playback

import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import org.schabi.newpipe.player.Player

object SleepTimerManager {
    private const val FADE_WINDOW_MS = 10_000L
    private const val TICK_MS = 500L

    private val handler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private var playerRef: WeakReference<Player>? = null
    private var targetEndMs: Long = 0L
    private var stopAtEndOfStream: Boolean = false
    private var initialStreamUrl: String? = null
    private var originalVolume: Float = 1f
    private var active: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            val player = playerRef?.get()
            if (player == null || player.exoPlayer == null) {
                cancel()
                return
            }
            if (stopAtEndOfStream) {
                val curUrl = player.videoUrl
                if (initialStreamUrl != null && curUrl != null && curUrl != initialStreamUrl) {
                    finishAndPause(player)
                    return
                }
                handler.postDelayed(this, TICK_MS)
                return
            }

            val remaining = targetEndMs - System.currentTimeMillis()
            if (remaining <= 0L) {
                finishAndPause(player)
                return
            }
            if (remaining <= FADE_WINDOW_MS) {
                val gain = computeFadeGain(remaining, FADE_WINDOW_MS)
                player.exoPlayer?.volume = (originalVolume * gain).coerceIn(0f, 1f)
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    @JvmStatic
    fun isActive(): Boolean = active

    @JvmStatic
    fun startMinutes(player: Player, minutes: Int) {
        cancel()
        val exo = player.exoPlayer ?: return
        playerRef = WeakReference(player)
        originalVolume = exo.volume
        stopAtEndOfStream = false
        targetEndMs = System.currentTimeMillis() + minutes.coerceAtLeast(1) * 60_000L
        active = true
        handler.postDelayed(tickRunnable, TICK_MS)
    }

    @JvmStatic
    fun startEndOfStream(player: Player) {
        cancel()
        val exo = player.exoPlayer ?: return
        playerRef = WeakReference(player)
        originalVolume = exo.volume
        stopAtEndOfStream = true
        initialStreamUrl = player.videoUrl
        active = true
        handler.postDelayed(tickRunnable, TICK_MS)
    }

    @JvmStatic
    fun cancel() {
        handler.removeCallbacks(tickRunnable)
        if (active) {
            playerRef?.get()?.exoPlayer?.volume = originalVolume
        }
        active = false
        stopAtEndOfStream = false
        targetEndMs = 0L
        initialStreamUrl = null
    }

    @JvmStatic
    fun remainingMinutesText(): String {
        if (!active) return ""
        if (stopAtEndOfStream) return "End of video"
        val remSec = ((targetEndMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        return "${remSec / 60L}m ${remSec % 60L}s"
    }

    fun computeFadeGain(remainingMs: Long, fadeWindowMs: Long = FADE_WINDOW_MS): Float {
        if (remainingMs <= 0L) return 0f
        if (fadeWindowMs <= 0L || remainingMs >= fadeWindowMs) return 1f
        return (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
    }

    private fun finishAndPause(player: Player) {
        handler.removeCallbacks(tickRunnable)
        active = false
        player.pause()
        player.exoPlayer?.volume = originalVolume
    }
}
