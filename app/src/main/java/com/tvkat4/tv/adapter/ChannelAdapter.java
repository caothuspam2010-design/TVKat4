package com.tvkat4.tv.adapter;

import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.tvkat4.tv.R;
import com.tvkat4.tv.model.Channel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class ChannelAdapter extends ListAdapter<Channel, ChannelAdapter.ViewHolder> {

    public interface OnChannelClickListener {
        void onChannelClick(Channel channel, int position);
        void onChannelLongClick(Channel channel, int position);
    }

    private static final DiffUtil.ItemCallback<Channel> DIFF_CALLBACK = new DiffUtil.ItemCallback<Channel>() {
        @Override
        public boolean areItemsTheSame(@NonNull Channel oldItem, @NonNull Channel newItem) {
            return oldItem.getNumber() == newItem.getNumber()
                    && Objects.equals(oldItem.getId(), newItem.getId());
        }

        @Override
        public boolean areContentsTheSame(@NonNull Channel oldItem, @NonNull Channel newItem) {
            return oldItem.getNumber() == newItem.getNumber()
                    && oldItem.isFavorite() == newItem.isFavorite()
                    && Objects.equals(oldItem.getName(), newItem.getName())
                    && Objects.equals(oldItem.getLogoUrl(), newItem.getLogoUrl())
                    && Objects.equals(oldItem.getCategory(), newItem.getCategory());
        }
    };

    private static final RequestOptions LOGO_OPTIONS = new RequestOptions()
            .override(72, 48)
            .fitCenter()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .format(Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    ? DecodeFormat.PREFER_RGB_565
                    : DecodeFormat.PREFER_ARGB_8888)
            .placeholder(R.drawable.ic_channel_placeholder)
            .error(R.drawable.ic_channel_placeholder);

    private final OnChannelClickListener listener;
    private int currentPlayingNumber = -1;
    private int focusedPosition = 0;

    public ChannelAdapter(List<Channel> items, OnChannelClickListener listener) {
        super(DIFF_CALLBACK);
        this.listener = listener;
        submitList(items != null ? new ArrayList<>(items) : new ArrayList<>());
    }

    public void updateChannels(List<Channel> items) {
        this.focusedPosition = 0;
        submitList(items != null ? new ArrayList<>(items) : new ArrayList<>());
    }

    public int getFocusedPosition() {
        return focusedPosition;
    }

    public void setFocusedPosition(int position) {
        this.focusedPosition = position;
    }

    public void setCurrentPlayingNumber(int number) {
        int oldNumber = currentPlayingNumber;
        this.currentPlayingNumber = number;
        int count = getItemCount();
        for (int i = 0; i < count; i++) {
            int chNum = getItem(i).getNumber();
            if (chNum == oldNumber || chNum == number) {
                notifyItemChanged(i);
            }
        }
    }

    public int getPositionForChannelNumber(int number) {
        int count = getItemCount();
        for (int i = 0; i < count; i++) {
            if (getItem(i).getNumber() == number) {
                return i;
            }
        }
        return -1;
    }

    public Channel getChannelAt(int position) {
        if (position >= 0 && position < getItemCount()) {
            return getItem(position);
        }
        return null;
    }

    public List<Channel> getChannels() {
        return getCurrentList();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_channel, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Channel channel = getItem(position);

        holder.tvNumber.setText(String.format(Locale.getDefault(), "%02d", channel.getNumber()));
        holder.tvName.setText(channel.getName());
        holder.tvCategory.setText(channel.getCategory());

        String logoUrl = channel.getLogoUrl();
        if (logoUrl != null && !logoUrl.trim().isEmpty()) {
            holder.ivLogo.setVisibility(View.VISIBLE);
            try {
                Glide.with(holder.ivLogo.getContext())
                        .load(logoUrl.trim())
                        .apply(LOGO_OPTIONS)
                        .into(holder.ivLogo);
            } catch (Throwable ignored) {
                holder.ivLogo.setImageResource(R.drawable.ic_channel_placeholder);
            }
        } else {
            holder.ivLogo.setImageResource(R.drawable.ic_channel_placeholder);
        }

        boolean isPlaying = (channel.getNumber() == currentPlayingNumber);
        holder.itemView.setSelected(isPlaying);
        if (isPlaying) {
            holder.tvLiveTag.setText("ĐANG PHÁT");
            holder.tvLiveTag.setTextColor(0xFF00E676);
        } else {
            holder.tvLiveTag.setText("LIVE");
            holder.tvLiveTag.setTextColor(0xFFFFFFFF);
        }

        holder.tvFavoriteStar.setVisibility(channel.isFavorite() ? View.VISIBLE : View.GONE);
        holder.itemView.setFocusable(true);

        holder.itemView.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    focusedPosition = pos;
                }
            }
        });

        holder.itemView.setOnClickListener(v -> {
            int adapterPos = holder.getAdapterPosition();
            if (listener != null && adapterPos != RecyclerView.NO_POSITION && adapterPos < getItemCount()) {
                listener.onChannelClick(getItem(adapterPos), adapterPos);
            }
        });

        holder.itemView.setOnLongClickListener(v -> {
            int adapterPos = holder.getAdapterPosition();
            if (listener != null && adapterPos != RecyclerView.NO_POSITION && adapterPos < getItemCount()) {
                listener.onChannelLongClick(getItem(adapterPos), adapterPos);
                return true;
            }
            return false;
        });
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        super.onViewRecycled(holder);
        try {
            Glide.with(holder.ivLogo.getContext()).clear(holder.ivLogo);
        } catch (Throwable ignored) {
        }
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvNumber;
        final ImageView ivLogo;
        final TextView tvName;
        final TextView tvCategory;
        final TextView tvFavoriteStar;
        final TextView tvLiveTag;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvNumber = itemView.findViewById(R.id.tv_channel_number);
            ivLogo = itemView.findViewById(R.id.iv_channel_logo);
            tvName = itemView.findViewById(R.id.tv_channel_name);
            tvCategory = itemView.findViewById(R.id.tv_channel_category);
            tvFavoriteStar = itemView.findViewById(R.id.tv_favorite_star);
            tvLiveTag = itemView.findViewById(R.id.tv_live_tag);
        }
    }
}
