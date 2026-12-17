package com.tvkat4.tv;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.PlayerView;

import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.data.ChannelRepository;
import com.tvkat4.tv.data.EpgRepository;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.player.TLSSocketFactory;
import com.tvkat4.tv.player.TVPlayerManager;
import com.tvkat4.tv.ui.DrawerController;
import com.tvkat4.tv.ui.ErrorLogActivity;
import com.tvkat4.tv.ui.OsdController;
import com.tvkat4.tv.ui.RemoteKeyHandler;
import com.tvkat4.tv.ui.SettingsActivity;
import com.tvkat4.tv.ui.TouchGestureController;
import com.tvkat4.tv.util.AppErrorLogger;
import com.tvkat4.tv.util.AppUpdateManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

@OptIn(markerClass = UnstableApi.class)
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "TVKat4_Main";
    private static final int REQ_SETTINGS = 1001;
    private static final long NUMBER_INPUT_TIMEOUT_MS = 1600L;
    private static final long CHANNEL_SWITCH_DEBOUNCE_MS = 200L;

    private AppSettings appSettings;
    private ChannelRepository channelRepository;
    private EpgRepository epgRepository;
    private TVPlayerManager playerManager;

    private FrameLayout playerContainer;
    private PlayerView playerView;
    private AppSettings.SurfaceMode activeSurfaceMode;

    private View layoutBuffering;
    private View layoutError;
    private TextView tvErrorMessage;
    private Button btnRetry;
    private Button btnErrorLogs;
    private View layoutExitDialog;
    private View boxExitDialog;
    private Button btnExitConfirm;
    private Button btnExitCancel;
    private TextView tvQuickChannelInput;
    private TextView tvToastPill;

    private OsdController osdController;
    private DrawerController drawerController;
    private TouchGestureController touchController;
    private RemoteKeyHandler remoteKeyHandler;

    private Channel currentPlayingChannel;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private final Runnable hideToastPillRunnable = () -> {
        if (tvToastPill != null) tvToastPill.setVisibility(View.GONE);
    };
    private final Runnable executeNumberInputRunnable = () -> {
        if (remoteKeyHandler != null) remoteKeyHandler.commitNumberBuffer();
    };
    private final Runnable pendingChannelSwitchRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentPlayingChannel != null && playerManager != null) {
                channelRepository.markChannelWatched(currentPlayingChannel);
                playerManager.playChannel(currentPlayingChannel);
            }
        }
    };
    private final Runnable clockUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 10000L);
        }
    };

    private final ChannelRepository.OnChannelsUpdatedListener channelsUpdatedListener =
            new ChannelRepository.OnChannelsUpdatedListener() {
                @Override
                public void onChannelsUpdated(List<Channel> channels) {
                    if (isFinishing() || isDestroyed()) return;
                    if (currentPlayingChannel != null) {
                        Channel refreshed = null;
                        for (Channel c : channels) {
                            if ((c.getId() != null && c.getId().equals(currentPlayingChannel.getId()))
                                    || (c.getName() != null && c.getName().equalsIgnoreCase(currentPlayingChannel.getName()))) {
                                refreshed = c;
                                break;
                            }
                        }
                        if (refreshed != null) {
                            currentPlayingChannel = refreshed;
                            channelRepository.saveLastChannelNumber(refreshed.getNumber());
                            osdController.bindChannel(refreshed, epgRepository);
                        }
                        drawerController.setCurrentPlayingNumber(currentPlayingChannel.getNumber());
                    }
                    drawerController.refreshData();
                    syncEpgIfAvailable(false);
                    showToastPill("Đã cập nhật danh sách kênh (" + channels.size() + " kênh)");
                }

                @Override
                public void onChannelsUpdateFailed(String error) {
                    Log.w(TAG, "Sync channels failed: " + error);
                }
            };

    private final EpgRepository.OnEpgUpdatedListener epgUpdatedListener = () -> {
        if (!isFinishing() && !isDestroyed() && currentPlayingChannel != null && osdController != null) {
            osdController.updateEpg(currentPlayingChannel, epgRepository);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            appSettings = AppSettings.getInstance(this);
            TLSSocketFactory.configureSystemTls(appSettings.isAllowLegacyTls());
            makeFullScreen();
            setContentView(R.layout.activity_main);

            initViews();
            initData();
            initControllers();
            setupPlayer();

            updateClock();
            handler.postDelayed(clockUpdateRunnable, 10000L);

            Channel initialChannel = resolveInitialChannel();
            if (initialChannel != null) {
                playChannelImmediate(initialChannel);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error in onCreate", t);
            AppErrorLogger.getInstance(this).recordCrash("Lỗi khởi tạo màn hình chính", Thread.currentThread(), t);
        }
    }

    private Channel resolveInitialChannel() {
        List<Channel> all = channelRepository.getAllChannels();
        if (all.isEmpty()) return null;
        if (appSettings.isAutoPlayLastChannel()) {
            int lastChannelNum = channelRepository.getLastChannelNumber();
            Channel found = channelRepository.findChannelByNumber(lastChannelNum);
            if (found != null) return found;
        }
        return all.get(0);
    }

    private void makeFullScreen() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        View decorView = getWindow().getDecorView();
        int uiOptions = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (Build.VERSION.SDK_INT >= 19) {
            uiOptions |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        decorView.setSystemUiVisibility(uiOptions);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            makeFullScreen();
        }
    }

    private void initViews() {
        playerContainer = findViewById(R.id.player_container);
        playerView = findViewById(R.id.player_view);
        activeSurfaceMode = appSettings.getSurfaceMode();
        if (activeSurfaceMode == AppSettings.SurfaceMode.SURFACE_VIEW) {
            replacePlayerViewForSurfaceMode(activeSurfaceMode);
        }

        layoutBuffering = findViewById(R.id.layout_buffering);
        layoutError = findViewById(R.id.layout_error);
        tvErrorMessage = findViewById(R.id.tv_error_message);
        btnRetry = findViewById(R.id.btn_retry);
        btnErrorLogs = findViewById(R.id.btn_error_logs);
        layoutExitDialog = findViewById(R.id.layout_exit_dialog);
        boxExitDialog = findViewById(R.id.box_exit_dialog);
        btnExitConfirm = findViewById(R.id.btn_exit_confirm);
        btnExitCancel = findViewById(R.id.btn_exit_cancel);
        tvQuickChannelInput = findViewById(R.id.tv_quick_channel_input);
        tvToastPill = findViewById(R.id.tv_toast_pill);

        btnRetry.setOnClickListener(v -> {
            layoutError.setVisibility(View.GONE);
            if (playerManager != null) {
                playerManager.retryCurrentChannel();
            }
        });
        btnErrorLogs.setOnClickListener(v -> openErrorLogs());

        btnExitConfirm.setOnClickListener(v -> finish());
        btnExitCancel.setOnClickListener(v -> layoutExitDialog.setVisibility(View.GONE));
        layoutExitDialog.setOnClickListener(v -> layoutExitDialog.setVisibility(View.GONE));
        boxExitDialog.setOnClickListener(v -> {});
    }

    private void replacePlayerViewForSurfaceMode(AppSettings.SurfaceMode mode) {
        if (playerContainer == null) return;
        int layoutRes = (mode == AppSettings.SurfaceMode.SURFACE_VIEW)
                ? R.layout.view_player_surface
                : R.layout.view_player_texture;
        PlayerView newView = (PlayerView) getLayoutInflater().inflate(layoutRes, playerContainer, false);

        playerContainer.removeAllViews();
        playerContainer.addView(newView);
        if (playerManager != null) {
            playerManager.rebindPlayerView(newView);
        }
        playerView = newView;
        attachPlayerTouchListener();
        activeSurfaceMode = mode;
    }

    private void initData() {
        channelRepository = ChannelRepository.getInstance(this);
        channelRepository.setOnChannelsUpdatedListener(channelsUpdatedListener);

        epgRepository = EpgRepository.getInstance(this);
        epgRepository.addListener(epgUpdatedListener);
        syncEpgIfAvailable(false);
    }

    private void syncEpgIfAvailable(boolean force) {
        String epgUrl = channelRepository.getEpgUrl();
        if (epgUrl != null && !epgUrl.isEmpty()) {
            epgRepository.syncIfNeeded(epgUrl, channelRepository.getAllChannels(), force);
        }
    }

    private void initControllers() {
        View root = findViewById(R.id.root_layout);

        osdController = new OsdController(root, new OsdController.Actions() {
            @Override public void onOpenDrawer() { drawerController.show(); }
            @Override public void onPrevChannel() { switchPreviousChannel(); }
            @Override public void onNextChannel() { switchNextChannel(); }
            @Override public void onPickSource() { showSourcePickerDialog(); }
            @Override public void onCycleAspect() { cycleAspectRatioWithToast(); }
            @Override public void onToggleFavorite() { toggleFavoriteCurrentChannel(); }
            @Override public void onOpenUpdate() { openUpdateHub(); }
            @Override public void onOpenLogs() { openErrorLogs(); }
            @Override public void onOpenSettings() { openSettings(); }
        });

        drawerController = new DrawerController(this, root, channelRepository, new DrawerController.Actions() {
            @Override public void onChannelSelected(Channel channel) { playChannelImmediate(channel); }
            @Override public void onToggleFavorite(Channel channel) {
                channelRepository.toggleFavorite(channel);
                showToastPill(channel.isFavorite()
                        ? "★ Đã thêm vào Kênh yêu thích"
                        : "Đã bỏ khỏi Kênh yêu thích");
            }
            @Override public void onOpenUpdate() { openUpdateHub(); }
            @Override public void onOpenLogs() { openErrorLogs(); }
            @Override public void onOpenSettings() { openSettings(); }
            @Override public void onDrawerClosed() { makeFullScreen(); }
        });

        touchController = new TouchGestureController(this, new TouchGestureController.Host() {
            @Override public boolean isExitDialogVisible() { return layoutExitDialog.getVisibility() == View.VISIBLE; }
            @Override public void hideExitDialog() { layoutExitDialog.setVisibility(View.GONE); }
            @Override public boolean isErrorVisible() { return layoutError.getVisibility() == View.VISIBLE; }
            @Override public void hideError() { layoutError.setVisibility(View.GONE); }
            @Override public boolean isDrawerOpen() { return drawerController.isOpen(); }
            @Override public void showDrawer() { drawerController.show(); osdController.hide(); }
            @Override public void hideDrawer() { drawerController.hide(); }
            @Override public boolean isOsdVisible() { return osdController.isVisible(); }
            @Override public void showOsd() { osdController.show(); }
            @Override public void hideOsd() { osdController.hide(); }
            @Override public void switchPreviousChannel() { MainActivity.this.switchPreviousChannel(); }
            @Override public void switchNextChannel() { MainActivity.this.switchNextChannel(); }
            @Override public void cycleAspectRatio() { cycleAspectRatioWithToast(); }
            @Override public void showToastPill(String text) { MainActivity.this.showToastPill(text); }
        });
        attachPlayerTouchListener();

        remoteKeyHandler = new RemoteKeyHandler(
                new RemoteKeyHandler.UiState() {
                    @Override public boolean isExitDialogVisible() { return layoutExitDialog.getVisibility() == View.VISIBLE; }
                    @Override public boolean isDrawerOpen() { return drawerController.isOpen(); }
                    @Override public boolean isErrorVisible() { return layoutError.getVisibility() == View.VISIBLE; }
                    @Override public boolean isOsdVisible() { return osdController.isVisible(); }
                    @Override public boolean isFocusInsideChannelsList() { return drawerController.isFocusInsideChannelsList(getCurrentFocus()); }
                    @Override public boolean isFocusInsideCategoriesList() { return drawerController.isFocusInsideCategoriesList(getCurrentFocus()); }
                    @Override public boolean isFocusInsideSearchInput() { return drawerController.isFocusInsideSearchInput(getCurrentFocus()); }
                    @Override public boolean isFocusInsideOsdControls() { return osdController.isFocusInsideControls(getCurrentFocus()); }
                    @Override public boolean isRetryFocused() { return btnRetry.hasFocus(); }
                    @Override public boolean isErrorLogsFocused() { return btnErrorLogs.hasFocus(); }
                },
                new RemoteKeyHandler.Callbacks() {
                    @Override public void hideExitDialog() { layoutExitDialog.setVisibility(View.GONE); }
                    @Override public void showExitDialog() { showExitDialogInternal(); }
                    @Override public void showDrawer() { drawerController.show(); osdController.hide(); }
                    @Override public void hideDrawer() { drawerController.hide(); }
                    @Override public void focusCategoriesList() { drawerController.focusCategoriesList(); }
                    @Override public void focusChannelsList() { drawerController.focusChannelsList(); }
                    @Override public void focusOsdControls() { osdController.focusControls(); }
                    @Override public void hideOsd() { osdController.hide(); }
                    @Override public void hideErrorOverlay() { layoutError.setVisibility(View.GONE); }
                    @Override public void focusRetryButton() { btnRetry.requestFocus(); }
                    @Override public void focusErrorLogsButton() { btnErrorLogs.requestFocus(); }
                    @Override public void triggerRetryClick() { btnRetry.performClick(); }
                    @Override public void triggerErrorLogsClick() { btnErrorLogs.performClick(); }
                    @Override public void playFocusedChannelInDrawer() { drawerController.playFocusedChannel(); }
                    @Override public void switchNextChannel() { MainActivity.this.switchNextChannel(); }
                    @Override public void switchPreviousChannel() { MainActivity.this.switchPreviousChannel(); }
                    @Override public void cycleAspectRatio() { cycleAspectRatioWithToast(); }
                    @Override public void openErrorLogs() { MainActivity.this.openErrorLogs(); }
                    @Override public void onNumberInputChanged(String bufferText) {
                        tvQuickChannelInput.setText("Kênh: " + bufferText);
                        tvQuickChannelInput.setVisibility(View.VISIBLE);
                        handler.removeCallbacks(executeNumberInputRunnable);
                        handler.postDelayed(executeNumberInputRunnable, NUMBER_INPUT_TIMEOUT_MS);
                    }
                    @Override public void onNumberInputCleared() {
                        handler.removeCallbacks(executeNumberInputRunnable);
                        tvQuickChannelInput.setVisibility(View.GONE);
                    }
                    @Override public void tuneToChannelNumber(int number) {
                        Channel ch = channelRepository.findChannelByNumber(number);
                        if (ch != null) {
                            playChannelImmediate(ch);
                        } else {
                            showInvalidChannelMessage(number);
                        }
                    }
                    @Override public void showInvalidChannelMessage(int number) {
                        showToastPill("Không có kênh số " + number);
                    }
                }
        );
    }

    private void attachPlayerTouchListener() {
        if (playerView != null && touchController != null) {
            playerView.setOnTouchListener((v, event) -> {
                touchController.onTouchEvent(event);
                return true;
            });
        }
    }

    private void setupPlayer() {
        playerManager = new TVPlayerManager(this);
        playerManager.attachPlayerView(playerView, new TVPlayerManager.PlayerCallback() {
            @Override
            public void onBuffering(boolean isBuffering) {
                layoutBuffering.setVisibility(isBuffering ? View.VISIBLE : View.GONE);
                if (isBuffering) {
                    layoutError.setVisibility(View.GONE);
                }
            }

            @Override
            public void onPlaying() {
                layoutBuffering.setVisibility(View.GONE);
                layoutError.setVisibility(View.GONE);
                if (!drawerController.isOpen()) {
                    osdController.show();
                }
            }

            @Override
            public void onError(String message, boolean canRetry) {
                layoutBuffering.setVisibility(View.GONE);
                if (message != null && !message.isEmpty()) {
                    tvErrorMessage.setText(message);
                }
                if (!drawerController.isOpen()) {
                    layoutError.setVisibility(View.VISIBLE);
                    btnRetry.requestFocus();
                }
            }

            @Override
            public void onVideoResolutionChanged(int width, int height) {
                if (width > 0 && height > 0) {
                    String resLabel = (height >= 1080) ? "1080p FHD" : (height >= 720 ? "720p HD" : height + "p SD");
                    osdController.setResolutionLabel(resLabel);
                }
            }

            @Override
            public void onSourceChanged(String sourceLabel, int sourcePosition, int totalSources) {
                osdController.setSourceLabel(sourceLabel);
            }
        });
    }

    private void selectChannelWithDebounce(Channel channel) {
        if (channel == null) return;
        this.currentPlayingChannel = channel;
        layoutError.setVisibility(View.GONE);

        osdController.bindChannel(channel, epgRepository);
        osdController.show();
        drawerController.setCurrentPlayingNumber(channel.getNumber());

        handler.removeCallbacks(pendingChannelSwitchRunnable);
        handler.postDelayed(pendingChannelSwitchRunnable, CHANNEL_SWITCH_DEBOUNCE_MS);
    }

    private void playChannelImmediate(Channel channel) {
        if (channel == null) return;
        handler.removeCallbacks(pendingChannelSwitchRunnable);
        layoutError.setVisibility(View.GONE);

        this.currentPlayingChannel = channel;
        channelRepository.markChannelWatched(channel);
        drawerController.setCurrentPlayingNumber(channel.getNumber());

        osdController.bindChannel(channel, epgRepository);
        osdController.show();

        if (playerManager != null) {
            playerManager.playChannel(channel);
        }
    }

    private void switchNextChannel() {
        if (currentPlayingChannel == null) return;
        int nextNum = channelRepository.getNextChannelNumber(currentPlayingChannel.getNumber());
        Channel nextChannel = channelRepository.findChannelByNumber(nextNum);
        if (nextChannel != null) {
            selectChannelWithDebounce(nextChannel);
        }
    }

    private void switchPreviousChannel() {
        if (currentPlayingChannel == null) return;
        int prevNum = channelRepository.getPreviousChannelNumber(currentPlayingChannel.getNumber());
        Channel prevChannel = channelRepository.findChannelByNumber(prevNum);
        if (prevChannel != null) {
            selectChannelWithDebounce(prevChannel);
        }
    }

    private void toggleFavoriteCurrentChannel() {
        if (currentPlayingChannel == null) return;
        channelRepository.toggleFavorite(currentPlayingChannel);
        drawerController.refreshData();
        showToastPill(currentPlayingChannel.isFavorite()
                ? "★ Đã thêm vào Kênh yêu thích"
                : "Đã bỏ khỏi Kênh yêu thích");
    }

    private void showSourcePickerDialog() {
        if (playerManager == null || currentPlayingChannel == null) return;
        final List<TVPlayerManager.StreamSourceOption> sources = playerManager.getAvailableSources();
        if (sources.isEmpty()) {
            showToastPill("Kênh này chỉ có 1 nguồn phát");
            return;
        }
        int activeIndex = playerManager.getCurrentSourceIndex();
        String[] labels = new String[sources.size()];
        for (int i = 0; i < sources.size(); i++) {
            TVPlayerManager.StreamSourceOption opt = sources.get(i);
            String prefix = (opt.index == activeIndex) ? "✓ " : "";
            labels[i] = prefix + opt.label;
        }

        new AlertDialog.Builder(this, R.style.DarkAlertDialog)
                .setTitle("📡 Chọn nguồn phát — " + currentPlayingChannel.getName())
                .setItems(labels, (d, which) -> {
                    TVPlayerManager.StreamSourceOption chosen = sources.get(which);
                    playerManager.switchToSource(chosen.index);
                    showToastPill("Đang chuyển sang " + chosen.label);
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void cycleAspectRatioWithToast() {
        if (playerManager != null) {
            TVPlayerManager.AspectRatioMode mode = playerManager.cycleAspectRatio();
            showToastPill(mode.getLabel());
        }
    }

    private void openUpdateHub() {
        AppUpdateManager.showUpdateHubDialog(this, () -> drawerController.refreshData());
    }

    private void openErrorLogs() {
        startActivity(new Intent(this, ErrorLogActivity.class));
    }

    private void openSettings() {
        startActivityForResult(new Intent(this, SettingsActivity.class), REQ_SETTINGS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SETTINGS && resultCode == RESULT_OK && data != null) {
            if (data.getBooleanExtra(SettingsActivity.EXTRA_SURFACE_CHANGED, false)) {
                AppSettings.SurfaceMode desired = appSettings.getSurfaceMode();
                if (desired != activeSurfaceMode) {
                    replacePlayerViewForSurfaceMode(desired);
                }
            }
            if (data.getBooleanExtra(SettingsActivity.EXTRA_PLAYER_SETTINGS_CHANGED, false)
                    && playerManager != null) {
                playerManager.applySettings();
            }
            if (data.getBooleanExtra(SettingsActivity.EXTRA_PLAYLIST_CHANGED, false)) {
                drawerController.refreshData();
                syncEpgIfAvailable(true);
            }
        }
    }

    private void updateClock() {
        String currentTime = clockFormat.format(new Date());
        if (osdController != null) osdController.setClockText(currentTime);
        if (drawerController != null) drawerController.setClockText(currentTime);
    }

    private void showToastPill(String text) {
        tvToastPill.setText(text);
        tvToastPill.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideToastPillRunnable);
        handler.postDelayed(hideToastPillRunnable, 2500L);
    }

    private void showExitDialogInternal() {
        layoutExitDialog.setVisibility(View.VISIBLE);
        btnExitCancel.requestFocus();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (touchController != null && touchController.onTouchEvent(event)) {
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && remoteKeyHandler != null
                && remoteKeyHandler.handleDispatchKeyDown(event.getKeyCode())) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (remoteKeyHandler != null
                && remoteKeyHandler.handleKeyDown(keyCode, event.getRepeatCount(), System.currentTimeMillis())) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        makeFullScreen();
        if (playerManager != null) {
            playerManager.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (playerManager != null) {
            playerManager.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (osdController != null) {
            osdController.release();
        }
        if (channelRepository != null) {
            channelRepository.removeOnChannelsUpdatedListener(channelsUpdatedListener);
        }
        if (epgRepository != null) {
            epgRepository.removeListener(epgUpdatedListener);
        }
        if (playerManager != null) {
            playerManager.release();
        }
    }
}
