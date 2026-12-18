package org.schabi.newpipe.euphrates.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

object EuphratesPrefs {
    const val PREFS_NAME = "euphrates_prefs"
    private const val KEY_MIGRATED_V1 = "euphrates_prefs_migrated_v1"

    @Volatile
    private var migrated = false
    private val migrationLock = Any()

    const val KEY_SB_ENABLED = "euphrates_sb_enabled"
    const val KEY_SB_BILIBILI = "euphrates_sb_bilibili"
    const val KEY_SB_API_URL = "euphrates_sb_api_url"
    const val KEY_SB_WHITELIST = "euphrates_sb_whitelist"
    const val KEY_SB_CAT_PREFIX = "euphrates_sb_cat_"

    const val KEY_RYD_ENABLED = "euphrates_ryd_enabled"
    const val KEY_RYD_PERCENTAGE = "euphrates_ryd_percentage"
    const val KEY_DEARROW_ENABLED = "euphrates_dearrow_enabled"
    const val KEY_ORIGINAL_TITLES = "euphrates_original_titles"
    const val KEY_YT_COOKIES = "euphrates_yt_cookies"

    const val KEY_YTDLP_MODE = "euphrates_ytdlp_mode"
    const val KEY_YTDLP_CHANNEL = "euphrates_ytdlp_channel"

    const val KEY_HIDE_SHORTS = "euphrates_hide_shorts"
    const val KEY_HIDE_PAID = "euphrates_hide_paid"
    const val KEY_BLOCKED_KEYWORDS = "euphrates_blocked_keywords"
    const val KEY_BLOCKED_CHANNELS = "euphrates_blocked_channels"
    const val KEY_COMMENT_KEYWORDS = "euphrates_comment_keywords"
    const val KEY_COMMENT_MIN_LIKES = "euphrates_comment_min_likes"

    const val KEY_VIDEO_CODEC = "euphrates_video_codec"
    const val KEY_AUDIO_CODEC = "euphrates_audio_codec"
    const val KEY_MAX_SPEED = "euphrates_max_speed"
    const val KEY_LONG_PRESS_SPEED = "euphrates_long_press_speed"
    const val KEY_LONG_PRESS_MULTIPLIER = "euphrates_long_press_multiplier"
    const val KEY_SWIPE_SEEK = "euphrates_swipe_seek"
    const val KEY_PINCH_ZOOM = "euphrates_pinch_zoom"
    const val KEY_SCREEN_LOCK = "euphrates_screen_lock"
    const val KEY_MEDIA_BTN_SEEK = "euphrates_media_btn_seek"
    const val KEY_MUSIC_MODE_AUTO = "euphrates_music_mode_auto"
    const val KEY_DANMAKU_ENABLED = "euphrates_danmaku_enabled"
    const val KEY_DANMAKU_OPACITY = "euphrates_danmaku_opacity"
    const val KEY_DANMAKU_TEXT_SIZE = "euphrates_danmaku_text_size"
    const val KEY_DANMAKU_MAX_LINES = "euphrates_danmaku_max_lines"

    const val KEY_CONSCRYPT_ENABLED = "euphrates_conscrypt_enabled"
    const val KEY_DOH_PROVIDER = "euphrates_doh_provider"
    const val KEY_DOH_CUSTOM_URL = "euphrates_doh_custom_url"
    const val KEY_PROXY_TYPE = "euphrates_proxy_type"
    const val KEY_PROXY_HOST = "euphrates_proxy_host"
    const val KEY_PROXY_PORT = "euphrates_proxy_port"
    const val KEY_CENSOR_BYPASS = "euphrates_censor_bypass"

    const val KEY_BACKUP_ENABLED = "euphrates_backup_enabled"
    const val KEY_BACKUP_INTERVAL_DAYS = "euphrates_backup_interval_days"
    const val KEY_BACKUP_RETENTION = "euphrates_backup_retention"
    const val KEY_BACKUP_FOLDER_URI = "euphrates_backup_folder_uri"
    const val KEY_SEARCH_PRESETS_JSON = "euphrates_search_presets_json"

    @JvmStatic
    fun prefs(context: Context): SharedPreferences {
        val appCtx = context.applicationContext
        val def = PreferenceManager.getDefaultSharedPreferences(appCtx)
        migrateLegacyIfNeeded(appCtx, def)
        return def
    }

    private fun migrateLegacyIfNeeded(appCtx: Context, def: SharedPreferences) {
        if (migrated || def.getBoolean(KEY_MIGRATED_V1, false)) {
            migrated = true
            return
        }
        synchronized(migrationLock) {
            if (migrated || def.getBoolean(KEY_MIGRATED_V1, false)) {
                migrated = true
                return
            }
            val legacy = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all
            val editor = def.edit()
            for ((key, value) in legacy) {
                if (def.contains(key)) continue
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)

                    is Int -> editor.putInt(key, value)

                    is Long -> editor.putLong(key, value)

                    is Float -> editor.putFloat(key, value)

                    is String -> editor.putString(key, value)

                    is Set<*> -> editor.putStringSet(
                        key,
                        value.filterIsInstance<String>().toSet()
                    )
                }
            }
            editor.putBoolean(KEY_MIGRATED_V1, true)
            editor.apply()
            migrated = true
        }
    }

    @JvmStatic
    fun isSponsorBlockEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SB_ENABLED, true)
    }

    @JvmStatic
    fun isSponsorBlockBilibiliEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SB_BILIBILI, true)
    }

    @JvmStatic
    fun getSponsorBlockApiUrl(context: Context): String {
        return prefs(context).getString(KEY_SB_API_URL, "https://sponsor.ajay.app")
            ?.trim()?.trimEnd('/')?.ifEmpty { "https://sponsor.ajay.app" }
            ?: "https://sponsor.ajay.app"
    }

    @JvmStatic
    fun getSponsorBlockCategoryAction(
        context: Context,
        apiKey: String,
        defaultAction: String
    ): String {
        return prefs(context).getString(KEY_SB_CAT_PREFIX + apiKey, defaultAction) ?: defaultAction
    }

    @JvmStatic
    fun getSponsorBlockWhitelistedChannels(context: Context): Set<String> {
        return parseLines(prefs(context).getString(KEY_SB_WHITELIST, "") ?: "")
    }

    @JvmStatic
    fun isRydEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_RYD_ENABLED, true)
    }

    @JvmStatic
    fun isRydPercentageEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_RYD_PERCENTAGE, false)
    }

    @JvmStatic
    fun isDeArrowEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_DEARROW_ENABLED, false)
    }

    @JvmStatic
    fun isOriginalTitlesEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_ORIGINAL_TITLES, false)
    }

    @JvmStatic
    fun getYouTubeCookies(context: Context): String {
        return prefs(context).getString(KEY_YT_COOKIES, "")?.trim() ?: ""
    }

    @JvmStatic
    fun setYouTubeCookies(context: Context, cookies: String) {
        prefs(context).edit().putString(KEY_YT_COOKIES, cookies.trim()).apply()
    }

    @JvmStatic
    fun getYtDlpMode(context: Context): String {
        return prefs(context).getString(KEY_YTDLP_MODE, "AUTO") ?: "AUTO"
    }

    @JvmStatic
    fun getYtDlpChannel(context: Context): String {
        return prefs(context).getString(KEY_YTDLP_CHANNEL, "STABLE") ?: "STABLE"
    }

    @JvmStatic
    fun isYtDlpNightly(context: Context): Boolean {
        return getYtDlpChannel(context) == "NIGHTLY"
    }

    @JvmStatic
    fun isHideShortsEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_HIDE_SHORTS, false)
    }

    @JvmStatic
    fun isHidePaidEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_HIDE_PAID, false)
    }

    @JvmStatic
    fun getBlockedKeywords(context: Context): List<String> {
        return parseLineList(prefs(context).getString(KEY_BLOCKED_KEYWORDS, "") ?: "")
    }

    @JvmStatic
    fun getBlockedChannels(context: Context): Set<String> {
        return parseLines(prefs(context).getString(KEY_BLOCKED_CHANNELS, "") ?: "")
    }

    @JvmStatic
    fun addBlockedChannel(context: Context, channelEntry: String) {
        val cleaned = channelEntry.trim()
        if (cleaned.isEmpty()) return
        val current = prefs(context).getString(KEY_BLOCKED_CHANNELS, "") ?: ""
        val lines = parseLineList(current).toMutableList()
        if (lines.none { it.equals(cleaned, ignoreCase = true) }) {
            lines.add(cleaned)
            prefs(context).edit().putString(KEY_BLOCKED_CHANNELS, lines.joinToString("\n")).apply()
        }
    }

    @JvmStatic
    fun getCommentBlockedKeywords(context: Context): List<String> {
        return parseLineList(prefs(context).getString(KEY_COMMENT_KEYWORDS, "") ?: "")
    }

    @JvmStatic
    fun getCommentMinLikes(context: Context): Int {
        return parseIntPref(prefs(context), KEY_COMMENT_MIN_LIKES, 0).coerceAtLeast(0)
    }

    @JvmStatic
    fun getPreferredVideoCodec(context: Context): String {
        return prefs(context).getString(KEY_VIDEO_CODEC, "AUTO") ?: "AUTO"
    }

    @JvmStatic
    fun getPreferredAudioCodec(context: Context): String {
        return prefs(context).getString(KEY_AUDIO_CODEC, "AUTO") ?: "AUTO"
    }

    @JvmStatic
    fun getMaxPlaybackSpeed(context: Context): Double {
        return (prefs(context).getString(KEY_MAX_SPEED, "3.0")?.toDoubleOrNull() ?: 3.0)
            .coerceIn(1.5, 5.0)
    }

    @JvmStatic
    fun isLongPressSpeedEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_LONG_PRESS_SPEED, true)
    }

    @JvmStatic
    fun getLongPressSpeedMultiplier(context: Context): Float {
        return (prefs(context).getString(KEY_LONG_PRESS_MULTIPLIER, "2.0")?.toFloatOrNull() ?: 2.0f)
            .coerceIn(1.25f, 5.0f)
    }

    @JvmStatic
    fun isSwipeToSeekEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SWIPE_SEEK, true)
    }

    @JvmStatic
    fun isPinchToZoomEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PINCH_ZOOM, true)
    }

    @JvmStatic
    fun isScreenLockEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SCREEN_LOCK, true)
    }

    @JvmStatic
    fun isExternalMediaButtonSeekEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_MEDIA_BTN_SEEK, false)
    }

    @JvmStatic
    fun isMusicModeAutoEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_MUSIC_MODE_AUTO, false)
    }

    @JvmStatic
    fun isDanmakuEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_DANMAKU_ENABLED, true)
    }

    @JvmStatic
    fun setDanmakuEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DANMAKU_ENABLED, enabled).apply()
    }

    @JvmStatic
    fun getDanmakuOpacity(context: Context): Int {
        return prefs(context).getInt(KEY_DANMAKU_OPACITY, 85).coerceIn(20, 100)
    }

    @JvmStatic
    fun getDanmakuTextSizeSp(context: Context): Int {
        return parseIntPref(prefs(context), KEY_DANMAKU_TEXT_SIZE, 16).coerceIn(10, 32)
    }

    @JvmStatic
    fun getDanmakuMaxLines(context: Context): Int {
        return parseIntPref(prefs(context), KEY_DANMAKU_MAX_LINES, 8).coerceIn(2, 20)
    }

    @JvmStatic
    fun isConscryptEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CONSCRYPT_ENABLED, false)
    }

    @JvmStatic
    fun getDohProvider(context: Context): String {
        return prefs(context).getString(KEY_DOH_PROVIDER, "OFF") ?: "OFF"
    }

    @JvmStatic
    fun getDohCustomUrl(context: Context): String {
        return prefs(context).getString(KEY_DOH_CUSTOM_URL, "")?.trim() ?: ""
    }

    @JvmStatic
    fun getProxyType(context: Context): String {
        return prefs(context).getString(KEY_PROXY_TYPE, "NONE") ?: "NONE"
    }

    @JvmStatic
    fun getProxyHost(context: Context): String {
        return prefs(context).getString(KEY_PROXY_HOST, "")?.trim() ?: ""
    }

    @JvmStatic
    fun getProxyPort(context: Context): Int {
        return parseIntPref(prefs(context), KEY_PROXY_PORT, 1080).coerceIn(1, 65535)
    }

    @JvmStatic
    fun isCensorshipCircumventionEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CENSOR_BYPASS, false)
    }

    @JvmStatic
    fun isScheduledBackupEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_BACKUP_ENABLED, false)
    }

    @JvmStatic
    fun getBackupIntervalDays(context: Context): Int {
        return parseIntPref(prefs(context), KEY_BACKUP_INTERVAL_DAYS, 7).coerceIn(1, 90)
    }

    @JvmStatic
    fun getBackupRetentionCount(context: Context): Int {
        return parseIntPref(prefs(context), KEY_BACKUP_RETENTION, 5).coerceIn(1, 50)
    }

    @JvmStatic
    fun getBackupFolderUri(context: Context): String {
        return prefs(context).getString(KEY_BACKUP_FOLDER_URI, "")?.trim() ?: ""
    }

    @JvmStatic
    fun setBackupFolderUri(context: Context, uri: String) {
        prefs(context).edit().putString(KEY_BACKUP_FOLDER_URI, uri.trim()).apply()
    }

    @JvmStatic
    fun getSearchPresetsJson(context: Context): String {
        return prefs(context).getString(KEY_SEARCH_PRESETS_JSON, "[]") ?: "[]"
    }

    @JvmStatic
    fun setSearchPresetsJson(context: Context, json: String) {
        prefs(context).edit().putString(KEY_SEARCH_PRESETS_JSON, json).apply()
    }

    private fun parseIntPref(prefs: SharedPreferences, key: String, fallback: Int): Int {
        return try {
            prefs.getInt(key, fallback)
        } catch (_: ClassCastException) {
            prefs.getString(key, null)?.toIntOrNull() ?: fallback
        }
    }

    private fun parseLineList(raw: String): List<String> {
        return raw.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun parseLines(raw: String): Set<String> {
        return parseLineList(raw).map { it.lowercase() }.toSet()
    }
}
