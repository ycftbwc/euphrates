package org.schabi.newpipe.euphrates.filter

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.ByteArrayOutputStream
import okio.ByteString.Companion.toByteString

enum class SearchSortOrder(val protoValue: Int?, val label: String) {
    RELEVANCE(null, "Relevance"),
    UPLOAD_DATE(2, "Upload date"),
    VIEW_COUNT(3, "View count"),
    RATING(1, "Rating")
}

enum class SearchUploadDate(val protoValue: Int?, val label: String) {
    ANY(null, "Any time"),
    LAST_HOUR(1, "Last hour"),
    TODAY(2, "Today"),
    THIS_WEEK(3, "This week"),
    THIS_MONTH(4, "This month"),
    THIS_YEAR(5, "This year")
}

enum class SearchResultType(val protoValue: Int?, val label: String) {
    ANY(null, "All"),
    VIDEO(1, "Video"),
    CHANNEL(2, "Channel"),
    PLAYLIST(3, "Playlist"),
    MOVIE(4, "Movie")
}

enum class SearchDurationFilter(val protoValue: Int?, val label: String) {
    ANY(null, "Any duration"),
    SHORT_UNDER_4M(1, "Under 4 minutes"),
    LONG_OVER_20M(2, "Over 20 minutes"),
    MEDIUM_4_TO_20M(3, "4–20 minutes")
}

data class SearchFilterConfig(
    val sort: SearchSortOrder = SearchSortOrder.RELEVANCE,
    val uploadDate: SearchUploadDate = SearchUploadDate.ANY,
    val type: SearchResultType = SearchResultType.ANY,
    val duration: SearchDurationFilter = SearchDurationFilter.ANY,
    val hd: Boolean = false,
    val subtitles: Boolean = false,
    val creativeCommons: Boolean = false,
    val live: Boolean = false,
    val fourK: Boolean = false,
    val hdr: Boolean = false
) {
    fun isEmpty(): Boolean {
        return sort == SearchSortOrder.RELEVANCE &&
            uploadDate == SearchUploadDate.ANY &&
            type == SearchResultType.ANY &&
            duration == SearchDurationFilter.ANY &&
            !hd && !subtitles && !creativeCommons && !live && !fourK && !hdr
    }
}

object SearchFilterProtobuf {
    @Volatile
    var activeConfig: SearchFilterConfig = SearchFilterConfig()
        private set

    @JvmStatic
    fun setActiveConfig(config: SearchFilterConfig) {
        activeConfig = config
    }

    @JvmStatic
    fun clearActiveConfig() {
        activeConfig = SearchFilterConfig()
    }

    fun activeSpParam(): String? = encodeSp(activeConfig)

    fun encodeSp(config: SearchFilterConfig): String? {
        if (config.isEmpty()) return null
        val root = ByteArrayOutputStream()

        config.sort.protoValue?.let { writeVarintField(root, 1, it) }

        val nested = ByteArrayOutputStream()
        config.uploadDate.protoValue?.let { writeVarintField(nested, 1, it) }
        config.type.protoValue?.let { writeVarintField(nested, 2, it) }
        config.duration.protoValue?.let { writeVarintField(nested, 3, it) }
        if (config.hd) writeVarintField(nested, 4, 1)
        if (config.subtitles) writeVarintField(nested, 5, 1)
        if (config.creativeCommons) writeVarintField(nested, 6, 1)
        if (config.live) writeVarintField(nested, 8, 1)
        if (config.fourK) writeVarintField(nested, 14, 1)
        if (config.hdr) writeVarintField(nested, 25, 1)

        val nestedBytes = nested.toByteArray()
        if (nestedBytes.isNotEmpty()) {
            writeBytesField(root, 2, nestedBytes)
        }
        val out = root.toByteArray()
        if (out.isEmpty()) return null
        return out.toByteString().base64()
    }

    @JvmStatic
    fun injectSpParamIfNeeded(url: String, dataToSend: ByteArray?): ByteArray? {
        if (dataToSend == null || !url.contains("/youtubei/v1/search")) return dataToSend
        val sp = activeSpParam() ?: return dataToSend
        return injectSpIntoJsonBody(dataToSend, sp)
    }

    internal fun injectSpIntoJsonBody(dataToSend: ByteArray, sp: String): ByteArray {
        return runCatching {
            val obj = JsonParser.`object`().from(String(dataToSend, Charsets.UTF_8))
            obj["params"] = sp
            JsonWriter.string().`object`(obj).done().toByteArray(Charsets.UTF_8)
        }.getOrDefault(dataToSend)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Int) {
        writeVarint(out, fieldNumber shl 3)
        writeVarint(out, value)
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, bytes: ByteArray) {
        writeVarint(out, (fieldNumber shl 3) or 2)
        writeVarint(out, bytes.size)
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, v: Int) {
        var value = v
        while ((value and 0x7F.inv()) != 0) {
            out.write((value and 0x7F) or 0x80)
            value = value ushr 7
        }
        out.write(value and 0x7F)
    }
}
