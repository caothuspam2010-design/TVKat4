package com.tvkat4.tv.data;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.model.EpgProgram;
import com.tvkat4.tv.player.TLSSocketFactory;
import com.tvkat4.tv.util.AppErrorLogger;
import com.tvkat4.tv.util.AppExecutors;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

/**
 * Streaming XMLTV EPG parser and cache.
 * Filters strictly to active playlist channel IDs and a 24-hour window during parsing
 * to stay under strict RAM budgets on Android 4.4 KitKat TV boxes.
 */
public class EpgRepository {

    public static final class NowNextPair {
        public final EpgProgram now;
        public final EpgProgram next;

        public NowNextPair(EpgProgram now, EpgProgram next) {
            this.now = now;
            this.next = next;
        }
    }

    public interface OnEpgUpdatedListener {
        void onEpgUpdated();
    }

    private static final String TAG = "EpgRepository";
    private static final String CACHE_FILE_NAME = "epg_cache.json";
    private static final long CACHE_TTL_MS = 4L * 60L * 60L * 1000L; // 4 hours
    private static final long PAST_WINDOW_MS = 2L * 60L * 60L * 1000L;
    private static final long FUTURE_WINDOW_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_PROGRAMS_PER_CHANNEL = 16;

    private static volatile EpgRepository instance;

    private final Context context;
    private final File cacheFile;
    private final Gson gson = new Gson();
    private final AtomicBoolean isSyncing = new AtomicBoolean(false);
    private final Map<String, List<EpgProgram>> programsByChannel = new HashMap<>();
    private final List<OnEpgUpdatedListener> listeners = new ArrayList<>();
    private long lastSyncTimeMs = 0L;

    private EpgRepository(Context context) {
        this.context = context.getApplicationContext();
        this.cacheFile = new File(this.context.getFilesDir(), CACHE_FILE_NAME);
        loadCacheAsync();
    }

    public static EpgRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (EpgRepository.class) {
                if (instance == null) {
                    instance = new EpgRepository(context);
                }
            }
        }
        return instance;
    }

    public synchronized void addListener(OnEpgUpdatedListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public synchronized void removeListener(OnEpgUpdatedListener listener) {
        listeners.remove(listener);
    }

    private void loadCacheAsync() {
        AppExecutors.getInstance().disk().execute(() -> {
            if (!cacheFile.exists() || cacheFile.length() == 0) {
                return;
            }
            try (FileInputStream fis = new FileInputStream(cacheFile)) {
                byte[] bytes = new byte[(int) Math.min(cacheFile.length(), 4 * 1024 * 1024)];
                int readTotal = 0;
                while (readTotal < bytes.length) {
                    int n = fis.read(bytes, readTotal, bytes.length - readTotal);
                    if (n < 0) break;
                    readTotal += n;
                }
                String json = new String(bytes, 0, readTotal, StandardCharsets.UTF_8);
                Type type = new TypeToken<Map<String, List<EpgProgram>>>() {}.getType();
                Map<String, List<EpgProgram>> loaded = gson.fromJson(json, type);
                if (loaded != null && !loaded.isEmpty()) {
                    synchronized (EpgRepository.this) {
                        programsByChannel.clear();
                        programsByChannel.putAll(loaded);
                        lastSyncTimeMs = cacheFile.lastModified();
                    }
                    notifyListeners();
                }
            } catch (Throwable e) {
                Log.w(TAG, "Failed to read cached EPG", e);
            }
        });
    }

    public void syncIfNeeded(final String epgUrl, final List<Channel> channels, final boolean force) {
        if (epgUrl == null || epgUrl.trim().isEmpty() || channels == null || channels.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && lastSyncTimeMs > 0 && (now - lastSyncTimeMs) < CACHE_TTL_MS && !programsByChannel.isEmpty()) {
            return;
        }
        if (!isSyncing.compareAndSet(false, true)) {
            return;
        }

        final Set<String> targetIds = new HashSet<>();
        for (Channel ch : channels) {
            if (ch.getId() != null && !ch.getId().trim().isEmpty()) {
                targetIds.add(normalizeChannelId(ch.getId()));
            }
        }
        if (targetIds.isEmpty()) {
            isSyncing.set(false);
            return;
        }

        AppExecutors.getInstance().network().execute(() -> {
            HttpURLConnection conn = null;
            InputStream stream = null;
            try {
                TLSSocketFactory.configureSystemTls(AppSettings.getInstance(context).isAllowLegacyTls());
                URL url = new URL(epgUrl.trim());
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("User-Agent", "TVKat4/1.5");

                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("HTTP " + conn.getResponseCode());
                }

                InputStream raw = new BufferedInputStream(conn.getInputStream(), 16384);
                String contentEncoding = conn.getContentEncoding();
                if ((contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip"))
                        || epgUrl.toLowerCase(Locale.ROOT).endsWith(".gz")) {
                    stream = new GZIPInputStream(raw);
                } else {
                    stream = raw;
                }

                long nowMs = System.currentTimeMillis();
                Map<String, List<EpgProgram>> parsed = parseXmltvStream(
                        stream,
                        targetIds,
                        nowMs - PAST_WINDOW_MS,
                        nowMs + FUTURE_WINDOW_MS
                );

                synchronized (EpgRepository.this) {
                    programsByChannel.clear();
                    programsByChannel.putAll(parsed);
                    lastSyncTimeMs = System.currentTimeMillis();
                }

                persistCache(parsed);
                notifyListeners();
                Log.i(TAG, "EPG synced for " + parsed.size() + " channels");
            } catch (Exception e) {
                Log.w(TAG, "EPG sync failed: " + e.getMessage());
                AppErrorLogger.getInstance(context).recordNetworkError(
                        "Lỗi tải lịch phát sóng (EPG)",
                        epgUrl,
                        e.getMessage(),
                        e);
            } finally {
                if (stream != null) {
                    try { stream.close(); } catch (Exception ignored) {}
                }
                if (conn != null) {
                    conn.disconnect();
                }
                isSyncing.set(false);
            }
        });
    }

    private void persistCache(Map<String, List<EpgProgram>> data) {
        File tmp = new File(cacheFile.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(gson.toJson(data).getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable ignored) {
            return;
        }
        if (!tmp.renameTo(cacheFile)) {
            //noinspection ResultOfMethodCallIgnored
            cacheFile.delete();
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(cacheFile);
        }
    }

    private void notifyListeners() {
        final List<OnEpgUpdatedListener> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(listeners);
        }
        if (!snapshot.isEmpty()) {
            AppExecutors.getInstance().postMain(() -> {
                for (OnEpgUpdatedListener l : snapshot) {
                    l.onEpgUpdated();
                }
            });
        }
    }

    public synchronized NowNextPair getNowAndNext(Channel channel, long nowMs) {
        if (channel == null || channel.getId() == null) {
            return null;
        }
        return getNowAndNextById(channel.getId(), nowMs);
    }

    public synchronized NowNextPair getNowAndNextById(String channelId, long nowMs) {
        if (channelId == null || channelId.trim().isEmpty()) {
            return null;
        }
        List<EpgProgram> list = programsByChannel.get(normalizeChannelId(channelId));
        if (list == null || list.isEmpty()) {
            return null;
        }
        EpgProgram current = null;
        EpgProgram next = null;
        for (EpgProgram p : list) {
            if (p.startMs <= nowMs && p.stopMs > nowMs) {
                current = p;
            } else if (p.startMs > nowMs) {
                next = p;
                break;
            }
        }
        if (current == null && next == null) {
            return null;
        }
        return new NowNextPair(current, next);
    }

    public static String normalizeChannelId(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    public static Map<String, List<EpgProgram>> parseXmltvStream(
            InputStream is,
            final Set<String> normalizedTargetChannelIds,
            final long windowStartMs,
            final long windowEndMs) throws Exception {

        final Map<String, List<EpgProgram>> result = new HashMap<>();
        if (is == null) return result;

        SAXParserFactory factory = SAXParserFactory.newInstance();
        try {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Throwable ignored) {
        }
        SAXParser parser = factory.newSAXParser();

        parser.parse(new InputSource(is), new DefaultHandler() {
            private boolean inProgramme = false;
            private boolean inTitle = false;
            private String currentChannelId = "";
            private long currentStartMs = 0L;
            private long currentStopMs = 0L;
            private final StringBuilder titleBuilder = new StringBuilder();

            @Override
            public void startElement(String uri, String localName, String qName, Attributes attributes) {
                String tag = (localName != null && !localName.isEmpty()) ? localName : qName;
                if ("programme".equalsIgnoreCase(tag)) {
                    String rawChannel = attributes.getValue("channel");
                    String normId = normalizeChannelId(rawChannel);
                    if (normalizedTargetChannelIds != null
                            && !normalizedTargetChannelIds.isEmpty()
                            && !normalizedTargetChannelIds.contains(normId)) {
                        inProgramme = false;
                        return;
                    }
                    long start = parseXmltvTimeMs(attributes.getValue("start"));
                    long stop = parseXmltvTimeMs(attributes.getValue("stop"));
                    if (start <= 0 || stop <= start || stop < windowStartMs || start > windowEndMs) {
                        inProgramme = false;
                        return;
                    }
                    inProgramme = true;
                    currentChannelId = normId;
                    currentStartMs = start;
                    currentStopMs = stop;
                    titleBuilder.setLength(0);
                } else if (inProgramme && "title".equalsIgnoreCase(tag)) {
                    inTitle = true;
                    titleBuilder.setLength(0);
                }
            }

            @Override
            public void characters(char[] ch, int start, int length) {
                if (inProgramme && inTitle) {
                    titleBuilder.append(ch, start, length);
                }
            }

            @Override
            public void endElement(String uri, String localName, String qName) {
                String tag = (localName != null && !localName.isEmpty()) ? localName : qName;
                if ("title".equalsIgnoreCase(tag)) {
                    inTitle = false;
                } else if ("programme".equalsIgnoreCase(tag)) {
                    if (inProgramme) {
                        String title = titleBuilder.toString().trim();
                        if (!title.isEmpty()) {
                            List<EpgProgram> list = result.get(currentChannelId);
                            if (list == null) {
                                list = new ArrayList<>();
                                result.put(currentChannelId, list);
                            }
                            if (list.size() < MAX_PROGRAMS_PER_CHANNEL) {
                                list.add(new EpgProgram(currentChannelId, title, currentStartMs, currentStopMs));
                            }
                        }
                    }
                    inProgramme = false;
                    inTitle = false;
                }
            }
        });

        Comparator<EpgProgram> byStart = (a, b) -> Long.compare(a.startMs, b.startMs);
        for (List<EpgProgram> list : result.values()) {
            Collections.sort(list, byStart);
        }
        return result;
    }

    /**
     * Parses XMLTV timestamps like "20261217200000 +0700" or "20261217130000 UTC" without SimpleDateFormat allocation.
     */
    public static long parseXmltvTimeMs(String raw) {
        if (raw == null) return -1L;
        String trimmed = raw.trim();
        if (trimmed.length() < 14) return -1L;

        try {
            int year = Integer.parseInt(trimmed.substring(0, 4));
            int month = Integer.parseInt(trimmed.substring(4, 6));
            int day = Integer.parseInt(trimmed.substring(6, 8));
            int hour = Integer.parseInt(trimmed.substring(8, 10));
            int min = Integer.parseInt(trimmed.substring(10, 12));
            int sec = Integer.parseInt(trimmed.substring(12, 14));

            int offsetMinutes = 0;
            String rest = trimmed.substring(14).trim();
            if (rest.length() >= 5 && (rest.charAt(0) == '+' || rest.charAt(0) == '-')) {
                int sign = (rest.charAt(0) == '-') ? -1 : 1;
                int oh = Integer.parseInt(rest.substring(1, 3));
                int om = Integer.parseInt(rest.substring(3, 5));
                offsetMinutes = sign * (oh * 60 + om);
            }

            Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT);
            cal.set(Calendar.MILLISECOND, 0);
            cal.set(year, month - 1, day, hour, min, sec);
            return cal.getTimeInMillis() - (offsetMinutes * 60_000L);
        } catch (Exception ignored) {
            return -1L;
        }
    }
}
