package org.schabi.newpipe.euphrates.sponsorblock

import android.graphics.Canvas
import android.graphics.Paint

object SponsorBlockSeekBarDrawer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    @JvmStatic
    fun draw(
        canvas: Canvas,
        segments: List<SponsorBlockSegment>,
        durationSeconds: Long,
        viewWidth: Int,
        viewHeight: Int,
        paddingLeft: Int,
        paddingRight: Int,
        density: Float
    ) {
        if (segments.isEmpty() || durationSeconds <= 0L) return
        val trackWidth = viewWidth - paddingLeft - paddingRight
        if (trackWidth <= 0) return

        val durationMs = durationSeconds * 1000.0
        val barHalfHeight = (2.5f * density).coerceAtLeast(3f)
        val centerY = viewHeight / 2f
        val minWidth = (3f * density).coerceAtLeast(4f)

        for (seg in segments) {
            val startFrac = (seg.startMs / durationMs).coerceIn(0.0, 1.0).toFloat()
            val endFrac = (seg.endMs / durationMs).coerceIn(0.0, 1.0).toFloat()
            val left = paddingLeft + startFrac * trackWidth
            val rawRight = paddingLeft + endFrac * trackWidth
            val right = rawRight.coerceAtLeast(left + minWidth)
                .coerceAtMost((paddingLeft + trackWidth).toFloat())

            paint.color = seg.category.colorInt
            paint.alpha = 215
            canvas.drawRect(left, centerY - barHalfHeight, right, centerY + barHalfHeight, paint)
        }
    }
}
