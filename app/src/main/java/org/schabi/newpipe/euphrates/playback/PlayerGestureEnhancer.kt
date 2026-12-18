package org.schabi.newpipe.euphrates.playback

import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import kotlin.math.abs
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.VideoPlayerUi

class PlayerGestureEnhancer(
    private val playerUi: VideoPlayerUi,
    private val onSeekPreview: (String?) -> Unit,
    private val onSpeedBoostLabel: (String?) -> Unit
) {
    private val context: Context = playerUi.player.context
    private val player: Player = playerUi.player

    var isScreenLocked: Boolean = false
        private set

    private var savedSpeedBeforeBoost: Float? = null
    private var horizontalSeeking = false
    private var seekStartPosMs = 0L
    private var seekTargetPosMs = 0L
    private var accumulatedDx = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isScreenLocked || !EuphratesPrefs.isPinchToZoomEnabled(context)) return false
                val factor = detector.scaleFactor
                if (factor > 1.08f) {
                    playerUi.binding.surfaceView.setResizeMode(
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    )
                    return true
                } else if (factor < 0.92f) {
                    playerUi.binding.surfaceView.setResizeMode(
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    )
                    return true
                }
                return false
            }
        }
    )

    fun toggleScreenLock(): Boolean {
        isScreenLocked = !isScreenLocked
        return isScreenLocked
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount >= 2 && !isScreenLocked && EuphratesPrefs.isPinchToZoomEnabled(context)) {
            scaleDetector.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                restoreSpeedIfBoosted()
                commitHorizontalSeekIfActive()
            }
        }
        return isScreenLocked
    }

    fun onLongPress() {
        if (isScreenLocked || !EuphratesPrefs.isLongPressSpeedEnabled(context)) return
        if (savedSpeedBeforeBoost != null) return
        val boost = EuphratesPrefs.getLongPressSpeedMultiplier(context)
        savedSpeedBeforeBoost = player.playbackSpeed
        player.playbackSpeed = boost
        onSpeedBoostLabel("${boost}x >>")
    }

    fun onHorizontalScroll(distanceX: Float, viewWidth: Int): Boolean {
        if (isScreenLocked || !EuphratesPrefs.isSwipeToSeekEnabled(context)) return false
        val exo = player.exoPlayer ?: return false
        val duration = exo.duration
        if (duration <= 0L || viewWidth <= 0) return false

        if (!horizontalSeeking) {
            horizontalSeeking = true
            seekStartPosMs = exo.currentPosition
            accumulatedDx = 0f
        }
        accumulatedDx -= distanceX
        val deltaMs = computeSeekDeltaMs(accumulatedDx, viewWidth, duration)
        seekTargetPosMs = (seekStartPosMs + deltaMs).coerceIn(0L, duration)
        onSeekPreview(formatSeekDelta(deltaMs, seekTargetPosMs))
        return true
    }

    fun onScrollEnd() {
        commitHorizontalSeekIfActive()
    }

    private fun restoreSpeedIfBoosted() {
        val original = savedSpeedBeforeBoost ?: return
        savedSpeedBeforeBoost = null
        player.playbackSpeed = original
        onSpeedBoostLabel(null)
    }

    private fun commitHorizontalSeekIfActive() {
        if (!horizontalSeeking) return
        horizontalSeeking = false
        accumulatedDx = 0f
        player.seekTo(seekTargetPosMs)
        onSeekPreview(null)
    }

    companion object {
        fun computeSeekDeltaMs(dxPixels: Float, viewWidth: Int, durationMs: Long): Long {
            val maxSwipeWindowMs = minOf(durationMs, 180_000L).coerceAtLeast(30_000L)
            return ((dxPixels / viewWidth.coerceAtLeast(1)) * maxSwipeWindowMs).toLong()
        }

        fun formatSeekDelta(deltaMs: Long, targetMs: Long): String {
            val sign = if (deltaMs >= 0L) "+" else "-"
            val absSec = abs(deltaMs) / 1000L
            val targetSec = (targetMs / 1000L).coerceAtLeast(0L)
            val mins = targetSec / 60L
            val secs = targetSec % 60L
            return "%s%ds (%d:%02d)".format(sign, absSec, mins, secs)
        }
    }
}
