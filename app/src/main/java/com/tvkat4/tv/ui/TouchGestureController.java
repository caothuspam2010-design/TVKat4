package com.tvkat4.tv.ui;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.WindowManager;

/**
 * Handles touch gestures for mobile/tablet/touchscreen TV boxes:
 * single-tap OSD toggle, double-tap channel/aspect switch, horizontal drawer fling,
 * and vertical swipe for brightness (left) / volume (right).
 */
public class TouchGestureController {

    public interface Host {
        boolean isExitDialogVisible();
        void hideExitDialog();
        boolean isErrorVisible();
        void hideError();
        boolean isDrawerOpen();
        void showDrawer();
        void hideDrawer();
        boolean isOsdVisible();
        void showOsd();
        void hideOsd();
        void switchPreviousChannel();
        void switchNextChannel();
        void cycleAspectRatio();
        void showToastPill(String text);
    }

    private final Activity activity;
    private final Host host;
    private final GestureDetector gestureDetector;
    private AudioManager audioManager;
    private int maxVolume = 15;
    private float currentBrightness = -1f;
    private long lastVolumeAdjustTime = 0L;
    private long lastBrightnessAdjustTime = 0L;

    public TouchGestureController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.audioManager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (this.audioManager != null) {
            this.maxVolume = this.audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        }

        this.gestureDetector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (host.isExitDialogVisible()) {
                    host.hideExitDialog();
                    return true;
                }
                if (host.isErrorVisible()) {
                    host.hideError();
                    return true;
                }
                if (host.isDrawerOpen()) {
                    host.hideDrawer();
                    return true;
                }
                if (host.isOsdVisible()) {
                    host.hideOsd();
                } else {
                    host.showOsd();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int width = activity.getWindow().getDecorView().getWidth();
                if (width <= 0) width = 1280;
                float x = e.getX();
                if (x < width * 0.35f) {
                    host.switchPreviousChannel();
                } else if (x > width * 0.65f) {
                    host.switchNextChannel();
                } else {
                    host.cycleAspectRatio();
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 100) {
                    if (dx > 0) {
                        host.showDrawer();
                        return true;
                    } else if (host.isDrawerOpen()) {
                        host.hideDrawer();
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (e1 == null || e2 == null || host.isDrawerOpen()) return false;
                if (Math.abs(distanceY) > Math.abs(distanceX) && Math.abs(distanceY) > 6f) {
                    int width = activity.getWindow().getDecorView().getWidth();
                    if (width <= 0) width = 1280;
                    if (e1.getX() > width * 0.5f) {
                        adjustVolume(distanceY > 0 ? 1 : -1);
                        return true;
                    } else {
                        adjustBrightness(distanceY > 0 ? 0.04f : -0.04f);
                        return true;
                    }
                }
                return false;
            }
        });
    }

    public boolean onTouchEvent(MotionEvent event) {
        return gestureDetector.onTouchEvent(event);
    }

    private void adjustVolume(int direction) {
        long now = System.currentTimeMillis();
        if (now - lastVolumeAdjustTime < 80) return;
        lastVolumeAdjustTime = now;

        if (audioManager == null) {
            audioManager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager != null) {
                maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            }
        }
        if (audioManager == null || maxVolume <= 0) return;

        int current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        int target = Math.max(0, Math.min(maxVolume, current + direction));
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        int pct = Math.round((target * 100.0f) / maxVolume);
        host.showToastPill("🔊 Âm lượng: " + pct + "%");
    }

    private void adjustBrightness(float delta) {
        long now = System.currentTimeMillis();
        if (now - lastBrightnessAdjustTime < 60) return;
        lastBrightnessAdjustTime = now;

        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        if (currentBrightness < 0) {
            currentBrightness = (lp.screenBrightness < 0) ? 0.7f : lp.screenBrightness;
        }
        currentBrightness = Math.max(0.05f, Math.min(1.0f, currentBrightness + delta));
        lp.screenBrightness = currentBrightness;
        activity.getWindow().setAttributes(lp);
        int pct = Math.round(currentBrightness * 100);
        host.showToastPill("☀️ Độ sáng: " + pct + "%");
    }
}
