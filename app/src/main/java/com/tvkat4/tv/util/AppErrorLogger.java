package com.tvkat4.tv.util;

import android.content.Context;
import android.os.Build;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tvkat4.tv.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Thread-safe persistent ring-buffer logger for app crashes, channel playback/DRM failures,
 * and remote M3U/network errors. Compatible with Android 4.4 KitKat (API 19) through API 33.
 */
public class AppErrorLogger {

    public static final String CATEGORY_CRASH = "CRASH";
    public static final String CATEGORY_PLAYBACK = "PLAYBACK";
    public static final String CATEGORY_NETWORK = "NETWORK";

    private static final String LOG_FILE_NAME = "error_logs.json";
    private static final int DEFAULT_MAX_ENTRIES = 100;
    private static final int MAX_DETAIL_CHARS = 3500;
    private static final long DEDUPE_WINDOW_MS = 3000L;

    private static AppErrorLogger instance;

    private final File logFile;
    private final int maxEntries;
    private final List<ErrorEntry> entries = new ArrayList<>();
    private boolean loaded = false;

    public static final class ErrorEntry {
        public final long timestampMs;
        public final String category;
        public final String title;
        public final String summary;
        public final String detail;

        public ErrorEntry(long timestampMs, String category, String title, String summary, String detail) {
            this.timestampMs = timestampMs;
            this.category = (category != null && !category.isEmpty()) ? category : CATEGORY_PLAYBACK;
            this.title = title != null ? title : "";
            this.summary = summary != null ? summary : "";
            this.detail = detail != null ? detail : "";
        }

        public String getCategoryDisplayName() {
            if (CATEGORY_CRASH.equals(category)) {
                return "💥 Văng app";
            }
            if (CATEGORY_NETWORK.equals(category)) {
                return "🌐 Mạng / M3U";
            }
            return "📺 Lỗi phát kênh";
        }

        private static final ThreadLocal<SimpleDateFormat> TIME_FORMAT =
                new ThreadLocal<SimpleDateFormat>() {
                    @Override
                    protected SimpleDateFormat initialValue() {
                        return new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault());
                    }
                };

        public String getFormattedTime() {
            SimpleDateFormat fmt = TIME_FORMAT.get();
            if (fmt == null) {
                fmt = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault());
            }
            return fmt.format(new Date(timestampMs));
        }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("timestampMs", timestampMs);
            obj.addProperty("category", category);
            obj.addProperty("title", title);
            obj.addProperty("summary", summary);
            obj.addProperty("detail", detail);
            return obj;
        }

        public static ErrorEntry fromJson(JsonObject obj) {
            if (obj == null) {
                return null;
            }
            long ts = obj.has("timestampMs") ? obj.get("timestampMs").getAsLong() : System.currentTimeMillis();
            String cat = obj.has("category") ? obj.get("category").getAsString() : CATEGORY_PLAYBACK;
            String title = obj.has("title") ? obj.get("title").getAsString() : "";
            String summary = obj.has("summary") ? obj.get("summary").getAsString() : "";
            String detail = obj.has("detail") ? obj.get("detail").getAsString() : "";
            return new ErrorEntry(ts, cat, title, summary, detail);
        }
    }

    public AppErrorLogger(File logFile, int maxEntries) {
        this.logFile = logFile;
        this.maxEntries = Math.max(1, maxEntries);
    }

    public static synchronized AppErrorLogger getInstance(Context context) {
        if (instance == null) {
            Context appCtx = context.getApplicationContext();
            File storeFile = new File(appCtx.getFilesDir(), LOG_FILE_NAME);
            instance = new AppErrorLogger(storeFile, DEFAULT_MAX_ENTRIES);
        }
        return instance;
    }

    public synchronized void recordCrash(String sourceTitle, Thread thread, Throwable throwable) {
        recordCrash(sourceTitle, thread != null ? thread.getName() : "unknown", throwable,
                buildAndroidDeviceSummary());
    }

    public synchronized void recordCrash(
            String sourceTitle,
            String threadName,
            Throwable throwable,
            String deviceSummary) {
        String excTitle = (sourceTitle != null && !sourceTitle.isEmpty())
                ? sourceTitle
                : "Văng ứng dụng (Thread: " + (threadName != null ? threadName : "unknown") + ")";
        String summary = formatThrowableShort(throwable);

        StringBuilder detail = new StringBuilder();
        appendLineIfPresent(detail, "Thiết bị: ", deviceSummary);
        appendLineIfPresent(detail, "Thread: ", threadName);
        if (throwable != null) {
            detail.append('\n').append(formatStackTraceBounded(throwable));
        }

        addEntryLocked(new ErrorEntry(
                System.currentTimeMillis(),
                CATEGORY_CRASH,
                excTitle,
                summary,
                truncate(detail.toString(), MAX_DETAIL_CHARS)));
    }

    public synchronized void recordPlaybackError(
            String title,
            int channelNumber,
            String channelName,
            String streamUrl,
            String sourceLabel,
            String reason,
            Throwable cause) {
        String channelLabel = formatChannelLabel(channelNumber, channelName);
        String summaryPrefix = !channelLabel.isEmpty() ? (channelLabel + " — ") : "";
        String rawReason = (reason != null && !reason.isEmpty()) ? reason : formatThrowableShort(cause);
        String summary = summaryPrefix + rawReason;

        StringBuilder detail = new StringBuilder();
        appendLineIfPresent(detail, "Thiết bị: ", buildAndroidDeviceSummary());
        appendLineIfPresent(detail, "Kênh: ", channelLabel);
        appendLineIfPresent(detail, "Nguồn phát: ", sourceLabel);
        appendLineIfPresent(detail, "URL: ", streamUrl);
        appendLineIfPresent(detail, "Chi tiết: ", reason);
        if (cause != null) {
            detail.append('\n').append(formatStackTraceBounded(cause));
        }

        addEntryLocked(new ErrorEntry(
                System.currentTimeMillis(),
                CATEGORY_PLAYBACK,
                title != null && !title.isEmpty() ? title : "Lỗi phát luồng video",
                summary,
                truncate(detail.toString(), MAX_DETAIL_CHARS)));
    }

    public synchronized void recordNetworkError(
            String title,
            String url,
            String reason,
            Throwable cause) {
        String rawReason = (reason != null && !reason.isEmpty()) ? reason : formatThrowableShort(cause);
        String cleanUrl = url != null ? url.trim() : "";
        String summary = !cleanUrl.isEmpty()
                ? (!rawReason.isEmpty() ? (rawReason + " — " + cleanUrl) : cleanUrl)
                : rawReason;
        StringBuilder detail = new StringBuilder();
        appendLineIfPresent(detail, "Thiết bị: ", buildAndroidDeviceSummary());
        appendLineIfPresent(detail, "URL: ", cleanUrl);
        appendLineIfPresent(detail, "Chi tiết: ", reason);
        if (cause != null) {
            detail.append('\n').append(formatStackTraceBounded(cause));
        }

        addEntryLocked(new ErrorEntry(
                System.currentTimeMillis(),
                CATEGORY_NETWORK,
                title != null && !title.isEmpty() ? title : "Lỗi tải danh sách kênh",
                summary,
                truncate(detail.toString(), MAX_DETAIL_CHARS)));
    }

    public synchronized List<ErrorEntry> getEntries() {
        ensureLoadedLocked();
        return new ArrayList<>(entries);
    }

    public synchronized List<ErrorEntry> getEntriesByCategory(String category) {
        ensureLoadedLocked();
        if (category == null || category.isEmpty() || "ALL".equalsIgnoreCase(category)) {
            return new ArrayList<>(entries);
        }
        List<ErrorEntry> filtered = new ArrayList<>();
        for (ErrorEntry entry : entries) {
            if (category.equalsIgnoreCase(entry.category)) {
                filtered.add(entry);
            }
        }
        return filtered;
    }

    public synchronized int getEntryCount() {
        ensureLoadedLocked();
        return entries.size();
    }

    public synchronized int getCountByCategory(String category) {
        ensureLoadedLocked();
        if (category == null || category.isEmpty() || "ALL".equalsIgnoreCase(category)) {
            return entries.size();
        }
        int count = 0;
        for (ErrorEntry entry : entries) {
            if (category.equalsIgnoreCase(entry.category)) {
                count++;
            }
        }
        return count;
    }

    public synchronized void clear() {
        entries.clear();
        loaded = true;
        persistLocked();
    }

    public static String formatEntryForClipboard(ErrorEntry entry) {
        if (entry == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(entry.getFormattedTime()).append("] ")
                .append(entry.getCategoryDisplayName()).append('\n');
        sb.append(entry.title).append('\n');
        if (!entry.summary.isEmpty()) {
            sb.append("Tóm tắt: ").append(entry.summary).append('\n');
        }
        if (!entry.detail.isEmpty()) {
            sb.append('\n').append(entry.detail);
        }
        return sb.toString();
    }

    public static String formatAllEntriesForClipboard(List<ErrorEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("=== TVKat4 Error Logs (").append(entries.size()).append(") ===\n\n");
        for (int i = 0; i < entries.size(); i++) {
            sb.append(formatEntryForClipboard(entries.get(i)));
            if (i < entries.size() - 1) {
                sb.append("\n----------------------------------------\n\n");
            }
        }
        return sb.toString();
    }

    public static String buildAndroidDeviceSummary() {
        try {
            String model = Build.MODEL != null ? Build.MODEL : "unknown";
            String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
            String release = Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "";
            return "TVKat4 v" + BuildConfig.VERSION_NAME
                    + " (code " + BuildConfig.VERSION_CODE + ") | "
                    + (manufacturer.isEmpty() ? model : manufacturer + " " + model)
                    + " | Android " + release + " (API " + Build.VERSION.SDK_INT + ")";
        } catch (Throwable ignored) {
            return "Android SDK";
        }
    }

    private void addEntryLocked(ErrorEntry entry) {
        ensureLoadedLocked();
        if (!entries.isEmpty()) {
            ErrorEntry head = entries.get(0);
            if (head.category.equals(entry.category)
                    && head.title.equals(entry.title)
                    && head.summary.equals(entry.summary)
                    && Math.abs(entry.timestampMs - head.timestampMs) <= DEDUPE_WINDOW_MS) {
                return;
            }
        }
        entries.add(0, entry);
        while (entries.size() > maxEntries) {
            entries.remove(entries.size() - 1);
        }
        persistLocked();
    }

    private void ensureLoadedLocked() {
        if (loaded) {
            return;
        }
        loaded = true;
        entries.clear();
        if (logFile == null || !logFile.exists()) {
            return;
        }
        try {
            String jsonStr = readUtf8File(logFile);
            if (jsonStr.trim().isEmpty()) {
                return;
            }
            JsonElement parsed = JsonParser.parseString(jsonStr);
            if (parsed != null && parsed.isJsonArray()) {
                JsonArray arr = parsed.getAsJsonArray();
                for (JsonElement el : arr) {
                    if (el != null && el.isJsonObject()) {
                        ErrorEntry entry = ErrorEntry.fromJson(el.getAsJsonObject());
                        if (entry != null) {
                            entries.add(entry);
                        }
                    }
                    if (entries.size() >= maxEntries) {
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
            entries.clear();
        }
    }

    private void persistLocked() {
        if (logFile == null) {
            return;
        }
        File parent = logFile.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        JsonArray arr = new JsonArray();
        for (ErrorEntry entry : entries) {
            arr.add(entry.toJson());
        }
        File tmpFile = new File(logFile.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
            fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (Throwable ignored) {
            return;
        }
        if (!tmpFile.renameTo(logFile)) {
            if (logFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                logFile.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tmpFile.renameTo(logFile);
        }
    }

    private static String readUtf8File(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String formatChannelLabel(int channelNumber, String channelName) {
        String cleanName = channelName != null ? channelName.trim() : "";
        if (channelNumber > 0 && !cleanName.isEmpty()) {
            return String.format(Locale.ROOT, "#%02d %s", channelNumber, cleanName);
        }
        if (channelNumber > 0) {
            return String.format(Locale.ROOT, "#%02d", channelNumber);
        }
        return cleanName;
    }

    private static void appendLineIfPresent(StringBuilder sb, String label, String value) {
        if (value != null && !value.trim().isEmpty()) {
            sb.append(label).append(value.trim()).append('\n');
        }
    }

    private static String formatThrowableShort(Throwable t) {
        if (t == null) {
            return "";
        }
        String msg = t.getMessage();
        String name = t.getClass().getSimpleName();
        return (msg != null && !msg.isEmpty()) ? (name + ": " + msg) : name;
    }

    private static String formatStackTraceBounded(Throwable t) {
        StringBuilder out = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (depth > 0) {
                out.append("Caused by: ");
            }
            out.append(cur.toString()).append('\n');
            StackTraceElement[] frames = cur.getStackTrace();
            int maxFrames = depth == 0 ? 10 : 8;
            int limit = Math.min(frames.length, maxFrames);
            for (int i = 0; i < limit; i++) {
                out.append("  at ").append(frames[i].toString()).append('\n');
            }
            if (frames.length > limit) {
                out.append("  ... (còn ").append(frames.length - limit).append(" dòng)\n");
            }
            cur = cur.getCause();
            depth++;
        }
        return out.toString();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s != null ? s : "";
        }
        return s.substring(0, maxLen) + "...";
    }
}
