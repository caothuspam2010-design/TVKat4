package com.tvkat4.tv.adapter;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.tvkat4.tv.R;
import com.tvkat4.tv.util.AppErrorLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * RecyclerView adapter displaying recorded crash, playback, and network error entries
 * with D-pad focus and touchscreen support.
 */
public class ErrorLogAdapter extends ListAdapter<AppErrorLogger.ErrorEntry, ErrorLogAdapter.ErrorViewHolder> {

    public interface OnErrorClickListener {
        void onErrorClick(AppErrorLogger.ErrorEntry entry);
    }

    private static final DiffUtil.ItemCallback<AppErrorLogger.ErrorEntry> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<AppErrorLogger.ErrorEntry>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull AppErrorLogger.ErrorEntry oldItem,
                        @NonNull AppErrorLogger.ErrorEntry newItem) {
                    return oldItem.timestampMs == newItem.timestampMs
                            && Objects.equals(oldItem.category, newItem.category)
                            && Objects.equals(oldItem.title, newItem.title);
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull AppErrorLogger.ErrorEntry oldItem,
                        @NonNull AppErrorLogger.ErrorEntry newItem) {
                    return oldItem.timestampMs == newItem.timestampMs
                            && Objects.equals(oldItem.category, newItem.category)
                            && Objects.equals(oldItem.title, newItem.title)
                            && Objects.equals(oldItem.summary, newItem.summary);
                }
            };

    private final OnErrorClickListener listener;

    public ErrorLogAdapter(OnErrorClickListener listener) {
        super(DIFF_CALLBACK);
        this.listener = listener;
    }

    public void setEntries(List<AppErrorLogger.ErrorEntry> newItems) {
        submitList(newItems != null ? new ArrayList<>(newItems) : new ArrayList<>());
    }

    @NonNull
    @Override
    public ErrorViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_error_log, parent, false);
        return new ErrorViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ErrorViewHolder holder, int position) {
        AppErrorLogger.ErrorEntry entry = getItem(position);
        holder.tvCategory.setText(entry.getCategoryDisplayName());
        holder.tvTime.setText(entry.getFormattedTime());
        holder.tvTitle.setText(entry.title);

        if (entry.summary != null && !entry.summary.isEmpty()) {
            holder.tvSummary.setVisibility(View.VISIBLE);
            holder.tvSummary.setText(entry.summary);
        } else {
            holder.tvSummary.setVisibility(View.GONE);
        }

        if (AppErrorLogger.CATEGORY_CRASH.equals(entry.category)) {
            holder.tvCategory.setTextColor(Color.parseColor("#FF6B6B"));
        } else if (AppErrorLogger.CATEGORY_NETWORK.equals(entry.category)) {
            holder.tvCategory.setTextColor(Color.parseColor("#FFB300"));
        } else {
            holder.tvCategory.setTextColor(Color.parseColor("#00E5FF"));
        }

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (listener != null && pos != RecyclerView.NO_POSITION && pos < getItemCount()) {
                listener.onErrorClick(getItem(pos));
            }
        });
    }

    static final class ErrorViewHolder extends RecyclerView.ViewHolder {
        final TextView tvCategory;
        final TextView tvTime;
        final TextView tvTitle;
        final TextView tvSummary;

        ErrorViewHolder(@NonNull View itemView) {
            super(itemView);
            tvCategory = itemView.findViewById(R.id.tv_error_category);
            tvTime = itemView.findViewById(R.id.tv_error_time);
            tvTitle = itemView.findViewById(R.id.tv_error_title);
            tvSummary = itemView.findViewById(R.id.tv_error_summary);
        }
    }
}
