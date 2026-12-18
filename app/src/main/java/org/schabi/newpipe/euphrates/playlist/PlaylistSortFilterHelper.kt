package org.schabi.newpipe.euphrates.playlist

import java.time.OffsetDateTime
import java.time.ZoneId
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.StreamStatisticsEntry

enum class PlaylistSortOption(val label: String) {
    DEFAULT("Default order"),
    TITLE_ASC("Title (A–Z)"),
    TITLE_DESC("Title (Z–A)"),
    UPLOADER_ASC("Channel (A–Z)"),
    DURATION_ASC("Shortest first"),
    DURATION_DESC("Longest first")
}

enum class HistoryDateFilter(val label: String) {
    ALL("All time"),
    TODAY("Today"),
    LAST_7_DAYS("Last 7 days"),
    LAST_30_DAYS("Last 30 days")
}

object PlaylistSortFilterHelper {
    @JvmStatic
    fun filterAndSortLocalPlaylist(
        entries: List<PlaylistStreamEntry>,
        query: String,
        sort: PlaylistSortOption
    ): List<PlaylistStreamEntry> {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.streamEntity.title.lowercase().contains(q) ||
                    it.streamEntity.uploader.lowercase().contains(q)
            }
        }
        return when (sort) {
            PlaylistSortOption.DEFAULT -> filtered

            PlaylistSortOption.TITLE_ASC -> filtered.sortedBy { it.streamEntity.title.lowercase() }

            PlaylistSortOption.TITLE_DESC -> filtered.sortedByDescending {
                it.streamEntity.title.lowercase()
            }

            PlaylistSortOption.UPLOADER_ASC -> filtered.sortedBy {
                it.streamEntity.uploader.lowercase()
            }

            PlaylistSortOption.DURATION_ASC -> filtered.sortedBy { it.streamEntity.duration }

            PlaylistSortOption.DURATION_DESC -> filtered.sortedByDescending {
                it.streamEntity.duration
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun filterAndSortHistory(
        entries: List<StreamStatisticsEntry>,
        query: String,
        sort: PlaylistSortOption,
        dateFilter: HistoryDateFilter,
        now: OffsetDateTime = OffsetDateTime.now(ZoneId.systemDefault())
    ): List<StreamStatisticsEntry> {
        val cutoff: OffsetDateTime? = when (dateFilter) {
            HistoryDateFilter.ALL -> null
            HistoryDateFilter.TODAY -> now.toLocalDate().atStartOfDay(now.offset).toOffsetDateTime()
            HistoryDateFilter.LAST_7_DAYS -> now.minusDays(7)
            HistoryDateFilter.LAST_30_DAYS -> now.minusDays(30)
        }
        val q = query.trim().lowercase()
        val filtered = entries.filter { item ->
            val dateOk = cutoff == null || !item.latestAccessDate.isBefore(cutoff)
            val queryOk = q.isEmpty() ||
                item.streamEntity.title.lowercase().contains(q) ||
                item.streamEntity.uploader.lowercase().contains(q)
            dateOk && queryOk
        }
        return when (sort) {
            PlaylistSortOption.DEFAULT -> filtered

            PlaylistSortOption.TITLE_ASC -> filtered.sortedBy { it.streamEntity.title.lowercase() }

            PlaylistSortOption.TITLE_DESC -> filtered.sortedByDescending {
                it.streamEntity.title.lowercase()
            }

            PlaylistSortOption.UPLOADER_ASC -> filtered.sortedBy {
                it.streamEntity.uploader.lowercase()
            }

            PlaylistSortOption.DURATION_ASC -> filtered.sortedBy { it.streamEntity.duration }

            PlaylistSortOption.DURATION_DESC -> filtered.sortedByDescending {
                it.streamEntity.duration
            }
        }
    }
}
