package org.schabi.newpipe.euphrates.filter

import android.content.Context
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

data class SearchFilterPreset(
    val name: String,
    val config: SearchFilterConfig
)

object SearchFilterPresetStore {
    fun loadPresets(context: Context): List<SearchFilterPreset> {
        return fromJson(EuphratesPrefs.getSearchPresetsJson(context))
    }

    fun savePreset(context: Context, name: String, config: SearchFilterConfig) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        val current = loadPresets(context).filterNot { it.name.equals(cleaned, ignoreCase = true) }
        val updated = current + SearchFilterPreset(cleaned, config)
        EuphratesPrefs.setSearchPresetsJson(context, toJson(updated))
    }

    fun deletePreset(context: Context, name: String) {
        val updated = loadPresets(context).filterNot { it.name == name }
        EuphratesPrefs.setSearchPresetsJson(context, toJson(updated))
    }

    fun toJson(presets: List<SearchFilterPreset>): String {
        val writer = JsonWriter.string().array()
        for (p in presets) {
            val c = p.config
            writer.`object`()
                .value("name", p.name)
                .value("sort", c.sort.name)
                .value("uploadDate", c.uploadDate.name)
                .value("type", c.type.name)
                .value("duration", c.duration.name)
                .value("hd", c.hd)
                .value("subtitles", c.subtitles)
                .value("cc", c.creativeCommons)
                .value("live", c.live)
                .value("fourK", c.fourK)
                .value("hdr", c.hdr)
                .end()
        }
        return writer.end().done()
    }

    fun fromJson(json: String): List<SearchFilterPreset> = runCatching {
        val arr = JsonParser.array().from(json)
        val out = ArrayList<SearchFilterPreset>(arr.size)
        for (i in 0 until arr.size) {
            val o = arr.getObject(i, null) ?: continue
            val name = o.getString("name", "").trim()
            if (name.isEmpty()) continue
            val cfg = SearchFilterConfig(
                sort = enumOrDefault(o.getString("sort", ""), SearchSortOrder.RELEVANCE),
                uploadDate = enumOrDefault(o.getString("uploadDate", ""), SearchUploadDate.ANY),
                type = enumOrDefault(o.getString("type", ""), SearchResultType.ANY),
                duration = enumOrDefault(o.getString("duration", ""), SearchDurationFilter.ANY),
                hd = o.getBoolean("hd", false),
                subtitles = o.getBoolean("subtitles", false),
                creativeCommons = o.getBoolean("cc", false),
                live = o.getBoolean("live", false),
                fourK = o.getBoolean("fourK", false),
                hdr = o.getBoolean("hdr", false)
            )
            out.add(SearchFilterPreset(name, cfg))
        }
        out
    }.getOrElse { emptyList() }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, fallback: T): T {
        return enumValues<T>().firstOrNull { it.name == raw } ?: fallback
    }
}
