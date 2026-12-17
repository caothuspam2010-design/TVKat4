package com.tvkat4.tv.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.tvkat4.tv.R;

import java.util.Objects;

/**
 * Category sidebar adapter for the 2-column TV channel drawer.
 */
public class CategoryAdapter extends ListAdapter<CategoryAdapter.CategoryItem, CategoryAdapter.ViewHolder> {

    public static final class CategoryItem {
        public final String key;
        public final String label;
        public final int count;

        public CategoryItem(String key, String label, int count) {
            this.key = key;
            this.label = label;
            this.count = count;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CategoryItem)) return false;
            CategoryItem that = (CategoryItem) o;
            return count == that.count && Objects.equals(key, that.key) && Objects.equals(label, that.label);
        }

        @Override
        public int hashCode() {
            return Objects.hash(key, label, count);
        }
    }

    public interface OnCategoryListener {
        void onCategorySelected(CategoryItem item, int position);
    }

    private static final DiffUtil.ItemCallback<CategoryItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<CategoryItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull CategoryItem oldItem, @NonNull CategoryItem newItem) {
                    return Objects.equals(oldItem.key, newItem.key);
                }

                @Override
                public boolean areContentsTheSame(@NonNull CategoryItem oldItem, @NonNull CategoryItem newItem) {
                    return oldItem.equals(newItem);
                }
            };

    private final OnCategoryListener listener;
    private String selectedKey;

    public CategoryAdapter(OnCategoryListener listener) {
        super(DIFF_CALLBACK);
        this.listener = listener;
    }

    public void setSelectedKey(String key) {
        this.selectedKey = key;
        notifyDataSetChanged();
    }

    public String getSelectedKey() {
        return selectedKey;
    }

    public int getPositionForKey(String key) {
        if (key == null) return 0;
        for (int i = 0; i < getItemCount(); i++) {
            if (key.equals(getItem(i).key)) {
                return i;
            }
        }
        return 0;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_category, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        CategoryItem item = getItem(position);
        holder.tvName.setText(item.label);
        holder.tvCount.setText(String.valueOf(item.count));
        boolean selected = Objects.equals(item.key, selectedKey);
        holder.itemView.setSelected(selected);
        holder.tvName.setTextColor(selected ? 0xFF00E5FF : 0xFFFFFFFF);

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (listener != null && pos != RecyclerView.NO_POSITION) {
                listener.onCategorySelected(getItem(pos), pos);
            }
        });
    }

    public static final class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvCount;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_category_name);
            tvCount = itemView.findViewById(R.id.tv_category_count);
        }
    }
}
