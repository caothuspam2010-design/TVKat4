package com.tvkat4.tv.util;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tvkat4.tv.BuildConfig;
import com.tvkat4.tv.R;
import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.data.ChannelRepository;
import com.tvkat4.tv.data.EpgRepository;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.player.TLSSocketFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Checks GitHub Releases (or custom version.json) for newer TVKat4 APK builds
 * and downloads/installs updates safely on Android 4.4 KitKat through Android 14.
 */
public final class AppUpdateManager {

    public static final class UpdateInfo {
        public final int versionCode;
        public final String versionName;
        public final String apkUrl;
        public final String releaseNotes;
        public final long sizeBytes;
        public final boolean hasUpdate;

        public UpdateInfo(
                int versionCode,
                String versionName,
                String apkUrl,
                String releaseNotes,
                long sizeBytes,
                boolean hasUpdate) {
            this.versionCode = versionCode;
            this.versionName = versionName != null ? versionName : "";
            this.apkUrl = apkUrl != null ? apkUrl : "";
            this.releaseNotes = releaseNotes != null ? releaseNotes : "";
            this.sizeBytes = sizeBytes;
            this.hasUpdate = hasUpdate;
        }
    }

    public interface CheckCallback {
        void onResult(UpdateInfo info);
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDownloaded(File apkFile);
        void onError(String message);
    }

    private AppUpdateManager() {
    }

    /**
     * Accepts "owner/repo", "https://github.com/owner/repo", a full GitHub API URL, or a raw version.json URL.
     */
    public static String resolveEndpointUrl(String rawInput) {
        if (rawInput == null) return "";
        String s = rawInput.trim();
        if (s.isEmpty()) return "";

        if (s.startsWith("https://github.com/") || s.startsWith("http://github.com/")) {
            String path = s.replaceFirst("^https?://github\\.com/", "");
            while (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            if (path.endsWith(".git")) {
                path = path.substring(0, path.length() - 4);
            }
            String[] parts = path.split("/");
            if (parts.length >= 2) {
                return "https://api.github.com/repos/" + parts[0] + "/" + parts[1] + "/releases/latest";
            }
        }

        if (!s.contains("://") && s.contains("/")) {
            String[] parts = s.split("/");
            if (parts.length == 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                return "https://api.github.com/repos/" + parts[0] + "/" + parts[1] + "/releases/latest";
            }
        }

        return s;
    }

    public static UpdateInfo parseUpdateResponse(
            String json,
            int currentVersionCode,
            String currentVersionName) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) {
                return null;
            }
            JsonObject obj = root.getAsJsonObject();

            // Custom version.json format
            if (obj.has("apkUrl")) {
                int remoteCode = obj.has("versionCode") ? obj.get("versionCode").getAsInt() : 0;
                String remoteName = obj.has("versionName") ? obj.get("versionName").getAsString() : "";
                String apkUrl = obj.get("apkUrl").getAsString();
                String notes = obj.has("notes") ? obj.get("notes").getAsString() : "";
                long size = obj.has("sizeBytes") ? obj.get("sizeBytes").getAsLong() : 0L;
                boolean hasNewer = (remoteCode > currentVersionCode)
                        || compareSemanticVersions(remoteName, currentVersionName) > 0;
                return new UpdateInfo(remoteCode, remoteName, apkUrl, notes, size,
                        hasNewer && apkUrl != null && !apkUrl.trim().isEmpty());
            }

            // GitHub Releases API format
            String tag = obj.has("tag_name") ? obj.get("tag_name").getAsString() : "";
            String name = obj.has("name") ? obj.get("name").getAsString() : tag;
            String body = obj.has("body") ? obj.get("body").getAsString() : "";
            String versionName = !tag.isEmpty() ? tag.replaceFirst("^[vV]", "") : name;

            String apkUrl = "";
            long apkSize = 0L;
            if (obj.has("assets") && obj.get("assets").isJsonArray()) {
                JsonArray assets = obj.getAsJsonArray("assets");
                for (JsonElement el : assets) {
                    if (!el.isJsonObject()) continue;
                    JsonObject asset = el.getAsJsonObject();
                    String assetName = asset.has("name") ? asset.get("name").getAsString() : "";
                    String dlUrl = asset.has("browser_download_url")
                            ? asset.get("browser_download_url").getAsString()
                            : "";
                    if (assetName.toLowerCase(Locale.ROOT).endsWith(".apk") && !dlUrl.isEmpty()) {
                        apkUrl = dlUrl;
                        apkSize = asset.has("size") ? asset.get("size").getAsLong() : 0L;
                        if (assetName.toLowerCase(Locale.ROOT).contains("release")) {
                            break;
                        }
                    }
                }
            }

            boolean hasNewer = compareSemanticVersions(versionName, currentVersionName) > 0;
            return new UpdateInfo(0, versionName, apkUrl, body, apkSize,
                    hasNewer && !apkUrl.isEmpty());
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static int compareSemanticVersions(String v1, String v2) {
        int[] a = parseVersionParts(v1);
        int[] b = parseVersionParts(v2);
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int p1 = i < a.length ? a[i] : 0;
            int p2 = i < b.length ? b[i] : 0;
            if (p1 != p2) {
                return Integer.compare(p1, p2);
            }
        }
        return 0;
    }

    private static int[] parseVersionParts(String version) {
        if (version == null) return new int[0];
        String clean = version.trim().replaceFirst("^[vV]", "");
        int dash = clean.indexOf('-');
        if (dash >= 0) {
            clean = clean.substring(0, dash);
        }
        if (clean.isEmpty()) return new int[0];
        String[] tokens = clean.split("\\.");
        int[] nums = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            try {
                nums[i] = Integer.parseInt(tokens[i].replaceAll("[^0-9]", ""));
            } catch (Exception ignored) {
                nums[i] = 0;
            }
        }
        return nums;
    }

    public static void checkForUpdate(Context context, String rawSource, CheckCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final String endpoint = resolveEndpointUrl(rawSource);
        if (endpoint.isEmpty()) {
            AppExecutors.getInstance().postMain(() -> {
                if (callback != null) {
                    callback.onError("Chưa cấu hình kho GitHub cập nhật (ví dụ: tenban/TVKat4).");
                }
            });
            return;
        }

        AppExecutors.getInstance().network().execute(() -> {
            HttpURLConnection conn = null;
            try {
                TLSSocketFactory.configureSystemTls(AppSettings.getInstance(appCtx).isAllowLegacyTls());
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("Accept", "application/vnd.github+json, application/json");
                conn.setRequestProperty("User-Agent", "TVKat4/" + BuildConfig.VERSION_NAME);

                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("GitHub HTTP " + code);
                }

                String json;
                try (InputStream is = conn.getInputStream();
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        bos.write(buf, 0, n);
                    }
                    json = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                }

                final UpdateInfo info = parseUpdateResponse(
                        json, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
                if (info == null) {
                    throw new IllegalStateException("Không đọc được thông tin bản phát hành từ GitHub.");
                }
                AppExecutors.getInstance().postMain(() -> {
                    if (callback != null) callback.onResult(info);
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : "Lỗi kiểm tra cập nhật";
                AppErrorLogger.getInstance(appCtx).recordNetworkError(
                        "Lỗi kiểm tra cập nhật ứng dụng",
                        endpoint,
                        msg,
                        e);
                AppExecutors.getInstance().postMain(() -> {
                    if (callback != null) callback.onError(msg);
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static void downloadApk(Context context, String apkUrl, DownloadCallback callback) {
        final Context appCtx = context.getApplicationContext();
        AppExecutors.getInstance().network().execute(() -> {
            HttpURLConnection conn = null;
            File outFile = getTargetApkFile(appCtx);
            File tmpFile = new File(outFile.getAbsolutePath() + ".part");
            try {
                TLSSocketFactory.configureSystemTls(AppSettings.getInstance(appCtx).isAllowLegacyTls());
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "TVKat4/" + BuildConfig.VERSION_NAME);

                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("Tải APK thất bại (HTTP " + code + ")");
                }

                long total = conn.getContentLength();
                File parent = outFile.getParentFile();
                if (parent != null && !parent.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }

                long downloaded = 0;
                int lastPct = -1;
                try (InputStream is = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        fos.write(buf, 0, n);
                        downloaded += n;
                        if (total > 0 && callback != null) {
                            int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int reportPct = pct;
                                AppExecutors.getInstance().postMain(() -> callback.onProgress(reportPct));
                            }
                        }
                    }
                    fos.flush();
                }

                if (!tmpFile.renameTo(outFile)) {
                    if (outFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        outFile.delete();
                    }
                    if (!tmpFile.renameTo(outFile)) {
                        throw new IllegalStateException("Không thể lưu tệp APK cập nhật.");
                    }
                }

                AppExecutors.getInstance().postMain(() -> {
                    if (callback != null) callback.onDownloaded(outFile);
                });
            } catch (Exception e) {
                if (tmpFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmpFile.delete();
                }
                final String msg = e.getMessage() != null ? e.getMessage() : "Lỗi tải bản cập nhật";
                AppErrorLogger.getInstance(appCtx).recordNetworkError(
                        "Lỗi tải tệp APK cập nhật",
                        apkUrl,
                        msg,
                        e);
                AppExecutors.getInstance().postMain(() -> {
                    if (callback != null) callback.onError(msg);
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static File getTargetApkFile(Context context) {
        File baseDir;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            File extCache = context.getExternalCacheDir();
            baseDir = extCache != null ? extCache : context.getCacheDir();
        } else {
            baseDir = context.getCacheDir();
        }
        return new File(new File(baseDir, "updates"), "tvkat4-update.apk");
    }

    public static void installApk(Activity activity, File apkFile) {
        if (activity == null || apkFile == null || !apkFile.exists()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                    .setTitle("Cấp quyền cài đặt ứng dụng")
                    .setMessage("Android 8+ yêu cầu cho phép TVKat4 cài đặt tệp APK cập nhật. Nhấn Mở cài đặt rồi quay lại.")
                    .setPositiveButton("Mở cài đặt", (d, w) -> {
                        Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(permIntent);
                    })
                    .setNegativeButton("Đóng", null)
                    .show();
            return;
        }

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Uri apkUri;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            apkUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            apkUri = Uri.fromFile(apkFile);
        }
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        activity.startActivity(intent);
    }

    /**
     * Unified TV-friendly Update Menu: refresh M3U/EPG channels or check/install GitHub APK release.
     */
    public static void showUpdateHubDialog(final Activity activity, final Runnable onChannelsSyncTriggered) {
        if (activity == null || activity.isFinishing()) return;
        final AppSettings settings = AppSettings.getInstance(activity);
        String repo = settings.getUpdateSource();
        String repoStatus = repo.isEmpty() ? "Chưa đặt repo GitHub" : repo;

        String[] items = new String[]{
                "📺 Cập nhật danh sách kênh & Lịch phát sóng ngay",
                "🚀 Kiểm tra & Nâng cấp ứng dụng từ GitHub (" + BuildConfig.VERSION_NAME + ")",
                "🔗 Cấu hình kho GitHub cập nhật (" + repoStatus + ")"
        };

        new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                .setTitle("🔄 Cập nhật TVKat4 (v" + BuildConfig.VERSION_NAME + ")")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        Toast.makeText(activity, "Đang đồng bộ danh sách kênh & EPG...", Toast.LENGTH_SHORT).show();
                        ChannelRepository repoInst = ChannelRepository.getInstance(activity);
                        repoInst.syncChannelsFromRemote(new ChannelRepository.OnChannelsUpdatedListener() {
                            @Override
                            public void onChannelsUpdated(List<Channel> channels) {
                                if (!activity.isFinishing()) {
                                    Toast.makeText(activity, "Đã cập nhật " + channels.size() + " kênh", Toast.LENGTH_SHORT).show();
                                    String epgUrl = repoInst.getEpgUrl();
                                    if (!epgUrl.isEmpty()) {
                                        EpgRepository.getInstance(activity).syncIfNeeded(epgUrl, channels, true);
                                    }
                                    if (onChannelsSyncTriggered != null) {
                                        onChannelsSyncTriggered.run();
                                    }
                                }
                            }

                            @Override
                            public void onChannelsUpdateFailed(String error) {
                                if (!activity.isFinishing()) {
                                    Toast.makeText(activity, "Lỗi cập nhật kênh: " + error, Toast.LENGTH_LONG).show();
                                }
                            }
                        });
                    } else if (which == 1) {
                        startGitHubAppUpdateFlow(activity);
                    } else {
                        showConfigureRepoDialog(activity, null);
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    public static void startGitHubAppUpdateFlow(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final AppSettings settings = AppSettings.getInstance(activity);
        String source = settings.getUpdateSource();
        if (source.isEmpty()) {
            showConfigureRepoDialog(activity, () -> startGitHubAppUpdateFlow(activity));
            return;
        }

        Toast.makeText(activity, "Đang kiểm tra bản mới trên GitHub...", Toast.LENGTH_SHORT).show();
        checkForUpdate(activity, source, new CheckCallback() {
            @Override
            public void onResult(UpdateInfo info) {
                if (activity.isFinishing()) return;
                if (!info.hasUpdate) {
                    new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                            .setTitle("✅ Đang dùng bản mới nhất")
                            .setMessage("Phiên bản hiện tại: v" + BuildConfig.VERSION_NAME
                                    + (info.versionName.isEmpty() ? "" : "\nBản mới nhất trên GitHub: v" + info.versionName))
                            .setPositiveButton("Đóng", null)
                            .show();
                    return;
                }

                String sizeText = info.sizeBytes > 0
                        ? String.format(Locale.getDefault(), "\nDung lượng: %.1f MB", info.sizeBytes / (1024f * 1024f))
                        : "";
                String notes = info.releaseNotes.isEmpty() ? "" : ("\n\nGhi chú:\n" + info.releaseNotes);

                new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                        .setTitle("🎉 Có bản mới: v" + info.versionName)
                        .setMessage("Hiện tại: v" + BuildConfig.VERSION_NAME + sizeText + notes)
                        .setPositiveButton("⬇️ Tải & Cài đặt", (d, w) -> downloadAndPromptInstall(activity, info.apkUrl))
                        .setNegativeButton("Để sau", null)
                        .show();
            }

            @Override
            public void onError(String message) {
                if (activity.isFinishing()) return;
                new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                        .setTitle("⚠️ Không thể kiểm tra cập nhật")
                        .setMessage(message + "\n\nNguồn hiện tại: " + settings.getUpdateSource())
                        .setNeutralButton("Đổi kho GitHub", (d, w) -> showConfigureRepoDialog(activity, null))
                        .setPositiveButton("Đóng", null)
                        .show();
            }
        });
    }

    private static void downloadAndPromptInstall(final Activity activity, final String apkUrl) {
        Toast.makeText(activity, "Đang tải tệp APK cập nhật...", Toast.LENGTH_LONG).show();
        downloadApk(activity, apkUrl, new DownloadCallback() {
            private int lastShownBucket = -1;

            @Override
            public void onProgress(int percent) {
                int bucket = percent / 25;
                if (bucket > lastShownBucket && percent < 100 && !activity.isFinishing()) {
                    lastShownBucket = bucket;
                    Toast.makeText(activity, "Đang tải bản cập nhật: " + percent + "%", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onDownloaded(File apkFile) {
                if (!activity.isFinishing()) {
                    Toast.makeText(activity, "Tải xong! Đang mở trình cài đặt...", Toast.LENGTH_SHORT).show();
                    installApk(activity, apkFile);
                }
            }

            @Override
            public void onError(String message) {
                if (!activity.isFinishing()) {
                    Toast.makeText(activity, "Lỗi tải APK: " + message, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    public static void showConfigureRepoDialog(final Activity activity, final Runnable onSaved) {
        final AppSettings settings = AppSettings.getInstance(activity);
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("ten-github/TVKat4 hoặc URL version.json");
        input.setText(settings.getUpdateSource());
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF90A4AE);

        new AlertDialog.Builder(activity, R.style.DarkAlertDialog)
                .setTitle("🔗 Kho GitHub cập nhật App")
                .setMessage("Nhập dạng 'owner/repo' (ví dụ: vuminhthanh12/TVKat4) hoặc URL tệp version.json trên GitHub:")
                .setView(input)
                .setPositiveButton("Lưu", (d, w) -> {
                    settings.setUpdateSource(input.getText() != null ? input.getText().toString() : "");
                    Toast.makeText(activity, "Đã lưu kho cập nhật GitHub", Toast.LENGTH_SHORT).show();
                    if (onSaved != null) {
                        onSaved.run();
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }
}
