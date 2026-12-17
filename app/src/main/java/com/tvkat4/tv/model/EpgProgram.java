package com.tvkat4.tv.model;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Immutable TV programme entry parsed from XMLTV EPG feeds.
 */
public final class EpgProgram {

    private static final ThreadLocal<SimpleDateFormat> HH_MM =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    return new SimpleDateFormat("HH:mm", Locale.getDefault());
                }
            };

    public final String channelId;
    public final String title;
    public final long startMs;
    public final long stopMs;

    public EpgProgram(String channelId, String title, long startMs, long stopMs) {
        this.channelId = channelId != null ? channelId : "";
        this.title = title != null ? title : "";
        this.startMs = startMs;
        this.stopMs = stopMs;
    }

    public String formatTimeRange() {
        SimpleDateFormat fmt = HH_MM.get();
        if (fmt == null) {
            fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        }
        return fmt.format(new Date(startMs)) + "–" + fmt.format(new Date(stopMs));
    }
}
