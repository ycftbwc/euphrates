package org.schabi.newpipe.euphrates.danmaku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.concurrent.Executors
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

class DanmakuOverlayView(context: Context) : View(context) {
    private val engine = DanmakuLayoutEngine()
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seenIds = HashSet<String>()
    private val replayBuffer = ArrayList<DanmakuMessage>()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }

    private var activeVideoUrl: String? = null
    private var continuation: String? = null
    private var isReplayMode: Boolean = false
    private var running: Boolean = false
    private var paused: Boolean = false
    private var pausedAtMs: Long = 0L
    private var lastPlayerPositionMs: Long = 0L

    init {
        isClickable = false
        isFocusable = false
        refreshPrefs()
    }

    fun refreshPrefs() {
        val sp = EuphratesPrefs.getDanmakuTextSizeSp(context).toFloat()
        val px = sp * resources.displayMetrics.scaledDensity
        fillPaint.textSize = px
        strokePaint.textSize = px
        val alpha = ((EuphratesPrefs.getDanmakuOpacity(context) / 100f) * 255).toInt()
            .coerceIn(40, 255)
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
        engine.configure(EuphratesPrefs.getDanmakuMaxLines(context))
    }

    fun bindStream(
        videoUrl: String?,
        isReplay: Boolean,
        initialContinuation: String? = null
    ) {
        if (videoUrl == activeVideoUrl) return
        stop()
        activeVideoUrl = videoUrl
        isReplayMode = isReplay
        if (videoUrl.isNullOrBlank() || !EuphratesPrefs.isDanmakuEnabled(context)) {
            visibility = GONE
            return
        }
        refreshPrefs()
        visibility = VISIBLE
        running = true
        executor.submit {
            val cont = initialContinuation?.takeIf { it.isNotBlank() }
                ?: YouTubeLiveChatPoller.fetchInitialContinuation(videoUrl)
                ?: return@submit
            continuation = cont
            schedulePoll(200L)
        }
    }

    fun setPaused(isPaused: Boolean) {
        if (paused == isPaused) return
        paused = isPaused
        if (paused) {
            pausedAtMs = System.currentTimeMillis()
        } else {
            invalidate()
        }
    }

    fun updatePlaybackPosition(positionMs: Long) {
        lastPlayerPositionMs = positionMs
        if (!running || !isReplayMode || replayBuffer.isEmpty()) return
        val w = width.toFloat().takeIf { it > 0f } ?: return
        val now = System.currentTimeMillis()
        val iter = replayBuffer.iterator()
        while (iter.hasNext()) {
            val msg = iter.next()
            if (msg.offsetMs <= positionMs + 500L) {
                iter.remove()
                if (msg.offsetMs >= positionMs - 8_000L && seenIds.add(msg.id)) {
                    engine.addMessage(msg, now, fillPaint.measureText(msg.text), w)
                }
            }
        }
        if (visibility == VISIBLE) invalidate()
    }

    fun stop() {
        running = false
        continuation = null
        mainHandler.removeCallbacksAndMessages(null)
        engine.clear()
        seenIds.clear()
        replayBuffer.clear()
        visibility = GONE
    }

    private fun schedulePoll(delayMs: Long) {
        if (!running) return
        mainHandler.postDelayed({
            if (!running) return@postDelayed
            executor.submit {
                val cont = continuation ?: return@submit
                val batch = YouTubeLiveChatPoller.pollBatch(cont, isReplayMode, lastPlayerPositionMs)
                    ?: return@submit
                continuation = batch.nextContinuation
                mainHandler.post {
                    if (!running) return@post
                    if (isReplayMode) {
                        replayBuffer.addAll(batch.messages)
                    } else {
                        val w = width.toFloat().takeIf { it > 0f } ?: 1080f
                        val now = System.currentTimeMillis()
                        for (m in batch.messages) {
                            if (seenIds.add(m.id)) {
                                engine.addMessage(m, now, fillPaint.measureText(m.text), w)
                            }
                        }
                        invalidate()
                    }
                }
                if (batch.nextContinuation != null && running) {
                    schedulePoll(batch.timeoutMs)
                }
            }
        }, delayMs)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!running || visibility != VISIBLE || width <= 0) return
        val now = if (paused) pausedAtMs else System.currentTimeMillis()
        val items = engine.currentItems(now)
        if (items.isEmpty()) return

        val lineHeight = fillPaint.textSize * 1.35f
        val topPadding = fillPaint.textSize + 12f
        val w = width.toFloat()

        for (item in items) {
            val x = engine.computeX(item, now, w)
            val y = topPadding + item.lane * lineHeight
            canvas.drawText(item.message.text, x, y, strokePaint)
            canvas.drawText(item.message.text, x, y, fillPaint)
        }
        if (!paused) {
            postInvalidateOnAnimation()
        }
    }
}
