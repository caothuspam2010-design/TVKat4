package com.tvkat4.tv.ui;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.tvkat4.tv.R;
import com.tvkat4.tv.adapter.CategoryAdapter;
import com.tvkat4.tv.adapter.ChannelAdapter;
import com.tvkat4.tv.data.AppSettings;
import com.tvkat4.tv.data.ChannelRepository;
import com.tvkat4.tv.model.Channel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Controls the 2-column TV Channel Drawer: category sidebar, accent-insensitive search,
 * Glide-backed channel list, D-pad left/right column switching, and utility buttons.
 */
public class DrawerController {

    public interface Actions {
        void onChannelSelected(Channel channel);
        void onToggleFavorite(Channel channel);
        void onOpenUpdate();
        void onOpenLogs();
        void onOpenSettings();
        void onDrawerClosed();
    }

    private final ChannelRepository repository;
    private final AppSettings appSettings;
    private final Actions actions;

    private final View layoutDrawer;
    private final View viewScrim;
    private final View btnFloatingDrawer;
    private final TextView tvClock;
    private final TextView tvSubtitle;
    private final TextView tvEmpty;
    private final EditText etSearch;
    private final View btnClearSearch;
    private final RecyclerView rvCategories;
    private final RecyclerView rvChannels;

    private final CategoryAdapter categoryAdapter;
    private final ChannelAdapter channelAdapter;

    private boolean isOpen = false;
    private String selectedCategoryKey = ChannelRepository.CATEGORY_ALL;
    private String currentQuery = "";
    private int currentPlayingNumber = -1;

    public DrawerController(Context context, View root, ChannelRepository repository, Actions actions) {
        this.repository = repository;
        this.appSettings = AppSettings.getInstance(context);
        this.actions = actions;

        this.layoutDrawer = root.findViewById(R.id.layout_channel_drawer);
        this.viewScrim = root.findViewById(R.id.view_drawer_scrim);
        this.btnFloatingDrawer = root.findViewById(R.id.btn_floating_drawer);
        this.tvClock = root.findViewById(R.id.tv_drawer_clock);
        this.tvSubtitle = root.findViewById(R.id.tv_drawer_subtitle);
        this.tvEmpty = root.findViewById(R.id.tv_drawer_empty);
        this.etSearch = root.findViewById(R.id.et_channel_search);
        this.btnClearSearch = root.findViewById(R.id.btn_clear_search);
        this.rvCategories = root.findViewById(R.id.rv_categories);
        this.rvChannels = root.findViewById(R.id.rv_channels);

        View btnUpdate = root.findViewById(R.id.btn_drawer_update);
        View btnLogs = root.findViewById(R.id.btn_drawer_logs);
        View btnSettings = root.findViewById(R.id.btn_drawer_settings);

        btnUpdate.setOnClickListener(v -> actions.onOpenUpdate());
        btnLogs.setOnClickListener(v -> actions.onOpenLogs());
        btnSettings.setOnClickListener(v -> actions.onOpenSettings());
        viewScrim.setOnClickListener(v -> hide());
        btnFloatingDrawer.setOnClickListener(v -> toggle());

        rvCategories.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        rvCategories.setHasFixedSize(true);
        categoryAdapter = new CategoryAdapter((item, position) -> onCategoryPicked(item.key));
        rvCategories.setAdapter(categoryAdapter);

        rvChannels.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        rvChannels.setHasFixedSize(true);
        rvChannels.setItemViewCacheSize(24);
        channelAdapter = new ChannelAdapter(repository.getAllChannels(), new ChannelAdapter.OnChannelClickListener() {
            @Override
            public void onChannelClick(Channel channel, int position) {
                actions.onChannelSelected(channel);
                hide();
            }

            @Override
            public void onChannelLongClick(Channel channel, int position) {
                actions.onToggleFavorite(channel);
                refreshData();
            }
        });
        rvChannels.setAdapter(channelAdapter);

        btnClearSearch.setOnClickListener(v -> {
            etSearch.setText("");
            currentQuery = "";
            applyFilter(false);
        });

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentQuery = s != null ? s.toString().trim() : "";
                btnClearSearch.setVisibility(currentQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilter(false);
            }
        });

        refreshData();
    }

    private void onCategoryPicked(String categoryKey) {
        selectedCategoryKey = categoryKey;
        categoryAdapter.setSelectedKey(selectedCategoryKey);
        applyFilter(false);
    }

    public void refreshData() {
        List<Channel> all = repository.getAllChannels();
        int favCount = 0;
        for (Channel c : all) {
            if (c.isFavorite()) favCount++;
        }
        List<String> recents = appSettings.getRecentChannelKeys();
        int recentCount = ChannelRepository.filterChannels(all, ChannelRepository.CATEGORY_RECENT, "", recents).size();

        List<CategoryAdapter.CategoryItem> categories = new ArrayList<>();
        categories.add(new CategoryAdapter.CategoryItem(ChannelRepository.CATEGORY_FAVORITES, "★ Yêu thích", favCount));
        categories.add(new CategoryAdapter.CategoryItem(ChannelRepository.CATEGORY_RECENT, "🕒 Gần đây", recentCount));
        categories.add(new CategoryAdapter.CategoryItem(ChannelRepository.CATEGORY_ALL, "📺 Tất cả", all.size()));

        Map<String, Integer> groupCounts = repository.getCategoryCounts();
        for (Map.Entry<String, Integer> entry : groupCounts.entrySet()) {
            categories.add(new CategoryAdapter.CategoryItem(entry.getKey(), entry.getKey(), entry.getValue()));
        }

        boolean selectedStillExists = false;
        for (CategoryAdapter.CategoryItem item : categories) {
            if (item.key.equals(selectedCategoryKey)) {
                selectedStillExists = true;
                break;
            }
        }
        if (!selectedStillExists) {
            selectedCategoryKey = ChannelRepository.CATEGORY_ALL;
        }

        categoryAdapter.submitList(categories);
        categoryAdapter.setSelectedKey(selectedCategoryKey);
        applyFilter(false);
    }

    private void applyFilter(boolean focusFirst) {
        List<Channel> all = repository.getAllChannels();
        List<String> recents = appSettings.getRecentChannelKeys();
        List<Channel> filtered = ChannelRepository.filterChannels(all, selectedCategoryKey, currentQuery, recents);
        channelAdapter.updateChannels(filtered);
        channelAdapter.setCurrentPlayingNumber(currentPlayingNumber);
        tvEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        tvSubtitle.setText(filtered.size() + " / " + all.size() + " kênh");

        if (focusFirst && !filtered.isEmpty()) {
            focusChannelsList();
        }
    }

    public void setCurrentPlayingNumber(int number) {
        this.currentPlayingNumber = number;
        channelAdapter.setCurrentPlayingNumber(number);
    }

    public void setClockText(String timeText) {
        tvClock.setText(timeText);
    }

    public boolean isOpen() {
        return isOpen;
    }

    public void toggle() {
        if (isOpen) {
            hide();
        } else {
            show();
        }
    }

    public void show() {
        if (isOpen) return;
        isOpen = true;
        refreshData();

        layoutDrawer.clearAnimation();
        viewScrim.setVisibility(View.VISIBLE);
        btnFloatingDrawer.setVisibility(View.GONE);
        layoutDrawer.setVisibility(View.VISIBLE);

        Animation slideIn = new TranslateAnimation(
                Animation.RELATIVE_TO_SELF, -1.0f, Animation.RELATIVE_TO_SELF, 0.0f,
                Animation.RELATIVE_TO_SELF, 0.0f, Animation.RELATIVE_TO_SELF, 0.0f);
        slideIn.setDuration(180);
        layoutDrawer.startAnimation(slideIn);

        focusChannelsList();
    }

    public void hide() {
        if (!isOpen) return;
        isOpen = false;

        viewScrim.setVisibility(View.GONE);
        btnFloatingDrawer.setVisibility(View.VISIBLE);
        layoutDrawer.clearAnimation();

        Animation slideOut = new TranslateAnimation(
                Animation.RELATIVE_TO_SELF, 0.0f, Animation.RELATIVE_TO_SELF, -1.0f,
                Animation.RELATIVE_TO_SELF, 0.0f, Animation.RELATIVE_TO_SELF, 0.0f);
        slideOut.setDuration(160);
        slideOut.setAnimationListener(new Animation.AnimationListener() {
            @Override public void onAnimationStart(Animation animation) {}
            @Override
            public void onAnimationEnd(Animation animation) {
                if (!isOpen) {
                    layoutDrawer.setVisibility(View.GONE);
                }
            }
            @Override public void onAnimationRepeat(Animation animation) {}
        });
        layoutDrawer.startAnimation(slideOut);
        actions.onDrawerClosed();
    }

    public void focusCategoriesList() {
        int pos = categoryAdapter.getPositionForKey(selectedCategoryKey);
        rvCategories.scrollToPosition(pos);
        if (!focusPosition(rvCategories, pos)) {
            rvCategories.post(() -> focusPosition(rvCategories, pos));
        }
    }

    public void focusChannelsList() {
        int targetPos = 0;
        if (currentPlayingNumber > 0) {
            int pos = channelAdapter.getPositionForChannelNumber(currentPlayingNumber);
            if (pos >= 0) targetPos = pos;
        }
        final int finalPos = Math.max(0, Math.min(targetPos, Math.max(0, channelAdapter.getItemCount() - 1)));
        rvChannels.scrollToPosition(finalPos);
        if (!focusPosition(rvChannels, finalPos)) {
            rvChannels.post(() -> {
                if (!focusPosition(rvChannels, finalPos)) {
                    if (rvChannels.getChildCount() > 0 && rvChannels.getChildAt(0) != null) {
                        rvChannels.getChildAt(0).requestFocus();
                    } else {
                        focusCategoriesList();
                    }
                }
            });
        }
    }

    private static boolean focusPosition(RecyclerView rv, int position) {
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(position);
        if (vh != null && vh.itemView != null) {
            return vh.itemView.requestFocus();
        }
        if (rv.getLayoutManager() != null) {
            View v = rv.getLayoutManager().findViewByPosition(position);
            if (v != null) {
                return v.requestFocus();
            }
        }
        return false;
    }

    public void playFocusedChannel() {
        Channel channel = null;
        View focused = rvChannels.findFocus();
        if (focused != null) {
            RecyclerView.ViewHolder vh = rvChannels.findContainingViewHolder(focused);
            if (vh != null) {
                channel = channelAdapter.getChannelAt(vh.getAdapterPosition());
            }
        }
        if (channel == null) {
            channel = channelAdapter.getChannelAt(channelAdapter.getFocusedPosition());
        }
        if (channel == null && !channelAdapter.getChannels().isEmpty()) {
            channel = channelAdapter.getChannels().get(0);
        }
        if (channel != null) {
            actions.onChannelSelected(channel);
            hide();
        }
    }

    public boolean isFocusInsideChannelsList(View focused) {
        return isDescendantOf(focused, rvChannels);
    }

    public boolean isFocusInsideCategoriesList(View focused) {
        return isDescendantOf(focused, rvCategories);
    }

    public boolean isFocusInsideSearchInput(View focused) {
        return focused == etSearch;
    }

    private static boolean isDescendantOf(View focused, View container) {
        if (focused == null || container == null) return false;
        if (focused == container) return true;
        for (ViewParent p = focused.getParent(); p != null; p = p.getParent()) {
            if (p == container) return true;
        }
        return false;
    }
}
