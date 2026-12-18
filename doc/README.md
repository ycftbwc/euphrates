# Euphrates

**Euphrates** is a soft, maintainable fork of [NewPipe](https://github.com/TeamNewPipe/NewPipe) (`v0.29.3`) that brings together the strongest community features from PipePipe, BravePipe, Tubular, and NewPipe X alongside an integrated **yt-dlp fallback extractor**, **Conscrypt TLS / DoH censorship circumvention**, and clean modular separation for easy upstream merges.

## Highlights

### YouTube & Community Enhancements
- **SponsorBlock**: Privacy-preserving SHA-256 hash-prefix segment skipping on both **YouTube** and **BiliBili** (`bsbsb.top`), supporting all 10 categories, per-category modes (Auto-skip, Manual skip, Highlight only, Off), channel whitelisting, **Unskip**, **Jump to Highlight**, and colored seekbar overlays.
- **Return YouTube Dislike (RYD)**: Restores dislike counts and optional dislike percentage share.
- **DeArrow**: Opt-in clean non-clickbait titles via SponsorBlock's branding API.
- **Original Non-Localized Titles**: Option to display original creator titles instead of auto-translated localized titles.
- **YouTube Login / Cookies**: Built-in WebView sign-in and manual cookie import (`SAPISIDHASH` + `yt-dlp` cookies support) for age-restricted or members-only videos you have access to.

### Extractor Resilience & Extended Platforms
- **Zero-Unpack Integrated `yt-dlp` Fallback (Python 3.12 + QuickJS)**:
  - Bundled at APK install time directly into `nativeLibraryDir` (`scripts/bundle_ytdlp_runtime.py`): precompiled `yt-dlp` zipapp, Python 3.12 runtime + stdlib zip, OpenSSL CA bundle, and QuickJS (`libqjs.so`) are immediately available at launch with zero startup unpacking.
  - Modes: **Automatic fallback** (runs when `NewPipeExtractor` fails), **Always prefer yt-dlp for YouTube**, or **Off**.
  - On-device **yt-dlp self-updater** supporting **Stable**, **Nightly**, and **Master** channels right inside *Settings → Content → Extractor & yt-dlp* with live percentage and remaining-MB progress in both the Settings bar and non-blocking Snackbar.
- **Native BitChute & Rumble Services + External URLs**:
  - **BitChute** (`serviceId = 5`) and **Rumble** (`serviceId = 6`) are registered alongside YouTube, SoundCloud, media.ccc.de, PeerTube, and Bandcamp inside NewPipe's native service switcher drawer with dedicated Trending kiosks, search, icons, and themes (plus automatic `yt-dlp --flat-playlist` fallback when Rumble returns HTTP 403).
  - Paste any supported external `yt-dlp` URL (`bilibili.com`, `nicovideo.jp`, `twitch.tv`, `vimeo.com`, `odysee.com`, etc.) directly into NewPipe's search bar or share intents to stream or download.

### Playback, Player UI & Danmaku
- **AV1 & VP9 Codec Preference**: Hardware/software decoder detection via `MediaCodecList` with prioritized sorting for AV1, VP9, H.264, Opus, and M4A.
- **Adjustable Maximum Playback Speed**: Configurable up to **5.0x**.
- **Player Gestures & Controls**: Swipe-to-seek with live time HUD, long-press speed boost (restores original speed on release), pinch-to-zoom, and fullscreen screen lock.
- **External Media Buttons Seek**: Option to seek forward/backward on Bluetooth/headset Next & Previous buttons instead of skipping tracks.
- **Sleep Timer**: Countdown presets (`15m`, `30m`, `45m`, `60m`, End of stream, Custom) with smooth 10-second volume fade-out.
- **Music Player Mode**: One-tap background audio mode and optional auto-enable for Music-category streams.
- **Danmaku Live Chat Overlays**: Smooth scrolling InnerTube live chat and chat replay overlays over the player with configurable opacity, font size, max lines, and quick toggle.

### Filtering, Search, Playlists & Backups
- **Content & Comment Filtering**: Hide YouTube Shorts, hide paid/members-only/upcoming streams, block keywords and `/regex/` patterns, block channels from context menus or settings, and filter comments by keywords or minimum likes.
- **Advanced Search Filters & Presets**: YouTube `sp` protobuf filter dialog (Sort order, Upload date, Type, Duration, HD, 4K, HDR, Subtitles, Creative Commons, Live) with saveable named presets.
- **Playlist & History Upgrades**: In-place search, sorting, watch history date-range filtering, **Shuffle & Play**, and **Download Entire Playlist**.
- **Scheduled Automatic Backups**: Periodic `WorkManager` SAF zip backups using NewPipe's native export format with configurable retention pruning.

### Network & Censorship Circumvention
- **Bundled Conscrypt TLS**: Optional runtime Conscrypt security provider toggle.
- **DNS-over-HTTPS (DoH)**: Built-in presets for Cloudflare (`1.1.1.1`), Quad9 (`9.9.9.9`), AdGuard DNS, or custom resolver URL.
- **HTTP / SOCKS5 Proxy & Anti-Censor Headers**: Proxy configuration and browser-grade headers for Cloudflare-protected / censored sites such as Rumble.

## Architecture & Upstream Maintenance

Euphrates is structured strictly as a **soft fork** of `TeamNewPipe/NewPipe`:
- Feature implementations live under `app/src/main/java/org/schabi/newpipe/euphrates/` alongside dedicated `euphrates_*.xml` resource files.
- Settings are integrated natively into NewPipe's own preferences hierarchy (*SponsorBlock* and *Network* at top level, codecs and gestures/Danmaku inside *Video and audio*, YouTube enhancements / filters / Extractor & `yt-dlp` inside *Content*, and *Scheduled Backups* inside *Backup and restore*) and unified into default `SharedPreferences` (with one-time migration from legacy `euphrates_prefs`) so NewPipe's native backup/restore includes Euphrates settings.
- Upstream NewPipe's Room database schema and `strings.xml` remain untouched for 100% backup compatibility and conflict-free upstream merges.
- See [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md) for the exact hook inventory and merge workflow.

## Building

All CI builds run via GitHub Actions (`.github/workflows/euphrates-ci.yml`), which runs `scripts/bundle_ytdlp_runtime.py` to populate `app/src/main/jniLibs/` before invoking Gradle:
```bash
./gradlew :app:checkDependenciesOrder :app:runCheckstyle :app:runKtlint :app:testDebugUnitTest :app:assembleRelease -PeuphratesArm64Only=true --parallel --build-cache
```
CI automatically increments `versionCode` (`-DversionCodeOverride=$((1017 + GITHUB_RUN_NUMBER))`) and signs release APKs with `app/euphrates-ci-dev.jks` by default (overrideable via `EUPHRATES_KEYSTORE_B64`, `EUPHRATES_KEYSTORE_PASSWORD`, `EUPHRATES_KEY_ALIAS`, and `EUPHRATES_KEY_PASSWORD` repository secrets) so successive builds upgrade in-place without uninstalling. Dispatching the workflow with `all_abis=true` builds signed release APKs for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal`.

## License

Euphrates is free software licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**, matching [NewPipe](LICENSE).
