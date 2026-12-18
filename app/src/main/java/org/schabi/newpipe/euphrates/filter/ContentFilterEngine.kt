package org.schabi.newpipe.euphrates.filter

import android.content.Context
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class ContentFilterRules(
    val hideShorts: Boolean = false,
    val hidePaid: Boolean = false,
    val blockedKeywords: List<String> = emptyList(),
    val blockedChannels: Set<String> = emptySet(),
    val commentBlockedKeywords: List<String> = emptyList(),
    val commentMinLikes: Int = 0
)

object ContentFilterEngine {
    @JvmStatic
    fun filterInfoItems(context: Context?, items: List<InfoItem>): List<InfoItem> {
        if (context == null || items.isEmpty()) return items
        val rules = ContentFilterRules(
            hideShorts = EuphratesPrefs.isHideShortsEnabled(context),
            hidePaid = EuphratesPrefs.isHidePaidEnabled(context),
            blockedKeywords = EuphratesPrefs.getBlockedKeywords(context),
            blockedChannels = EuphratesPrefs.getBlockedChannels(context),
            commentBlockedKeywords = EuphratesPrefs.getCommentBlockedKeywords(context),
            commentMinLikes = EuphratesPrefs.getCommentMinLikes(context)
        )
        return filterItems(items, rules)
    }

    fun filterItems(items: List<InfoItem>, rules: ContentFilterRules): List<InfoItem> {
        if (items.isEmpty()) return items
        if (!rules.hideShorts && !rules.hidePaid &&
            rules.blockedKeywords.isEmpty() && rules.blockedChannels.isEmpty() &&
            rules.commentBlockedKeywords.isEmpty() && rules.commentMinLikes <= 0
        ) {
            return items
        }
        return items.filter { shouldKeep(it, rules) }
    }

    fun shouldKeep(item: InfoItem, rules: ContentFilterRules): Boolean {
        return when (item) {
            is StreamInfoItem -> shouldKeepStream(item, rules)
            is ChannelInfoItem -> shouldKeepChannel(item, rules)
            is CommentsInfoItem -> shouldKeepComment(item, rules)
            else -> !matchesKeyword(item.name.orEmpty(), rules.blockedKeywords)
        }
    }

    private fun shouldKeepStream(item: StreamInfoItem, rules: ContentFilterRules): Boolean {
        if (rules.hideShorts) {
            if (item.isShortFormContent || item.url.orEmpty().contains("/shorts/")) {
                return false
            }
        }
        if (rules.hidePaid) {
            val availability = runCatching { item.contentAvailability }.getOrNull()
            if (availability == ContentAvailability.PAID ||
                availability == ContentAvailability.MEMBERSHIP ||
                availability == ContentAvailability.UPCOMING
            ) {
                return false
            }
        }
        if (matchesBlockedChannel(item.uploaderName, item.uploaderUrl, rules.blockedChannels)) {
            return false
        }
        if (matchesKeyword(item.name.orEmpty(), rules.blockedKeywords) ||
            matchesKeyword(item.uploaderName.orEmpty(), rules.blockedKeywords)
        ) {
            return false
        }
        return true
    }

    private fun shouldKeepChannel(item: ChannelInfoItem, rules: ContentFilterRules): Boolean {
        if (matchesBlockedChannel(item.name, item.url, rules.blockedChannels)) return false
        if (matchesKeyword(item.name.orEmpty(), rules.blockedKeywords)) return false
        return true
    }

    private fun shouldKeepComment(item: CommentsInfoItem, rules: ContentFilterRules): Boolean {
        if (rules.commentMinLikes > 0 && item.likeCount in 0 until rules.commentMinLikes) {
            return false
        }
        if (matchesBlockedChannel(item.uploaderName, item.uploaderUrl, rules.blockedChannels)) {
            return false
        }
        val text = runCatching { item.commentText?.content }.getOrNull().orEmpty()
        if (matchesKeyword(text, rules.commentBlockedKeywords) ||
            matchesKeyword(item.uploaderName.orEmpty(), rules.commentBlockedKeywords)
        ) {
            return false
        }
        return true
    }

    internal fun matchesBlockedChannel(
        name: String?,
        url: String?,
        blocked: Set<String>
    ): Boolean {
        if (blocked.isEmpty()) return false
        val nameLower = name?.trim()?.lowercase().orEmpty()
        val urlLower = url?.trim()?.lowercase().orEmpty()
        return blocked.any { entry ->
            (nameLower.isNotEmpty() && nameLower == entry) ||
                (urlLower.isNotEmpty() && urlLower.contains(entry))
        }
    }

    internal fun matchesKeyword(text: String, patterns: List<String>): Boolean {
        if (text.isBlank() || patterns.isEmpty()) return false
        for (raw in patterns) {
            val p = raw.trim()
            if (p.isEmpty()) continue
            if (p.length >= 2 && p.startsWith("/") && p.endsWith("/")) {
                val regexBody = p.substring(1, p.length - 1)
                val matched = runCatching {
                    Regex(regexBody, RegexOption.IGNORE_CASE).containsMatchIn(text)
                }.getOrDefault(false)
                if (matched) return true
            } else if (text.contains(p, ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
