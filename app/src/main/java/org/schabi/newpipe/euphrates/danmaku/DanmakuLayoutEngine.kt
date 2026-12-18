package org.schabi.newpipe.euphrates.danmaku

data class DanmakuMessage(
    val id: String,
    val text: String,
    val author: String = "",
    val offsetMs: Long = 0L,
    val colorInt: Int = 0xFFFFFFFF.toInt()
)

data class ActiveDanmakuItem(
    val message: DanmakuMessage,
    val lane: Int,
    val startTimeMs: Long,
    val durationMs: Long,
    val textWidthPx: Float
)

class DanmakuLayoutEngine(
    private var maxLines: Int = 8,
    private var scrollDurationMs: Long = 7_500L
) {
    private val active = ArrayList<ActiveDanmakuItem>()
    private val laneLastExitCheck = LongArray(24)

    fun configure(maxLines: Int, scrollDurationMs: Long = 7_500L) {
        this.maxLines = maxLines.coerceIn(1, 20)
        this.scrollDurationMs = scrollDurationMs.coerceIn(2_500L, 18_000L)
    }

    fun clear() {
        active.clear()
        laneLastExitCheck.fill(0L)
    }

    fun addMessage(
        message: DanmakuMessage,
        nowMs: Long,
        textWidthPx: Float,
        viewportWidthPx: Float
    ): ActiveDanmakuItem? {
        pruneExpired(nowMs)
        val lines = maxLines.coerceAtLeast(1)
        val chosenLane = findAvailableLane(lines, nowMs, textWidthPx, viewportWidthPx) ?: return null

        val speedPxPerMs = (viewportWidthPx + textWidthPx) / scrollDurationMs.toFloat()
        val enterClearTimeMs = if (speedPxPerMs > 0f) {
            (textWidthPx / speedPxPerMs).toLong() + 350L
        } else {
            1_000L
        }
        laneLastExitCheck[chosenLane] = nowMs + enterClearTimeMs

        val item = ActiveDanmakuItem(
            message = message,
            lane = chosenLane,
            startTimeMs = nowMs,
            durationMs = scrollDurationMs,
            textWidthPx = textWidthPx
        )
        active.add(item)
        return item
    }

    fun pruneExpired(nowMs: Long): List<ActiveDanmakuItem> {
        active.removeAll { nowMs - it.startTimeMs >= it.durationMs }
        return active
    }

    fun currentItems(nowMs: Long): List<ActiveDanmakuItem> = pruneExpired(nowMs)

    fun computeX(item: ActiveDanmakuItem, nowMs: Long, viewportWidthPx: Float): Float {
        val elapsed = (nowMs - item.startTimeMs).coerceAtLeast(0L)
        val fraction = (elapsed.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1.1f)
        return viewportWidthPx - fraction * (viewportWidthPx + item.textWidthPx)
    }

    private fun findAvailableLane(
        lines: Int,
        nowMs: Long,
        textWidthPx: Float,
        viewportWidthPx: Float
    ): Int? {
        for (lane in 0 until lines) {
            if (nowMs >= laneLastExitCheck[lane]) {
                val conflicting = active.any {
                    it.lane == lane &&
                        computeX(it, nowMs, viewportWidthPx) + it.textWidthPx + 24f > viewportWidthPx
                }
                if (!conflicting) return lane
            }
        }
        return null
    }
}
