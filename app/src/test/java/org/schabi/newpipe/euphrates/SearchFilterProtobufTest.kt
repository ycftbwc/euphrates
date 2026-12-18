package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.filter.SearchDurationFilter
import org.schabi.newpipe.euphrates.filter.SearchFilterConfig
import org.schabi.newpipe.euphrates.filter.SearchFilterPreset
import org.schabi.newpipe.euphrates.filter.SearchFilterPresetStore
import org.schabi.newpipe.euphrates.filter.SearchFilterProtobuf
import org.schabi.newpipe.euphrates.filter.SearchResultType
import org.schabi.newpipe.euphrates.filter.SearchSortOrder
import org.schabi.newpipe.euphrates.filter.SearchUploadDate

class SearchFilterProtobufTest {
    @Test
    fun encodesStandardYouTubeSpParametersAccurately() {
        assertNull(SearchFilterProtobuf.encodeSp(SearchFilterConfig()))
        assertEquals("EgIIAg==", SearchFilterProtobuf.encodeSp(SearchFilterConfig(uploadDate = SearchUploadDate.TODAY)))
        assertEquals("EgIIAw==", SearchFilterProtobuf.encodeSp(SearchFilterConfig(uploadDate = SearchUploadDate.THIS_WEEK)))
        assertEquals("EgIYAg==", SearchFilterProtobuf.encodeSp(SearchFilterConfig(duration = SearchDurationFilter.LONG_OVER_20M)))
        assertEquals("EgIQAw==", SearchFilterProtobuf.encodeSp(SearchFilterConfig(type = SearchResultType.PLAYLIST)))
    }

    @Test
    fun injectsSpIntoYouTubeSearchPayloadAndRoundTripsPresets() {
        val cfg = SearchFilterConfig(
            sort = SearchSortOrder.VIEW_COUNT,
            uploadDate = SearchUploadDate.THIS_MONTH,
            hd = true,
            fourK = true
        )
        SearchFilterProtobuf.setActiveConfig(cfg)
        val payload = """{"context":{},"query":"kotlin"}""".toByteArray(Charsets.UTF_8)
        val injected = SearchFilterProtobuf.injectSpParamIfNeeded(
            "https://www.youtube.com/youtubei/v1/search?prettyPrint=false",
            payload
        )!!
        val bodyStr = String(injected, Charsets.UTF_8)
        assertTrue(bodyStr.contains("\"params\":\""))
        SearchFilterProtobuf.clearActiveConfig()

        val presets = listOf(SearchFilterPreset("4K Monthly", cfg))
        val json = SearchFilterPresetStore.toJson(presets)
        val restored = SearchFilterPresetStore.fromJson(json)
        assertEquals(1, restored.size)
        assertEquals("4K Monthly", restored[0].name)
        assertEquals(cfg, restored[0].config)
    }
}
