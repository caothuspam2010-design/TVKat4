package com.tvkat4.tv.ui;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.tvkat4.tv.R;
import com.tvkat4.tv.data.EpgRepository;
import com.tvkat4.tv.model.Channel;

import java.util.Locale;

/**
 * Manages the bottom OSD overlay: channel badge, Glide logo, EPG Now/Next,
 * stream source indicator, auto-hide timer, and D-pad/touch action buttons.
 */
public class OsdController {

    public interface Actions {
        void onOpenDrawer();
        void onPrevChannel();
        void onNextChannel();
        void onPickSource();
        void onCycleAspect();
        void onToggleFavorite();
        void onOpenUpdate();
        void onOpenLogs();
        void onOpenSettings();
    }

    private static final long OSD_AUTO_HIDE_DELAY_MS = 5000L;

    private static final RequestOptions OSD_LOGO_OPTIONS = new RequestOptions()
            .override(88, 60)
            .fitCenter()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .format(Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    ? DecodeFormat.PREFER_RGB_565
                    : DecodeFormat.PREFER_ARGB_8888)
            .placeholder(R.drawable.ic_channel_placeholder)
            .error(R.drawable.ic_channel_placeholder);

    private final LinearLayout layoutOsd;
    private final TextView tvNumber;
    private final ImageView ivLogo;
    private final TextView tvName;
    private final TextView tvCategory;
    private final TextView tvSource;
    private final TextView tvClock;
    private final TextView tvResolution;
    private final View layoutEpg;
    private final TextView tvEpgNow;
    private final TextView tvEpgNext;
    private final Button btnDrawer;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideRunnable = this::hide;

    public OsdController(View root, Actions actions) {
        this.layoutOsd = root.findViewById(R.id.layout_osd);
        this.tvNumber = root.findViewById(R.id.tv_osd_number);
        this.ivLogo = root.findViewById(R.id.iv_osd_logo);
        this.tvName = root.findViewById(R.id.tv_osd_name);
        this.tvCategory = root.findViewById(R.id.tv_osd_category);
        this.tvSource = root.findViewById(R.id.tv_osd_source);
        this.tvClock = root.findViewById(R.id.tv_osd_clock);
        this.tvResolution = root.findViewById(R.id.tv_osd_resolution);
        this.layoutEpg = root.findViewById(R.id.layout_osd_epg);
        this.tvEpgNow = root.findViewById(R.id.tv_osd_epg_now);
        this.tvEpgNext = root.findViewById(R.id.tv_osd_epg_next);
        this.btnDrawer = root.findViewById(R.id.btn_osd_drawer);

        Button btnPrev = root.findViewById(R.id.btn_osd_prev);
        Button btnNext = root.findViewById(R.id.btn_osd_next);
        Button btnSource = root.findViewById(R.id.btn_osd_source);
        Button btnAspect = root.findViewById(R.id.btn_osd_aspect);
        Button btnFavorite = root.findViewById(R.id.btn_osd_favorite);
        Button btnUpdate = root.findViewById(R.id.btn_osd_update);
        Button btnLogs = root.findViewById(R.id.btn_osd_logs);
        Button btnSettings = root.findViewById(R.id.btn_osd_settings);

        btnDrawer.setOnClickListener(v -> {
            hide();
            actions.onOpenDrawer();
        });
        btnPrev.setOnClickListener(v -> { resetAutoHide(); actions.onPrevChannel(); });
        btnNext.setOnClickListener(v -> { resetAutoHide(); actions.onNextChannel(); });
        btnSource.setOnClickListener(v -> { resetAutoHide(); actions.onPickSource(); });
        btnAspect.setOnClickListener(v -> { resetAutoHide(); actions.onCycleAspect(); });
        btnFavorite.setOnClickListener(v -> { resetAutoHide(); actions.onToggleFavorite(); });
        btnUpdate.setOnClickListener(v -> { resetAutoHide(); actions.onOpenUpdate(); });
        btnLogs.setOnClickListener(v -> { resetAutoHide(); actions.onOpenLogs(); });
        btnSettings.setOnClickListener(v -> { resetAutoHide(); actions.onOpenSettings(); });
    }

    public void bindChannel(Channel channel, EpgRepository epgRepository) {
        if (channel == null) return;
        tvNumber.setText(String.format(Locale.getDefault(), "%02d", channel.getNumber()));
        tvName.setText(channel.getName());

        String cat = channel.getCategory();
        if (cat != null && !cat.isEmpty() && !"Khác".equalsIgnoreCase(cat)) {
            tvCategory.setText(cat);
            tvCategory.setVisibility(View.VISIBLE);
        } else {
            tvCategory.setVisibility(View.GONE);
        }
        tvResolution.setText("HD Live");

        String logo = channel.getLogoUrl();
        if (logo != null && !logo.trim().isEmpty()) {
            ivLogo.setVisibility(View.VISIBLE);
            try {
                Glide.with(ivLogo.getContext())
                        .load(logo.trim())
                        .apply(OSD_LOGO_OPTIONS)
                        .into(ivLogo);
            } catch (Throwable ignored) {
                ivLogo.setVisibility(View.GONE);
            }
        } else {
            ivLogo.setVisibility(View.GONE);
        }

        updateEpg(channel, epgRepository);
    }

    public void updateEpg(Channel channel, EpgRepository epgRepository) {
        if (channel == null || epgRepository == null) {
            layoutEpg.setVisibility(View.GONE);
            return;
        }
        EpgRepository.NowNextPair pair = epgRepository.getNowAndNext(channel, System.currentTimeMillis());
        if (pair == null || (pair.now == null && pair.next == null)) {
            layoutEpg.setVisibility(View.GONE);
            return;
        }
        layoutEpg.setVisibility(View.VISIBLE);
        if (pair.now != null) {
            tvEpgNow.setVisibility(View.VISIBLE);
            tvEpgNow.setText("Đang phát (" + pair.now.formatTimeRange() + "): " + pair.now.title);
        } else {
            tvEpgNow.setVisibility(View.GONE);
        }
        if (pair.next != null) {
            tvEpgNext.setVisibility(View.VISIBLE);
            tvEpgNext.setText("Tiếp theo (" + pair.next.formatTimeRange() + "): " + pair.next.title);
        } else {
            tvEpgNext.setVisibility(View.GONE);
        }
    }

    public void setSourceLabel(String label) {
        if (label != null && !label.isEmpty()) {
            tvSource.setText("• " + label);
            tvSource.setVisibility(View.VISIBLE);
        } else {
            tvSource.setVisibility(View.GONE);
        }
    }

    public void setResolutionLabel(String resLabel) {
        if (resLabel != null && !resLabel.isEmpty()) {
            tvResolution.setText(resLabel);
        }
    }

    public void setClockText(String timeText) {
        tvClock.setText(timeText);
    }

    public void show() {
        layoutOsd.setVisibility(View.VISIBLE);
        resetAutoHide();
    }

    public void resetAutoHide() {
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, OSD_AUTO_HIDE_DELAY_MS);
    }

    public void hide() {
        handler.removeCallbacks(hideRunnable);
        layoutOsd.setVisibility(View.GONE);
    }

    public boolean isVisible() {
        return layoutOsd.getVisibility() == View.VISIBLE;
    }

    public void focusControls() {
        show();
        btnDrawer.requestFocus();
    }

    public boolean isFocusInsideControls(View focused) {
        if (focused == null || !isVisible()) return false;
        for (ViewParent p = focused.getParent(); p != null; p = p.getParent()) {
            if (p == layoutOsd) return true;
        }
        return false;
    }

    public void release() {
        handler.removeCallbacksAndMessages(null);
    }
}
