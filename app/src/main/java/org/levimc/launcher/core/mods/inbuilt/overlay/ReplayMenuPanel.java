package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.levimc.launcher.R;
import org.levimc.launcher.core.replay.ReplayCapabilities;
import org.levimc.launcher.core.replay.ReplayPlaybackLauncher;
import org.levimc.launcher.core.replay.ReplayRuntime;
import org.levimc.launcher.core.replay.ReplayRuntimeProvider;
import org.levimc.launcher.core.replay.ReplayRuntimeStatus;
import org.levimc.launcher.core.replay.ReplayState;
import org.levimc.launcher.core.versions.GameVersion;
import org.levimc.launcher.core.versions.VersionManager;
import org.levimc.launcher.ui.activities.ReplayStudioActivity;

import java.util.Locale;

/**
 * Rabbit Replay panel inside the in-game Mod Menu. It talks to the native ReplayCore only:
 * every button calls the native runtime and the panel renders the state returned by it.
 * The behavior-pack Script API remains optional in Replay Studio and is not needed here.
 */
final class ReplayMenuPanel {
    private ReplayMenuPanel() {
    }

    static void render(Activity activity, Context context, ModMenuTheme theme, LinearLayout container, Runnable onChanged) {
        if (container == null || theme == null) return;
        container.removeAllViews();
        String version = installedVersion();
        ReplayRuntime runtime = ReplayRuntimeProvider.detect(activity.getApplicationContext(), version);
        ReplayCapabilities caps = runtime.capabilities();
        ReplayRuntimeStatus status = runtime.queryStatus();

        LinearLayout statusCard = card(context, theme);
        addTitle(context, theme, statusCard, activity.getString(R.string.replay_recorder_title));
        addSubtitle(context, theme, statusCard, activity.getString(R.string.replay_native_panel_subtitle));

        addRow(context, theme, statusCard, activity.getString(R.string.replay_native_state_label),
                status.getState().name(), status.getState() == ReplayState.UNAVAILABLE ? theme.secondary : theme.accent);
        addRow(context, theme, statusCard,
                activity.getString(R.string.replay_native_capabilities_label),
                activity.getString(R.string.replay_native_capabilities_value,
                        activity.getString(caps.getNativeRecording() ? R.string.replay_yes : R.string.replay_no),
                        activity.getString(caps.getNativePlayback() ? R.string.replay_yes : R.string.replay_no),
                        version == null ? "—" : version),
                theme.text);
        if (status.getMessage() != null && !status.getMessage().isEmpty()) {
            addRow(context, theme, statusCard, activity.getString(R.string.replay_native_status_label),
                    status.getMessage(), theme.text);
        }
        if (status.getDurationMs() > 0L || status.getState() == ReplayState.PLAYING
                || status.getState() == ReplayState.PAUSED || status.getState() == ReplayState.LOADING) {
            addRow(context, theme, statusCard, activity.getString(R.string.replay_native_playback_label),
                    activity.getString(R.string.replay_native_playback_value,
                            formatTime(status.getPositionMs()), formatTime(status.getDurationMs()),
                            formatSpeed(status.getSpeed())), theme.text);
        }
        container.addView(statusCard);

        LinearLayout recordCard = card(context, theme);
        if (caps.getNativeRecording()) {
            TextView start = action(context, theme, activity.getString(
                    status.getState() == ReplayState.ARMED || status.getState() == ReplayState.RECORDING
                            ? R.string.replay_native_restart_button : R.string.replay_record_button), true);
            start.setOnClickListener(v -> {
                boolean ok = runtime.armRecording("multiplayer");
                toast(activity, ok ? activity.getString(R.string.replay_native_arm_ok)
                        : messageOr(runtime, activity.getString(R.string.replay_record_unavailable)));
                if (onChanged != null) onChanged.run();
            });
            recordCard.addView(start);
            TextView stop = action(context, theme,
                    activity.getString(R.string.replay_native_stop_record_button), false);
            LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stopParams.topMargin = theme.dp(8);
            stop.setOnClickListener(v -> {
                boolean ok = status.getState() == ReplayState.ARMED
                        ? runtime.cancelArmedRecording() : runtime.stopAndFinalizeRecording();
                toast(activity, ok ? activity.getString(R.string.replay_native_finalize_requested)
                        : messageOr(runtime, activity.getString(R.string.replay_native_nothing_to_stop)));
                if (onChanged != null) onChanged.run();
            });
            recordCard.addView(stop, stopParams);
        } else {
            addSubtitle(context, theme, recordCard, messageOr(runtime,
                    activity.getString(R.string.replay_record_unavailable)));
        }
        container.addView(recordCard);

        if (caps.getNativePlayback()) {
            LinearLayout controls = card(context, theme);
            addTitle(context, theme, controls, activity.getString(R.string.replay_native_controls_title));
            addSubtitle(context, theme, controls, activity.getString(R.string.replay_native_controls_subtitle));

            boolean active = status.getState() == ReplayState.PLAYING || status.getState() == ReplayState.PAUSED;
            boolean playing = status.getState() == ReplayState.PLAYING;
            TextView toggle = action(context, theme,
                    activity.getString(playing ? R.string.replay_pause : R.string.replay_play), true);
            toggle.setEnabled(active);
            toggle.setAlpha(active ? 1f : 0.5f);
            toggle.setOnClickListener(v -> {
                boolean ok = runtime.setPaused(playing);
                if (!ok) toast(activity, messageOr(runtime, activity.getString(R.string.replay_native_not_playing)));
                if (onChanged != null) onChanged.run();
            });
            controls.addView(toggle);

            LinearLayout seekRow = new LinearLayout(context);
            seekRow.setOrientation(LinearLayout.HORIZONTAL);
            seekRow.setGravity(Gravity.CENTER_VERTICAL);
            long[] deltas = {-15000L, -5000L, 5000L, 15000L};
            String[] labels = {"-15s", "-5s", "+5s", "+15s"};
            for (int i = 0; i < deltas.length; i++) {
                final long delta = deltas[i];
                TextView button = action(context, theme, labels[i], false);
                button.setEnabled(active);
                button.setAlpha(active ? 1f : 0.5f);
                button.setOnClickListener(v -> {
                    long target = Math.max(0L, status.getPositionMs() + delta);
                    boolean ok = runtime.seekTo(target);
                    if (!ok) toast(activity, messageOr(runtime, activity.getString(R.string.replay_native_not_playing)));
                    if (onChanged != null) onChanged.run();
                });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                params.topMargin = theme.dp(8);
                if (i > 0) params.setMarginStart(theme.dp(6));
                seekRow.addView(button, params);
            }
            controls.addView(seekRow);

            LinearLayout speedRow = new LinearLayout(context);
            speedRow.setOrientation(LinearLayout.HORIZONTAL);
            float[] speeds = {0.25f, 0.5f, 1.0f, 2.0f, 4.0f};
            for (int i = 0; i < speeds.length; i++) {
                final float speed = speeds[i];
                TextView button = action(context, theme, formatSpeed(speed) + "x", false);
                button.setEnabled(active);
                button.setAlpha(active ? 1f : 0.5f);
                button.setOnClickListener(v -> {
                    boolean ok = runtime.setPlaybackSpeed(speed);
                    if (!ok) toast(activity, messageOr(runtime, activity.getString(R.string.replay_native_not_playing)));
                    if (onChanged != null) onChanged.run();
                });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                params.topMargin = theme.dp(6);
                if (i > 0) params.setMarginStart(theme.dp(6));
                speedRow.addView(button, params);
            }
            controls.addView(speedRow);

            TextView stop = action(context, theme, activity.getString(R.string.replay_native_stop_playback), false);
            LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stopParams.topMargin = theme.dp(8);
            stop.setEnabled(active || status.getState() == ReplayState.LOADING);
            stop.setAlpha(stop.isEnabled() ? 1f : 0.5f);
            stop.setOnClickListener(v -> {
                boolean ok = runtime.stopPlayback();
                toast(activity, ok ? activity.getString(R.string.replay_native_stopped)
                        : messageOr(runtime, activity.getString(R.string.replay_native_not_playing)));
                if (onChanged != null) onChanged.run();
            });
            controls.addView(stop, stopParams);
            container.addView(controls);
        }

        LinearLayout actions = card(context, theme);
        TextView open = action(context, theme, activity.getString(R.string.replay_open_studio), false);
        open.setOnClickListener(v -> activity.startActivity(new Intent(activity, ReplayStudioActivity.class)));
        actions.addView(open);
        container.addView(actions);
    }

    private static String installedVersion() {
        try {
            VersionManager manager = VersionManager.getIfInitialized();
            if (manager == null) return null;
            GameVersion current = manager.getSelectedVersion();
            if (current == null) return null;
            if (!android.text.TextUtils.isEmpty(current.versionCode)) return current.versionCode;
            return current.displayName;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String messageOr(ReplayRuntime runtime, String fallback) {
        ReplayRuntimeStatus status = runtime.queryStatus();
        return status.getMessage() == null || status.getMessage().isEmpty() ? fallback : status.getMessage();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private static String formatTime(long ms) {
        long seconds = Math.max(0L, ms / 1000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private static String formatSpeed(float speed) {
        if (speed == (long) speed) return String.format(Locale.US, "%d", (long) speed);
        return String.format(Locale.US, "%.2f", speed).replaceAll("0+$", "").replaceAll("\\.$", "");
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
