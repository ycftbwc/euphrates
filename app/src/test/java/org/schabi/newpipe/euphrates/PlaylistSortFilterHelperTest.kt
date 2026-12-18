package org.schabi.newpipe.euphrates

import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.euphrates.playlist.HistoryDateFilter
import org.schabi.newpipe.euphrates.playlist.PlaylistSortFilterHelper
import org.schabi.newpipe.euphrates.playlist.PlaylistSortOption
import org.schabi.newpipe.extractor.stream.StreamType

class PlaylistSortFilterHelperTest {
    private fun stream(id: Long, title: String, uploader: String, dur: Long) = StreamEntity(
        uid = id,
        serviceId = 0,
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        streamType = StreamType.VIDEO_STREAM,
        duration = dur,
        uploader = uploader
    )

    @Test
    fun searchesAndSortsLocalPlaylist() {
        val e1 = PlaylistStreamEntry(stream(1, "Zebra Guide", "Alpha", 120), 0, 1, 0)
        val e2 = PlaylistStreamEntry(stream(2, "Alpha Intro", "Beta", 300), 0, 2, 1)
        val e3 = PlaylistStreamEntry(stream(3, "Kotlin Alpha", "Gamma", 60), 0, 3, 2)

        val filtered = PlaylistSortFilterHelper.filterAndSortLocalPlaylist(
            listOf(e1, e2, e3),
            "alpha",
            PlaylistSortOption.DURATION_ASC
        )
        assertEquals(listOf(3L, 1L, 2L), filtered.map { it.streamId })

        val titleDesc = PlaylistSortFilterHelper.filterAndSortLocalPlaylist(
            listOf(e1, e2, e3),
            "",
            PlaylistSortOption.TITLE_DESC
        )
        assertEquals(listOf(1L, 3L, 2L), titleDesc.map { it.streamId })
    }

    @Test
    fun filtersWatchHistoryByDateRangeAndQuery() {
        val now = OffsetDateTime.of(2026, 12, 18, 12, 0, 0, 0, ZoneOffset.UTC)
        val today = StreamStatisticsEntry(stream(1, "Today", "Ch1", 60), 0, 1, now.minusHours(2), 1)
        val week = StreamStatisticsEntry(stream(2, "Week", "Ch1", 90), 0, 2, now.minusDays(3), 2)
        val old = StreamStatisticsEntry(stream(3, "Old", "Ch2", 180), 0, 3, now.minusDays(45), 3)

        val onlyToday = PlaylistSortFilterHelper.filterAndSortHistory(
            listOf(today, week, old),
            "",
            PlaylistSortOption.DEFAULT,
            HistoryDateFilter.TODAY,
            now
        )
        assertEquals(listOf(1L), onlyToday.map { it.streamId })

        val last7 = PlaylistSortFilterHelper.filterAndSortHistory(
            listOf(today, week, old),
            "",
            PlaylistSortOption.DEFAULT,
            HistoryDateFilter.LAST_7_DAYS,
            now
        )
        assertEquals(listOf(1L, 2L), last7.map { it.streamId })
    }
}
