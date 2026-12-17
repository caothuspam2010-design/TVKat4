package com.tvkat4.tv.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.tvkat4.tv.BuildConfig;
import com.tvkat4.tv.util.DeviceProfile;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * Typed persistent settings manager compatible with Android 4.4 KitKat through Android 14.
 */
public final class AppSettings {

    public enum VideoQuality {
        AUTO("Tự động theo thiết bị"),
        MAX_1080P("Tối đa 1080p Full HD"),
        MAX_720P("Tối đa 720p HD (Tiết kiệm RAM)"),
        MAX_480P("Tối đa 480p SD (Mạng yếu)");

        private final String label;

        VideoQuality(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public enum SurfaceMode {
        TEXTURE_VIEW("TextureView (Mượt giao diện - Khuyên dùng Android 4.4)"),
        SURFACE_VIEW("SurfaceView (Nhẹ GPU/RAM)");

        private final String label;

        SurfaceMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public static final String PREF_NAME = "TVKat4_Prefs";
    private static final String KEY_PLAYLIST_URL = "playlist_url";
    private static final String KEY_SAVED_PLAYLISTS = "saved_playlists_json";
    private static final String KEY_BACKUP_CONFIG_URL = "backup_config_url";
    private static final String KEY_UPDATE_SOURCE = "github_update_source";
    private static final String KEY_VIDEO_QUALITY = "video_quality";
    private static final String KEY_SURFACE_MODE = "surface_mode";
    private static final String KEY_BUFFER_TIMEOUT_SEC = "buffer_timeout_sec";
    private static final String KEY_AUTO_PLAY_LAST = "auto_play_last_channel";
    private static final String KEY_ALLOW_LEGACY_TLS = "allow_legacy_tls";
    private static final String KEY_RECENT_CHANNELS = "recent_channels_json";

    public static final int MAX_RECENT_CHANNELS = 15;
    public static final int MAX_SAVED_PLAYLISTS = 10;

    private static volatile AppSettings instance;

    private final SharedPreferences prefs;
    private final DeviceProfile deviceProfile;
    private final Gson gson = new Gson();

    private AppSettings(Context context) {
        Context appCtx = context.getApplicationContext();
        this.prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.deviceProfile = DeviceProfile.fromContext(appCtx);
    }

    public static AppSettings getInstance(Context context) {
        if (instance == null) {
            synchronized (AppSettings.class) {
                if (instance == null) {
                    instance = new AppSettings(context);
                }
            }
        }
        return instance;
    }

    public DeviceProfile getDeviceProfile() {
        return deviceProfile;
    }

    public synchronized String getPlaylistUrl() {
        String url = prefs.getString(KEY_PLAYLIST_URL, ChannelRepository.SOURCE_URL);
        if (url == null || url.trim().isEmpty()) {
            return ChannelRepository.SOURCE_URL;
        }
        return url.trim();
    }

    public synchronized void setPlaylistUrl(String url) {
        String clean = (url == null || url.trim().isEmpty())
                ? ChannelRepository.SOURCE_URL
                : url.trim();
        prefs.edit().putString(KEY_PLAYLIST_URL, clean).apply();
        List<String> saved = getSavedPlaylists();
        List<String> merged = mergeOrderedUnique(saved, clean, MAX_SAVED_PLAYLISTS);
        saveStringList(KEY_SAVED_PLAYLISTS, merged);
    }

    public synchronized List<String> getSavedPlaylists() {
        List<String> list = loadStringList(KEY_SAVED_PLAYLISTS);
        if (!list.contains(ChannelRepository.SOURCE_URL)) {
            list.add(ChannelRepository.SOURCE_URL);
        }
        String active = getPlaylistUrl();
        if (!list.contains(active)) {
            list.add(0, active);
        }
        return list;
    }

    public synchronized String getBackupConfigUrl() {
        String val = prefs.getString(KEY_BACKUP_CONFIG_URL, "");
        return val != null ? val.trim() : "";
    }

    public synchronized void setBackupConfigUrl(String url) {
        prefs.edit().putString(KEY_BACKUP_CONFIG_URL, url != null ? url.trim() : "").apply();
    }

    public synchronized String getUpdateSource() {
        String defaultVal = "";
        try {
            defaultVal = BuildConfig.DEFAULT_UPDATE_REPO;
        } catch (Throwable ignored) {
        }
        String saved = prefs.getString(KEY_UPDATE_SOURCE, defaultVal);
        return saved != null ? saved.trim() : "";
    }

    public synchronized void setUpdateSource(String source) {
        prefs.edit().putString(KEY_UPDATE_SOURCE, source != null ? source.trim() : "").apply();
    }

    public synchronized VideoQuality getVideoQuality() {
        String raw = prefs.getString(KEY_VIDEO_QUALITY, VideoQuality.AUTO.name());
        try {
            return VideoQuality.valueOf(raw);
        } catch (Exception ignored) {
            return VideoQuality.AUTO;
        }
    }

    public synchronized void setVideoQuality(VideoQuality quality) {
        prefs.edit().putString(KEY_VIDEO_QUALITY,
                (quality != null ? quality : VideoQuality.AUTO).name()).apply();
    }

    public synchronized SurfaceMode getSurfaceMode() {
        SurfaceMode fallback = deviceProfile.defaultTextureSurface
                ? SurfaceMode.TEXTURE_VIEW
                : SurfaceMode.SURFACE_VIEW;
        String raw = prefs.getString(KEY_SURFACE_MODE, fallback.name());
        try {
            return SurfaceMode.valueOf(raw);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public synchronized void setSurfaceMode(SurfaceMode mode) {
        if (mode == null) return;
        prefs.edit().putString(KEY_SURFACE_MODE, mode.name()).apply();
    }

    public synchronized int getBufferTimeoutSec() {
        int val = prefs.getInt(KEY_BUFFER_TIMEOUT_SEC, 15);
        if (val != 10 && val != 15 && val != 20) {
            return 15;
        }
        return val;
    }

    public synchronized void setBufferTimeoutSec(int sec) {
        int sanitized = (sec <= 10) ? 10 : (sec >= 20 ? 20 : 15);
        prefs.edit().putInt(KEY_BUFFER_TIMEOUT_SEC, sanitized).apply();
    }

    public synchronized boolean isAutoPlayLastChannel() {
        return prefs.getBoolean(KEY_AUTO_PLAY_LAST, true);
    }

    public synchronized void setAutoPlayLastChannel(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_PLAY_LAST, enabled).apply();
    }

    public synchronized boolean isAllowLegacyTls() {
        if (!prefs.contains(KEY_ALLOW_LEGACY_TLS)) {
            return deviceProfile.defaultLegacyTls;
        }
        return prefs.getBoolean(KEY_ALLOW_LEGACY_TLS, deviceProfile.defaultLegacyTls);
    }

    public synchronized void setAllowLegacyTls(boolean allow) {
        prefs.edit().putBoolean(KEY_ALLOW_LEGACY_TLS, allow).apply();
    }

    public synchronized void recordRecentChannelKey(String key) {
        if (key == null || key.trim().isEmpty()) return;
        List<String> current = loadStringList(KEY_RECENT_CHANNELS);
        List<String> merged = mergeOrderedUnique(current, key.trim(), MAX_RECENT_CHANNELS);
        saveStringList(KEY_RECENT_CHANNELS, merged);
    }

    public synchronized List<String> getRecentChannelKeys() {
        return loadStringList(KEY_RECENT_CHANNELS);
    }

    public static List<String> mergeOrderedUnique(List<String> existing, String newItem, int maxSize) {
        List<String> result = new ArrayList<>();
        if (newItem != null && !newItem.trim().isEmpty()) {
            result.add(newItem.trim());
        }
        if (existing != null) {
            for (String item : existing) {
                if (item != null) {
                    String trimmed = item.trim();
                    if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                        result.add(trimmed);
                    }
                }
                if (result.size() >= maxSize) {
                    break;
                }
            }
        }
        while (result.size() > maxSize) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    private List<String> loadStringList(String key) {
        String json = prefs.getString(key, null);
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            Type type = new TypeToken<List<String>>() {}.getType();
            List<String> parsed = gson.fromJson(json, type);
            return parsed != null ? new ArrayList<>(parsed) : new ArrayList<>();
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
    }

    private void saveStringList(String key, List<String> values) {
        prefs.edit().putString(key, gson.toJson(values)).apply();
    }
}
