# Upstream Sync Guide

Euphrates tracks `TeamNewPipe/NewPipe` (`v0.29.3`) on the `upstream` remote as a **soft fork** designed for clean merges when new NewPipe releases arrive.

## Design Rules Keeping Merges Conflict-Free
1. **Isolated Kotlin package**: All feature code lives under `app/src/main/java/org/schabi/newpipe/euphrates/`.
2. **Isolated XML resources**: All strings, arrays, preference XMLs, and layouts use `euphrates_*.xml` filenames. Upstream `strings.xml` is never edited so Weblate translation updates never conflict.
3. **Unmodified Room DB schema**: Euphrates stores its preferences and presets in `euphrates_prefs`, preserving 100% database backup/restore compatibility with NewPipe.
4. **Upstream `NewPipeExtractor` untouched**: Extended platform support (`yt-dlp`, BitChute, Rumble) and fallback extraction wrap `ExtractorHelper.getStreamInfo` and `RouterActivity` at runtime without maintaining a second extractor fork.

## Minimal Upstream Hook Points
Every touch in an upstream file is annotated with `// [Euphrates]`:
- `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/proguard-rules.pro`: `conscrypt-android`, `okhttp-dnsoverhttps`, `youtubedl-android`, `minSdk 24`, ABI split properties, `dependenciesInfo` disabled.
- `app/src/main/AndroidManifest.xml`: `YouTubeLoginActivity` registration + BitChute/Rumble/BiliBili intent filters in `RouterActivity`.
- `app/src/main/res/xml/main_settings.xml` & `SettingsResourceRegistry.java`: Top-level Euphrates settings entry & fragment registry.
- `App.kt`: Early Conscrypt provider installation & `ScheduledBackupWorker.syncSchedule`.
- `DownloaderImpl.java`: Network builder hook (Conscrypt/DoH/Proxy), `reinitWithNetworkSettings`, YouTube auth headers, anti-censor headers, and YouTube `sp` search param injection.
- `util/ExtractorHelper.java`: `YtDlpFallbackExtractor.wrapGetStreamInfo` in `getStreamInfo`.
- `RouterActivity.java`: Fallback routing for `YtDlpUrlHelper.isSupportedExternalUrl`.
- `MainActivity.java`: *More Platforms* navigation drawer item.
- `views/ChaptersSeekBar.java`: `setSponsorBlockSegments` & `SponsorBlockSeekBarDrawer.draw`.
- `player/ui/VideoPlayerUi.java` & `player/gesture/*`: `EuphratesPlayerUiHelper` lifecycle hooks & `PlayerGestureEnhancer` hooks.
- `player/helper/PlaybackParameterDialog.java`: Configurable max playback speed up to `5.0x`.
- `player/mediasession/PlayQueueNavigator.java`: Seek-instead-of-skip on external media buttons.
- `util/ListHelper.java`: `CodecPreferenceHelper` video/audio codec preference sorting.
- `fragments/detail/VideoDetailFragment.java`: RYD dislikes, original title display, and auto music mode.
- `info_list/InfoListAdapter.java` & `info_list/dialog/InfoItemDialog.java`: `ContentFilterEngine` filtering + quick *Block channel* entry.
- `fragments/list/search/SearchFragment.java`: *Advanced Filters* menu item (`SearchFilterDialog`).
- `local/playlist/LocalPlaylistFragment.java`, `local/history/StatisticsPlaylistFragment.java`, `fragments/list/playlist/PlaylistFragment.java`: Search, sort, date filtering, Shuffle & Play, and full playlist download hooks.

## Merging a New Upstream Tag
```bash
git fetch upstream --tags
git merge v0.29.x
```
Inspect any conflicts only in the hook files listed above, run `./gradlew :app:checkDependenciesOrder :app:runCheckstyle :app:runKtlint :app:testDebugUnitTest`, and commit the merge.
