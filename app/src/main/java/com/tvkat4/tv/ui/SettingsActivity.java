package com.tvkat4.tv.ui;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.tvkat4.tv.BuildConfig;
import com.tvkat4.tv.R;
import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.data.ChannelRepository;
import com.tvkat4.tv.data.EpgRepository;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.player.TLSSocketFactory;
import com.tvkat4.tv.util.AppUpdateManager;

import java.util.List;

/**
 * TV D-pad & touch Settings screen for custom M3U playlists, playback quality,
 * KitKat rendering/TLS compatibility, error logs, and GitHub OTA updates.
 */
public class SettingsActivity extends AppCompatActivity {

    public static final String EXTRA_PLAYLIST_CHANGED = "extra_playlist_changed";
    public static final String EXTRA_SURFACE_CHANGED = "extra_surface_changed";
    public static final String EXTRA_PLAYER_SETTINGS_CHANGED = "extra_player_settings_changed";

    private AppSettings appSettings;
    private boolean playlistChanged = false;
    private boolean surfaceChanged = false;
    private boolean playerSettingsChanged = false;

    private TextView tvPlaylistVal;
    private TextView tvQualityVal;
    private TextView tvSurfaceVal;
    private TextView tvTimeoutVal;
    private TextView tvAutoplayVal;
    private TextView tvTlsVal;
    private TextView tvUpdateRepoVal;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        makeFullScreen();
        setContentView(R.layout.activity_settings);

        appSettings = AppSettings.getInstance(this);

        TextView btnBack = findViewById(R.id.btn_back_settings);
        TextView btnUpdate = findViewById(R.id.btn_settings_update);
        TextView btnLogs = findViewById(R.id.btn_settings_logs);

        View rowPlaylist = findViewById(R.id.row_settings_playlist);
        View rowQuality = findViewById(R.id.row_settings_quality);
        View rowSurface = findViewById(R.id.row_settings_surface);
        View rowTimeout = findViewById(R.id.row_settings_timeout);
        View rowAutoplay = findViewById(R.id.row_settings_autoplay);
        View rowTls = findViewById(R.id.row_settings_legacy_tls);
        View rowUpdateRepo = findViewById(R.id.row_settings_update_repo);

        tvPlaylistVal = findViewById(R.id.tv_settings_playlist_val);
        tvQualityVal = findViewById(R.id.tv_settings_quality_val);
        tvSurfaceVal = findViewById(R.id.tv_settings_surface_val);
        tvTimeoutVal = findViewById(R.id.tv_settings_timeout_val);
        tvAutoplayVal = findViewById(R.id.tv_settings_autoplay_val);
        tvTlsVal = findViewById(R.id.tv_settings_tls_val);
        tvUpdateRepoVal = findViewById(R.id.tv_settings_update_repo_val);

        btnBack.setOnClickListener(v -> finishWithResult());
        btnUpdate.setOnClickListener(v -> AppUpdateManager.showUpdateHubDialog(this, () -> playlistChanged = true));
        btnLogs.setOnClickListener(v -> startActivity(new Intent(this, ErrorLogActivity.class)));

        rowPlaylist.setOnClickListener(v -> showPlaylistDialog());
        rowQuality.setOnClickListener(v -> cycleVideoQuality());
        rowSurface.setOnClickListener(v -> toggleSurfaceMode());
        rowTimeout.setOnClickListener(v -> cycleTimeout());
        rowAutoplay.setOnClickListener(v -> toggleAutoplay());
        rowTls.setOnClickListener(v -> toggleLegacyTls());
        rowUpdateRepo.setOnClickListener(v -> AppUpdateManager.showConfigureRepoDialog(this, this::refreshValues));

        refreshValues();
        rowPlaylist.requestFocus();
    }

    @Override
    public void onBackPressed() {
        finishWithResult();
    }

    private void finishWithResult() {
        Intent data = new Intent();
        data.putExtra(EXTRA_PLAYLIST_CHANGED, playlistChanged);
        data.putExtra(EXTRA_SURFACE_CHANGED, surfaceChanged);
        data.putExtra(EXTRA_PLAYER_SETTINGS_CHANGED, playerSettingsChanged);
        setResult(RESULT_OK, data);
        finish();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            makeFullScreen();
        }
    }

    private void makeFullScreen() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int uiOptions = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (Build.VERSION.SDK_INT >= 19) {
            uiOptions |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        getWindow().getDecorView().setSystemUiVisibility(uiOptions);
    }

    private void refreshValues() {
        String currentPlaylist = appSettings.getPlaylistUrl();
        if (ChannelRepository.SOURCE_URL.equals(currentPlaylist)) {
            tvPlaylistVal.setText("Mặc định TVKat4 (" + currentPlaylist + ")");
        } else {
            tvPlaylistVal.setText(currentPlaylist);
        }

        AppSettings.VideoQuality q = appSettings.getVideoQuality();
        if (q == AppSettings.VideoQuality.AUTO) {
            String hint = appSettings.getDeviceProfile().lowEnd ? "720p@30fps (Máy cũ/RAM thấp)" : "Tối đa khả năng máy";
            tvQualityVal.setText(q.getLabel() + " — " + hint);
        } else {
            tvQualityVal.setText(q.getLabel());
        }

        tvSurfaceVal.setText(appSettings.getSurfaceMode().getLabel());
        tvTimeoutVal.setText(appSettings.getBufferTimeoutSec() + " giây");
        tvAutoplayVal.setText(appSettings.isAutoPlayLastChannel() ? "Đang bật" : "Đang tắt");
        tvTlsVal.setText(appSettings.isAllowLegacyTls()
                ? "Đang bật (Khuyên dùng cho Android 4.4–6.0)"
                : "Đang tắt (Kiểm tra chứng chỉ nghiêm ngặt)");

        String repo = appSettings.getUpdateSource();
        tvUpdateRepoVal.setText(repo.isEmpty()
                ? "Chưa cấu hình (Nhấn để nhập owner/repo GitHub) • Hiện tại: v" + BuildConfig.VERSION_NAME
                : repo + " • Hiện tại: v" + BuildConfig.VERSION_NAME);
    }

    private void cycleVideoQuality() {
        AppSettings.VideoQuality[] values = AppSettings.VideoQuality.values();
        int next = (appSettings.getVideoQuality().ordinal() + 1) % values.length;
        appSettings.setVideoQuality(values[next]);
        playerSettingsChanged = true;
        refreshValues();
    }

    private void toggleSurfaceMode() {
        AppSettings.SurfaceMode current = appSettings.getSurfaceMode();
        AppSettings.SurfaceMode next = (current == AppSettings.SurfaceMode.TEXTURE_VIEW)
                ? AppSettings.SurfaceMode.SURFACE_VIEW
                : AppSettings.SurfaceMode.TEXTURE_VIEW;
        appSettings.setSurfaceMode(next);
        surfaceChanged = true;
        playerSettingsChanged = true;
        refreshValues();
    }

    private void cycleTimeout() {
        int cur = appSettings.getBufferTimeoutSec();
        int next = (cur == 10) ? 15 : (cur == 15 ? 20 : 10);
        appSettings.setBufferTimeoutSec(next);
        playerSettingsChanged = true;
        refreshValues();
    }

    private void toggleAutoplay() {
        appSettings.setAutoPlayLastChannel(!appSettings.isAutoPlayLastChannel());
        refreshValues();
    }

    private void toggleLegacyTls() {
        boolean next = !appSettings.isAllowLegacyTls();
        appSettings.setAllowLegacyTls(next);
        TLSSocketFactory.configureSystemTls(next);
        playerSettingsChanged = true;
        refreshValues();
    }

    private void showPlaylistDialog() {
        final List<String> saved = appSettings.getSavedPlaylists();
        String[] labels = new String[saved.size() + 2];
        for (int i = 0; i < saved.size(); i++) {
            String u = saved.get(i);
            boolean active = u.equals(appSettings.getPlaylistUrl());
            String prefix = active ? "✓ " : "";
            labels[i] = prefix + (ChannelRepository.SOURCE_URL.equals(u) ? "[Mặc định] " + u : u);
        }
        labels[saved.size()] = "➕ Nhập đường dẫn M3U / M3U8 mới...";
        labels[saved.size() + 1] = "↺ Khôi phục nguồn mặc định";

        new AlertDialog.Builder(this, R.style.DarkAlertDialog)
                .setTitle("📺 Chọn nguồn danh sách kênh")
                .setItems(labels, (dialog, which) -> {
                    if (which < saved.size()) {
                        applyCustomPlaylistUrl(saved.get(which));
                    } else if (which == saved.size()) {
                        showCustomUrlPrompt();
                    } else {
                        applyCustomPlaylistUrl(ChannelRepository.SOURCE_URL);
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void showCustomUrlPrompt() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://example.com/channels.m3u");
        input.setText(appSettings.getPlaylistUrl());
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF90A4AE);

        new AlertDialog.Builder(this, R.style.DarkAlertDialog)
                .setTitle("Nhập URL danh sách M3U")
                .setView(input)
                .setPositiveButton("Tải & Áp dụng", (d, w) -> {
                    String url = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!url.isEmpty()) {
                        applyCustomPlaylistUrl(url);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void applyCustomPlaylistUrl(final String url) {
        Toast.makeText(this, "Đang tải và kiểm tra danh sách kênh...", Toast.LENGTH_SHORT).show();
        ChannelRepository repo = ChannelRepository.getInstance(this);
        repo.syncFromCustomUrl(url, true, new ChannelRepository.OnChannelsUpdatedListener() {
            @Override
            public void onChannelsUpdated(List<Channel> channels) {
                if (!isFinishing()) {
                    playlistChanged = true;
                    refreshValues();
                    Toast.makeText(SettingsActivity.this,
                            "Đã chuyển nguồn: " + channels.size() + " kênh",
                            Toast.LENGTH_SHORT).show();
                    String epgUrl = repo.getEpgUrl();
                    if (!epgUrl.isEmpty()) {
                        EpgRepository.getInstance(SettingsActivity.this).syncIfNeeded(epgUrl, channels, true);
                    }
                }
            }

            @Override
            public void onChannelsUpdateFailed(String error) {
                if (!isFinishing()) {
                    Toast.makeText(SettingsActivity.this,
                            "Không thể tải danh sách mới (giữ nguyên danh sách cũ): " + error,
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }
}
