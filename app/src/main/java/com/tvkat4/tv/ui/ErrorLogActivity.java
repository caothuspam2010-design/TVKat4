package com.tvkat4.tv.ui;

import android.app.UiModeManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.tvkat4.tv.R;
import com.tvkat4.tv.adapter.ErrorLogAdapter;
import com.tvkat4.tv.util.AppErrorLogger;

import java.util.List;

/**
 * Displays recorded application crashes, channel playback errors, and M3U/network errors
 * with category filters, detail inspection, clipboard copy, and clear support for TV and touch.
 */
public class ErrorLogActivity extends AppCompatActivity {

    private static final String FILTER_ALL = "ALL";

    private TextView btnBackLogs;
    private TextView btnCopyAllLogs;
    private TextView btnClearLogs;
    private TextView btnFilterAll;
    private TextView btnFilterCrash;
    private TextView btnFilterPlayback;
    private TextView btnFilterNetwork;
    private RecyclerView rvErrorLogs;
    private View layoutEmptyLogs;

    private ErrorLogAdapter adapter;
    private String activeFilter = FILTER_ALL;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        makeFullScreen();
        setContentView(R.layout.activity_error_log);

        btnBackLogs = findViewById(R.id.btn_back_logs);
        btnCopyAllLogs = findViewById(R.id.btn_copy_all_logs);
        btnClearLogs = findViewById(R.id.btn_clear_logs);
        btnFilterAll = findViewById(R.id.btn_filter_all);
        btnFilterCrash = findViewById(R.id.btn_filter_crash);
        btnFilterPlayback = findViewById(R.id.btn_filter_playback);
        btnFilterNetwork = findViewById(R.id.btn_filter_network);
        rvErrorLogs = findViewById(R.id.rv_error_logs);
        layoutEmptyLogs = findViewById(R.id.layout_empty_logs);

        adapter = new ErrorLogAdapter(this::showEntryDetailDialog);
        rvErrorLogs.setLayoutManager(new LinearLayoutManager(this));
        rvErrorLogs.setAdapter(adapter);

        btnBackLogs.setOnClickListener(v -> finish());
        btnCopyAllLogs.setOnClickListener(v -> copyVisibleLogs());
        btnClearLogs.setOnClickListener(v -> confirmClearAllLogs());

        btnFilterAll.setOnClickListener(v -> setFilter(FILTER_ALL));
        btnFilterCrash.setOnClickListener(v -> setFilter(AppErrorLogger.CATEGORY_CRASH));
        btnFilterPlayback.setOnClickListener(v -> setFilter(AppErrorLogger.CATEGORY_PLAYBACK));
        btnFilterNetwork.setOnClickListener(v -> setFilter(AppErrorLogger.CATEGORY_NETWORK));

        refreshLogs(true);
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
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    private void setFilter(String filter) {
        activeFilter = filter;
        refreshLogs(false);
    }

    private void refreshLogs(boolean moveFocusToInitialTarget) {
        AppErrorLogger logger = AppErrorLogger.getInstance(this);
        int allCount = logger.getEntryCount();
        int crashCount = logger.getCountByCategory(AppErrorLogger.CATEGORY_CRASH);
        int playbackCount = logger.getCountByCategory(AppErrorLogger.CATEGORY_PLAYBACK);
        int networkCount = logger.getCountByCategory(AppErrorLogger.CATEGORY_NETWORK);

        btnFilterAll.setText(formatFilterLabel(FILTER_ALL, "Tất cả", allCount));
        btnFilterCrash.setText(formatFilterLabel(AppErrorLogger.CATEGORY_CRASH, "💥 Văng app", crashCount));
        btnFilterPlayback.setText(formatFilterLabel(AppErrorLogger.CATEGORY_PLAYBACK, "📺 Lỗi phát", playbackCount));
        btnFilterNetwork.setText(formatFilterLabel(AppErrorLogger.CATEGORY_NETWORK, "🌐 Mạng / M3U", networkCount));

        applyFilterButtonStyle(btnFilterAll, FILTER_ALL.equals(activeFilter));
        applyFilterButtonStyle(btnFilterCrash, AppErrorLogger.CATEGORY_CRASH.equals(activeFilter));
        applyFilterButtonStyle(btnFilterPlayback, AppErrorLogger.CATEGORY_PLAYBACK.equals(activeFilter));
        applyFilterButtonStyle(btnFilterNetwork, AppErrorLogger.CATEGORY_NETWORK.equals(activeFilter));

        List<AppErrorLogger.ErrorEntry> entries = logger.getEntriesByCategory(activeFilter);
        adapter.setEntries(entries);

        boolean empty = entries.isEmpty();
        layoutEmptyLogs.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvErrorLogs.setVisibility(empty ? View.GONE : View.VISIBLE);
        btnCopyAllLogs.setVisibility(empty ? View.GONE : View.VISIBLE);
        btnClearLogs.setVisibility(allCount > 0 ? View.VISIBLE : View.GONE);

        if (moveFocusToInitialTarget) {
            if (!empty) {
                rvErrorLogs.post(() -> rvErrorLogs.requestFocus());
            } else {
                btnBackLogs.requestFocus();
            }
        }
    }

    private String formatFilterLabel(String filterKey, String baseLabel, int count) {
        String prefix = filterKey.equals(activeFilter) ? "✓ " : "";
        return prefix + baseLabel + " (" + count + ")";
    }

    private static void applyFilterButtonStyle(TextView btn, boolean selected) {
        btn.setTextColor(selected ? Color.parseColor("#00E5FF") : Color.WHITE);
    }

    private boolean isTvMode() {
        try {
            UiModeManager um = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
            return um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void showEntryDetailDialog(AppErrorLogger.ErrorEntry entry) {
        if (entry == null) {
            return;
        }
        String fullText = AppErrorLogger.formatEntryForClipboard(entry);

        int pad = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 16, getResources().getDisplayMetrics());
        ScrollView scrollView = new ScrollView(this);
        scrollView.setFocusable(true);
        scrollView.setFocusableInTouchMode(false);
        TextView tv = new TextView(this);
        tv.setPadding(pad, pad, pad, pad);
        tv.setTextColor(Color.parseColor("#E6E6F0"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setText(fullText);
        if (!isTvMode()) {
            tv.setTextIsSelectable(true);
        }
        scrollView.addView(tv);

        new AlertDialog.Builder(this, R.style.DarkAlertDialog)
                .setTitle(entry.getCategoryDisplayName() + " • " + entry.getFormattedTime())
                .setView(scrollView)
                .setNeutralButton("📋 Sao chép", (dialog, which) -> copyToClipboard(fullText))
                .setPositiveButton("Đóng", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void copyVisibleLogs() {
        List<AppErrorLogger.ErrorEntry> entries = AppErrorLogger.getInstance(this).getEntriesByCategory(activeFilter);
        String text = AppErrorLogger.formatAllEntriesForClipboard(entries);
        if (!text.isEmpty()) {
            copyToClipboard(text);
        }
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("TVKat4ErrorLog", text));
                Toast.makeText(this, "Đã sao chép nhật ký lỗi", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
            Toast.makeText(this, "Không thể sao chép trên thiết bị này", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmClearAllLogs() {
        new AlertDialog.Builder(this, R.style.DarkAlertDialog)
                .setTitle("🗑️ Xóa nhật ký lỗi")
                .setMessage("Bạn có muốn xóa toàn bộ nhật ký lỗi đã lưu không?")
                .setPositiveButton("Xóa hết", (dialog, which) -> {
                    AppErrorLogger.getInstance(this).clear();
                    refreshLogs(true);
                    Toast.makeText(this, "Đã xóa sạch nhật ký lỗi", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Hủy", null)
                .show();
    }
}
