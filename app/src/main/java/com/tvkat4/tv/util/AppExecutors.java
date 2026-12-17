package com.tvkat4.tv.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared bounded executors for network I/O, disk persistence, and main-thread callbacks.
 */
public final class AppExecutors {

    private static volatile AppExecutors instance;

    private final ExecutorService networkExecutor;
    private final ExecutorService diskExecutor;
    private final Handler mainHandler;

    private AppExecutors() {
        this.networkExecutor = Executors.newFixedThreadPool(2);
        this.diskExecutor = Executors.newSingleThreadExecutor();
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    public static AppExecutors getInstance() {
        if (instance == null) {
            synchronized (AppExecutors.class) {
                if (instance == null) {
                    instance = new AppExecutors();
                }
            }
        }
        return instance;
    }

    public ExecutorService network() {
        return networkExecutor;
    }

    public ExecutorService disk() {
        return diskExecutor;
    }

    public void postMain(Runnable runnable) {
        if (runnable == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            mainHandler.post(runnable);
        }
    }
}
