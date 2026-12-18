package org.schabi.newpipe.euphrates.sponsorblock

sealed class SkipDecision {
    data object None : SkipDecision()
    data class AutoSkip(val segment: SponsorBlockSegment, val targetMs: Long) : SkipDecision()
    data class ShowManualSkip(val segment: SponsorBlockSegment) : SkipDecision()
    data class ShowHighlight(val segment: SponsorBlockSegment) : SkipDecision()
}

class SponsorBlockController(
    private val actionResolver: (SponsorBlockCategory) -> SponsorBlockAction
) {
    @Volatile
    var segments: List<SponsorBlockSegment> = emptyList()
        private set

    var lastSkippedSegment: SponsorBlockSegment? = null
        private set
    private var lastAutoSkippedAtMs: Long = 0L
    private val unskippedUuids = HashSet<String>()
    private val dismissedHighlightUuids = HashSet<String>()
    private var activeHighlightUuid: String? = null
    private var activeHighlightShownAtMs: Long = 0L

    fun setSegments(newSegments: List<SponsorBlockSegment>) {
        segments = newSegments.sortedBy { it.startMs }
        lastSkippedSegment = null
        lastAutoSkippedAtMs = 0L
        unskippedUuids.clear()
        dismissedHighlightUuids.clear()
        activeHighlightUuid = null
        activeHighlightShownAtMs = 0L
    }

    fun highlightSegment(): SponsorBlockSegment? {
        return segments.firstOrNull {
            it.category == SponsorBlockCategory.POI_HIGHLIGHT || it.actionType == "poi"
        }
    }

    fun canUnskip(nowMs: Long = System.currentTimeMillis()): Boolean {
        return lastSkippedSegment != null && (nowMs - lastAutoSkippedAtMs) <= UNSKIP_DISPLAY_MS
    }

    fun markUnskipped(): Long? {
        val seg = lastSkippedSegment ?: return null
        unskippedUuids.add(seg.uuid)
        lastSkippedSegment = null
        return seg.startMs
    }

    fun dismissHighlight(uuid: String? = activeHighlightUuid) {
        if (uuid != null) {
            dismissedHighlightUuids.add(uuid)
        }
        if (uuid == null || uuid == activeHighlightUuid) {
            activeHighlightUuid = null
            activeHighlightShownAtMs = 0L
        }
    }

    fun evaluate(positionMs: Long, nowMs: Long = System.currentTimeMillis()): SkipDecision {
        if (segments.isEmpty()) return SkipDecision.None

        // First evaluate skip segments so sponsor/intro actions take precedence over highlights
        for (seg in segments) {
            if (isHighlight(seg)) continue
            if (seg.endMs <= seg.startMs + 300L) continue
            if (positionMs in seg.startMs until (seg.endMs - 300L)) {
                if (unskippedUuids.contains(seg.uuid)) continue
                return when (actionResolver(seg.category)) {
                    SponsorBlockAction.AUTO_SKIP -> {
                        lastSkippedSegment = seg
                        lastAutoSkippedAtMs = nowMs
                        unskippedUuids.add(seg.uuid)
                        SkipDecision.AutoSkip(seg, seg.endMs)
                    }

                    SponsorBlockAction.MANUAL_SKIP -> SkipDecision.ShowManualSkip(seg)

                    SponsorBlockAction.HIGHLIGHT_ONLY,
                    SponsorBlockAction.IGNORE -> SkipDecision.None
                }
            }
        }

        for (seg in segments) {
            if (!isHighlight(seg)) continue
            if (actionResolver(seg.category) == SponsorBlockAction.IGNORE) continue
            if (dismissedHighlightUuids.contains(seg.uuid)) continue
            if (positionMs >= seg.startMs) {
                dismissHighlight(seg.uuid)
                continue
            }
            if (activeHighlightUuid != seg.uuid) {
                activeHighlightUuid = seg.uuid
                activeHighlightShownAtMs = nowMs
                return SkipDecision.ShowHighlight(seg)
            }
            if ((nowMs - activeHighlightShownAtMs) < HIGHLIGHT_DISPLAY_MS) {
                return SkipDecision.ShowHighlight(seg)
            }
            dismissHighlight(seg.uuid)
            return SkipDecision.None
        }

        return SkipDecision.None
    }

    private fun isHighlight(seg: SponsorBlockSegment): Boolean {
        return seg.category == SponsorBlockCategory.POI_HIGHLIGHT || seg.actionType == "poi"
    }

    companion object {
        const val UNSKIP_DISPLAY_MS = 12_000L
        const val HIGHLIGHT_DISPLAY_MS = 8_000L
    }
}
