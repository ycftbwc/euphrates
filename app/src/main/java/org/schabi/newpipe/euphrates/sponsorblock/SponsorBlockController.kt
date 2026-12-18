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

    fun setSegments(newSegments: List<SponsorBlockSegment>) {
        segments = newSegments.sortedBy { it.startMs }
        lastSkippedSegment = null
        lastAutoSkippedAtMs = 0L
        unskippedUuids.clear()
    }

    fun highlightSegment(): SponsorBlockSegment? {
        return segments.firstOrNull {
            it.category == SponsorBlockCategory.POI_HIGHLIGHT || it.actionType == "poi"
        }
    }

    fun canUnskip(nowMs: Long = System.currentTimeMillis()): Boolean {
        return lastSkippedSegment != null && (nowMs - lastAutoSkippedAtMs) <= 12_000L
    }

    fun markUnskipped(): Long? {
        val seg = lastSkippedSegment ?: return null
        unskippedUuids.add(seg.uuid)
        lastSkippedSegment = null
        return seg.startMs
    }

    fun evaluate(positionMs: Long): SkipDecision {
        if (segments.isEmpty()) return SkipDecision.None
        for (seg in segments) {
            if (seg.category == SponsorBlockCategory.POI_HIGHLIGHT || seg.actionType == "poi") {
                if (actionResolver(seg.category) != SponsorBlockAction.IGNORE &&
                    positionMs < seg.startMs
                ) {
                    return SkipDecision.ShowHighlight(seg)
                }
                continue
            }
            if (seg.endMs <= seg.startMs + 300L) continue
            if (positionMs in seg.startMs until (seg.endMs - 300L)) {
                if (unskippedUuids.contains(seg.uuid)) continue
                return when (actionResolver(seg.category)) {
                    SponsorBlockAction.AUTO_SKIP -> {
                        lastSkippedSegment = seg
                        lastAutoSkippedAtMs = System.currentTimeMillis()
                        unskippedUuids.add(seg.uuid)
                        SkipDecision.AutoSkip(seg, seg.endMs)
                    }

                    SponsorBlockAction.MANUAL_SKIP -> SkipDecision.ShowManualSkip(seg)

                    SponsorBlockAction.HIGHLIGHT_ONLY,
                    SponsorBlockAction.IGNORE -> SkipDecision.None
                }
            }
        }
        return SkipDecision.None
    }
}
