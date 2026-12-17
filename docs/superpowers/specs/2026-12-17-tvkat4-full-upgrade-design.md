# TVKat4 Full Upgrade Design Specification (Phases 1–3)

**Date:** 2026-12-17  
**Target Version:** `1.5.0` (`versionCode 14`)  
**Hard Constraint:** Must run reliably and smoothly on **Android TV 4.4 KitKat (`minSdk 19`, 1 GB RAM, Dalvik MultiDex)** as well as modern Android TV / Google TV devices (`compileSdk 34`, `targetSdk 33`).

---

## 1. Intent & Goals

Upgrade TVKat4 across all three tiers identified in the codebase audit:
1. **Stability, Security & Release Readiness (Phase 1):** Fix global TLS trust bypass on modern Android while preserving KitKat compatibility, add proper Audio Focus handling, adapt video quality limits to device capabilities, externalize backup streams, harden crash/log handling, and enable R8 release shrinking.
2. **TV User Experience & IPTV Features (Phase 2):** Transform the flat 520-channel drawer into a fast D-pad-friendly 2-column Category + Channel drawer with Favorites, Recent channels, accent-insensitive Vietnamese search, Glide channel logos, manual source switching, XMLTV EPG ("Now / Next" on OSD), custom M3U playlist management, and a TV Settings screen.
3. **Architecture & Player Modernization (Phase 3):** Upgrade ExoPlayer `2.17.1` to **AndroidX Media3 `1.3.1`** (which preserves `minSdk 19` support), decompose the 990-line `MainActivity` into focused controllers/presenter, replace `notifyDataSetChanged()` with `DiffUtil` / `ListAdapter`, and expand unit test coverage.

### Non-Goals & Anti-Goals
- **No Kotlin / Jetpack Compose rewrite:** Keep the codebase in clean Java 8 to preserve fast builds, minimal APK size, and low MultiDex method count on Android 4.4 Dalvik.
- **No Room / heavy ORM:** Avoid annotation-generated SQLite boilerplate; keep an indexed in-memory repository backed by atomic JSON/M3U file caches and `SharedPreferences`.
- **No Media3 `1.5+`:** Media3 `1.5+` drops API 19. Media3 `1.3.1` is verified `<uses-sdk android:minSdkVersion="19" />` and already cached locally.
- **No broken KitKat HTTPS:** Do not strip TLS 1.2 / SNI support on API `< 24`, or KitKat boxes will fail to load HTTPS M3U sources and streams.

---

## 2. Architecture Decisions

| Decision | Chosen Approach | Why (KitKat + Maintainability) |
|---|---|---|
| Player Engine | Single unified APK (`minSdk 19`) on **AndroidX Media3 `1.3.1`** | Verified API 19 support; modern `androidx.media3` APIs; zero duplicate flavor maintenance. |
| Data & EPG Storage | Singleton `ChannelRepository` + `EpgRepository` with `XmlPullParser` streaming & 24h window filter | Prevents OOM on 1 GB RAM boxes by discarding past/far-future EPG programmes during stream parse. |
| Concurrency & Lifecycle | Shared `AppExecutors` + `MainActivity` decomposed into `RemoteKeyHandler`, `TouchGestureController`, `OsdController`, `DrawerController` | Eliminates ad-hoc `new Thread()` leaks and makes `MainActivity` small, readable, and testable. |
| TLS Strategy | API-gated TLS (`API < 24` defaults to TLS 1.2 + permissive fallback; `API >= 24` defaults to strict system CA with optional user toggle for legacy IPTV hosts) | Fixes MITM vulnerability on modern Android without breaking KitKat TV boxes. |
| Adaptive Playback | `DeviceProfile` inspects `SDK_INT` & `ActivityManager.isLowRamDevice()` / `memoryClass` | KitKat/1 GB RAM boxes stay capped at `720p@30fps` & `12 MB` buffer; stronger devices unlock `1080p+/60fps`. |

---

## 3. Component Design

### 3.1 Phase 1 — Core Hardening & Build Hygiene
- **`AppSettings` (`com.tvkat4.tv.data.AppSettings`)**: Typed wrapper around `SharedPreferences("TVKat4_Prefs")`. Stores:
  - `playlistUrl` (default `ChannelRepository.DEFAULT_SOURCE_URL`), `savedPlaylists` (JSON array)
  - `videoQuality` (`AUTO`, `MAX_1080P`, `MAX_720P`, `MAX_480P`)
  - `surfaceMode` (`TEXTURE_VIEW`, `SURFACE_VIEW`)
  - `bufferTimeoutSec` (`10`, `15`, `20`; default `15`)
  - `autoPlayLastChannel` (boolean, default `true`)
  - `allowLegacyTls` (boolean; default `true` if `Build.VERSION.SDK_INT < 24`, else `false`)
  - `recentChannelIds` (ordered bounded list, max 15)
- **`TLSSocketFactory` (`com.tvkat4.tv.player.TLSSocketFactory`)**:
  - `configureSystemTls(boolean allowPermissiveFallback)`: always enables TLS 1.2 + SNI on `SSLSocket` for API `< 24`; only installs `TRUST_ALL_MANAGER` & permissive `HostnameVerifier` when `allowPermissiveFallback` is `true` (default on API `< 24`, user-opt-in on API `>= 24`). Resets to default `SSLContext` / `HttpsURLConnection.getDefaultHostnameVerifier()` when toggled off.
- **`TVKat4Application`**:
  - Initializes `AppSettings`, applies `TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls())`, installs `UncaughtExceptionHandler` that records crashes via `AppErrorLogger` and delegates **all** fatal `Error`s (e.g., `OutOfMemoryError`) as well as main-thread uncaught exceptions to `previousHandler` rather than silently leaving a corrupted process.
- **`AppErrorLogger`**:
  - Replace per-call `new SimpleDateFormat(...)` in `ErrorEntry.getFormattedTime()` with a `ThreadLocal<SimpleDateFormat>` for thread safety and zero allocation churn while scrolling logs.
- **Release & Repo Hygiene**:
  - Enable `minifyEnabled true` and `shrinkResources true` in `app/build.gradle` `release` buildType; add Gson `@SerializedName` / model keep rules in `proguard-rules.pro`.
  - Remove stray root `.class` files (`TestM3uParser$1.class`, `TestM3uParser$Channel.class`).
  - Update `README.md` to reflect `v1.5.0` controls and features.

### 3.2 Phase 2 — TV UX, Logos, Search, EPG, Custom M3U & Settings
- **2-Column Channel Drawer (`activity_main.xml`, `DrawerController`, `CategoryAdapter`, `ChannelAdapter`)**:
  - Categories column (`148dp` wide):
    1. `★ Yêu thích` (count)
    2. `🕒 Gần đây` (count)
    3. `Tất cả kênh` (count)
    4. Dynamic `group-title` groups from loaded playlist sorted by `ChannelRepository.getGroupPriority()`.
  - Channel column (`300dp` wide):
    - Top header row with quick Search trigger (`🔍 Tìm kênh`), Playlist/Settings button (`⚙`), and Logs button (`📋`) — all `android:focusable="true"` with explicit `nextFocus*` attributes for D-pad.
    - `RecyclerView` using `ChannelAdapter` (`ListAdapter<Channel, ViewHolder>` + `DiffUtil`).
    - Each row (`item_channel.xml`) shows: channel number badge, **Glide logo thumbnail (`32dp x 22dp`, `RGB_565`, `DiskCacheStrategy.AUTOMATIC`)**, channel name, LIVE/PLAYING badge, and favorite star.
  - D-pad navigation:
    - Opening Drawer focuses the active channel in the channel column.
    - Pressing `DPAD_LEFT` from the channel column moves focus to the active category in the category column; pressing `DPAD_LEFT` again (or `BACK`) closes the Drawer.
    - Pressing `DPAD_RIGHT` from the category column moves focus back into the channel list.
- **Vietnamese Accent-Insensitive Search**:
  - Inline `EditText` / search bar at top of Drawer (or lightweight overlay input) filtering channels live by number or `normalizeWithWordSpaces(name)` (so `"vinh long"` matches `"THVL1 - Vĩnh Long"`, `"vtv3"` matches `"VTV3 HD"`).
- **OSD & Source Switcher**:
  - Make OSD action buttons (`Danh sách`, `Trước`, `Sau`, `Tỷ lệ`, `Nguồn phát`, `Yêu thích`, `Cài đặt`, `Nhật ký`) **focusable via D-pad** when OSD is shown (`DPAD_DOWN` or tapping/clicking focuses OSD bar; interacting resets auto-hide timer).
  - Display **active stream source label** (`Luồng chính` / `Dự phòng 1/N`) and **EPG Now / Next** lines on OSD.
  - Clicking `Nguồn phát` opens a D-pad-friendly dialog listing all URLs for the current channel so the user can manually switch primary/backup streams.
- **XMLTV EPG Engine (`com.tvkat4.tv.data.EpgRepository` & `EpgProgram`)**:
  - `ChannelRepository` parses `url-tvg="..."` from `#EXTM3U` line (`P_URL_TVG`) and exposes `getEpgUrl()`.
  - `EpgRepository` downloads XMLTV (supporting plain `.xml` and `.xml.gz` via `GZIPInputStream` if URL ends with `.gz` or `Content-Encoding: gzip`), parses via `XmlPullParser` in streaming mode:
    - Keeps only programmes whose `channel` attribute matches a `tvg-id` in the active channel list (or normalized match) AND whose `stopMs > now - 2h` and `startMs < now + 24h`.
    - Caches compacted JSON (`epg_cache.json`) with a 4-hour freshness TTL so KitKat devices don't re-download or re-parse on every launch.
- **Remote Backup Config (`backup_sources.json` support)**:
  - `ChannelRepository` keeps `buildDefaultBackupMap()` as built-in fallback and also checks optional remote/cached `backup_sources.json` if configured, merging verified backup URLs cleanly.
- **Settings Screen (`com.tvkat4.tv.ui.SettingsActivity`)**:
  - TV D-pad + touch friendly settings list:
    - Nguồn danh sách kênh (M3U URL hiện tại, chọn từ lịch sử hoặc nhập URL mới + nút "Khôi phục mặc định" + kiểm tra tải thử trước khi áp dụng).
    - Chất lượng video tối đa (`Tự động theo máy`, `1080p Full HD`, `720p HD`, `480p SD`).
    - Chế độ render video (`TextureView — mượt giao diện`, `SurfaceView — tiết kiệm RAM`).
    - Thời gian chờ luồng (`10s`, `15s`, `20s`).
    - Tự động phát kênh cuối khi mở app (`Bật / Tắt`).
    - Tương thích HTTPS cũ (`Allow Legacy TLS` — mặc định Bật trên Android 4.4–6.0).

### 3.3 Phase 3 — Media3 `1.3.1` Migration & `MainActivity` Decomposition
- **Media3 `1.3.1` Migration**:
  - Replace `com.google.android.exoplayer:exoplayer-*:2.17.1` with:
    - `androidx.media3:media3-exoplayer:1.3.1`
    - `androidx.media3:media3-exoplayer-hls:1.3.1`
    - `androidx.media3:media3-exoplayer-dash:1.3.1`
    - `androidx.media3:media3-exoplayer-rtsp:1.3.1`
    - `androidx.media3:media3-ui:1.3.1`
    - `androidx.media3:media3-common:1.3.1`
    - `androidx.media3:media3-datasource:1.3.1`
  - Update `StyledPlayerView` → `androidx.media3.ui.PlayerView`.
  - Update `ClearKeySoftwareDecryptor` and `ClearKeyDecryptingMediaSource` imports to `androidx.media3.*` (`Format`, `DecoderInputBuffer`, `CryptoInfo`, `CompositeMediaSource`, `MediaPeriod`, `SampleStream`, `ExoTrackSelection`, `DrmSessionManager`).
  - Update `TVPlayerManager`:
    - Configure `AudioAttributes` (`C.USAGE_MEDIA`, `C.AUDIO_CONTENT_TYPE_MOVIE`) with `handleAudioFocus = true`.
    - Apply `DeviceProfile` + `AppSettings` for `DefaultTrackSelector` and `DefaultLoadControl`.
    - Support `rtmp://` gracefully (clear error/fallback if RTMP extension isn't bundled, or allow `DefaultMediaSourceFactory` to handle RTSP/HLS/DASH/progressive).
- **Decomposition of `MainActivity`**:
  - Extract `RemoteKeyHandler` (pure logic + callback interface, unit-testable).
  - Extract `TouchGestureController` (volume/brightness/double-tap/fling gestures).
  - Extract `DrawerController` (2-column category/channel filtering, search, focus handoff).
  - Extract `OsdController` (OSD visibility, timer, EPG now/next binding, source badge).
  - `MainActivity` shrinks from ~990 lines to ~300 lines acting strictly as Activity lifecycle & wiring coordinator.

---

## 4. Verification & KitKat Safety Checklist

1. Every new XML drawable/layout avoids API-21+ attributes (`elevation`, vector drawables without compat, `android:foreground` on non-FrameLayout) unless guarded by `-v21` or AppCompat.
2. Glide image loads on `item_channel.xml` use bounded small pixel dimensions (`override(72, 48)`), `DiskCacheStrategy.AUTOMATIC`, and `DecodeFormat.PREFER_RGB_565` on API `< 23`.
3. `EpgRepository` never loads full XML into DOM (`DocumentBuilder`); uses streaming `XmlPullParser` and filters by active channel IDs + 24h time window.
4. All core logic (`ChannelRepository`, `EpgRepository`, `ClearKeySoftwareDecryptor`, `AppErrorLogger`, `AppSettings`, `RemoteKeyHandler`, `DeviceProfile`) is covered by JVM JUnit 4 unit tests.
