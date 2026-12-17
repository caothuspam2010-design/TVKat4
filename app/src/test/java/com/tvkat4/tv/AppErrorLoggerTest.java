package com.tvkat4.tv;

import com.tvkat4.tv.util.AppErrorLogger;
import com.tvkat4.tv.util.AppErrorLogger.ErrorEntry;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppErrorLoggerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void persistsAndReloadsEntriesAcrossInstancesNewestFirst() throws IOException {
        File logFile = tempFolder.newFile("error_logs.json");
        AppErrorLogger logger = new AppErrorLogger(logFile, 10);

        logger.recordNetworkError(
                "Lỗi đồng bộ M3U",
                "https://example.com/list.m3u",
                "HTTP 503 Service Unavailable",
                new IOException("Timeout"));

        logger.recordPlaybackError(
                "Hết nguồn phát",
                1,
                "VTV1 HD",
                "https://cdn.example.com/vtv1.m3u8",
                "Nguồn chính",
                "ExoPlaybackException source error",
                null);

        logger.recordCrash(
                "Lỗi hệ thống",
                "main",
                new IllegalStateException("Crash test"),
                "Android TV 4.4 (API 19)");

        // Reload from disk using a fresh instance
        AppErrorLogger reloaded = new AppErrorLogger(logFile, 10);
        List<ErrorEntry> entries = reloaded.getEntries();

        assertEquals(3, reloaded.getEntryCount());
        assertEquals(3, entries.size());
        assertEquals(AppErrorLogger.CATEGORY_CRASH, entries.get(0).category);
        assertEquals(AppErrorLogger.CATEGORY_PLAYBACK, entries.get(1).category);
        assertEquals(AppErrorLogger.CATEGORY_NETWORK, entries.get(2).category);

        assertEquals(1, reloaded.getCountByCategory(AppErrorLogger.CATEGORY_CRASH));
        assertEquals(1, reloaded.getCountByCategory(AppErrorLogger.CATEGORY_PLAYBACK));
        assertEquals(1, reloaded.getCountByCategory(AppErrorLogger.CATEGORY_NETWORK));
        assertEquals(3, reloaded.getCountByCategory("ALL"));

        List<ErrorEntry> playbackOnly = reloaded.getEntriesByCategory(AppErrorLogger.CATEGORY_PLAYBACK);
        assertEquals(1, playbackOnly.size());
        assertTrue(playbackOnly.get(0).summary.contains("VTV1 HD"));
        assertTrue(playbackOnly.get(0).detail.contains("https://cdn.example.com/vtv1.m3u8"));
    }

    @Test
    public void deduplicatesIdenticalErrorsWithinWindowButKeepsDistinctChannels() throws IOException {
        File logFile = tempFolder.newFile("dedupe_logs.json");
        AppErrorLogger logger = new AppErrorLogger(logFile, 20);

        logger.recordPlaybackError(
                "Lỗi phát kênh",
                2,
                "VTV2 HD",
                "https://cdn.example.com/vtv2.m3u8",
                "Nguồn 1",
                "404 Not Found",
                null);

        // Identical immediately -> should be deduplicated
        logger.recordPlaybackError(
                "Lỗi phát kênh",
                2,
                "VTV2 HD",
                "https://cdn.example.com/vtv2.m3u8",
                "Nguồn 1",
                "404 Not Found",
                null);

        assertEquals(1, logger.getEntryCount());

        // Different channel -> should NOT be deduplicated
        logger.recordPlaybackError(
                "Lỗi phát kênh",
                3,
                "VTV3 HD",
                "https://cdn.example.com/vtv3.m3u8",
                "Nguồn 1",
                "404 Not Found",
                null);

        assertEquals(2, logger.getEntryCount());

        // Different network URL -> should NOT be deduplicated
        logger.recordNetworkError("M3U lỗi", "https://a.example.com/1.m3u", "403", null);
        logger.recordNetworkError("M3U lỗi", "https://a.example.com/1.m3u", "403", null);
        logger.recordNetworkError("M3U lỗi", "https://a.example.com/2.m3u", "403", null);

        assertEquals(4, logger.getEntryCount());
    }

    @Test
    public void enforcesMaxEntriesRingBufferAndClearsProperly() throws IOException {
        File logFile = tempFolder.newFile("cap_logs.json");
        AppErrorLogger logger = new AppErrorLogger(logFile, 3);

        for (int i = 1; i <= 5; i++) {
            logger.recordNetworkError(
                    "Lỗi #" + i,
                    "https://example.com/" + i + ".m3u",
                    "Failure " + i,
                    null);
        }

        List<ErrorEntry> entries = logger.getEntries();
        assertEquals(3, entries.size());
        assertEquals("Lỗi #5", entries.get(0).title);
        assertEquals("Lỗi #4", entries.get(1).title);
        assertEquals("Lỗi #3", entries.get(2).title);

        String clipOne = AppErrorLogger.formatEntryForClipboard(entries.get(0));
        assertTrue(clipOne.contains("Lỗi #5"));
        assertTrue(clipOne.contains("https://example.com/5.m3u"));

        String clipAll = AppErrorLogger.formatAllEntriesForClipboard(entries);
        assertTrue(clipAll.contains("TVKat4"));
        assertTrue(clipAll.contains("Lỗi #3"));
        assertFalse(clipAll.contains("Lỗi #1"));

        logger.clear();
        assertEquals(0, logger.getEntryCount());

        AppErrorLogger afterClear = new AppErrorLogger(logFile, 3);
        assertEquals(0, afterClear.getEntryCount());
    }
}
