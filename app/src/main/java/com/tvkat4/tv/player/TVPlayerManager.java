package com.tvkat4.tv.player;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager;
import androidx.media3.exoplayer.drm.FrameworkMediaDrm;
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.AspectRatioFrameLayout.ResizeMode;
import androidx.media3.ui.PlayerView;

import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.util.AppErrorLogger;
import com.tvkat4.tv.util.DeviceProfile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

@OptIn(markerClass = UnstableApi.class)
public class TVPlayerManager {

    private static final String TAG = "TVPlayerManager";
    public static final String DEFAULT_USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 10; TV Box Build/QP1A.190711.020)";

    public enum AspectRatioMode {
        FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT, "Vừa màn hình (16:9 Fit)"),
        FILL(AspectRatioFrameLayout.RESIZE_MODE_FILL, "Tràn toàn màn hình (Fill)"),
        ZOOM(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Phóng to cắt viền (Zoom)"),
        FIXED_WIDTH(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH, "Tỷ lệ chuẩn 4:3");

        @ResizeMode
        private final int resizeMode;
        private final String label;

        AspectRatioMode(@ResizeMode int resizeMode, String label) {
            this.resizeMode = resizeMode;
            this.label = label;
        }

        @ResizeMode
        public int getResizeMode() {
            return resizeMode;
        }

        public String getLabel() {
            return label;
        }
    }

    public static final class StreamSourceOption {
        public final int index; // -1 = primary, >=0 = backup index
        public final String label;
        public final String url;

        public StreamSourceOption(int index, String label, String url) {
            this.index = index;
            this.label = label;
            this.url = url;
        }
    }

    public interface PlayerCallback {
        void onBuffering(boolean isBuffering);
        void onPlaying();
        void onError(String message, boolean canRetry);
        void onVideoResolutionChanged(int width, int height);
        void onSourceChanged(String sourceLabel, int sourcePosition, int totalSources);
    }

    private final Context context;
    private final AppSettings appSettings;
    private final DeviceProfile deviceProfile;
    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private PlayerView playerView;
    private PlayerCallback callback;
    private Channel currentChannel;
    private int currentBackupIndex = -1;
    private boolean forceSoftwareClearKey = false;
    private boolean isPaused = false;
    private long activeTimeoutMs = 15000L;
    private AspectRatioMode currentAspectRatio = AspectRatioMode.FILL;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private DataSource.Factory dataSourceFactory;

    private final Runnable bufferTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isPaused && player != null && player.getPlaybackState() == Player.STATE_BUFFERING) {
                Log.w(TAG, "Stream buffering timeout, triggering backup failover/retry");
                recordPlaybackLog("Quá thời gian tải luồng (" + (activeTimeoutMs / 1000) + " giây)",
                        "Hết thời gian chờ khi tải luồng", null);
                handlePlaybackFailure();
            }
        }
    };

    private final Runnable backupRetryRunnable = this::playCurrentStream;

    public TVPlayerManager(Context context) {
        this.context = context.getApplicationContext();
        this.appSettings = AppSettings.getInstance(this.context);
        this.deviceProfile = appSettings.getDeviceProfile();
        TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls());
        initHttpDataSource();
    }

    private void initHttpDataSource() {
        this.dataSourceFactory = buildHttpDataSourceFactory(DEFAULT_USER_AGENT, null);
    }

    private static DataSource.Factory buildHttpDataSourceFactory(String userAgent, String referrer) {
        String effectiveUa = (userAgent != null && !userAgent.trim().isEmpty()) ? userAgent.trim() : DEFAULT_USER_AGENT;
        DefaultHttpDataSource.Factory factory = new DefaultHttpDataSource.Factory()
                .setUserAgent(effectiveUa)
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(15000)
                .setAllowCrossProtocolRedirects(true);
        if (referrer != null && !referrer.trim().isEmpty()) {
            factory.setDefaultRequestProperties(Collections.singletonMap("Referer", referrer.trim()));
        }
        return factory;
    }

    public void attachPlayerView(PlayerView view, PlayerCallback callback) {
        this.playerView = view;
        this.callback = callback;
        if (player == null) {
            initPlayer();
        } else if (playerView != null) {
            playerView.setPlayer(player);
            playerView.setResizeMode(currentAspectRatio.getResizeMode());
            playerView.setUseController(false);
        }
    }

    public void rebindPlayerView(PlayerView newView) {
        PlayerView oldView = this.playerView;
        this.playerView = newView;
        if (player != null) {
            PlayerView.switchTargetView(player, oldView, newView);
        }
        if (newView != null) {
            newView.setResizeMode(currentAspectRatio.getResizeMode());
            newView.setUseController(false);
        }
    }

    private void initPlayer() {
        if (player != null) {
            player.release();
        }

        DefaultBandwidthMeter bandwidthMeter = new DefaultBandwidthMeter.Builder(context).build();

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        deviceProfile.minBufferMs,
                        deviceProfile.maxBufferMs,
                        deviceProfile.bufferForPlaybackMs,
                        deviceProfile.bufferForPlaybackAfterRebufferMs
                )
                .setTargetBufferBytes(deviceProfile.targetBufferBytes)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();

        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(context)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setEnableDecoderFallback(true);

        DefaultMediaSourceFactory mediaSourceFactory = new DefaultMediaSourceFactory(dataSourceFactory);

        trackSelector = new DefaultTrackSelector(context);
        applyTrackSelectorQuality();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();

        player = new ExoPlayer.Builder(context, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setBandwidthMeter(bandwidthMeter)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build();

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                switch (playbackState) {
                    case Player.STATE_BUFFERING:
                        if (!isPaused) {
                            armBufferWatchdog(activeTimeoutMs);
                            if (callback != null) {
                                callback.onBuffering(true);
                            }
                        }
                        break;
                    case Player.STATE_READY:
                        mainHandler.removeCallbacks(bufferTimeoutRunnable);
                        if (callback != null) {
                            callback.onBuffering(false);
                            if (!isPaused) {
                                callback.onPlaying();
                            }
                        }
                        break;
                    case Player.STATE_ENDED:
                        mainHandler.removeCallbacks(bufferTimeoutRunnable);
                        if (callback != null) {
                            callback.onBuffering(false);
                        }
                        if (!isPaused && currentChannel != null) {
                            Log.w(TAG, "Live stream ended unexpectedly, switching to backup");
                            recordPlaybackLog("Luồng phát trực tiếp bị ngắt", "Máy chủ kết thúc luồng phát", null);
                            handlePlaybackFailure();
                        }
                        break;
                    case Player.STATE_IDLE:
                        mainHandler.removeCallbacks(bufferTimeoutRunnable);
                        if (callback != null) {
                            callback.onBuffering(false);
                        }
                        break;
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                Log.w(TAG, "Player error: " + error.getMessage() + ", code: " + error.errorCode);
                mainHandler.removeCallbacks(bufferTimeoutRunnable);
                if (callback != null) {
                    callback.onBuffering(false);
                }

                // Recover smoothly when live stream falls behind live window
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && player != null && !isPaused) {
                    Log.i(TAG, "Behind live window, seeking to default live position");
                    player.seekToDefaultPosition();
                    player.prepare();
                    player.setPlayWhenReady(true);
                    armBufferWatchdog(activeTimeoutMs);
                    return;
                }

                String reason = error.getErrorCodeName() + " (" + error.errorCode + ")"
                        + (error.getMessage() != null ? ": " + error.getMessage() : "");
                recordPlaybackLog("Lỗi Media3 khi phát kênh", reason, error);

                String urlToCheck = getActiveUrl();
                boolean applyProps = isPropsMatchingUrl(currentChannel, urlToCheck);
                if (!forceSoftwareClearKey
                        && isDrmErrorCode(error.errorCode)
                        && isClearKeyChannel(currentChannel, applyProps)
                        && buildClearKeyJson(currentChannel.getLicenseKey()) != null) {
                    Log.i(TAG, "Retrying ClearKey stream with software decryptor fallback for " + currentChannel.getName());
                    forceSoftwareClearKey = true;
                    mainHandler.post(backupRetryRunnable);
                    return;
                }
                handlePlaybackFailure();
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                if (callback != null) {
                    callback.onVideoResolutionChanged(videoSize.width, videoSize.height);
                }
            }
        });

        if (playerView != null) {
            playerView.setPlayer(player);
            playerView.setResizeMode(currentAspectRatio.getResizeMode());
            playerView.setUseController(false);
        }
    }

    public void applySettings() {
        TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls());
        applyTrackSelectorQuality();
    }

    private void applyTrackSelectorQuality() {
        if (trackSelector == null) return;
        AppSettings.VideoQuality quality = appSettings.getVideoQuality();
        int maxW;
        int maxH;
        int maxFps;
        switch (quality) {
            case MAX_480P:
                maxW = 854;
                maxH = 480;
                maxFps = 30;
                break;
            case MAX_720P:
                maxW = 1280;
                maxH = 720;
                maxFps = 30;
                break;
            case MAX_1080P:
                maxW = 1920;
                maxH = 1080;
                maxFps = 60;
                break;
            case AUTO:
            default:
                maxW = deviceProfile.defaultMaxWidth;
                maxH = deviceProfile.defaultMaxHeight;
                maxFps = deviceProfile.defaultMaxFps;
                break;
        }

        trackSelector.setParameters(
                trackSelector.buildUponParameters()
                        .setMaxVideoSize(maxW, maxH)
                        .setMaxVideoFrameRate(maxFps)
                        .setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
                        .setPreferredAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setExceedVideoConstraintsIfNecessary(true)
                        .setExceedRendererCapabilitiesIfNecessary(true)
                        .setAllowVideoMixedMimeTypeAdaptiveness(false)
                        .setAllowAudioMixedMimeTypeAdaptiveness(false)
                        .build()
        );
    }

    private void armBufferWatchdog(long timeoutMs) {
        mainHandler.removeCallbacks(bufferTimeoutRunnable);
        if (!isPaused) {
            mainHandler.postDelayed(bufferTimeoutRunnable, timeoutMs);
        }
    }

    public void playChannel(Channel channel) {
        mainHandler.removeCallbacks(backupRetryRunnable);
        this.currentChannel = channel;
        this.currentBackupIndex = -1;
        this.forceSoftwareClearKey = false;
        playCurrentStream();
    }

    public List<StreamSourceOption> getAvailableSources() {
        List<StreamSourceOption> options = new ArrayList<>();
        if (currentChannel == null) {
            return options;
        }
        String primary = currentChannel.getStreamUrl();
        if (!isEmpty(primary)) {
            options.add(new StreamSourceOption(-1, "Luồng chính", primary));
        }
        List<String> backups = currentChannel.getBackupUrls();
        if (backups != null) {
            for (int i = 0; i < backups.size(); i++) {
                String url = backups.get(i);
                if (!isEmpty(url)) {
                    options.add(new StreamSourceOption(i, "Dự phòng " + (i + 1), url));
                }
            }
        }
        return options;
    }

    public int getCurrentSourceIndex() {
        return currentBackupIndex;
    }

    public String getCurrentSourceLabel() {
        int totalBackups = (currentChannel != null && currentChannel.getBackupUrls() != null)
                ? currentChannel.getBackupUrls().size()
                : 0;
        if (currentBackupIndex < 0) {
            return totalBackups > 0 ? "Luồng chính (1/" + (totalBackups + 1) + ")" : "Luồng chính";
        }
        return "Dự phòng " + (currentBackupIndex + 1) + "/" + totalBackups;
    }

    public void switchToSource(int sourceIndex) {
        if (currentChannel == null) return;
        mainHandler.removeCallbacks(backupRetryRunnable);
        this.isPaused = false;
        this.currentBackupIndex = sourceIndex;
        this.forceSoftwareClearKey = false;
        playCurrentStream();
    }

    private void playCurrentStream() {
        if (currentChannel == null || player == null || isPaused) return;

        mainHandler.removeCallbacks(bufferTimeoutRunnable);
        mainHandler.removeCallbacks(backupRetryRunnable);

        String urlToPlay = getActiveUrl();
        if (urlToPlay == null || urlToPlay.isEmpty()) {
            recordPlaybackLog("Không tìm thấy đường dẫn phát", "URL luồng phát trống", null);
            if (callback != null) {
                callback.onError("Không tìm thấy luồng phát", false);
            }
            return;
        }

        if (callback != null) {
            int totalSources = 1 + (currentChannel.getBackupUrls() != null ? currentChannel.getBackupUrls().size() : 0);
            int pos = (currentBackupIndex < 0) ? 1 : (currentBackupIndex + 2);
            callback.onSourceChanged(getCurrentSourceLabel(), pos, totalSources);
            callback.onBuffering(true);
        }

        if (urlToPlay.toLowerCase(Locale.ROOT).startsWith("rtmp://")) {
            recordPlaybackLog("Giao thức RTMP chưa hỗ trợ trực tiếp", "Chuyển sang nguồn dự phòng nếu có", null);
            handlePlaybackFailure();
            return;
        }

        boolean applyChannelProps = isPropsMatchingUrl(currentChannel, urlToPlay);
        String manifestHint = applyChannelProps ? currentChannel.getManifestType() : "";

        Uri uri = Uri.parse(urlToPlay);
        MediaItem.Builder mib = new MediaItem.Builder().setUri(uri);
        String mimeType = inferStreamMimeType(urlToPlay, manifestHint);
        if (mimeType != null) {
            mib.setMimeType(mimeType);
        }
        MediaItem mediaItem = mib.build();

        DataSource.Factory activeDataSource = dataSourceFactory;
        if (applyChannelProps && (!isEmpty(currentChannel.getUserAgent()) || !isEmpty(currentChannel.getReferrer()))) {
            activeDataSource = buildHttpDataSourceFactory(currentChannel.getUserAgent(), currentChannel.getReferrer());
        }

        DefaultMediaSourceFactory sourceFactory = new DefaultMediaSourceFactory(activeDataSource);
        ClearKeySoftwareDecryptor softwareClearKeyDecryptor = null;
        if (isClearKeyChannel(currentChannel, applyChannelProps)) {
            String jwkJson = buildClearKeyJson(currentChannel.getLicenseKey());
            if (jwkJson != null) {
                boolean canUseFrameworkClearKey = !forceSoftwareClearKey
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        && FrameworkMediaDrm.isCryptoSchemeSupported(C.CLEARKEY_UUID);
                if (canUseFrameworkClearKey) {
                    try {
                        DefaultDrmSessionManager drmManager = new DefaultDrmSessionManager.Builder()
                                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                                .build(new LocalMediaDrmCallback(jwkJson.getBytes(StandardCharsets.UTF_8)));
                        sourceFactory.setDrmSessionManagerProvider(unused -> drmManager);
                    } catch (Exception e) {
                        Log.w(TAG, "Framework ClearKey failed, falling back to software decryptor for " + currentChannel.getName(), e);
                        softwareClearKeyDecryptor = ClearKeySoftwareDecryptor.fromLicenseKey(jwkJson);
                    }
                } else {
                    Log.i(TAG, "Using software ClearKey CENC decryptor for " + currentChannel.getName()
                            + " (API " + Build.VERSION.SDK_INT + ")");
                    softwareClearKeyDecryptor = ClearKeySoftwareDecryptor.fromLicenseKey(jwkJson);
                    if (softwareClearKeyDecryptor == null) {
                        recordPlaybackLog("Khóa ClearKey không hợp lệ",
                                "Không thể phân tích license_key cho giải mã phần mềm", null);
                    }
                }

                if (softwareClearKeyDecryptor != null) {
                    sourceFactory.setDrmSessionManagerProvider(
                            unused -> ClearKeyDecryptingMediaSource.createPassthroughDrmSessionManager());
                }
            }
        }

        try {
            MediaSource mediaSource = sourceFactory.createMediaSource(mediaItem);
            if (softwareClearKeyDecryptor != null) {
                mediaSource = new ClearKeyDecryptingMediaSource(mediaSource, softwareClearKeyDecryptor);
            }
            player.stop();
            player.clearMediaItems();
            player.setMediaSource(mediaSource);
            player.prepare();
            player.setPlayWhenReady(true);
        } catch (Exception e) {
            Log.e(TAG, "Error starting playback for " + currentChannel.getName(), e);
            recordPlaybackLog("Không thể khởi chạy luồng phát", e.getMessage(), e);
            handlePlaybackFailure();
            return;
        }

        long baseTimeoutMs = appSettings.getBufferTimeoutSec() * 1000L;
        activeTimeoutMs = MimeTypes.APPLICATION_MPD.equals(mimeType) ? (baseTimeoutMs + 5000L) : baseTimeoutMs;
        armBufferWatchdog(activeTimeoutMs);
    }

    private static boolean isClearKeyChannel(Channel ch, boolean applyProps) {
        if (!applyProps || ch == null) return false;
        if ("clearkey".equalsIgnoreCase(ch.getLicenseType())) return true;
        String key = ch.getLicenseKey();
        if (isEmpty(key)) return false;
        String trimmed = key.trim();
        return trimmed.startsWith("{") || (trimmed.contains(":") && !trimmed.startsWith("http"));
    }

    private static boolean isDrmErrorCode(int errorCode) {
        return errorCode >= PlaybackException.ERROR_CODE_DRM_UNSPECIFIED
                && errorCode <= PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED;
    }

    private static boolean isPropsMatchingUrl(Channel ch, String url) {
        if (ch == null || url == null) return false;
        String propsUrl = ch.getPropsUrl();
        if (propsUrl == null || propsUrl.isEmpty()) return true;
        return url.equals(propsUrl);
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static String inferStreamMimeType(String url, String manifestTypeHint) {
        if (manifestTypeHint != null) {
            String hint = manifestTypeHint.trim().toLowerCase(Locale.ROOT);
            if ("mpd".equals(hint) || "dash".equals(hint)) {
                return MimeTypes.APPLICATION_MPD;
            }
            if ("hls".equals(hint) || "m3u8".equals(hint)) {
                return MimeTypes.APPLICATION_M3U8;
            }
            if ("rtsp".equals(hint)) {
                return MimeTypes.APPLICATION_RTSP;
            }
        }
        if (url == null) return null;
        String fullLower = url.toLowerCase(Locale.ROOT);
        if (fullLower.startsWith("rtsp://")) {
            return MimeTypes.APPLICATION_RTSP;
        }
        String pathLower = fullLower.split("\\?")[0];
        if (pathLower.endsWith(".mpd") || fullLower.contains("manifest.mpd") || pathLower.endsWith("/mpd.php")) {
            return MimeTypes.APPLICATION_MPD;
        }
        if (pathLower.endsWith(".flv")) {
            return null;
        }
        if (pathLower.endsWith(".m3u8") || fullLower.contains(".m3u8")
                || fullLower.contains("tv360")
                || fullLower.contains("vtvgo")
                || fullLower.contains("play.m3u8")
                || fullLower.contains("playlist.m3u8")
                || fullLower.contains("seenow")
                || fullLower.contains("hls")) {
            return MimeTypes.APPLICATION_M3U8;
        }
        return null;
    }

    public static String buildClearKeyJson(String licenseKey) {
        if (licenseKey == null) return null;
        String trimmed = licenseKey.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.startsWith("{")) {
            return trimmed;
        }
        int colonIdx = trimmed.indexOf(':');
        if (colonIdx <= 0 || colonIdx >= trimmed.length() - 1) {
            return null;
        }
        byte[] kidBytes = hexToBytes(trimmed.substring(0, colonIdx));
        byte[] keyBytes = hexToBytes(trimmed.substring(colonIdx + 1));
        if (kidBytes == null || keyBytes == null || kidBytes.length == 0 || keyBytes.length == 0) {
            return null;
        }
        return "{\"keys\":[{\"kty\":\"oct\",\"k\":\"" + encodeBase64UrlNoPadding(keyBytes)
                + "\",\"kid\":\"" + encodeBase64UrlNoPadding(kidBytes)
                + "\"}],\"type\":\"temporary\"}";
    }

    private static byte[] hexToBytes(String hex) {
        String clean = hex.replace("-", "").trim();
        int len = clean.length();
        if (len == 0 || (len % 2) != 0) return null;
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(clean.charAt(i), 16);
            int lo = Character.digit(clean.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String encodeBase64UrlNoPadding(byte[] data) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder sb = new StringBuilder(((data.length + 2) / 3) * 4);
        int i = 0;
        while (i < data.length) {
            int b0 = data[i++] & 0xFF;
            int hasB1 = (i < data.length) ? 1 : 0;
            int b1 = hasB1 != 0 ? (data[i++] & 0xFF) : 0;
            int hasB2 = (i < data.length) ? 1 : 0;
            int b2 = hasB2 != 0 ? (data[i++] & 0xFF) : 0;

            sb.append(alphabet.charAt(b0 >> 2));
            sb.append(alphabet.charAt(((b0 & 0x03) << 4) | (b1 >> 4)));
            if (hasB1 != 0) {
                sb.append(alphabet.charAt(((b1 & 0x0F) << 2) | (b2 >> 6)));
            }
            if (hasB2 != 0) {
                sb.append(alphabet.charAt(b2 & 0x3F));
            }
        }
        return sb.toString();
    }

    private String getActiveUrl() {
        if (currentChannel == null) return null;
        if (currentBackupIndex == -1) {
            return currentChannel.getStreamUrl();
        }
        List<String> backups = currentChannel.getBackupUrls();
        if (backups != null && currentBackupIndex >= 0 && currentBackupIndex < backups.size()) {
            return backups.get(currentBackupIndex);
        }
        return null;
    }

    private void handlePlaybackFailure() {
        mainHandler.removeCallbacks(bufferTimeoutRunnable);
        mainHandler.removeCallbacks(backupRetryRunnable);
        if (callback != null) {
            callback.onBuffering(false);
        }
        if (isPaused) {
            return;
        }

        if (currentChannel != null && currentChannel.getBackupUrls() != null) {
            currentBackupIndex++;
            if (currentBackupIndex < currentChannel.getBackupUrls().size()) {
                Log.i(TAG, "Retrying with backup URL " + currentBackupIndex + " for channel: " + currentChannel.getName());
                mainHandler.postDelayed(backupRetryRunnable, 300);
                return;
            }
        }

        recordPlaybackLog(
                "Tất cả nguồn phát kênh đều thất bại",
                "Đã thử toàn bộ luồng chính và dự phòng nhưng không thể phát",
                null);

        if (callback != null) {
            callback.onError("Không thể phát kênh. Nhấn OK để thử lại.", true);
        }
    }

    private void recordPlaybackLog(String title, String reason, Throwable cause) {
        try {
            int chNum = currentChannel != null ? currentChannel.getNumber() : 0;
            String chName = currentChannel != null ? currentChannel.getName() : "";
            int totalBackups = (currentChannel != null && currentChannel.getBackupUrls() != null)
                    ? currentChannel.getBackupUrls().size()
                    : 0;
            String sourceLabel = (currentBackupIndex < 0)
                    ? "Luồng chính"
                    : ("Dự phòng " + (currentBackupIndex + 1) + "/" + Math.max(1, totalBackups));
            String url = getActiveUrl();
            AppErrorLogger.getInstance(context).recordPlaybackError(
                    title, chNum, chName, url, sourceLabel, reason, cause);
        } catch (Throwable ignored) {}
    }

    public void retryCurrentChannel() {
        mainHandler.removeCallbacks(backupRetryRunnable);
        this.isPaused = false;
        this.currentBackupIndex = -1;
        this.forceSoftwareClearKey = false;
        playCurrentStream();
    }

    public AspectRatioMode cycleAspectRatio() {
        AspectRatioMode[] modes = AspectRatioMode.values();
        int nextIndex = (currentAspectRatio.ordinal() + 1) % modes.length;
        currentAspectRatio = modes[nextIndex];
        if (playerView != null) {
            playerView.setResizeMode(currentAspectRatio.getResizeMode());
        }
        return currentAspectRatio;
    }

    public AspectRatioMode getCurrentAspectRatio() {
        return currentAspectRatio;
    }

    public void pause() {
        isPaused = true;
        mainHandler.removeCallbacks(bufferTimeoutRunnable);
        mainHandler.removeCallbacks(backupRetryRunnable);
        if (player != null) {
            player.setPlayWhenReady(false);
        }
    }

    public void resume() {
        isPaused = false;
        if (player != null && currentChannel != null) {
            int state = player.getPlaybackState();
            if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                playCurrentStream();
            } else {
                if (player.isCurrentMediaItemLive()) {
                    player.seekToDefaultPosition();
                }
                player.setPlayWhenReady(true);
            }
        }
    }

    public void release() {
        isPaused = true;
        mainHandler.removeCallbacks(bufferTimeoutRunnable);
        mainHandler.removeCallbacks(backupRetryRunnable);
        if (player != null) {
            player.release();
            player = null;
        }
        trackSelector = null;
    }

    public boolean isPlaying() {
        return player != null && player.isPlaying();
    }
}
