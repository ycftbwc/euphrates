# Upstream Sync Guide

Euphrates tracks `TeamNewPipe/NewPipe` (`v0.29.3`) on the `upstream` remote as a **soft fork** designed for clean merges when new NewPipe releases arrive.

## Design Rules Keeping Merges Conflict-Free
1. **Isolated Kotlin package**: All feature code lives under `app/src/main/java/org/schabi/newpipe/euphrates/`.
2. **Isolated XML resources**: All strings, arrays, preference XMLs, and layouts use `euphrates_*.xml` filenames. Upstream `strings.xml` is never edited so Weblate translation updates never conflict.
3. **Unmodified Room DB schema**: Euphrates stores its preferences in NewPipe's default `SharedPreferences` (with automatic one-time migration from legacy `euphrates_prefs`), preserving 100% Room database and settings backup/restore compatibility with NewPipe.
4. **Upstream `NewPipeExtractor` untouched**: Extended platform support (`EuphratesServices` for BitChute ID `5`, Rumble ID `6`, and Odysee ID `7`, plus `yt-dlp` fallback) wraps `ExtractorHelper`, `ServiceHelper`, and `RouterActivity` at runtime without maintaining a second extractor fork.

## Minimal Upstream Hook Points
Every touch in an upstream file is kept minimal and localized:
- `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/proguard-rules.pro`: `conscrypt-android`, `okhttp-dnsoverhttps`, `minSdk 24`, `versionCodeOverride`, ABI split properties, `useLegacyPackaging = true` + `keepDebugSymbols` for bundled `lib*.so` payloads, `dependenciesInfo` disabled.
- `app/src/main/AndroidManifest.xml`: `extractNativeLibs="true"`, `YouTubeLoginActivity` registration, expanded PeerTube default instance hosts, and BitChute/Rumble/Odysee/BiliBili intent filters in `RouterActivity`.
- `res/xml/main_settings.xml`, `res/xml/video_audio_settings.xml`, `res/xml/content_settings.xml`, `res/xml/backup_restore_settings.xml`, `settings/ContentSettingsFragment.java`, `settings/BackupRestoreSettingsFragment.java`, `settings/SettingsResourceRegistry.java`: Native settings hierarchy integration, null-safe preference tree click check, `EuphratesBackupPrefsBinder.bind(this)`, and fragment registry entries (`EuphratesSponsorBlockSettingsFragment`, `EuphratesNetworkSettingsFragment`, `EuphratesYouTubeSettingsFragment`, `EuphratesFilterSettingsFragment`, `EuphratesExtractorSettingsFragment`, `EuphratesPlaybackSettingsFragment`, `EuphratesDanmakuSettingsFragment`).
- `App.kt`: Early Conscrypt provider installation, `:acra` sender process guard, and `ScheduledBackupWorker.syncSchedule`.
- `DownloaderImpl.java`: Network builder hook (Conscrypt/DoH/Proxy), `reinitWithNetworkSettings`, YouTube auth headers, anti-censor headers, and YouTube `sp` search param injection.
- `player/helper/PlayerDataSource.java` & `us/shandian/giga/get/DownloadMission.java`: `EuphratesDataSourceFactory` wrapper/header injection (`Referer`/`Origin` for Odysee CDN playback & downloads).
- Native service switcher & custom service routing (`EuphratesServices` for BitChute ID `5`, Rumble ID `6`, and Odysee ID `7`): `util/ServiceHelper.kt`, `util/ThemeHelper.java`, `res/values/styles_services.xml`, `util/ExtractorHelper.java` (also `YtDlpFallbackExtractor.wrapGetStreamInfo`), `RouterActivity.java`, `util/NavigationHelper.java`, `util/text/InternalUrlsHandler.java`, `fragments/list/kiosk/DefaultKioskFragment.java`, `fragments/list/kiosk/KioskFragment.java`, `fragments/list/search/SearchFragment.java` (also *Advanced Filters* menu item & external `yt-dlp` URL opening), `settings/SelectKioskFragment.java`, `local/subscription/SubscriptionFragment.kt`, `local/subscription/SubscriptionsImportFragment.java`, `local/subscription/workers/SubscriptionImportWorker.kt`, `settings/tabs/Tab.java`, `error/ErrorInfo.kt`, `local/feed/service/FeedLoadManager.kt`, `fragments/detail/DescriptionFragment.java`, `player/resolver/PlaybackResolver.java`, `fragments/list/BaseListInfoFragment.java`, `fragments/list/channel/ChannelAboutFragment.java`, `fragments/list/channel/ChannelTabFragment.java`, `us/shandian/giga/ui/adapter/MissionAdapter.java`, `us/shandian/giga/get/DownloadMissionRecover.java`.
- `MainActivity.java`: `EuphratesServices` service dropdown support and `YtDlpProgressUiHelper.attach`/`detach` Snackbar lifecycle hooks.
- `util/PeertubeHelper.kt`: Curated `DEFAULT_INSTANCES` (14 verified PeerTube instances) seeded for fresh and existing installs.
- `views/ChaptersSeekBar.java`: `setSponsorBlockSegments` & `SponsorBlockSeekBarDrawer.draw`.
- `player/ui/VideoPlayerUi.java` & `player/gesture/*`: `EuphratesPlayerUiHelper` lifecycle hooks (including auto-hiding SponsorBlock highlights on tap, 8s timeout, or past-timestamp seek) & `PlayerGestureEnhancer` hooks.
- `player/helper/PlaybackParameterDialog.java`: Configurable max playback speed up to `5.0x`.
- `player/mediasession/PlayQueueNavigator.java`: Seek-instead-of-skip on external media buttons.
- `util/ListHelper.java`: `CodecPreferenceHelper` video/audio codec preference sorting.
- `fragments/detail/VideoDetailFragment.java`: `EuphratesServices` capability lookup, original title display, auto music mode, and Return YouTube Dislike count populated after upstream visibility reset.
- `info_list/InfoListAdapter.java` & `info_list/dialog/InfoItemDialog.java`: `ContentFilterEngine` filtering + quick *Block channel* entry.
- `local/playlist/LocalPlaylistFragment.java`, `local/history/StatisticsPlaylistFragment.java`, `fragments/list/playlist/PlaylistFragment.java`: Search, sort, date filtering, Shuffle & Play, and full playlist download hooks.

## Merging a New Upstream Tag
```bash
git fetch upstream --tags
git merge v0.29.x
```
Inspect any conflicts only in the hook files listed above, run `./gradlew :app:checkDependenciesOrder :app:runCheckstyle :app:runKtlint :app:testDebugUnitTest`, and commit the merge.
