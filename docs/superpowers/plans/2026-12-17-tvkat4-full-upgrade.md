# TVKat4 Full Upgrade Implementation Plan (Phases 1–3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Upgrade TVKat4 (`v1.4.7` → `v1.5.0`) across stability/security, TV UX/IPTV features (2-column categories, favorites, search, Glide logos, EPG, custom M3U, settings), and architecture/Media3 `1.3.1` modernization while remaining smooth and reliable on Android TV 4.4 KitKat (`minSdk 19`, 1 GB RAM).

**Architecture:** Single unified Java 8 Android TV app (`minSdk 19`, `targetSdk 33`) using AndroidX Media3 `1.3.1`, singleton repositories (`ChannelRepository`, `EpgRepository`), typed `AppSettings`, API-gated TLS, `DeviceProfile`-driven playback/track defaults, and `MainActivity` decomposed into `RemoteKeyHandler`, `TouchGestureController`, `DrawerController`, and `OsdController`.

**Tech Stack:** Android Gradle Plugin `8.4.0`, Gradle `8.6`, Java 8, AndroidX AppCompat `1.4.2`, RecyclerView `1.2.1`, AndroidX Media3 `1.3.1`, Glide `4.12.0`, Gson `2.8.9`, JUnit `4.13.2`.

**Spec:** [2026-12-17-tvkat4-full-upgrade-design.md](file:///d:/LAP%20TRINH%20APP%201/TVKat4/docs/superpowers/specs/2026-12-17-tvkat4-full-upgrade-design.md)

## Global Constraints

- `minSdk 19` (Android 4.4 KitKat), `targetSdk 33`, `compileSdk 33` (or `34` if SDK 33 absent; verify against `android.jar`), Java `1.8` source/target compatibility.
- No Kotlin, no Jetpack Compose, no Room/annotation-heavy ORMs, no Media3 `1.5+` (must stay on Media3 `1.3.1` which declares `minSdkVersion="19"`).
- No API 21+ XML attributes (`android:elevation`, unguarded vector tags) in base `res/` files without AppCompat or `-v21` qualification.
- Every Glide channel logo load must cap dimensions (`override(72, 48)`), use `DiskCacheStrategy.AUTOMATIC`, and clear on recycle.
- Streaming `XmlPullParser` only for EPG XMLTV (never DOM); retain only `[now - 2h, now + 24h]` for channels present in the playlist.
- `TLSSocketFactory` keeps TLS 1.2 + SNI on API `< 24` and defaults `TRUST_ALL_MANAGER` to `true` only on API `< 24` (strict CA default on API `>= 24` with user opt-in toggle).

## Review Focus

- **KitKat TLS & Redirects on HTTPS Streams:** API 19 box loading `https://` GitHub M3U or `https://` EPG/CDN streams with modern Let's Encrypt / Cloudflare certs must succeed when `allowLegacyTls=true`, while API `>= 24` with `allowLegacyTls=false` must reject invalid/self-signed certs.
- **Software ClearKey Decryptor under Media3 `1.3.1`:** `ClearKeyDecryptingMediaSource` + `ClearKeySoftwareDecryptor` must strip `drmInitData`/`cryptoType` in both `getTrackGroups()` and `readData()`, and decrypt `AES-CTR` (`cenc`) and `AES-CBC` (`cbcs`) direct `ByteBuffer`s identically after migrating imports from `com.google.android.exoplayer2` to `androidx.media3`.
- **Large EPG XMLTV on 1 GB RAM Box:** Parsing an XMLTV stream containing 10,000+ programmes across 7 days must discard out-of-window and unmapped channels during pull-parsing so heap memory stays bounded and OSD displays accurate Now/Next times.
- **D-pad Navigation Deadlocks in 2-Column Drawer & OSD:** Pressing `DPAD_LEFT`/`DPAD_RIGHT`/`DPAD_CENTER`/`BACK` across category list, channel list, search input, OSD action buttons, and error overlay must never trap focus on non-focusable views or hijack `DPAD_LEFT` when editing text.
- **R8 Release Shrinking on Reflection & Gson Models:** Running `minifyEnabled true` must keep `Channel`, `EpgProgram`, `BackupConfig`, Media3 classes, Glide modules, and `TLSSocketFactory` SNI reflection (`setHostname`, `setUseSessionTickets`) intact.

---

## File Structure

- **Create:**
  - `app/src/main/java/com/tvkat4/tv/data/AppSettings.java` — Typed `SharedPreferences` config, recents, saved playlists, quality/surface/TLS preferences.
  - `app/src/main/java/com/tvkat4/tv/util/DeviceProfile.java` — API level & RAM detector (`isLowRamOrLegacy`, recommended resolution/buffer/surface).
  - `app/src/main/java/com/tvkat4/tv/util/AppExecutors.java` — Bounded single/fixed thread pools + main-thread handler for repository/EPG tasks.
  - `app/src/main/java/com/tvkat4/tv/model/EpgProgram.java` — Immutable EPG programme model (`channelId`, `title`, `startMs`, `stopMs`).
  - `app/src/main/java/com/tvkat4/tv/data/EpgRepository.java` — Streaming `XmlPullParser` XMLTV fetcher/parser + 24h windowed JSON cache.
  - `app/src/main/java/com/tvkat4/tv/adapter/CategoryAdapter.java` — Category item adapter (`★ Yêu thích`, `🕒 Gần đây`, `Tất cả`, M3U groups) using `bg_category_selector.xml`.
  - `app/src/main/java/com/tvkat4/tv/ui/RemoteKeyHandler.java` — Extracted D-pad, numeric tune buffer, repeat throttle, and overlay key router.
  - `app/src/main/java/com/tvkat4/tv/ui/TouchGestureController.java` — Extracted touch tap, double-tap, volume/brightness scroll, drawer fling handler.
  - `app/src/main/java/com/tvkat4/tv/ui/OsdController.java` — Extracted OSD visibility/timer, EPG Now/Next text, source badge, and source picker trigger.
  - `app/src/main/java/com/tvkat4/tv/ui/DrawerController.java` — Extracted 2-column category/channel drawer, live search filter, and D-pad focus handoff.
  - `app/src/main/java/com/tvkat4/tv/ui/SettingsActivity.java` — TV & touch Settings screen (M3U URL manager, quality, surface mode, timeout, legacy TLS, autoplay).
  - `app/src/main/res/layout/item_category.xml` & `app/src/main/res/layout/activity_settings.xml` & `app/src/main/res/drawable/ic_channel_placeholder.xml` (shape XML, API 19 safe).
  - Unit tests: `AppSettingsTest.java`, `EpgRepositoryTest.java`, `RemoteKeyHandlerTest.java`, `DeviceProfileTest.java`.
- **Modify:**
  - `app/build.gradle`, `app/proguard-rules.pro`, `app/lint.xml`
  - `app/src/main/AndroidManifest.xml` (register `SettingsActivity`)
  - `app/src/main/java/com/tvkat4/tv/TVKat4Application.java`
  - `app/src/main/java/com/tvkat4/tv/player/TLSSocketFactory.java`
  - `app/src/main/java/com/tvkat4/tv/player/ClearKeySoftwareDecryptor.java`
  - `app/src/main/java/com/tvkat4/tv/player/ClearKeyDecryptingMediaSource.java`
  - `app/src/main/java/com/tvkat4/tv/player/TVPlayerManager.java`
  - `app/src/main/java/com/tvkat4/tv/data/ChannelRepository.java`
  - `app/src/main/java/com/tvkat4/tv/util/AppErrorLogger.java`
  - `app/src/main/java/com/tvkat4/tv/adapter/ChannelAdapter.java`
  - `app/src/main/java/com/tvkat4/tv/adapter/ErrorLogAdapter.java`
  - `app/src/main/java/com/tvkat4/tv/MainActivity.java`
  - `app/src/main/res/layout/activity_main.xml`, `app/src/main/res/layout/item_channel.xml`, `app/src/main/res/values/strings.xml`
  - `README.md` and `app/src/test/java/com/tvkat4/tv/TVKat4CoreTest.java`, `ClearKeySoftwareDecryptorTest.java`
- **Delete:**
  - `TestM3uParser$1.class`, `TestM3uParser$Channel.class` (stray compiled class files in repo root)

---

### Task 1: Core Preferences, DeviceProfile, AppExecutors & ErrorLogger Thread Safety

**Files:**
- Create: `app/src/main/java/com/tvkat4/tv/data/AppSettings.java`
- Create: `app/src/main/java/com/tvkat4/tv/util/DeviceProfile.java`
- Create: `app/src/main/java/com/tvkat4/tv/util/AppExecutors.java`
- Modify: `app/src/main/java/com/tvkat4/tv/util/AppErrorLogger.java:65-78`
- Test: `app/src/test/java/com/tvkat4/tv/AppSettingsTest.java`, `app/src/test/java/com/tvkat4/tv/DeviceProfileTest.java`

**Interfaces:**
- Produces:
  - `AppSettings` (`getInstance(Context)`, `VideoQuality { AUTO, MAX_1080P, MAX_720P, MAX_480P }`, `SurfaceMode { TEXTURE_VIEW, SURFACE_VIEW }`, getters/setters for `playlistUrl`, `savedPlaylists`, `videoQuality`, `surfaceMode`, `bufferTimeoutSec`, `autoPlayLastChannel`, `allowLegacyTls`, `recordRecentChannel(String id)`, `getRecentChannelIds()`)
  - `DeviceProfile.compute(int sdkInt, boolean isLowRamDevice, int memoryClassMb)` → `DeviceProfile { boolean lowEnd; int defaultMaxWidth; int defaultMaxHeight; int defaultMaxFps; int targetBufferBytes; boolean defaultLegacyTls; }`
  - `AppExecutors.getInstance().network()`, `.disk()`, `.main()`

- [ ] **Step 1: Write failing unit tests for `DeviceProfile` and `AppSettings` logic**
  - Test `DeviceProfile.compute(19, true, 96)` returns `lowEnd=true`, `defaultMaxWidth=1280`, `defaultMaxHeight=720`, `defaultMaxFps=30`, `targetBufferBytes=12*1024*1024`, `defaultLegacyTls=true`.
  - Test `DeviceProfile.compute(30, false, 256)` returns `lowEnd=false`, `defaultMaxWidth=Integer.MAX_VALUE`, `defaultMaxFps=60`, `targetBufferBytes=24*1024*1024`, `defaultLegacyTls=false`.
  - Test `AppSettings.mergeRecentIds(List<String> existing, String newId, int maxSize)` moves `newId` to index 0 without duplicates and caps at `maxSize`.
- [ ] **Step 2: Run unit tests to verify they fail**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.DeviceProfileTest" --tests "com.tvkat4.tv.AppSettingsTest"`
  - Expected: FAIL (`cannot find symbol class DeviceProfile` / `AppSettings`)
- [ ] **Step 3: Implement `DeviceProfile`, `AppSettings`, `AppExecutors`, and fix `AppErrorLogger` `ThreadLocal<SimpleDateFormat>`**
  - Use `ThreadLocal<SimpleDateFormat>` inside `AppErrorLogger.ErrorEntry.getFormattedTime()`.
  - Keep `AppSettings` injectable with an in-memory/file or `SharedPreferences` constructor so pure JVM tests can verify recent-list & URL-history helper methods without Robolectric.
- [ ] **Step 4: Run tests to verify pass**
  - Run: `.\gradlew.bat testDebugUnitTest`
  - Expected: PASS

---

### Task 2: Selective TLS Hardening & Application Crash Handler Fix

**Files:**
- Modify: `app/src/main/java/com/tvkat4/tv/player/TLSSocketFactory.java:27-194`
- Modify: `app/src/main/java/com/tvkat4/tv/TVKat4Application.java:22-47`

**Interfaces:**
- Consumes: `AppSettings.isAllowLegacyTls()`
- Produces: `TLSSocketFactory.configureSystemTls(boolean allowPermissiveFallback)` and `TLSSocketFactory.enableTls12ForSystem()` (delegating to `configureSystemTls(Build.VERSION.SDK_INT < Build.VERSION_CODES.N)` for backward compatibility).

- [ ] **Step 1: Add `configureSystemTls(boolean allowPermissiveFallback)` in `TLSSocketFactory.java`**
  - Capture the original `defaultSSLSocketFactory` and `defaultHostnameVerifier` statically on first load.
  - When `allowPermissiveFallback == true`, apply `TLSSocketFactory` (with `TRUST_ALL_MANAGER`) + permissive `HostnameVerifier`.
  - When `allowPermissiveFallback == false`, restore the original system `SSLSocketFactory` (or TLS 1.2 wrapper using system default `TrustManager` on API `< 21`) and original `HostnameVerifier`.
- [ ] **Step 2: Update `TVKat4Application.java`**
  - Call `TLSSocketFactory.configureSystemTls(AppSettings.getInstance(this).isAllowLegacyTls())`.
  - In `UncaughtExceptionHandler`, delegate to `previousHandler` if `thread == Looper.getMainLooper().getThread()` OR `throwable instanceof Error` (so `OutOfMemoryError` isn't silently swallowed into a zombie state).
- [ ] **Step 3: Run unit tests & lint check**
  - Run: `.\gradlew.bat testDebugUnitTest`
  - Expected: PASS

---

### Task 3: Migrate ExoPlayer `2.17.1` → AndroidX Media3 `1.3.1` + Audio Focus & Adaptive `TVPlayerManager`

**Files:**
- Modify: `app/build.gradle:48-71`
- Modify: `app/lint.xml`
- Modify: `app/proguard-rules.pro`
- Modify: `app/src/main/java/com/tvkat4/tv/player/ClearKeySoftwareDecryptor.java`
- Modify: `app/src/main/java/com/tvkat4/tv/player/ClearKeyDecryptingMediaSource.java`
- Modify: `app/src/main/java/com/tvkat4/tv/player/TVPlayerManager.java`
- Modify: `app/src/main/res/layout/activity_main.xml:12-18` (`StyledPlayerView` → `androidx.media3.ui.PlayerView`)
- Modify: `app/src/main/java/com/tvkat4/tv/MainActivity.java:26,47`
- Modify: `app/src/test/java/com/tvkat4/tv/TVKat4CoreTest.java`, `ClearKeySoftwareDecryptorTest.java`

**Interfaces:**
- Consumes: `AppSettings`, `DeviceProfile`
- Produces:
  - `TVPlayerManager.StreamSourceOption { int index; String label; String url; boolean isPrimary; }`
  - `TVPlayerManager.getAvailableSources()`, `getCurrentSourceIndex()`, `getCurrentSourceLabel()`, `switchToSource(int index)`
  - `TVPlayerManager.applySettings(AppSettings settings)` (updates track selector max size/fps, timeout, legacy TLS)
  - `TVPlayerManager.PlayerCallback.onSourceChanged(String sourceLabel, int sourceIndex, int totalSources)`

- [ ] **Step 1: Update `app/build.gradle` & `proguard-rules.pro`**
  - Replace `exoplayer-*:2.17.1` with `androidx.media3:media3-{exoplayer,exoplayer-hls,exoplayer-dash,exoplayer-rtsp,ui,common,datasource}:1.3.1`.
  - Enable `minifyEnabled true` and `shrinkResources true` in `release` buildType; add Media3, Gson (`@SerializedName` & `com.tvkat4.tv.model.**`), and `TLSSocketFactory` keep rules in `proguard-rules.pro`.
- [ ] **Step 2: Migrate `ClearKeySoftwareDecryptor`, `ClearKeyDecryptingMediaSource`, and tests to `androidx.media3.*`**
  - Update imports (`C`, `Format`, `FormatHolder`, `DecoderInputBuffer`, `CryptoInfo`, `CompositeMediaSource`, `MediaPeriod`, `SampleStream`, `ExoTrackSelection`, `DrmSessionManager`, `MimeTypes`).
  - Annotate Media3 unstable API usages with `@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)`.
- [ ] **Step 3: Upgrade `TVPlayerManager` with Audio Focus, `DeviceProfile` track/buffer config, and manual source switching**
  - Configure `AudioAttributes` (`C.USAGE_MEDIA`, `C.AUDIO_CONTENT_TYPE_MOVIE`) with `setAudioAttributes(audioAttributes, true)` for automatic Audio Focus handling.
  - Apply `DeviceProfile` + `AppSettings.getVideoQuality()` to `DefaultTrackSelector` and `DefaultLoadControl`.
  - Expose `getAvailableSources()` and `switchToSource(int index)` + notify `PlayerCallback.onSourceChanged(...)`.
  - Update `StyledPlayerView` → `PlayerView` in `activity_main.xml` and `MainActivity.java`.
- [ ] **Step 4: Run full unit test suite (including `ClearKeySoftwareDecryptorTest` & `TVKat4CoreTest`)**
  - Run: `.\gradlew.bat testDebugUnitTest`
  - Expected: PASS

---

### Task 4: Singleton `ChannelRepository` + Remote Backup JSON + URL/Metadata Helpers

**Files:**
- Modify: `app/src/main/java/com/tvkat4/tv/data/ChannelRepository.java`
- Modify: `app/src/test/java/com/tvkat4/tv/TVKat4CoreTest.java`

**Interfaces:**
- Consumes: `AppSettings`, `AppExecutors`, `TLSSocketFactory`
- Produces:
  - `ChannelRepository.getInstance(Context)` (singleton; keep `parseM3uWithDefaultBackups` static helper for tests)
  - `ChannelRepository.getEpgUrl()` (parsed from `#EXTM3U url-tvg="..."`)
  - `ChannelRepository.getCategories()` (ordered list of non-empty group names)
  - `ChannelRepository.filterChannels(String category, String query, boolean favoritesOnly, List<String> recentIds)`
  - `ChannelRepository.syncChannelsFromUrl(String url, OnChannelsUpdatedListener listener)` (supports user custom M3U URLs & validates before replacing cache)
  - `ChannelRepository.loadRemoteBackupsIfConfigured(String backupConfigUrl)` (merges remote JSON map `{ "VTV1": ["https://..."] }` over built-in defaults)

- [ ] **Step 1: Write failing unit tests in `TVKat4CoreTest.java`**
  - Test `parseM3uHeaderEpgUrl("#EXTM3U url-tvg=\"https://lichphatsong.io.vn/epg.xml\"")` returns `"https://lichphatsong.io.vn/epg.xml"`.
  - Test `filterChannels` with Vietnamese accent-insensitive query `"vinh long"` matches `"THVL1"` / `"Vĩnh Long"`.
  - Test `parseBackupMapJson` merges remote backup URLs without breaking existing fallback entries.
- [ ] **Step 2: Run unit tests to verify failure**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.TVKat4CoreTest"`
  - Expected: FAIL
- [ ] **Step 3: Refactor `ChannelRepository` to singleton + `AppExecutors` + EPG URL extraction + remote backup JSON + filtering**
  - Ensure thread-safe snapshot copies and explicit `removeOnChannelsUpdatedListener(listener)` to prevent Activity leaks.
- [ ] **Step 4: Run `TVKat4CoreTest`**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.TVKat4CoreTest"`
  - Expected: PASS

---

### Task 5: Streaming XMLTV EPG Repository (`EpgRepository` & `EpgProgram`)

**Files:**
- Create: `app/src/main/java/com/tvkat4/tv/model/EpgProgram.java`
- Create: `app/src/main/java/com/tvkat4/tv/data/EpgRepository.java`
- Test: `app/src/test/java/com/tvkat4/tv/EpgRepositoryTest.java`

**Interfaces:**
- Produces:
  - `EpgProgram(String channelId, String title, long startMs, long stopMs)` + `formatTimeRange()`
  - `EpgRepository.getInstance(Context)`
  - `EpgRepository.parseXmltvStream(InputStream is, Set<String> targetChannelIds, long windowStartMs, long windowEndMs)` → `Map<String, List<EpgProgram>>`
  - `EpgRepository.syncIfNeeded(String epgUrl, Set<String> channelIds)`
  - `EpgRepository.getNowAndNext(String channelId, long nowMs)` → `NowNextPair { EpgProgram now; EpgProgram next; }`

- [ ] **Step 1: Write failing tests in `EpgRepositoryTest.java`**
  - Test XMLTV timestamp parsing (`"20261217200000 +0700"` and `"20261217130000 UTC"`).
  - Test streaming parser filters out programmes for unknown channel IDs and outside `[windowStartMs, windowEndMs]`.
  - Test `getNowAndNext` returns correct `now` and `next` programmes at a given timestamp.
- [ ] **Step 2: Run test to verify it fails**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.EpgRepositoryTest"`
  - Expected: FAIL
- [ ] **Step 3: Implement `EpgProgram` and `EpgRepository` using `XmlPullParser` + 4h TTL JSON cache**
  - Support `.gz` / `Content-Encoding: gzip` transparently via `GZIPInputStream`.
  - Use `AppExecutors.getInstance().network()` and bounded memory (max 12 programmes per channel in window).
- [ ] **Step 4: Run `EpgRepositoryTest`**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.EpgRepositoryTest"`
  - Expected: PASS

---

### Task 6: 2-Column Drawer, Glide Channel Logos, DiffUtil Adapters & Search UI

**Files:**
- Create: `app/src/main/res/layout/item_category.xml`
- Create: `app/src/main/res/drawable/ic_channel_placeholder.xml`
- Create: `app/src/main/java/com/tvkat4/tv/adapter/CategoryAdapter.java`
- Modify: `app/src/main/java/com/tvkat4/tv/adapter/ChannelAdapter.java`
- Modify: `app/src/main/java/com/tvkat4/tv/adapter/ErrorLogAdapter.java`
- Modify: `app/src/main/res/layout/item_channel.xml`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `Channel`, `CategoryAdapter.CategoryItem { String key; String label; int count; }`
- Produces:
  - `ChannelAdapter` (`ListAdapter<Channel, ViewHolder>` with `DiffUtil.ItemCallback`, loads `logoUrl` via Glide `override(72, 48)` + `DecodeFormat.PREFER_RGB_565` on API `< 23`).
  - `CategoryAdapter` (`ListAdapter<CategoryItem, ViewHolder>`).
  - Updated `activity_main.xml`: 2-column Drawer (`rv_categories` + `et_channel_search` + `rv_channels` + focusable `btn_drawer_settings` & `btn_drawer_logs`), OSD EPG Now/Next `TextView`s (`tv_osd_epg_now`, `tv_osd_epg_next`), OSD source pill (`tv_osd_source`), and focusable OSD buttons (`btn_osd_source`, `btn_osd_settings`, etc.).

- [ ] **Step 1: Create `ic_channel_placeholder.xml`, `item_category.xml`, and update `item_channel.xml` with logo `ImageView` (API 19 safe)**
- [ ] **Step 2: Implement `CategoryAdapter`, migrate `ChannelAdapter` & `ErrorLogAdapter` to `ListAdapter`/`DiffUtil`, and integrate Glide logo loading**
- [ ] **Step 3: Update `activity_main.xml` & `strings.xml` for 2-column Drawer, Search bar, EPG Now/Next, Source button, and Settings button**
- [ ] **Step 4: Compile debug resources & run tests**
  - Run: `.\gradlew.bat compileDebugJavaWithJavac testDebugUnitTest`
  - Expected: PASS

---

### Task 7: Decompose `MainActivity` into `RemoteKeyHandler`, `TouchGestureController`, `OsdController`, `DrawerController`

**Files:**
- Create: `app/src/main/java/com/tvkat4/tv/ui/RemoteKeyHandler.java`
- Create: `app/src/main/java/com/tvkat4/tv/ui/TouchGestureController.java`
- Create: `app/src/main/java/com/tvkat4/tv/ui/OsdController.java`
- Create: `app/src/main/java/com/tvkat4/tv/ui/DrawerController.java`
- Modify: `app/src/main/java/com/tvkat4/tv/MainActivity.java`
- Test: `app/src/test/java/com/tvkat4/tv/RemoteKeyHandlerTest.java`

**Interfaces:**
- Produces:
  - `RemoteKeyHandler(Callbacks)` with pure key-routing & numeric buffer state machine testable in JVM without Android Activity inflation.
  - `OsdController`, `DrawerController`, `TouchGestureController` with clean `release()` / `destroy()` methods.

- [ ] **Step 1: Write failing unit tests in `RemoteKeyHandlerTest.java`**
  - Test numeric key accumulation (`1`, `4` → `"14"`), `BACK` cancels pending number buffer before closing drawer/opening exit dialog, `DPAD_LEFT` closes drawer only when focus is on category column or drawer edge, `DPAD_UP`/`DOWN` switches channels when drawer & OSD focus are closed.
- [ ] **Step 2: Run `RemoteKeyHandlerTest` to verify failure**
  - Run: `.\gradlew.bat testDebugUnitTest --tests "com.tvkat4.tv.RemoteKeyHandlerTest"`
  - Expected: FAIL
- [ ] **Step 3: Implement `RemoteKeyHandler`, `TouchGestureController`, `OsdController`, `DrawerController` and wire them in `MainActivity.java`**
  - Add source-switcher dialog (`showSourcePickerDialog`) triggered from OSD `Nguồn phát`.
  - Ensure `MainActivity.onDestroy()` unregisters `ChannelRepository` & `EpgRepository` listeners and cleans up handlers.
- [ ] **Step 4: Run tests**
  - Run: `.\gradlew.bat testDebugUnitTest`
  - Expected: PASS

---

### Task 8: `SettingsActivity` (Custom M3U Playlist, Quality, Surface, Buffer Timeout, Legacy TLS)

**Files:**
- Create: `app/src/main/res/layout/activity_settings.xml`
- Create: `app/src/main/java/com/tvkat4/tv/ui/SettingsActivity.java`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/java/com/tvkat4/tv/MainActivity.java` (open `SettingsActivity` with result code to re-apply settings / reload playlist)

- [ ] **Step 1: Create `activity_settings.xml` (landscape TV D-pad + touch friendly ScrollView with focusable option rows)**
- [ ] **Step 2: Implement `SettingsActivity.java`**
  - Custom M3U URL editor + history list + "Kiểm tra & Tải ngay" + "Khôi phục mặc định".
  - Cycle selectors for Video Quality (`Auto` / `1080p` / `720p` / `480p`), Surface Mode (`TextureView` / `SurfaceView`), Buffer Timeout (`10s` / `15s` / `20s`), Auto-play last channel, and Allow Legacy HTTPS (`TLSSocketFactory.configureSystemTls`).
  - Persist via `AppSettings` and return `RESULT_OK` with extras indicating whether playlist or surface changed.
- [ ] **Step 3: Register `SettingsActivity` in `AndroidManifest.xml` and handle `ActivityResult` in `MainActivity`**
- [ ] **Step 4: Compile & run unit tests**
  - Run: `.\gradlew.bat assembleDebug testDebugUnitTest lint`
  - Expected: PASS

---

### Task 9: Final Cleanup, Documentation Sync, and Release Verification

**Files:**
- Delete: `TestM3uParser$1.class`, `TestM3uParser$Channel.class`
- Modify: `app/build.gradle` (`versionCode 14`, `versionName "1.5.0"`)
- Modify: `README.md`

- [ ] **Step 1: Delete stray root `.class` files and bump version to `1.5.0` (`versionCode 14`)**
- [ ] **Step 2: Update `README.md` to accurately describe `v1.5.0` features, D-pad/category drawer controls, EPG, custom M3U, and KitKat compatibility**
- [ ] **Step 3: Run full verification suite (`testDebugUnitTest`, `assembleDebug`, `assembleRelease`, `lint`)**
  - Run: `.\gradlew.bat clean testDebugUnitTest assembleDebug assembleRelease lint`
  - Expected: All unit tests PASS, debug & R8-shrunk release APKs build cleanly, `lint` passes with 0 errors.

---

## Self-Review

1. **Spec coverage:**
   - Phase 1 (TLS selective, Audio Focus, adaptive TrackSelector, Remote backup JSON, Crash handler, ErrorLogger SimpleDateFormat, R8 release, cleanup): Covered by Tasks 1, 2, 3, 4, 9.
   - Phase 2 (2-column Category + Favorites + Recent Drawer, Glide logos, accent-insensitive Search, Source switcher, Streaming XMLTV EPG, Custom M3U & Settings): Covered by Tasks 3, 4, 5, 6, 7, 8.
   - Phase 3 (Media3 `1.3.1` migration, `MainActivity` decomposition, `DiffUtil` adapters, expanded tests): Covered by Tasks 3, 6, 7.
2. **Step scan & type consistency:** Every interface name (`AppSettings`, `DeviceProfile`, `AppExecutors`, `EpgProgram`, `EpgRepository`, `ChannelRepository.getInstance`, `TLSSocketFactory.configureSystemTls`, `TVPlayerManager.StreamSourceOption`, `RemoteKeyHandler`) matches across tasks.
3. **Review Focus coverage:** All 5 Review Focus risks (KitKat TLS, ClearKey under Media3 `1.3.1`, bounded EPG parsing, D-pad focus routing, R8 rules) are directly tied to tasks and tests.
