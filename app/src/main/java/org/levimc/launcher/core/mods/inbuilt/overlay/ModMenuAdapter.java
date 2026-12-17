package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.UnifiedMod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class ModMenuAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_GROUP = 0;
    private static final int VIEW_TYPE_MOD = 1;
    private static final int VIEW_TYPE_MOD_COMPACT = 2;

    private final List<MenuItem> items = new ArrayList<>();
    private final Map<String, Boolean> toggleStates = new HashMap<>();
    private final Map<String, Boolean> favoriteStates = new HashMap<>();
    private OnModActionListener listener;
    private ModMenuTheme palette;
    private boolean compactMode;
    private int version;

    public ModMenuAdapter() {
        setHasStableIds(true);
    }

    public interface OnModActionListener {
        void onToggle(UnifiedMod mod, boolean enabled);
        void onConfig(UnifiedMod mod);
        void onFavoriteChanged(UnifiedMod mod, boolean favorite);
    }

    public void refreshTheme() {
        palette = null;
        version++;
        notifyDataSetChanged();
    }

    int version() {
        return version;
    }

    private ModMenuTheme theme(android.content.Context context) {
        if (palette == null) palette = new ModMenuTheme(context);
        return palette;
    }

    public void setOnModActionListener(OnModActionListener listener) {
        this.listener = listener;
    }

    public void setCompactMode(boolean compactMode) {
        if (this.compactMode == compactMode) return;
        this.compactMode = compactMode;
        version++;
        items.clear();
        toggleStates.clear();
        favoriteStates.clear();
        notifyDataSetChanged();
    }

    public void updateMods(List<UnifiedMod> mods, Set<String> favoriteKeys) {
        Map<String, Integer> groupCounts = new HashMap<>();
        for (UnifiedMod mod : mods) {
            groupCounts.put(mod.getGroupId(), groupCounts.getOrDefault(mod.getGroupId(), 0) + 1);
        }
        List<MenuItem> nextItems = new ArrayList<>();
        Map<String, Boolean> nextToggleStates = new HashMap<>();
        Map<String, Boolean> nextFavoriteStates = new HashMap<>();
        String lastGroupId = null;
        for (UnifiedMod mod : mods) {
            boolean firstInGroup = !Objects.equals(mod.getGroupId(), lastGroupId);
            if (firstInGroup) {
                nextItems.add(MenuItem.group(mod.getGroupId(), mod.getGroupName(),
                    groupCounts.getOrDefault(mod.getGroupId(), 0)));
            }
            nextItems.add(MenuItem.mod(mod));
            lastGroupId = mod.getGroupId();
            nextToggleStates.put(mod.getStableKey(), mod.isEnabled());
            nextFavoriteStates.put(mod.getStableKey(),
                favoriteKeys != null && favoriteKeys.contains(mod.getStableKey()));
        }

        List<MenuItem> oldItems = new ArrayList<>(items);
        Map<String, Boolean> oldToggleStates = new HashMap<>(toggleStates);
        Map<String, Boolean> oldFavoriteStates = new HashMap<>(favoriteStates);
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldItems.size();
            }

            @Override
            public int getNewListSize() {
                return nextItems.size();
            }

            @Override
            public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
                return oldItems.get(oldItemPosition).stableKey()
                    .equals(nextItems.get(newItemPosition).stableKey());
            }

            @Override
            public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
                MenuItem oldItem = oldItems.get(oldItemPosition);
                MenuItem newItem = nextItems.get(newItemPosition);
                if (oldItem.isGroup() || newItem.isGroup()) {
                    return oldItem.isGroup() == newItem.isGroup()
                        && Objects.equals(oldItem.groupName, newItem.groupName)
                        && oldItem.groupCount == newItem.groupCount;
                }
                String oldKey = oldItem.mod.getStableKey();
                String newKey = newItem.mod.getStableKey();
                return Objects.equals(oldItem.mod.getName(), newItem.mod.getName())
                    && Objects.equals(oldItem.mod.getDescription(), newItem.mod.getDescription())
                    && oldItem.mod.hasConfig() == newItem.mod.hasConfig()
                    && oldToggleStates.getOrDefault(oldKey, false)
                        .equals(nextToggleStates.getOrDefault(newKey, false))
                    && oldFavoriteStates.getOrDefault(oldKey, false)
                        .equals(nextFavoriteStates.getOrDefault(newKey, false));
            }
        }, false);

        items.clear();
        items.addAll(nextItems);
        toggleStates.clear();
        toggleStates.putAll(nextToggleStates);
        favoriteStates.clear();
        favoriteStates.putAll(nextFavoriteStates);
        version++;
        diff.dispatchUpdatesTo(this);
    }

    public boolean isGroupHeader(int position) {
        return position >= 0 && position < items.size() && items.get(position).isGroup();
    }

    public int groupPositionFor(int position) {
        if (position < 0 || position >= items.size()) return RecyclerView.NO_POSITION;
        for (int i = position; i >= 0; i--) {
            if (items.get(i).isGroup()) return i;
        }
        return RecyclerView.NO_POSITION;
    }

    public int nextGroupPosition(int position) {
        for (int i = position + 1; i < items.size(); i++) {
            if (items.get(i).isGroup()) return i;
        }
        return RecyclerView.NO_POSITION;
    }

    public GroupViewHolder createStickyGroupViewHolder(ViewGroup parent) {
        return (GroupViewHolder) onCreateViewHolder(parent, VIEW_TYPE_GROUP);
    }

    public void bindStickyGroupHeader(GroupViewHolder holder, int position) {
        if (position < 0 || position >= items.size()) return;
        MenuItem item = items.get(position);
        if (item.isGroup()) bindGroup(holder, item);
    }

    public int stickyHeaderBackground(android.content.Context context) {
        ModMenuTheme t = theme(context);
        return ModMenuTheme.mix(t.surface, t.accent, 0.09f);
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == VIEW_TYPE_GROUP) {
            Context context = ModMenuTheme.wrap(parent.getContext());
            ModMenuTheme theme = theme(context);
            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(theme.dp(4), theme.dp(6), theme.dp(4), theme.dp(2));
            root.setLayoutParams(params);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(theme.dp(8), theme.dp(5), theme.dp(8), theme.dp(4));
            root.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View bar = new View(context);
            row.addView(bar, new LinearLayout.LayoutParams(theme.dp(4), theme.dp(14)));
            TextView title = theme.label("", 11, true);
            title.setAllCaps(true);
            title.setLetterSpacing(0.06f);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            titleParams.setMarginStart(theme.dp(8));
            row.addView(title, titleParams);
            TextView count = theme.label("", 10, false);
            count.setGravity(Gravity.CENTER);
            count.setPadding(theme.dp(7), theme.dp(2), theme.dp(7), theme.dp(2));
            LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            countParams.setMarginStart(theme.dp(8));
            row.addView(count, countParams);
            View divider = new View(context);
            root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, theme.dp(1))));
            return new GroupViewHolder(root, bar, title, count, divider);
        }

        int layout = viewType == VIEW_TYPE_MOD_COMPACT
            ? R.layout.item_mod_menu_compact
            : R.layout.item_mod_menu_card;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new ModViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        MenuItem item = items.get(position);
        ModMenuTheme theme = theme(holder.itemView.getContext());
        if (item.isGroup()) {
            bindGroup((GroupViewHolder) holder, item);
            return;
        }
        ModViewHolder row = (ModViewHolder) holder;
        UnifiedMod mod = item.mod;
        row.name.setTextSize(12 * ModMenuTheme.textRatio(row.name.getContext()));
        row.name.setText(mod.getName());
        row.name.setTextColor(theme.text);
        String modDescription = mod.getDescription();
        boolean hasDescription = modDescription != null && !modDescription.trim().isEmpty();
        row.description.setText(hasDescription ? modDescription : "");
        row.description.setVisibility(hasDescription ? View.VISIBLE : View.GONE);
        row.description.setTextColor(theme.secondary);
        row.description.setTextSize(10 * ModMenuTheme.textRatio(row.description.getContext()));
        row.icon.setImageResource(mod.getSource() == UnifiedMod.Source.INBUILT ? ModIconHelper.getModIcon(mod.getId()) : R.drawable.ic_modmenu_layers);
        row.icon.setImageTintList(mod.getSource() == UnifiedMod.Source.EXTERNAL ? ColorStateList.valueOf(theme.secondary) : null);
        row.icon.setColorFilter(null);
        row.configBtn.setImageTintList(ColorStateList.valueOf(theme.secondary));
        row.configBtn.setBackground(theme.touch(android.graphics.Color.TRANSPARENT, 5, false));
        row.favoriteBtn.setBackground(theme.touch(android.graphics.Color.TRANSPARENT, 5, false));
        row.configBtn.setContentDescription(mod.getName() + ": " + row.itemView.getContext().getString(R.string.mm_edit_configuration));
        row.itemView.setContentDescription(mod.getName());
        row.toggle.setPalette(theme);
        row.toggle.setEnabled(mod.isToggleAvailable());
        row.toggle.setAlpha(mod.isToggleAvailable() ? 1f : 0.45f);
        row.toggle.setContentDescription(mod.getName());
        row.toggle.setOnCheckedChangeListener(null);
        row.toggle.setChecked(toggleStates.getOrDefault(mod.getStableKey(), false));
        row.toggle.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled == toggleStates.getOrDefault(mod.getStableKey(), false)) return;
            toggleStates.put(mod.getStableKey(), enabled);
            updateStatusView(row, enabled);
            if (listener != null) listener.onToggle(mod, enabled);
        });
        updateStatusView(row, row.toggle.isChecked());
        if (mod.getStatusLabel() != null && !mod.getStatusLabel().isEmpty()) {
            row.statusText.setText(mod.getStatusLabel());
            if (android.os.Build.VERSION.SDK_INT >= 30) row.toggle.setStateDescription(mod.getStatusLabel());
        }
        updateFavoriteView(row, favoriteStates.getOrDefault(mod.getStableKey(), false));
        row.itemView.setOnClickListener(v -> {
            if (mod.isToggleAvailable()) {
                row.toggle.setChecked(!row.toggle.isChecked());
            } else if (listener != null && mod.hasConfig()) {
                listener.onConfig(mod);
            }
        });
        row.itemView.setOnLongClickListener(v -> {
            String description = mod.getDescription();
            ModMenuDialogs.info(v, mod.getName(), description == null || description.isEmpty() ? mod.getGroupName() : description,
                    mod.hasConfig() ? () -> { if (listener != null) listener.onConfig(mod); } : null);
            return true;
        });
        row.statusText.setOnClickListener(v -> {
            if (mod.isToggleAvailable()) row.toggle.setChecked(!row.toggle.isChecked());
            else if (listener != null && mod.hasConfig()) listener.onConfig(mod);
        });
        row.icon.setOnClickListener(v -> {
            if (mod.isToggleAvailable()) row.toggle.setChecked(!row.toggle.isChecked());
            else if (listener != null && mod.hasConfig()) listener.onConfig(mod);
        });
        row.favoriteBtn.setOnClickListener(v -> {
            boolean favorite = !favoriteStates.getOrDefault(mod.getStableKey(), false);
            favoriteStates.put(mod.getStableKey(), favorite);
            updateFavoriteView(row, favorite);
            if (listener != null) listener.onFavoriteChanged(mod, favorite);
        });
        row.configBtn.setVisibility(mod.hasConfig() ? View.VISIBLE : View.GONE);
        row.configBtn.setOnClickListener(v -> { if (listener != null) listener.onConfig(mod); });
    }

    @Override
    public int getItemViewType(int position) {
        if (items.get(position).isGroup()) return VIEW_TYPE_GROUP;
        return compactMode ? VIEW_TYPE_MOD_COMPACT : VIEW_TYPE_MOD;
    }

    private void bindGroup(GroupViewHolder group, MenuItem item) {
        ModMenuTheme groupTheme = theme(group.itemView.getContext());
        group.title.setText(item.groupName);
        group.title.setTextColor(groupTheme.text);
        group.title.setTextSize(11 * ModMenuTheme.textRatio(group.title.getContext()));
        group.bar.setBackground(groupTheme.shape(groupTheme.accent, 999, false));
        group.count.setText(String.valueOf(item.groupCount));
        group.count.setTextColor(groupTheme.secondary);
        group.count.setTextSize(10 * ModMenuTheme.textRatio(group.count.getContext()));
        group.count.setBackground(groupTheme.shape(ModMenuTheme.mix(groupTheme.raised, groupTheme.accent, 0.16f), 999, true));
        group.divider.setBackgroundColor(ModMenuTheme.mix(groupTheme.outline, groupTheme.accent, 0.40f));
    }

    private void updateFavoriteView(ModViewHolder holder, boolean favorite) {
        ModMenuTheme theme = theme(holder.itemView.getContext());
        holder.favoriteBtn.setImageResource(favorite ? R.drawable.ic_star : R.drawable.ic_modmenu_star);
        holder.favoriteBtn.setImageTintList(ColorStateList.valueOf(favorite ? theme.text : theme.secondary));
        holder.favoriteBtn.setAlpha(1f);
        holder.favoriteBtn.setSelected(favorite);
        holder.favoriteBtn.setContentDescription(holder.favoriteBtn.getContext().getString(
                favorite ? R.string.mod_menu_unfavorite : R.string.mod_menu_favorite));
    }

    private void updateStatusView(ModViewHolder holder, boolean enabled) {
        holder.statusText.setText(enabled ? R.string.mod_status_enabled : R.string.mod_status_disabled);
        holder.toggle.setSelected(enabled);
        if (android.os.Build.VERSION.SDK_INT >= 30) holder.toggle.setStateDescription(holder.itemView.getContext().getString(enabled ? R.string.mod_status_enabled : R.string.mod_status_disabled));
        updateCardState(holder, enabled);
    }

    private void updateCardState(ModViewHolder holder, boolean enabled) {
        ModMenuTheme theme = theme(holder.itemView.getContext());
        holder.itemView.setAlpha(1f);
        holder.icon.setAlpha(1f);
        holder.name.setTextColor(theme.text);
        holder.itemView.setBackground(theme.cardTouch(enabled, new ModMenuPreferences(holder.itemView.getContext()).elementRadius()));
        holder.itemView.setStateListAnimator(null);
        holder.itemView.setSelected(enabled);
    }


    @Override
    public long getItemId(int position) {
        String key = items.get(position).stableKey();
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < key.length(); i++) {
            hash ^= key.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static class MenuItem {
        final String groupId;
        final String groupName;
        final int groupCount;
        final UnifiedMod mod;

        private MenuItem(String groupId, String groupName, int groupCount, UnifiedMod mod) {
            this.groupId = groupId;
            this.groupName = groupName;
            this.groupCount = groupCount;
            this.mod = mod;
        }

        static MenuItem group(String groupId, String groupName, int groupCount) {
            return new MenuItem(groupId, groupName, groupCount, null);
        }

        static MenuItem mod(UnifiedMod mod) {
            return new MenuItem(null, null, 0, mod);
        }

        boolean isGroup() {
            return mod == null;
        }

        String stableKey() {
            return isGroup() ? "group:" + groupId : "mod:" + mod.getStableKey();
        }
    }

    public static class GroupViewHolder extends RecyclerView.ViewHolder {
        TextView title;
        TextView count;
        View bar;
        View divider;

        public GroupViewHolder(View itemView, View bar, TextView title, TextView count, View divider) {
            super(itemView);
            this.bar = bar;
            this.title = title;
            this.count = count;
            this.divider = divider;
        }
    }

    static class ModViewHolder extends RecyclerView.ViewHolder {
        ImageView icon;
        TextView name;
        TextView description;
        ModMenuToggle toggle;
        TextView statusText;
        ImageButton favoriteBtn;
        ImageButton configBtn;

        ModViewHolder(View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.mod_card_icon);
            name = itemView.findViewById(R.id.mod_card_name);
            description = itemView.findViewById(R.id.mod_card_description);
            toggle = itemView.findViewById(R.id.mod_card_toggle);
            statusText = itemView.findViewById(R.id.mod_card_status);
            favoriteBtn = itemView.findViewById(R.id.mod_card_favorite);
            configBtn = itemView.findViewById(R.id.mod_card_config);
        }
    }
}
