package com.tvkat4.tv.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.player.TLSSocketFactory;
import com.tvkat4.tv.util.AppErrorLogger;
import com.tvkat4.tv.util.AppExecutors;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChannelRepository {

    public static final String CATEGORY_ALL = "__ALL__";
    public static final String CATEGORY_FAVORITES = "__FAVORITES__";
    public static final String CATEGORY_RECENT = "__RECENT__";

    private static final String TAG = "ChannelRepository";
    private static final String PREF_NAME = "TVKat4_Prefs";
    private static final String KEY_FAVORITES = "fav_channels";
    private static final String KEY_LAST_CHANNEL = "last_channel_number";

    public static final String SOURCE_URL = "https://raw.githubusercontent.com/vuminhthanh12/vuminhthanh12/refs/heads/main/vmttv";
    private static final String CACHE_FILE_NAME = "channels_cache.m3u";
    private static final String BACKUP_CACHE_FILE_NAME = "backup_sources.json";
    private static final String ASSET_FILE_NAME = "channels_default.m3u";

    private static final Pattern P_GROUP = Pattern.compile("group-title=\"([^\"]+)\"");
    private static final Pattern P_LOGO = Pattern.compile("tvg-logo=\"([^\"]+)\"");
    private static final Pattern P_ID = Pattern.compile("tvg-id=\"([^\"]+)\"");
    private static final Pattern P_URL_TVG = Pattern.compile("url-tvg=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_VTV = Pattern.compile("VTV\\s*(\\d+)");
    private static final Pattern P_SCTV = Pattern.compile("SCTV\\s*(\\d+)");
    private static final Pattern P_HTV = Pattern.compile("HTV\\s*(\\d+)");
    private static final Pattern P_THVL = Pattern.compile("THVL\\s*(\\d+)");

    public interface OnChannelsUpdatedListener {
        void onChannelsUpdated(List<Channel> channels);
        void onChannelsUpdateFailed(String error);
    }

    private static volatile ChannelRepository instance;

    private final Context context;
    private final SharedPreferences prefs;
    private final AppSettings appSettings;
    private final Map<String, List<String>> backupMap = new LinkedHashMap<>();
    private final AtomicBoolean isSyncing = new AtomicBoolean(false);

    private List<Channel> allChannels = new ArrayList<>();
    private String epgUrl = "";
    private volatile OnChannelsUpdatedListener updateListener;

    private ChannelRepository(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.appSettings = AppSettings.getInstance(this.context);

        initKnownBackups();
        loadLocalChannels();
        loadFavorites();

        syncRemoteBackupsIfConfigured();
        syncChannelsFromRemote(null);
    }

    public static ChannelRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (ChannelRepository.class) {
                if (instance == null) {
                    instance = new ChannelRepository(context);
                }
            }
        }
        return instance;
    }

    public void setOnChannelsUpdatedListener(OnChannelsUpdatedListener listener) {
        this.updateListener = listener;
    }

    public void removeOnChannelsUpdatedListener(OnChannelsUpdatedListener listener) {
        if (this.updateListener == listener) {
            this.updateListener = null;
        }
    }

    private void initKnownBackups() {
        synchronized (backupMap) {
            backupMap.clear();
            backupMap.putAll(buildDefaultBackupMap());
            File backupFile = new File(context.getFilesDir(), BACKUP_CACHE_FILE_NAME);
            if (backupFile.exists() && backupFile.length() > 2) {
                try (FileInputStream fis = new FileInputStream(backupFile)) {
                    String json = readStreamAsUtf8(fis);
                    mergeBackupMap(backupMap, parseBackupMapJson(json));
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void syncRemoteBackupsIfConfigured() {
        final String backupUrl = appSettings.getBackupConfigUrl();
        if (backupUrl.isEmpty()) {
            return;
        }
        AppExecutors.getInstance().network().execute(() -> {
            HttpURLConnection conn = null;
            try {
                TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls());
                conn = openConnectionWithRedirects(backupUrl);
                if (conn != null && conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    try (InputStream is = conn.getInputStream()) {
                        String json = readStreamAsUtf8(is);
                        Map<String, List<String>> remote = parseBackupMapJson(json);
                        if (!remote.isEmpty()) {
                            File dest = new File(context.getFilesDir(), BACKUP_CACHE_FILE_NAME);
                            try (FileOutputStream fos = new FileOutputStream(dest)) {
                                fos.write(json.getBytes(StandardCharsets.UTF_8));
                            }
                            synchronized (backupMap) {
                                mergeBackupMap(backupMap, remote);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Remote backup sync skipped: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static Map<String, List<String>> parseBackupMapJson(String json) {
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        if (json == null || json.trim().isEmpty()) {
            return parsed;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) {
                return parsed;
            }
            JsonObject obj = root.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                String key = normalizeChannelKey(entry.getKey());
                if (key.isEmpty() || entry.getValue() == null || !entry.getValue().isJsonArray()) {
                    continue;
                }
                JsonArray arr = entry.getValue().getAsJsonArray();
                List<String> urls = new ArrayList<>();
                for (JsonElement el : arr) {
                    if (el != null && el.isJsonPrimitive()) {
                        String u = el.getAsString().trim();
                        if (!u.isEmpty() && !urls.contains(u)) {
                            urls.add(u);
                        }
                    }
                }
                if (!urls.isEmpty()) {
                    parsed.put(key, urls);
                }
            }
        } catch (Throwable ignored) {
        }
        return parsed;
    }

    private static void mergeBackupMap(Map<String, List<String>> target, Map<String, List<String>> additions) {
        if (additions == null || additions.isEmpty()) return;
        for (Map.Entry<String, List<String>> entry : additions.entrySet()) {
            addVerifiedStreamToMap(target, entry.getKey(), entry.getValue().toArray(new String[0]));
        }
    }

    private static String normalizeChannelKey(String str) {
        if (str == null) return "";
        return str.toUpperCase(Locale.ROOT)
                .replaceAll("[ÁÀẢÃẠÂẤẦẨẪẬĂẮẰẲẴẶ]", "A")
                .replaceAll("[ÉÈẺẼẸÊẾỀỂỄỆ]", "E")
                .replaceAll("[ÍÌỈĨỊ]", "I")
                .replaceAll("[ÓÒỎÕỌÔỐỒỔỖỘƠỚỜỞỠỢ]", "O")
                .replaceAll("[ÚÙỦŨỤƯỨỪỬỮỰ]", "U")
                .replaceAll("[ÝỲỶỸỴ]", "Y")
                .replace("Đ", "D")
                .replaceAll("[^A-Z0-9]", "");
    }

    private void loadLocalChannels() {
        File cacheFile = new File(context.getFilesDir(), CACHE_FILE_NAME);
        if (cacheFile.exists() && cacheFile.length() > 200) {
            try (FileInputStream fis = new FileInputStream(cacheFile)) {
                M3uParseResult result = parseM3uWithMetadata(fis, backupMap);
                if (!result.channels.isEmpty()) {
                    allChannels = result.channels;
                    epgUrl = result.epgUrl;
                    Log.i(TAG, "Loaded " + allChannels.size() + " channels from local cache.");
                    return;
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to load cached channels, falling back to assets", e);
                AppErrorLogger.getInstance(context).recordNetworkError(
                        "Lỗi đọc bộ nhớ đệm danh sách kênh",
                        CACHE_FILE_NAME,
                        e.getMessage(),
                        e);
            }
        }

        try (InputStream is = context.getAssets().open(ASSET_FILE_NAME)) {
            M3uParseResult result = parseM3uWithMetadata(is, backupMap);
            if (!result.channels.isEmpty()) {
                allChannels = result.channels;
                epgUrl = result.epgUrl;
                Log.i(TAG, "Loaded " + allChannels.size() + " channels from bundled assets.");
                return;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to load bundled asset channels", e);
            AppErrorLogger.getInstance(context).recordNetworkError(
                    "Lỗi đọc danh sách kênh mặc định",
                    ASSET_FILE_NAME,
                    e.getMessage(),
                    e);
        }

        initEmergencyChannels();
    }

    public void syncChannelsFromRemote(final OnChannelsUpdatedListener listener) {
        syncFromUrl(appSettings.getPlaylistUrl(), false, false, listener);
    }

    public void syncFromCustomUrl(
            final String customUrl,
            final boolean saveAsActivePlaylist,
            final OnChannelsUpdatedListener listener) {
        syncFromUrl(customUrl, saveAsActivePlaylist, true, listener);
    }

    private void syncFromUrl(
            final String sourceUrl,
            final boolean saveAsActivePlaylist,
            final boolean forceReloadEvenIfHashMatches,
            final OnChannelsUpdatedListener listener) {
        final String targetSource = (sourceUrl != null && !sourceUrl.trim().isEmpty())
                ? sourceUrl.trim()
                : SOURCE_URL;

        if (!isSyncing.compareAndSet(false, true)) {
            if (listener != null) {
                AppExecutors.getInstance().postMain(() ->
                        listener.onChannelsUpdateFailed("Đang đồng bộ danh sách kênh, vui lòng đợi..."));
            }
            return;
        }

        AppExecutors.getInstance().network().execute(() -> {
            HttpURLConnection conn = null;
            InputStream is = null;
            FileOutputStream fos = null;
            File tempFile = new File(context.getFilesDir(), CACHE_FILE_NAME + ".tmp");
            try {
                TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls());
                conn = openConnectionWithRedirects(targetSource);
                int responseCode = conn != null ? conn.getResponseCode() : -1;

                if (responseCode == HttpURLConnection.HTTP_OK && conn != null) {
                    is = conn.getInputStream();
                    fos = new FileOutputStream(tempFile);
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        fos.write(buffer, 0, read);
                    }
                    fos.flush();
                    fos.close();
                    fos = null;
                    is.close();
                    is = null;

                    if (tempFile.length() > 200) {
                        String remoteHash = computeFileSha256(tempFile);
                        String currentLocalHash = computeCurrentLocalHash();
                        boolean changed = forceReloadEvenIfHashMatches
                                || remoteHash.isEmpty()
                                || !remoteHash.equals(currentLocalHash);

                        File destFile = new File(context.getFilesDir(), CACHE_FILE_NAME);
                        if (!changed && destFile.exists() && destFile.length() > 200) {
                            Log.d(TAG, "Remote M3U unchanged, skipping reload");
                            if (listener != null) {
                                final List<Channel> currentSnapshot = getAllChannels();
                                AppExecutors.getInstance().postMain(() -> listener.onChannelsUpdated(currentSnapshot));
                            }
                            return;
                        }

                        M3uParseResult parsed;
                        try (FileInputStream fis = new FileInputStream(tempFile)) {
                            parsed = parseM3uWithMetadata(fis, backupMap);
                        }

                        if (!parsed.channels.isEmpty()) {
                            if (!tempFile.renameTo(destFile)) {
                                //noinspection ResultOfMethodCallIgnored
                                destFile.delete();
                                //noinspection ResultOfMethodCallIgnored
                                tempFile.renameTo(destFile);
                            }

                            if (saveAsActivePlaylist) {
                                appSettings.setPlaylistUrl(targetSource);
                            }

                            if (!changed) {
                                Log.d(TAG, "Remote M3U matches bundled asset; cached silently");
                                if (listener != null) {
                                    final List<Channel> currentSnapshot = getAllChannels();
                                    AppExecutors.getInstance().postMain(() -> listener.onChannelsUpdated(currentSnapshot));
                                }
                                return;
                            }

                            synchronized (ChannelRepository.this) {
                                allChannels = parsed.channels;
                                epgUrl = parsed.epgUrl;
                                loadFavorites();
                            }
                            Log.i(TAG, "Successfully updated " + parsed.channels.size() + " channels from remote!");

                            final List<Channel> snapshot = getAllChannels();
                            AppExecutors.getInstance().postMain(() -> {
                                if (listener != null) listener.onChannelsUpdated(snapshot);
                                OnChannelsUpdatedListener ul = updateListener;
                                if (ul != null) ul.onChannelsUpdated(snapshot);
                            });
                            return;
                        } else {
                            throw new IOException("Tệp M3U từ máy chủ không chứa kênh hợp lệ");
                        }
                    }
                }
                throw new IOException("Remote M3U download failed with HTTP code: " + responseCode);
            } catch (Exception e) {
                Log.w(TAG, "Error syncing channels from remote: " + e.getMessage());
                final String errorMsg = e.getMessage() != null ? e.getMessage() : "Không thể tải danh sách kênh";
                AppErrorLogger.getInstance(context).recordNetworkError(
                        "Lỗi đồng bộ nguồn kênh M3U từ máy chủ",
                        targetSource,
                        errorMsg,
                        e);
                AppExecutors.getInstance().postMain(() -> {
                    if (listener != null) listener.onChannelsUpdateFailed(errorMsg);
                    OnChannelsUpdatedListener ul = updateListener;
                    if (ul != null) ul.onChannelsUpdateFailed(errorMsg);
                });
            } finally {
                if (fos != null) {
                    try { fos.close(); } catch (Exception ignored) {}
                }
                if (is != null) {
                    try { is.close(); } catch (Exception ignored) {}
                }
                if (conn != null) {
                    conn.disconnect();
                }
                if (tempFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                }
                isSyncing.set(false);
            }
        });
    }

    private static HttpURLConnection openConnectionWithRedirects(String initialUrl) throws IOException {
        String targetUrl = initialUrl;
        int redirectCount = 0;
        while (redirectCount < 5) {
            URL url = new URL(targetUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 10; TV Box Build/QP1A.190711.020)");

            int responseCode = conn.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_MOVED_PERM
                    || responseCode == HttpURLConnection.HTTP_MOVED_TEMP
                    || responseCode == 307
                    || responseCode == 308) {
                String loc = conn.getHeaderField("Location");
                if (loc != null && !loc.trim().isEmpty()) {
                    targetUrl = loc.startsWith("http") ? loc.trim() : new URL(url, loc.trim()).toString();
                    conn.disconnect();
                    redirectCount++;
                    continue;
                }
            }
            return conn;
        }
        return null;
    }

    private static String readStreamAsUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private String computeCurrentLocalHash() {
        File cacheFile = new File(context.getFilesDir(), CACHE_FILE_NAME);
        if (cacheFile.exists() && cacheFile.length() > 200) {
            return computeFileSha256(cacheFile);
        }
        try (InputStream is = context.getAssets().open(ASSET_FILE_NAME)) {
            return computeStreamSha256(is);
        } catch (Exception e) {
            return "";
        }
    }

    private static String computeFileSha256(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            return computeStreamSha256(fis);
        } catch (Exception e) {
            return "";
        }
    }

    private static String computeStreamSha256(InputStream is) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public List<Channel> parseM3u(InputStream is) throws IOException {
        return parseM3uWithMetadata(is, backupMap).channels;
    }

    public static List<Channel> parseM3uWithDefaultBackups(InputStream is) throws IOException {
        return parseM3uWithMetadata(is, buildDefaultBackupMap()).channels;
    }

    public static String parseM3uHeaderEpgUrl(String line) {
        if (line == null) return "";
        Matcher m = P_URL_TVG.matcher(line);
        if (m.find()) {
            return m.group(1).trim();
        }
        return "";
    }

    private static final class M3uParseResult {
        final List<Channel> channels;
        final String epgUrl;

        M3uParseResult(List<Channel> channels, String epgUrl) {
            this.channels = channels;
            this.epgUrl = epgUrl;
        }
    }

    private static Map<String, List<String>> buildDefaultBackupMap() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        addVerifiedStreamToMap(map, "VTV5TAYNAMBO", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv5tnb__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV5TAYNGUYEN", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv5tn__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV5TNB", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv5tnb__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV5TN", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv5tn__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV10", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv10__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV1", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv1__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV1-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "VTV2", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv2__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV2-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "VTV3", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv3__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV3-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "VTV4", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv4__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV5", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv5__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV6", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv6__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV7", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv7__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV8", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv8__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "VTV9", "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv9__vtv720p-h264/index.m3u8");
        addVerifiedStreamToMap(map, "HTVTHETHAO", "http://1011154949.vnns.net/CDN-FPT02/HTV-THETHAO-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTV1", "http://1011154949.vnns.net/CDN-FPT02/HTV1-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTV2", "http://1011154949.vnns.net/CDN-FPT02/HTV2-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTV3", "http://1011154949.vnns.net/CDN-FPT02/HTV3-SD-720p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTV7", "http://1011154949.vnns.net/CDN-FPT02/HTV7-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTV9", "http://1011154949.vnns.net/CDN-FPT02/HTV9-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCPHIM", "http://1011154949.vnns.net/CDN-FPT02/HTVC-PHIM-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCTHUANVIET", "http://1011154949.vnns.net/CDN-FPT02/HTVC-THUANVIET-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCDULICH", "http://1011154949.vnns.net/CDN-FPT02/HTVC-DULICH-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCGIADINH", "http://1011154949.vnns.net/CDN-FPT02/HTVC-GIADINH-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCPHUNU", "http://1011154949.vnns.net/CDN-FPT02/HTVC-PHUNU-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "HTVCPLUS", "http://1011154949.vnns.net/CDN-FPT02/HTVC-PLUS-HD-1080p/playlist.m3u8");
        addVerifiedStreamToMap(map, "THVL1", "https://freem3u.xyz/api/live/play.m3u8?vid=25");
        addVerifiedStreamToMap(map, "THVL2", "https://freem3u.xyz/api/live/play.m3u8?vid=26");
        addVerifiedStreamToMap(map, "THVL3", "https://freem3u.xyz/api/live/play.m3u8?vid=219");
        addVerifiedStreamToMap(map, "THVL4", "https://freem3u.xyz/api/live/play.m3u8?vid=220");
        addVerifiedStreamToMap(map, "THVL5", "https://freem3u.xyz/api/live/play.m3u8?vid=91");
        return map;
    }

    private static void addVerifiedStreamToMap(Map<String, List<String>> map, String key, String... urls) {
        String normalizedKey = normalizeChannelKey(key);
        List<String> list = map.get(normalizedKey);
        if (list == null) {
            list = new ArrayList<>();
            map.put(normalizedKey, list);
        }
        if (urls != null) {
            for (String u : urls) {
                if (u != null && !list.contains(u)) {
                    list.add(u);
                }
            }
        }
    }

    private static int findExtinfTitleComma(String line) {
        boolean inQuotes = false;
        for (int i = "#EXTINF:".length(); i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                return i;
            }
        }
        return line.lastIndexOf(',');
    }

    private static M3uParseResult parseM3uWithMetadata(InputStream is, Map<String, List<String>> backups) throws IOException {
        List<Channel> list = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        String line;
        String parsedEpgUrl = "";
        String currentTitle = null;
        String currentGroup = "Khác";
        String currentLogo = "";
        String currentId = "";
        String currentUserAgent = "";
        String currentReferrer = "";
        String currentManifestType = "";
        String currentLicenseType = "";
        String currentLicenseKey = "";

        while ((line = reader.readLine()) != null) {
            line = line.replace("\uFEFF", "").trim();
            if (line.isEmpty()) continue;

            if (line.startsWith("#EXTM3U")) {
                String foundEpg = parseM3uHeaderEpgUrl(line);
                if (!foundEpg.isEmpty()) {
                    parsedEpgUrl = foundEpg;
                }
            } else if (line.startsWith("#EXTINF:")) {
                currentUserAgent = "";
                currentReferrer = "";
                currentManifestType = "";
                currentLicenseType = "";
                currentLicenseKey = "";

                Matcher mg = P_GROUP.matcher(line);
                currentGroup = mg.find() ? mg.group(1).trim() : "Khác";

                Matcher ml = P_LOGO.matcher(line);
                currentLogo = ml.find() ? ml.group(1).trim() : "";

                Matcher mi = P_ID.matcher(line);
                currentId = mi.find() ? mi.group(1).trim() : "";

                int commaIdx = findExtinfTitleComma(line);
                if (commaIdx >= 0 && commaIdx < line.length() - 1) {
                    currentTitle = line.substring(commaIdx + 1).trim();
                } else {
                    currentTitle = "Kênh TV";
                }
            } else if (line.startsWith("#EXTVLCOPT:")) {
                String opt = line.substring("#EXTVLCOPT:".length()).trim();
                int eq = opt.indexOf('=');
                if (eq > 0) {
                    String optKey = opt.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String optVal = opt.substring(eq + 1).trim();
                    if ("http-user-agent".equals(optKey)) {
                        currentUserAgent = optVal;
                    } else if ("http-referrer".equals(optKey) || "http-referer".equals(optKey) || "http-user-referer".equals(optKey)) {
                        currentReferrer = optVal;
                    }
                }
            } else if (line.startsWith("#KODIPROP:")) {
                String prop = line.substring("#KODIPROP:".length()).trim();
                int eq = prop.indexOf('=');
                if (eq > 0) {
                    String propKey = prop.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String propVal = prop.substring(eq + 1).trim();
                    if (propKey.endsWith("manifest_type")) {
                        currentManifestType = propVal.toLowerCase(Locale.ROOT);
                    } else if (propKey.endsWith("license_type")) {
                        currentLicenseType = propVal.toLowerCase(Locale.ROOT);
                    } else if (propKey.endsWith("license_key")) {
                        currentLicenseKey = propVal;
                    }
                }
            } else if (!line.startsWith("#")) {
                String lowerUrl = line.toLowerCase(Locale.ROOT);
                if (lowerUrl.startsWith("http://") || lowerUrl.startsWith("https://")
                        || lowerUrl.startsWith("rtmp://") || lowerUrl.startsWith("rtsp://")) {
                    if (currentTitle != null && !currentTitle.isEmpty() && !"-1".equals(currentTitle)) {
                        if (currentId.isEmpty()) {
                            currentId = "ch_" + ((currentTitle + line).hashCode() & 0x7fffffff);
                        }
                        Channel ch = new Channel(0, currentId, currentTitle, currentGroup, line);
                        ch.setLogoUrl(currentLogo);
                        ch.setPropsUrl(line);
                        ch.setUserAgent(currentUserAgent);
                        ch.setReferrer(currentReferrer);
                        ch.setManifestType(currentManifestType);
                        ch.setLicenseType(currentLicenseType);
                        ch.setLicenseKey(currentLicenseKey);

                        attachBackupsToChannel(ch, backups);
                        list.add(ch);
                    }
                    currentTitle = null;
                    currentGroup = "Khác";
                    currentLogo = "";
                    currentId = "";
                    currentUserAgent = "";
                    currentReferrer = "";
                    currentManifestType = "";
                    currentLicenseType = "";
                    currentLicenseKey = "";
                }
            }
        }

        Collections.sort(list, new Comparator<Channel>() {
            @Override
            public int compare(Channel c1, Channel c2) {
                int p1 = getGroupPriority(c1.getCategory());
                int p2 = getGroupPriority(c2.getCategory());
                if (p1 != p2) return Integer.compare(p1, p2);

                String t1 = c1.getName().toUpperCase(Locale.ROOT);
                String t2 = c2.getName().toUpperCase(Locale.ROOT);

                int vtv1 = extractChannelNumber(t1, P_VTV);
                int vtv2 = extractChannelNumber(t2, P_VTV);
                if (vtv1 != vtv2) return Integer.compare(vtv1, vtv2);

                int sctv1 = extractChannelNumber(t1, P_SCTV);
                int sctv2 = extractChannelNumber(t2, P_SCTV);
                if (sctv1 != sctv2) return Integer.compare(sctv1, sctv2);

                int htv1 = extractChannelNumber(t1, P_HTV);
                int htv2 = extractChannelNumber(t2, P_HTV);
                if (htv1 != htv2) return Integer.compare(htv1, htv2);

                int thvl1 = extractChannelNumber(t1, P_THVL);
                int thvl2 = extractChannelNumber(t2, P_THVL);
                if (thvl1 != thvl2) return Integer.compare(thvl1, thvl2);

                return 0;
            }
        });

        int num = 1;
        for (Channel c : list) {
            c.setNumber(num++);
        }

        return new M3uParseResult(list, parsedEpgUrl);
    }

    private static void attachBackupsToChannel(Channel ch, Map<String, List<String>> backups) {
        if (backups == null || backups.isEmpty()) return;
        synchronized (backups) {
            for (Map.Entry<String, List<String>> entry : backups.entrySet()) {
                if (matchesChannelKey(ch.getName(), entry.getKey())) {
                    List<String> verifiedList = entry.getValue();
                    if (verifiedList != null && !verifiedList.isEmpty()) {
                        String originalUrl = ch.getStreamUrl();
                        String primaryVerified = verifiedList.get(0);

                        if (!primaryVerified.equalsIgnoreCase(originalUrl)) {
                            ch.setStreamUrl(primaryVerified);
                            ch.addBackupUrl(originalUrl);
                        }
                        for (int i = 1; i < verifiedList.size(); i++) {
                            String backup = verifiedList.get(i);
                            if (!backup.equalsIgnoreCase(primaryVerified) && !backup.equalsIgnoreCase(originalUrl)) {
                                ch.addBackupUrl(backup);
                            }
                        }
                    }
                    break;
                }
            }
        }
    }

    public static boolean matchesChannelKey(String channelName, String key) {
        if (channelName == null || key == null || key.isEmpty()) return false;
        String spaced = normalizeWithWordSpaces(channelName);
        int len = spaced.length();
        for (int i = 0; i < len; i++) {
            if (i > 0 && spaced.charAt(i - 1) != ' ') continue;
            int j = i;
            int k = 0;
            while (j < len && k < key.length()) {
                char sc = spaced.charAt(j);
                if (sc == ' ') {
                    j++;
                } else if (sc == key.charAt(k)) {
                    j++;
                    k++;
                } else {
                    break;
                }
            }
            if (k == key.length()) {
                if (j >= len || !Character.isDigit(spaced.charAt(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String normalizeWithWordSpaces(String str) {
        if (str == null) return "";
        return str.toUpperCase(Locale.ROOT)
                .replaceAll("[ÁÀẢÃẠÂẤẦẨẪẬĂẮẰẲẴẶ]", "A")
                .replaceAll("[ÉÈẺẼẸÊẾỀỂỄỆ]", "E")
                .replaceAll("[ÍÌỈĨỊ]", "I")
                .replaceAll("[ÓÒỎÕỌÔỐỒỔỖỘƠỚỜỞỠỢ]", "O")
                .replaceAll("[ÚÙỦŨỤƯỨỪỬỮỰ]", "U")
                .replaceAll("[ÝỲỶỸỴ]", "Y")
                .replace("Đ", "D")
                .replaceAll("[^A-Z0-9]+", " ")
                .trim();
    }

    public static List<Channel> filterChannels(
            List<Channel> source,
            String categoryKey,
            String query,
            List<String> recentKeys) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyList();
        }
        String normQuery = normalizeWithWordSpaces(query);
        String compactQuery = normQuery.replace(" ", "");
        boolean hasQuery = !compactQuery.isEmpty();

        List<Channel> base;
        if (CATEGORY_RECENT.equals(categoryKey)) {
            base = new ArrayList<>();
            if (recentKeys != null && !recentKeys.isEmpty()) {
                Map<String, Channel> byKey = new HashMap<>();
                for (Channel c : source) {
                    if (c.getId() != null) byKey.put(c.getId(), c);
                    if (c.getName() != null) byKey.put(c.getName(), c);
                }
                for (String rk : recentKeys) {
                    Channel match = byKey.get(rk);
                    if (match != null && !base.contains(match)) {
                        base.add(match);
                    }
                }
            }
        } else if (CATEGORY_FAVORITES.equals(categoryKey)) {
            base = new ArrayList<>();
            for (Channel c : source) {
                if (c.isFavorite()) {
                    base.add(c);
                }
            }
        } else if (categoryKey == null || categoryKey.isEmpty() || CATEGORY_ALL.equals(categoryKey)) {
            base = source;
        } else {
            base = new ArrayList<>();
            for (Channel c : source) {
                if (categoryKey.equals(c.getCategory())) {
                    base.add(c);
                }
            }
        }

        if (!hasQuery) {
            return new ArrayList<>(base);
        }

        List<Channel> filtered = new ArrayList<>();
        for (Channel c : base) {
            String numStr = String.valueOf(c.getNumber());
            String normName = normalizeWithWordSpaces(c.getName());
            String compactName = normName.replace(" ", "");
            if (numStr.equals(compactQuery)
                    || normName.contains(normQuery)
                    || compactName.contains(compactQuery)) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    public synchronized Map<String, Integer> getCategoryCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Channel c : allChannels) {
            String cat = (c.getCategory() != null && !c.getCategory().trim().isEmpty())
                    ? c.getCategory().trim()
                    : "Khác";
            Integer prev = counts.get(cat);
            counts.put(cat, prev == null ? 1 : prev + 1);
        }
        return counts;
    }

    public synchronized String getEpgUrl() {
        return epgUrl;
    }

    public static int getGroupPriority(String g) {
        if (g == null) return 15;
        String gUp = g.toUpperCase(Locale.ROOT);
        if ("VTV".equals(gUp) || gUp.contains("VTV QUỐC GIA")) return 1;
        if (gUp.contains("VTVCAB")) return 2;
        if (gUp.contains("SCTV")) return 3;
        if (gUp.contains("HTV")) return 4;
        if (gUp.contains("THIẾT YẾU")) return 5;
        if (gUp.contains("THỂ THAO")) return 6;
        if (gUp.contains("GIẢI TRÍ") || gUp.contains("IN THE BOX")) return 7;
        if (gUp.contains("ĐỊA PHƯƠNG")) return 8;
        if (gUp.contains("QUỐC TẾ")) return 9;
        if (gUp.contains("TV360") || gUp.contains("VTVPRIME")) return 10;
        if (gUp.contains("LIVE EVENTS") || gUp.contains("TVB")) return 11;
        if (gUp.contains("COLA") || gUp.contains("GÀ VÀNG") || gUp.contains("KHÁN ĐÀI") || gUp.contains("XÔI CHÈ")) return 12;
        if (gUp.contains("HÀN QUỐC") || gUp.contains("TRUNG QUỐC") || gUp.contains("THÁI LAN") || gUp.contains("ISRAEL")) return 13;
        if (gUp.contains("RADIO")) return 14;
        return 15;
    }

    private static int extractChannelNumber(String title, Pattern pattern) {
        Matcher m = pattern.matcher(title);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (Exception ignored) {}
        }
        return 999;
    }

    private void initEmergencyChannels() {
        allChannels = new ArrayList<>();
        int chNum = 1;
        allChannels.add(createChannel(chNum++, "vtv1", "VTV1 HD - Thời sự", "VTV",
                "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv1__vtv720p-h264/index.m3u8",
                "https://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv1__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV1-HD-1080p/playlist.m3u8"));
        allChannels.add(createChannel(chNum++, "vtv2", "VTV2 HD - Khoa học Giáo dục", "VTV",
                "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv2__vtv720p-h264/index.m3u8",
                "https://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv2__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV2-HD-1080p/playlist.m3u8"));
        allChannels.add(createChannel(chNum++, "vtv3", "VTV3 HD - Giải trí tổng hợp", "VTV",
                "http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv3__vtv720p-h264/index.m3u8",
                "https://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv3__vtv720p-h264/index.m3u8",
                "http://1011154949.vnns.net/CDN-FPT02/VTV3-HD-1080p/playlist.m3u8"));
    }

    private Channel createChannel(int number, String id, String name, String category, String url, String... backups) {
        Channel channel = new Channel(number, id, name, category, url);
        if (backups != null) {
            for (String b : backups) {
                if (b != null && !b.isEmpty()) {
                    channel.addBackupUrl(b);
                }
            }
        }
        return channel;
    }

    public synchronized List<Channel> getAllChannels() {
        return new ArrayList<>(allChannels);
    }

    public synchronized Channel findChannelByNumber(int number) {
        for (Channel c : allChannels) {
            if (c.getNumber() == number) {
                return c;
            }
        }
        return null;
    }

    public synchronized int getNextChannelNumber(int currentNumber) {
        for (int i = 0; i < allChannels.size(); i++) {
            if (allChannels.get(i).getNumber() == currentNumber) {
                if (i < allChannels.size() - 1) {
                    return allChannels.get(i + 1).getNumber();
                } else {
                    return allChannels.get(0).getNumber();
                }
            }
        }
        return allChannels.isEmpty() ? 1 : allChannels.get(0).getNumber();
    }

    public synchronized int getPreviousChannelNumber(int currentNumber) {
        for (int i = 0; i < allChannels.size(); i++) {
            if (allChannels.get(i).getNumber() == currentNumber) {
                if (i > 0) {
                    return allChannels.get(i - 1).getNumber();
                } else {
                    return allChannels.get(allChannels.size() - 1).getNumber();
                }
            }
        }
        return allChannels.isEmpty() ? 1 : allChannels.get(0).getNumber();
    }

    public synchronized void toggleFavorite(Channel channel) {
        if (channel == null) return;
        channel.setFavorite(!channel.isFavorite());
        saveFavorites();
    }

    private synchronized void saveFavorites() {
        Set<String> favIds = new HashSet<>();
        for (Channel c : allChannels) {
            if (c.isFavorite()) {
                favIds.add(c.getId());
                favIds.add(c.getName());
            }
        }
        prefs.edit().putStringSet(KEY_FAVORITES, favIds).apply();
    }

    private synchronized void loadFavorites() {
        Set<String> favIds = prefs.getStringSet(KEY_FAVORITES, new HashSet<>());
        if (favIds != null && !favIds.isEmpty()) {
            for (Channel c : allChannels) {
                if (favIds.contains(c.getId()) || favIds.contains(c.getName())) {
                    c.setFavorite(true);
                }
            }
        }
    }

    public void markChannelWatched(Channel channel) {
        if (channel == null) return;
        saveLastChannelNumber(channel.getNumber());
        String key = (channel.getId() != null && !channel.getId().isEmpty())
                ? channel.getId()
                : channel.getName();
        appSettings.recordRecentChannelKey(key);
    }

    public void saveLastChannelNumber(int number) {
        prefs.edit().putInt(KEY_LAST_CHANNEL, number).apply();
    }

    public int getLastChannelNumber() {
        return prefs.getInt(KEY_LAST_CHANNEL, 1);
    }
}
