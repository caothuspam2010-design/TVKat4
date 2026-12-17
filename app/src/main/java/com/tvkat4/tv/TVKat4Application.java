package com.tvkat4.tv;

import android.content.Context;
import android.os.Looper;
import android.util.Log;

import androidx.multidex.MultiDex;
import androidx.multidex.MultiDexApplication;

import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.player.TLSSocketFactory;
import com.tvkat4.tv.util.AppErrorLogger;

public class TVKat4Application extends MultiDexApplication {

    private static final String TAG = "TVKat4App";

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Configure TLS 1.2 and API-appropriate trust policy
        AppSettings settings = AppSettings.getInstance(this);
        TLSSocketFactory.configureSystemTls(settings.isAllowLegacyTls());

        // Initialize persistent error logger
        AppErrorLogger.getInstance(this);

        // Guard non-fatal background exceptions while recording every crash and propagating fatals/main-thread crashes
        final Thread.UncaughtExceptionHandler previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable throwable) {
                Log.e(TAG, "Uncaught exception on thread: " + thread.getName(), throwable);
                try {
                    AppErrorLogger.getInstance(TVKat4Application.this)
                            .recordCrash(null, thread, throwable);
                } catch (Throwable ignored) {}
                boolean isMain = thread == Looper.getMainLooper().getThread();
                boolean isFatalError = throwable instanceof Error;
                if ((isMain || isFatalError) && previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable);
                }
            }
        });
    }
}
