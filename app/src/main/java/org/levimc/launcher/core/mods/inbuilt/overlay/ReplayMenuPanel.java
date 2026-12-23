package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.levimc.launcher.R;
import org.levimc.launcher.core.replay.ReplayAddonInstaller;
import org.levimc.launcher.core.replay.ReplayPackSharing;
import org.levimc.launcher.core.replay.ReplayCompatibility;
import org.levimc.launcher.core.replay.ReplayCompatibilityResult;
import org.levimc.launcher.core.replay.ReplayRecorderStatus;
import org.levimc.launcher.core.replay.ReplayRecorderStatusStore;
import org.levimc.launcher.core.versions.GameVersion;
import org.levimc.launcher.core.versions.VersionManager;
import org.levimc.launcher.ui.activities.ReplayStudioActivity;
import org.levimc.launcher.ui.widget.ReplayTimelineView;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Flarial-style Replay section inside the Rabbit Client Mod Menu. It shows only real state,
 * version compatibility and the last exported packs. Recording and playback run in the Bedrock
 * Script API behavior pack; the launcher has no live link to the script runtime. Every button
 * calls real code.
 */
final class ReplayMenuPanel {
    private static final AtomicBoolean EXPORT_IN_FLIGHT = new AtomicBoolean(false);

    private ReplayMenuPanel() {
    }

    static void render(Activity activity, Context context, ModMenuTheme theme, LinearLayout container, Runnable onChanged) {
        if (container == null || theme == null) return;
        container.removeAllViews();
        ReplayRecorderStatus status = ReplayRecorderStatusStore.read(activity);
        ReplayCompatibilityResult compat = ReplayCompatibility.check(installedVersion());

        LinearLayout statusCard = card(context, theme);
        addTitle(context, theme, statusCard, activity.getString(R.string.replay_recorder_title));
        addSubtitle(context, theme, statusCard, activity.getString(R.string.replay_status_live_unavailable));

        if (compat.getSupported() == null) {
            addRow(context, theme, statusCard, activity.getString(R.string.replay_compat_label),
                    activity.getString(R.string.replay_compat_unknown, compat.getMinimumVersion()), theme.secondary);
        } else if (compat.getSupported()) {
            addRow(context, theme, statusCard, activity.getString(R.string.replay_compat_label),
                    activity.getString(R.string.replay_compat_supported, compat.getInstalledVersion(),
                            compat.getRequiredScriptModule()), theme.accent);
        } else {
            addRow(context, theme, statusCard, activity.getString(R.string.replay_compat_label),
                    activity.getString(R.string.replay_compat_unsupported, compat.getInstalledVersion(),
                            compat.getMinimumVersion()), theme.accent);
        }

        String recorder = status.getScriptApiRecorder();
        if (!TextUtils.isEmpty(status.getPackExportedPath())) {
            recorder += "\n" + activity.getString(R.string.replay_status_pack_exported,
                    new File(status.getPackExportedPath()).getName());
        }
        if (!TextUtils.isEmpty(status.getPlaybackPackPath())) {
            recorder += "\n" + activity.getString(R.string.replay_status_playback_pack,
                    new File(status.getPlaybackPackPath()).getName());
        }
        addRow(context, theme, statusCard, activity.getString(R.string.replay_status_recorder_label),
                recorder, theme.text);

        StringBuilder active = new StringBuilder(activity.getString(R.string.replay_status_active_unknown));
        if (status.getLastTraceActive() != null) {
            active.append("\n").append(status.getLastTraceActive()
                    ? activity.getString(R.string.replay_status_last_active_yes)
                    : activity.getString(R.string.replay_status_last_active_no));
        } else if (!TextUtils.isEmpty(status.getTraceName())) {
            active.append("\n").append(activity.getString(R.string.replay_status_last_active_unknown));
        }
        addRow(context, theme, statusCard, activity.getString(R.string.replay_status_active_label),
                active.toString(), theme.text);

        String events = status.getRecordedEvents() == null
                ? activity.getString(R.string.replay_status_events_none)
                : activity.getString(R.string.replay_status_events_value, status.getRecordedEvents());
        if (!TextUtils.isEmpty(status.getTraceName())) {
            events += "\n" + activity.getString(R.string.replay_status_last_trace, status.getTraceName());
        }
        addRow(context, theme, statusCard, activity.getString(R.string.replay_status_events_label),
                events, theme.text);

        String duration = status.getDurationMs() == null
                ? activity.getString(R.string.replay_status_duration_none)
                : activity.getString(R.string.replay_status_duration_value,
                ReplayTimelineView.formatTime(status.getDurationMs()));
        addRow(context, theme, statusCard, activity.getString(R.string.replay_status_duration_label),
                duration, theme.text);

        TextView warningTitle = theme.label(activity.getString(R.string.replay_status_partial_title), 9, true);
        warningTitle.setAllCaps(true);
        warningTitle.setLetterSpacing(0.06f);
        warningTitle.setTextColor(theme.accent);
        warningTitle.setPadding(0, theme.dp(10), 0, 0);
        statusCard.addView(warningTitle);
        TextView warning = theme.label(ReplayRecorderStatus.PARTIAL_DATA_WARNING, 10, false);
        warning.setTextColor(theme.text);
        warning.setLineSpacing(theme.dp(2), 1f);
        warning.setBackground(theme.shape(ModMenuTheme.mix(theme.raised, theme.accent, 0.12f), 10, true));
        warning.setPadding(theme.dp(9), theme.dp(8), theme.dp(9), theme.dp(8));
        LinearLayout.LayoutParams warningParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        warningParams.topMargin = theme.dp(6);
        statusCard.addView(warning, warningParams);
        container.addView(statusCard);

        LinearLayout actions = card(context, theme);
        TextView open = action(context, theme, activity.getString(R.string.replay_open_studio), true);
        open.setOnClickListener(v -> activity.startActivity(new Intent(activity, ReplayStudioActivity.class)));
        actions.addView(open);
        TextView pack = action(context, theme, activity.getString(R.string.replay_pack_button), false);
        LinearLayout.LayoutParams packParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        packParams.topMargin = theme.dp(8);
        pack.setOnClickListener(v -> exportPack(activity, pack, onChanged));
        actions.addView(pack, packParams);
        TextView play = action(context, theme, activity.getString(R.string.replay_copy_command), false);
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        playParams.topMargin = theme.dp(8);
        play.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Rabbit Replay playback", "/scriptevent rbr:play"));
                Toast.makeText(activity, activity.getString(R.string.replay_copied, "/scriptevent rbr:play"), Toast.LENGTH_SHORT).show();
            }
        });
        actions.addView(play, playParams);
        container.addView(actions);
    }

    private static String installedVersion() {
        try {
            VersionManager manager = VersionManager.getIfInitialized();
            if (manager == null) return null;
            GameVersion current = manager.getSelectedVersion();
            if (current == null) return null;
            if (!TextUtils.isEmpty(current.versionCode)) return current.versionCode;
            return current.displayName;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void exportPack(Activity activity, TextView button, Runnable onChanged) {
        if (!EXPORT_IN_FLIGHT.compareAndSet(false, true)) return;
        button.setEnabled(false);
        button.setAlpha(0.55f);
        final Context appContext = activity.getApplicationContext();
        final Activity host = activity;
        new Thread(() -> {
            String message;
            boolean share = false;
            File mcpack = null;
            try {
                ReplayAddonInstaller.InstallResult result = ReplayAddonInstaller.installOrExport(appContext);
                message = result.getMessage();
                share = !result.getInstalled();
                mcpack = result.getMcpack();
            } catch (Exception error) {
                message = appContext.getString(R.string.replay_pack_failed,
                        error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            }
            final String text = message;
            final boolean openShare = share;
            final File file = mcpack;
            new Handler(Looper.getMainLooper()).post(() -> {
                EXPORT_IN_FLIGHT.set(false);
                if (host.isFinishing() || host.isDestroyed()) return;
                Toast.makeText(host, text, Toast.LENGTH_LONG).show();
                if (onChanged != null) onChanged.run();
                if (openShare && file != null) {
                    ReplayPackSharing.share(host, file);
                }
            });
        }, "rabbit-replay-addon-export").start();
    }

    private static LinearLayout card(Context context, ModMenuTheme theme) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(theme.dp(12), theme.dp(11), theme.dp(12), theme.dp(11));
        card.setBackground(theme.cardTouch(false, 14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = theme.dp(10);
        card.setLayoutParams(params);
        return card;
    }

    private static void addTitle(Context context, ModMenuTheme theme, LinearLayout parent, String text) {
        TextView title = theme.label(text, 12, true);
        parent.addView(title);
    }

    private static void addSubtitle(Context context, ModMenuTheme theme, LinearLayout parent, String text) {
        TextView subtitle = theme.label(text, 10, false);
        subtitle.setLineSpacing(theme.dp(2), 1f);
        subtitle.setPadding(0, theme.dp(4), 0, 0);
        parent.addView(subtitle);
    }

    private static void addRow(Context context, ModMenuTheme theme, LinearLayout parent,
                               String label, String value, int valueColor) {
        TextView title = theme.label(label, 9, true);
        title.setAllCaps(true);
        title.setLetterSpacing(0.06f);
        title.setPadding(0, theme.dp(9), 0, 0);
        parent.addView(title);
        TextView text = theme.label(value, 11, false);
        text.setTextColor(valueColor);
        text.setLineSpacing(theme.dp(2), 1f);
        text.setPadding(0, theme.dp(2), 0, 0);
        parent.addView(text);
    }

    private static TextView action(Context context, ModMenuTheme theme, String label, boolean filled) {
        TextView view = theme.label(label, 11, true);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
        theme.button(view, filled);
        view.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }
}
