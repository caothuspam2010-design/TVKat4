package com.tvkat4.tv.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

/**
 * Computes safe playback, memory buffer, and TLS defaults based on Android API level and RAM.
 * Keeps Android 4.4 KitKat (API 19) and 1 GB RAM TV boxes lightweight while unlocking HD/4K on newer devices.
 */
public final class DeviceProfile {

    public final boolean lowEnd;
    public final int defaultMaxWidth;
    public final int defaultMaxHeight;
    public final int defaultMaxFps;
    public final int minBufferMs;
    public final int maxBufferMs;
    public final int bufferForPlaybackMs;
    public final int bufferForPlaybackAfterRebufferMs;
    public final int targetBufferBytes;
    public final boolean defaultLegacyTls;
    public final boolean defaultTextureSurface;

    private DeviceProfile(
            boolean lowEnd,
            int defaultMaxWidth,
            int defaultMaxHeight,
            int defaultMaxFps,
            int minBufferMs,
            int maxBufferMs,
            int bufferForPlaybackMs,
            int bufferForPlaybackAfterRebufferMs,
            int targetBufferBytes,
            boolean defaultLegacyTls,
            boolean defaultTextureSurface) {
        this.lowEnd = lowEnd;
        this.defaultMaxWidth = defaultMaxWidth;
        this.defaultMaxHeight = defaultMaxHeight;
        this.defaultMaxFps = defaultMaxFps;
        this.minBufferMs = minBufferMs;
        this.maxBufferMs = maxBufferMs;
        this.bufferForPlaybackMs = bufferForPlaybackMs;
        this.bufferForPlaybackAfterRebufferMs = bufferForPlaybackAfterRebufferMs;
        this.targetBufferBytes = targetBufferBytes;
        this.defaultLegacyTls = defaultLegacyTls;
        this.defaultTextureSurface = defaultTextureSurface;
    }

    public static DeviceProfile fromContext(Context context) {
        boolean isLowRam = false;
        int memoryClassMb = 128;
        if (context != null) {
            try {
                ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                        isLowRam = am.isLowRamDevice();
                    }
                    memoryClassMb = am.getMemoryClass();
                }
            } catch (Throwable ignored) {
            }
        }
        return compute(Build.VERSION.SDK_INT, isLowRam, memoryClassMb);
    }

    public static DeviceProfile compute(int sdkInt, boolean isLowRamDevice, int memoryClassMb) {
        boolean legacyTls = sdkInt < Build.VERSION_CODES.N;
        boolean textureDefault = sdkInt < Build.VERSION_CODES.N;
        boolean lowEnd = sdkInt <= Build.VERSION_CODES.LOLLIPOP_MR1
                || isLowRamDevice
                || memoryClassMb <= 128;

        if (lowEnd) {
            return new DeviceProfile(
                    true,
                    1280,
                    720,
                    30,
                    2500,
                    10000,
                    1200,
                    2000,
                    12 * 1024 * 1024,
                    legacyTls,
                    textureDefault
            );
        }

        return new DeviceProfile(
                false,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                60,
                3000,
                15000,
                1500,
                2500,
                24 * 1024 * 1024,
                legacyTls,
                textureDefault
        );
    }
}
