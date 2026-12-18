package org.schabi.newpipe.euphrates.sponsorblock

enum class SponsorBlockAction {
    AUTO_SKIP,
    MANUAL_SKIP,
    HIGHLIGHT_ONLY,
    IGNORE
}

enum class SponsorBlockCategory(
    val apiKey: String,
    val displayName: String,
    val colorInt: Int,
    val defaultAction: SponsorBlockAction
) {
    SPONSOR("sponsor", "Sponsor", 0xFF00D400.toInt(), SponsorBlockAction.AUTO_SKIP),
    SELF_PROMO("selfpromo", "Self-Promo", 0xFFFFFF00.toInt(), SponsorBlockAction.AUTO_SKIP),
    INTERACTION("interaction", "Interaction", 0xFFCC00FF.toInt(), SponsorBlockAction.MANUAL_SKIP),
    INTRO("intro", "Intro", 0xFF00FFFF.toInt(), SponsorBlockAction.MANUAL_SKIP),
    OUTRO("outro", "Outro", 0xFF0202ED.toInt(), SponsorBlockAction.MANUAL_SKIP),
    PREVIEW("preview", "Preview/Recap", 0xFF008FD6.toInt(), SponsorBlockAction.MANUAL_SKIP),
    FILLER("filler", "Filler", 0xFF7300FF.toInt(), SponsorBlockAction.HIGHLIGHT_ONLY),
    MUSIC_OFFTOPIC(
        "music_offtopic",
        "Non-Music",
        0xFFFF9900.toInt(),
        SponsorBlockAction.AUTO_SKIP
    ),
    POI_HIGHLIGHT("poi_highlight", "Highlight", 0xFFFF1684.toInt(), SponsorBlockAction.HIGHLIGHT_ONLY),
    EXCLUSIVE_ACCESS(
        "exclusive_access",
        "Exclusive Access",
        0xFF008A5C.toInt(),
        SponsorBlockAction.HIGHLIGHT_ONLY
    );

    companion object {
        fun fromApiKey(key: String): SponsorBlockCategory? {
            return entries.firstOrNull { it.apiKey == key }
        }
    }
}

data class SponsorBlockSegment(
    val uuid: String,
    val category: SponsorBlockCategory,
    val startMs: Long,
    val endMs: Long,
    val actionType: String = "skip"
)
