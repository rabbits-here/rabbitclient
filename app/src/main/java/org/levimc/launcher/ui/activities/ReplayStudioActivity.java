package org.levimc.launcher.ui.activities;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;

import org.levimc.launcher.R;
import org.levimc.launcher.core.replay.AddonTraceImporter;
import org.levimc.launcher.core.replay.CameraInterpolation;
import org.levimc.launcher.core.replay.CameraKeyframe;
import org.levimc.launcher.core.replay.CameraPose;
import org.levimc.launcher.core.replay.ReplayCameraPath;
import org.levimc.launcher.core.replay.ReplayActionGate;
import org.levimc.launcher.core.replay.ReplayAddonInstaller;
import org.levimc.launcher.core.replay.ReplayCapabilities;
import org.levimc.launcher.core.replay.ReplayCatalog;
import org.levimc.launcher.core.replay.ReplayClip;
import org.levimc.launcher.core.replay.ReplayCompatibility;
import org.levimc.launcher.core.replay.ReplayCompatibilityResult;
import org.levimc.launcher.core.replay.ReplayConstants;
import org.levimc.launcher.core.replay.ReplayFormat;
import org.levimc.launcher.core.replay.ReplayFormatException;
import org.levimc.launcher.core.replay.ReplayImportOutcome;
import org.levimc.launcher.core.replay.ReplayPackSharing;
import org.levimc.launcher.core.replay.ReplayPlaybackPack;
import org.levimc.launcher.core.replay.ReplayProject;
import org.levimc.launcher.core.replay.ReplayProjectEditor;
import org.levimc.launcher.core.replay.ReplayProjectStore;
import org.levimc.launcher.core.replay.ReplayPlaybackLauncher;
import org.levimc.launcher.core.replay.ReplayRecorderStatus;
import org.levimc.launcher.core.replay.ReplayRecorderStatusStore;
import org.levimc.launcher.core.replay.ReplayRecoveryResult;
import org.levimc.launcher.core.replay.ReplayRecording;
import org.levimc.launcher.core.replay.ReplayRuntime;
import org.levimc.launcher.core.replay.ReplayRuntimeProvider;
import org.levimc.launcher.core.replay.ReplayRuntimeStatus;
import org.levimc.launcher.core.replay.ReplayState;
import org.levimc.launcher.core.replay.ReplaySummary;
import org.levimc.launcher.core.versions.GameVersion;
import org.levimc.launcher.core.versions.VersionManager;
import org.levimc.launcher.ui.widget.ReplayCameraPathView;
import org.levimc.launcher.ui.widget.ReplayTimelineView;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Rabbit Replay Studio: local replay library, honest engine status, and a real camera path
 * editor. Every action calls real code in org.levimc.launcher.core.replay.
 *
 * The screen never sets a recording or playing state on its own. Those states come only from
 * the ReplayRuntime, which is unavailable until a verified native ReplayCore hook exists.
 */
public final class ReplayStudioActivity extends BaseActivity {
    private static final float DEFAULT_FOV = 70.0f;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicBoolean packExportInFlight = new AtomicBoolean(false);
    private final AtomicBoolean playbackPackInFlight = new AtomicBoolean(false);
    private final Handler previewHandler = new Handler(Looper.getMainLooper());
    private boolean previewPlaying;
    private float previewSpeed = 1.0f;
    private String playbackCameraMode = "first_person";
    private long previewLastTickMs;
    private MaterialButton previewPlayButton;
    private MaterialButton cameraModeButton;
    private TextView playbackInfoText;
    private final ReplayActionGate importGate = new ReplayActionGate();
    private volatile boolean destroyed;
    private ReplayCatalog catalog;
    private ReplayProjectStore projectStore;
    private ReplayRuntime runtime;
    private Typeface font;
    private ActivityResultLauncher<Intent> importLauncher;

    private int colorBackground;
    private int colorSurface;
    private int colorStroke;
    private int colorInner;
    private int colorDefault;
    private int colorTextPrimary;
    private int colorTextSecondary;
    private int colorAccent;
    private int colorAccentText;
    private int colorAccentSoft;
    private int colorDanger;
    private int colorDangerSoft;
    private int colorCyan;

    private LinearLayout libraryContainer;
    private TextView libraryCount;
    private LinearLayout libraryEmpty;
    private TextView capabilityText;
    private MaterialButton recordButton;
    private TextView recordNote;
    private TextView statusCompatibilityValue;
    private TextView statusRecorderValue;
    private TextView statusActiveValue;
    private TextView statusEventsValue;
    private TextView statusDurationValue;
    private MaterialButton packButton;

    private LinearLayout editorSection;
    private TextView editorTitle;
    private TextView editorNote;
    private TextView editorMeta;
    private View playbackGroup;
    private ReplayTimelineView timeline;
    private SeekBar scrubBar;
    private TextView poseText;
    private ReplayCameraPathView pathView;
    private LinearLayout keyframeContainer;
    private TextView keyframeEmpty;
    private MaterialButton addKeyframeButton;
    private MaterialButton undoButton;
    private MaterialButton redoButton;
    private MaterialButton saveProjectButton;

    private final Runnable previewTick = new Runnable() {
        @Override
        public void run() {
            if (!previewPlaying || editor == null) return;
            long now = SystemClock.uptimeMillis();
            long elapsed = Math.max(0L, now - previewLastTickMs);
            previewLastTickMs = now;
            long next = playheadMs + (long) (elapsed * previewSpeed);
            if (next >= durationMs) {
                next = durationMs;
                previewPlaying = false;
            }
            setPlayhead(next);
            updatePreviewPlayButton();
            if (previewPlaying) previewHandler.postDelayed(this, 50L);
        }
    };

    private ReplayClip selectedClip;
    private ReplaySummary selectedSummary;
    private ReplayProjectEditor editor;
    private long durationMs;
    private long playheadMs;
    private boolean refreshing;
    private int refreshGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        catalog = new ReplayCatalog(this);
        projectStore = new ReplayProjectStore(this);
        runtime = ReplayRuntimeProvider.detect(getApplicationContext(), installedMinecraftVersion());
        font = ResourcesCompat.getFont(this, R.font.misans);
        resolveColors();
        importLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            // Reset on every result, including a canceled picker, so the button never stays locked.
            importGate.finish();
            if (result.getResultCode() != RESULT_OK || result.getData() == null
                    || result.getData().getData() == null) {
                return;
            }
            importReplay(result.getData().getData());
        });
        setContentView(buildUi());
        refreshLibrary(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshRecorderPanel();
    }

    @Override
    protected void onPause() {
        stopPreview();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        previewHandler.removeCallbacks(previewTick);
        io.shutdownNow();
        super.onDestroy();
    }

    private void runIo(Runnable task) {
        if (destroyed || io.isShutdown()) return;
        try {
            io.execute(task);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void postUi(Runnable action) {
        if (destroyed || isFinishing() || isDestroyed()) return;
        runOnUiThread(() -> {
            if (destroyed || isFinishing() || isDestroyed()) return;
            action.run();
        });
    }

    private void finishPackExport() {
        packExportInFlight.set(false);
        if (packButton != null && !destroyed) {
            packButton.setEnabled(true);
            packButton.setAlpha(1f);
        }
    }

    // ------------------------------------------------------------------ styling helpers

    private void resolveColors() {
        colorBackground = ContextCompat.getColor(this, R.color.background);
        colorSurface = ContextCompat.getColor(this, R.color.surface);
        colorStroke = ContextCompat.getColor(this, R.color.ui_card_stroke);
        colorInner = ContextCompat.getColor(this, R.color.ui_inner_card_stroke);
        colorDefault = ContextCompat.getColor(this, R.color.ui_default);
        colorTextPrimary = ContextCompat.getColor(this, R.color.text_primary);
        colorTextSecondary = ContextCompat.getColor(this, R.color.text_secondary);
        colorAccent = ContextCompat.getColor(this, R.color.primary);
        colorAccentText = ContextCompat.getColor(this, R.color.accent_text);
        colorAccentSoft = ContextCompat.getColor(this, R.color.primary_container);
        colorDanger = ContextCompat.getColor(this, R.color.ui_danger);
        colorDangerSoft = ContextCompat.getColor(this, R.color.ui_danger_soft);
        colorCyan = 0xFF22D3EE;
    }

    private void setFont(TextView view, int style) {
        view.setTypeface(font == null ? Typeface.defaultFromStyle(style) : Typeface.create(font, style));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, int radius, int strokeColor, int strokeAlpha, int strokeWidth) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(radius);
        if (strokeWidth > 0) background.setStroke(strokeWidth, withAlpha(strokeColor, strokeAlpha));
        return background;
    }

    private int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private enum Action { PRIMARY, SECONDARY, DANGER }

    private MaterialButton actionButton(String text, Action action, View.OnClickListener listener) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setFont(button, Typeface.NORMAL);
        button.setCornerRadius(dp(12));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setElevation(0f);
        button.setStateListAnimator(null);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        styleButton(button, action);
        button.setOnClickListener(listener);
        return button;
    }

    private void styleButton(MaterialButton button, Action action) {
        int fill;
        int label;
        if (action == Action.PRIMARY) {
            fill = colorAccent;
            label = Color.WHITE;
        } else if (action == Action.DANGER) {
            fill = colorDangerSoft;
            label = colorDanger;
        } else {
            fill = colorDefault;
            label = colorTextPrimary;
        }
        button.setBackgroundTintList(ColorStateList.valueOf(fill));
        button.setTextColor(ColorStateList.valueOf(label));
        button.setRippleColor(ColorStateList.valueOf(0x33FFFFFF));
    }

    private TextView textView(String text, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        setFont(view, bold ? Typeface.BOLD : Typeface.NORMAL);
        return view;
    }

    private TextView chip(String text, int textColor, int fill) {
        TextView chip = textView(text, 11, textColor, false);
        chip.setBackground(rounded(fill, dp(999), 0, 0, 0));
        chip.setPadding(dp(9), dp(3), dp(9), dp(3));
        return chip;
    }

    // ------------------------------------------------------------------ layout

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(colorBackground);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, pad, pad, dp(32));

        TextView title = textView(getString(R.string.replay_title), 26, colorAccentText, true);
        title.setIncludeFontPadding(false);
        content.addView(title);

        TextView subtitle = textView(getString(R.string.replay_subtitle), 13, colorTextSecondary, false);
        subtitle.setLineSpacing(dp(2), 1f);
        subtitle.setPadding(0, dp(6), 0, 0);
        content.addView(subtitle);

        content.addView(recorderCard());
        content.addView(engineCard());
        content.addView(libraryCard());
        content.addView(editorCard());

        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private LinearLayout card(int topMarginDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(colorSurface, dp(18), colorStroke, 0xFF, dp(1)));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setElevation(dp(1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMarginDp);
        card.setLayoutParams(params);
        return card;
    }

    private View recorderCard() {
        LinearLayout card = card(16);
        TextView heading = textView(getString(R.string.replay_recorder_title), 15, colorTextPrimary, true);
        card.addView(heading);
        TextView subtitle = textView(getString(R.string.replay_recorder_subtitle), 12, colorTextSecondary, false);
        subtitle.setLineSpacing(dp(2), 1f);
        subtitle.setPadding(0, dp(4), 0, 0);
        card.addView(subtitle);

        statusCompatibilityValue = addStatusRow(card, R.string.replay_compat_label);
        statusRecorderValue = addStatusRow(card, R.string.replay_status_recorder_label);
        statusActiveValue = addStatusRow(card, R.string.replay_status_active_label);
        statusEventsValue = addStatusRow(card, R.string.replay_status_events_label);
        statusDurationValue = addStatusRow(card, R.string.replay_status_duration_label);

        TextView partialTitle = textView(getString(R.string.replay_status_partial_title), 11, colorDanger, true);
        partialTitle.setPadding(0, dp(12), 0, 0);
        card.addView(partialTitle);
        TextView partialText = textView(ReplayRecorderStatus.PARTIAL_DATA_WARNING, 12, colorTextPrimary, false);
        partialText.setLineSpacing(dp(2), 1f);
        partialText.setBackground(rounded(colorDangerSoft, dp(12), colorDanger, 0x44, dp(1)));
        partialText.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams partialParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        partialParams.topMargin = dp(6);
        partialText.setLayoutParams(partialParams);
        card.addView(partialText);

        packButton = actionButton(getString(R.string.replay_pack_button), Action.PRIMARY, v -> installOrExportPack());
        packButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 44, 14));
        card.addView(packButton);

        MaterialButton pasteButton = actionButton(getString(R.string.replay_paste_button), Action.SECONDARY, v -> promptPasteExport());
        pasteButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 42, 8));
        card.addView(pasteButton);

        LinearLayout recordCommands = new LinearLayout(this);
        recordCommands.setOrientation(LinearLayout.HORIZONTAL);
        recordCommands.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton copyStart = actionButton(getString(R.string.replay_copy_start), Action.SECONDARY,
                v -> copyText("record start", "/scriptevent rbr:start"));
        recordCommands.addView(copyStart, new LinearLayout.LayoutParams(0, dp(40), 1f));
        MaterialButton copyStop = actionButton(getString(R.string.replay_copy_stop), Action.SECONDARY,
                v -> copyText("record stop", "/scriptevent rbr:stop"));
        LinearLayout.LayoutParams copyStopParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        copyStopParams.setMarginStart(dp(8));
        recordCommands.addView(copyStop, copyStopParams);
        LinearLayout.LayoutParams recordCommandsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recordCommandsParams.topMargin = dp(8);
        recordCommands.setLayoutParams(recordCommandsParams);
        card.addView(recordCommands);

        MaterialButton guideButton = actionButton(getString(R.string.replay_guide_button), Action.SECONDARY, v -> showAddonGuide());
        guideButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 42, 8));
        card.addView(guideButton);

        refreshRecorderPanel();
        return card;
    }

    private TextView addStatusRow(LinearLayout parent, int labelRes) {
        TextView label = textView(getString(labelRes), 11, colorTextSecondary, false);
        label.setPadding(0, dp(10), 0, 0);
        parent.addView(label);
        TextView value = textView("", 13, colorTextPrimary, false);
        value.setLineSpacing(dp(2), 1f);
        value.setPadding(0, dp(2), 0, 0);
        parent.addView(value);
        return value;
    }

    private void refreshRecorderPanel() {
        if (statusRecorderValue == null) return;
        ReplayRecorderStatus status = ReplayRecorderStatusStore.read(this);
        ReplayCompatibilityResult compat = ReplayCompatibility.check(installedMinecraftVersion());
        if (compat.getSupported() == null) {
            statusCompatibilityValue.setText(getString(R.string.replay_compat_unknown, compat.getMinimumVersion()));
            statusCompatibilityValue.setTextColor(colorTextSecondary);
        } else if (compat.getSupported()) {
            statusCompatibilityValue.setText(getString(R.string.replay_compat_supported,
                    compat.getInstalledVersion(), compat.getRequiredScriptModule()));
            statusCompatibilityValue.setTextColor(colorAccentText);
        } else {
            statusCompatibilityValue.setText(getString(R.string.replay_compat_unsupported,
                    compat.getInstalledVersion(), compat.getMinimumVersion()));
            statusCompatibilityValue.setTextColor(colorDanger);
        }

        StringBuilder recorder = new StringBuilder(status.getScriptApiRecorder());
        if (!TextUtils.isEmpty(status.getPackExportedPath())) {
            recorder.append("\n").append(getString(R.string.replay_status_pack_exported,
                    new File(status.getPackExportedPath()).getName()));
        }
        if (!TextUtils.isEmpty(status.getPlaybackPackPath())) {
            recorder.append("\n").append(getString(R.string.replay_status_playback_pack,
                    new File(status.getPlaybackPackPath()).getName()));
        }
        statusRecorderValue.setText(recorder.toString());

        StringBuilder active = new StringBuilder(getString(R.string.replay_status_active_unknown));
        active.append("\n").append(getString(R.string.replay_status_live_unavailable));
        if (status.getLastTraceActive() != null) {
            active.append("\n").append(status.getLastTraceActive()
                    ? getString(R.string.replay_status_last_active_yes)
                    : getString(R.string.replay_status_last_active_no));
        } else if (!TextUtils.isEmpty(status.getTraceName())) {
            active.append("\n").append(getString(R.string.replay_status_last_active_unknown));
        }
        statusActiveValue.setText(active.toString());

        StringBuilder events = new StringBuilder(status.getRecordedEvents() == null
                ? getString(R.string.replay_status_events_none)
                : getString(R.string.replay_status_events_value, status.getRecordedEvents()));
        if (!TextUtils.isEmpty(status.getTraceName())) {
            events.append("\n").append(getString(R.string.replay_status_last_trace, status.getTraceName()));
        }
        statusEventsValue.setText(events.toString());

        statusDurationValue.setText(status.getDurationMs() == null
                ? getString(R.string.replay_status_duration_none)
                : getString(R.string.replay_status_duration_value,
                        ReplayTimelineView.formatTime(status.getDurationMs())));
    }

    private String installedMinecraftVersion() {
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

    private void installOrExportPack() {
        if (!packExportInFlight.compareAndSet(false, true)) return;
        if (packButton != null) {
            packButton.setEnabled(false);
            packButton.setAlpha(0.55f);
        }
        runIo(() -> {
            try {
                ReplayAddonInstaller.InstallResult result =
                        ReplayAddonInstaller.installOrExport(getApplicationContext());
                postUi(() -> {
                    finishPackExport();
                    toast(result.getMessage());
                    refreshRecorderPanel();
                    if (!result.getInstalled()) shareMcpack(result.getMcpack());
                });
            } catch (Exception error) {
                postUi(() -> {
                    finishPackExport();
                    toast(getString(R.string.replay_pack_failed, message(error)));
                });
            }
        });
    }

    private void shareMcpack(File file) {
        if (!ReplayPackSharing.share(this, file)) {
            toast(getString(R.string.replay_pack_saved, file.getAbsolutePath()));
        }
    }

    private void promptPasteExport() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setHint(R.string.replay_paste_hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        input.setTextColor(colorTextPrimary);
        setFont(input, Typeface.NORMAL);
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setPadding(dp(20), dp(8), dp(20), dp(4));
        wrapper.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(R.string.replay_paste_title)
                .setView(wrapper)
                .setPositiveButton(R.string.replay_paste_import, (dialog, which) -> {
                    String raw = input.getText().toString();
                    if (raw.trim().isEmpty()) {
                        toast(getString(R.string.replay_paste_empty));
                        return;
                    }
                    importPastedTrace(raw);
                })
                .setNegativeButton(R.string.replay_cancel, null)
                .show();
    }

    private void importPastedTrace(String raw) {
        runIo(() -> {
            try {
                AddonTraceImporter.Result result = catalog.importTraceText(raw, null);
                recordTraceImport(result);
                postUi(() -> {
                    toast(importMessage(result));
                    refreshRecorderPanel();
                    refreshLibrary(true);
                });
            } catch (Exception error) {
                postUi(() -> toast(getString(R.string.replay_import_failed, message(error))));
            }
        });
    }

    private void showAddonGuide() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.replay_guide_title)
                .setMessage(R.string.replay_guide_text)
                .setPositiveButton(R.string.replay_ok, null)
                .show();
    }

    private void recordTraceImport(AddonTraceImporter.Result result) {
        ReplayRecorderStatusStore.recordTraceImport(
                this,
                result.getFile().getName(),
                result.getSummary().getEventCount(),
                result.getSummary().getDurationMs(),
                result.getActiveAtEnd(),
                result.getLastNote()
        );
    }

    private String importMessage(AddonTraceImporter.Result result) {
        String base = getString(R.string.replay_import_done, result.getFile().getName());
        if (result.getWarnings().isEmpty()) return base;
        return base + "\n" + getString(R.string.replay_import_warnings,
                TextUtils.join("; ", result.getWarnings()));
    }

    private View engineCard() {
        LinearLayout card = card(16);
        ReplayCapabilities caps = runtime.capabilities();
        ReplayRuntimeStatus status = runtime.queryStatus();

        TextView heading = textView(getString(R.string.replay_engine_title), 15, colorTextPrimary, true);
        card.addView(heading);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipParams.topMargin = dp(10);
        TextView local = chip(getString(R.string.replay_local_chip), colorAccentText, colorAccentSoft);
        local.setLayoutParams(chipParams);
        chips.addView(local);
        TextView importChip = chip(getString(R.string.replay_import_chip), colorAccentText, colorAccentSoft);
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importParams.topMargin = dp(10);
        importParams.setMarginStart(dp(8));
        importChip.setLayoutParams(importParams);
        chips.addView(importChip);
        TextView editorChip = chip(getString(R.string.replay_editor_chip), colorAccentText, colorAccentSoft);
        LinearLayout.LayoutParams editorParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        editorParams.topMargin = dp(10);
        editorParams.setMarginStart(dp(8));
        editorChip.setLayoutParams(editorParams);
        chips.addView(editorChip);
        card.addView(chips);

        boolean nativeReady = caps.getNativeRecording() && caps.getNativePlayback();
        TextView nativeRow = textView(
                getString(R.string.replay_native_chip) + ": " + getString(nativeReady
                        ? R.string.replay_native_ready : R.string.replay_native_unavailable),
                12, nativeReady ? colorAccentText : colorTextSecondary, false);
        nativeRow.setPadding(0, dp(10), 0, 0);
        card.addView(nativeRow);

        capabilityText = textView(
                TextUtils.isEmpty(status.getMessage()) ? caps.getDetail() : status.getMessage(),
                12, colorTextSecondary, false);
        capabilityText.setLineSpacing(dp(2), 1f);
        capabilityText.setPadding(0, dp(8), 0, 0);
        capabilityText.setBackground(rounded(colorDefault, dp(12), colorInner, 0x80, dp(1)));
        capabilityText.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(10);
        capabilityText.setLayoutParams(statusParams);
        card.addView(capabilityText);

        TextView scriptRow = textView(getString(R.string.replay_script_api_available), 12, colorAccentText, false);
        scriptRow.setLineSpacing(dp(2), 1f);
        scriptRow.setPadding(0, dp(8), 0, 0);
        card.addView(scriptRow);

        recordButton = actionButton(getString(R.string.replay_record_button), Action.PRIMARY, v -> armRecording());
        recordButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 44, 14));
        boolean canRecord = caps.getNativeRecording() && runtime.queryStatus().getState() != ReplayState.UNAVAILABLE;
        if (canRecord) {
            recordButton.setEnabled(true);
            recordButton.setAlpha(1f);
        } else {
            // Script API recording starts in Minecraft. This button performs the real action
            // Studio can do: copy the start command for chat.
            recordButton.setText(getString(R.string.replay_copy_start));
            recordButton.setOnClickListener(v -> copyText("record start", "/scriptevent rbr:start"));
            recordButton.setEnabled(true);
            recordButton.setAlpha(1f);
        }
        card.addView(recordButton);

        recordNote = textView(getString(caps.getNativeRecording()
                ? R.string.replay_record_native_note : R.string.replay_record_unavailable), 12, colorTextSecondary, false);
        recordNote.setLineSpacing(dp(2), 1f);
        recordNote.setPadding(0, dp(8), 0, 0);
        card.addView(recordNote);

        MaterialButton recover = actionButton(getString(R.string.replay_recover_button), Action.SECONDARY, v -> recoverIncomplete());
        recover.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 42, 10));
        card.addView(recover);
        return card;
    }

    private View libraryCard() {
        LinearLayout card = card(14);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = textView(getString(R.string.replay_library_title), 15, colorTextPrimary, true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(heading);
        libraryCount = chip("0", colorAccentText, colorAccentSoft);
        header.addView(libraryCount);
        card.addView(header);

        MaterialButton importButton = actionButton(getString(R.string.replay_library_import), Action.PRIMARY, v -> startImport());
        importButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 44, 12));
        card.addView(importButton);

        libraryContainer = new LinearLayout(this);
        libraryContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(libraryContainer);

        libraryEmpty = new LinearLayout(this);
        libraryEmpty.setOrientation(LinearLayout.VERTICAL);
        libraryEmpty.setGravity(Gravity.CENTER_HORIZONTAL);
        libraryEmpty.setPadding(dp(12), dp(20), dp(12), dp(10));
        TextView emptyText = textView(getString(R.string.replay_library_empty), 13, colorTextSecondary, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setLineSpacing(dp(2), 1f);
        libraryEmpty.addView(emptyText);
        card.addView(libraryEmpty);
        return card;
    }

    private View editorCard() {
        editorSection = card(14);
        editorSection.setVisibility(View.GONE);

        editorTitle = textView(getString(R.string.replay_editor_title), 15, colorTextPrimary, true);
        editorSection.addView(editorTitle);

        editorNote = textView(getString(R.string.replay_editor_none), 13, colorTextSecondary, false);
        editorNote.setLineSpacing(dp(2), 1f);
        editorNote.setPadding(0, dp(8), 0, 0);
        editorSection.addView(editorNote);

        editorMeta = textView("", 12, colorAccentText, false);
        editorMeta.setPadding(0, dp(6), 0, 0);
        editorSection.addView(editorMeta);

        // Timeline and scrub bar are real: they preview the camera path at the chosen time.
        timeline = new ReplayTimelineView(this);
        LinearLayout.LayoutParams timelineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timelineParams.topMargin = dp(12);
        timeline.setLayoutParams(timelineParams);
        timeline.setOnScrubListener((positionMs, fromUser) -> {
            if (fromUser) setPlayhead(positionMs);
        });
        editorSection.addView(timeline);

        scrubBar = new SeekBar(this);
        scrubBar.setMax(1000);
        scrubBar.setProgressTintList(ColorStateList.valueOf(colorAccent));
        scrubBar.setThumbTintList(ColorStateList.valueOf(colorAccent));
        scrubBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && durationMs > 0L) setPlayhead(durationMs * progress / 1000L);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        editorSection.addView(scrubBar);

        // Playback transport. It exists only when the runtime reports native playback support.
        playbackGroup = buildPlaybackGroup();
        editorSection.addView(playbackGroup);

        TextView cameraTitle = textView(getString(R.string.replay_camera_title), 14, colorTextPrimary, true);
        cameraTitle.setPadding(0, dp(8), 0, 0);
        editorSection.addView(cameraTitle);

        pathView = new ReplayCameraPathView(this);
        LinearLayout.LayoutParams pathParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pathParams.topMargin = dp(8);
        pathView.setLayoutParams(pathParams);
        pathView.setBackground(rounded(colorDefault, dp(14), colorInner, 0x80, dp(1)));
        editorSection.addView(pathView);

        poseText = textView(getString(R.string.replay_pose_none), 12, colorTextSecondary, false);
        poseText.setPadding(0, dp(8), 0, 0);
        editorSection.addView(poseText);

        addKeyframeButton = actionButton(getString(R.string.replay_add_keyframe), Action.PRIMARY, v -> openKeyframeDialog(-1));
        addKeyframeButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 42, 10));
        editorSection.addView(addKeyframeButton);

        LinearLayout editRow = new LinearLayout(this);
        editRow.setOrientation(LinearLayout.HORIZONTAL);
        editRow.setGravity(Gravity.CENTER_VERTICAL);
        undoButton = actionButton(getString(R.string.replay_undo), Action.SECONDARY, v -> {
            if (editor != null && editor.undo()) refreshEditorViews();
        });
        editRow.addView(undoButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        redoButton = actionButton(getString(R.string.replay_redo), Action.SECONDARY, v -> {
            if (editor != null && editor.redo()) refreshEditorViews();
        });
        LinearLayout.LayoutParams redoParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        redoParams.setMarginStart(dp(8));
        editRow.addView(redoButton, redoParams);
        saveProjectButton = actionButton(getString(R.string.replay_save_project), Action.SECONDARY, v -> saveProject());
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        saveParams.setMarginStart(dp(8));
        editRow.addView(saveProjectButton, saveParams);
        LinearLayout.LayoutParams editRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        editRowParams.topMargin = dp(8);
        editRow.setLayoutParams(editRowParams);
        editorSection.addView(editRow);

        keyframeEmpty = textView(getString(R.string.replay_camera_empty), 12, colorTextSecondary, false);
        keyframeEmpty.setPadding(0, dp(12), 0, 0);
        editorSection.addView(keyframeEmpty);

        keyframeContainer = new LinearLayout(this);
        keyframeContainer.setOrientation(LinearLayout.VERTICAL);
        editorSection.addView(keyframeContainer);
        return editorSection;
    }

    private View buildPlaybackGroup() {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        previewPlayButton = actionButton(getString(R.string.replay_preview_play), Action.SECONDARY, v -> togglePreview());
        buttons.addView(previewPlayButton, new LinearLayout.LayoutParams(0, dp(40), 1.2f));
        MaterialButton stop = actionButton(getString(R.string.replay_stop), Action.SECONDARY, v -> {
            stopPreview();
            setPlayhead(0L);
        });
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(0, dp(40), 0.8f);
        stopParams.setMarginStart(dp(6));
        buttons.addView(stop, stopParams);
        MaterialButton back = actionButton(getString(R.string.replay_step_back), Action.SECONDARY, v -> {
            stopPreview();
            setPlayhead(playheadMs - 100L);
        });
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        backParams.setMarginStart(dp(6));
        buttons.addView(back, backParams);
        MaterialButton forward = actionButton(getString(R.string.replay_step_forward), Action.SECONDARY, v -> {
            stopPreview();
            setPlayhead(playheadMs + 100L);
        });
        LinearLayout.LayoutParams forwardParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        forwardParams.setMarginStart(dp(6));
        buttons.addView(forward, forwardParams);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsParams.topMargin = dp(10);
        buttons.setLayoutParams(buttonsParams);
        group.addView(buttons);

        LinearLayout speeds = new LinearLayout(this);
        speeds.setOrientation(LinearLayout.HORIZONTAL);
        speeds.setGravity(Gravity.CENTER_VERTICAL);
        float[] presets = {0.25f, 0.5f, 1.0f, 2.0f, 4.0f};
        for (int i = 0; i < presets.length; i++) {
            final float speed = presets[i];
            MaterialButton button = actionButton(formatSpeed(speed) + "x", Action.SECONDARY, v -> {
                previewSpeed = speed;
                toast(getString(R.string.replay_playback_speed_set, formatSpeed(speed)));
                updatePlaybackInfo();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) params.setMarginStart(dp(6));
            speeds.addView(button, params);
        }
        LinearLayout.LayoutParams speedsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        speedsParams.topMargin = dp(6);
        speeds.setLayoutParams(speedsParams);
        group.addView(speeds);

        cameraModeButton = actionButton(getString(R.string.replay_playback_camera_button,
                cameraModeLabel(playbackCameraMode)), Action.SECONDARY, v -> cycleCameraMode());
        cameraModeButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 40, 6));
        group.addView(cameraModeButton);

        MaterialButton pack = actionButton(getString(R.string.replay_playback_pack_button), Action.PRIMARY,
                v -> installOrExportPlaybackPack());
        pack.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 46, 8));
        group.addView(pack);

        MaterialButton copyPlay = actionButton(getString(R.string.replay_copy_command), Action.SECONDARY,
                v -> copyText("playback command", "/scriptevent rbr:play"));
        copyPlay.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 40, 6));
        group.addView(copyPlay);

        playbackInfoText = textView(getString(R.string.replay_playback_info,
                ReplayTimelineView.formatTime(0L), formatSpeed(previewSpeed),
                cameraModeLabel(playbackCameraMode)), 12, colorTextSecondary, false);
        playbackInfoText.setLineSpacing(dp(2), 1f);
        playbackInfoText.setPadding(0, dp(8), 0, 0);
        group.addView(playbackInfoText);

        TextView note = textView(getString(R.string.replay_playback_note), 12, colorTextSecondary, false);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, dp(6), 0, 0);
        group.addView(note);
        return group;
    }

    private void togglePreview() {
        if (editor == null || durationMs <= 0L) return;
        if (previewPlaying) {
            stopPreview();
            return;
        }
        if (playheadMs >= durationMs) setPlayhead(0L);
        previewPlaying = true;
        previewLastTickMs = SystemClock.uptimeMillis();
        previewHandler.removeCallbacks(previewTick);
        previewHandler.postDelayed(previewTick, 50L);
        updatePreviewPlayButton();
    }

    private void stopPreview() {
        previewPlaying = false;
        previewHandler.removeCallbacks(previewTick);
        updatePreviewPlayButton();
    }

    private void updatePreviewPlayButton() {
        if (previewPlayButton != null) {
            previewPlayButton.setText(getString(previewPlaying
                    ? R.string.replay_preview_pause : R.string.replay_preview_play));
        }
    }

    private String cameraModeLabel(String mode) {
        switch (mode) {
            case "free": return "free";
            case "keyframes": return "keyframes";
            case "off": return "off";
            default: return "first person";
        }
    }

    private void cycleCameraMode() {
        int index = ReplayPlaybackPack.CAMERA_MODES.indexOf(playbackCameraMode);
        playbackCameraMode = ReplayPlaybackPack.CAMERA_MODES.get((index + 1) % ReplayPlaybackPack.CAMERA_MODES.size());
        if (cameraModeButton != null) {
            cameraModeButton.setText(getString(R.string.replay_playback_camera_button,
                    cameraModeLabel(playbackCameraMode)));
        }
        toast(getString(R.string.replay_playback_camera_changed, cameraModeLabel(playbackCameraMode)));
        updatePlaybackInfo();
    }

    private void updatePlaybackInfo() {
        if (playbackInfoText == null) return;
        playbackInfoText.setText(getString(R.string.replay_playback_info,
                ReplayTimelineView.formatTime(playheadMs), formatSpeed(previewSpeed),
                cameraModeLabel(playbackCameraMode)));
    }

    private void copyText(String label, String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            toast(text);
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("Rabbit Replay " + label, text));
        toast(getString(R.string.replay_copied, text));
    }

    private void installOrExportPlaybackPack() {
        if (editor == null || selectedClip == null || selectedSummary == null) {
            toast(getString(R.string.replay_editor_none));
            return;
        }
        if (!playbackPackInFlight.compareAndSet(false, true)) return;
        final File file = selectedClip.getFile();
        final List<CameraKeyframe> keyframes = editor.getProject().getCameraKeyframes();
        final ReplayPlaybackPack.PlaybackOptions options = new ReplayPlaybackPack.PlaybackOptions(
                playheadMs, previewSpeed, playbackCameraMode, true);
        runIo(() -> {
            try {
                ReplayRecording recording = ReplayFormat.readRecording(file);
                ReplayPlaybackPack.ExportResult result = ReplayPlaybackPack.installOrExport(
                        getApplicationContext(), recording, keyframes, options);
                postUi(() -> {
                    playbackPackInFlight.set(false);
                    toast(result.getMessage());
                    refreshRecorderPanel();
                    if (!result.getInstalled()) shareMcpack(result.getMcpack());
                });
            } catch (Exception error) {
                postUi(() -> {
                    playbackPackInFlight.set(false);
                    toast(getString(R.string.replay_playback_pack_failed, message(error)));
                });
            }
        });
    }

    private String formatSpeed(float speed) {
        if (speed == (long) speed) return String.format(Locale.US, "%d", (long) speed);
        return String.format(Locale.US, "%.2f", speed).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private LinearLayout.LayoutParams heightParams(int width, int heightDp, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, dp(heightDp));
        params.topMargin = dp(topMarginDp);
        return params;
    }

    // ------------------------------------------------------------------ library actions

    private void startImport() {
        // Ignore a second tap while the system picker is already open.
        if (!importGate.tryStart()) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/octet-stream", "application/zip", "application/x-zip-compressed",
                "text/plain", "text/*", "*/*"
        });
        try {
            importLauncher.launch(intent);
        } catch (Exception error) {
            importGate.finish();
            toast(getString(R.string.replay_import_failed, message(error)));
        }
    }

    private void importReplay(Uri uri) {
        runIo(() -> {
            try {
                ReplayImportOutcome outcome = catalog.importReplayWithDetails(uri);
                AddonTraceImporter.Result trace = outcome.getTrace();
                if (trace != null) recordTraceImport(trace);
                final String doneMessage = trace != null
                        ? importMessage(trace)
                        : getString(R.string.replay_import_done, outcome.getClip().getFile().getName());
                postUi(() -> {
                    toast(doneMessage);
                    refreshRecorderPanel();
                    refreshLibrary(true);
                });
            } catch (Exception error) {
                postUi(() -> toast(getString(R.string.replay_import_failed, message(error))));
            }
        });
    }

    private void refreshLibrary(boolean recoverFirst) {
        final int generation = ++refreshGeneration;
        runIo(() -> {
            if (recoverFirst) {
                try {
                    catalog.recoverIncomplete();
                } catch (Exception ignored) {
                }
            }
            List<ReplayClip> clips = catalog.list();
            postUi(() -> {
                if (generation != refreshGeneration || isFinishing() || isDestroyed()) return;
                renderLibrary(clips);
            });
        });
    }

    private void renderLibrary(List<ReplayClip> clips) {
        libraryContainer.removeAllViews();
        libraryCount.setText(String.valueOf(clips.size()));
        libraryEmpty.setVisibility(clips.isEmpty() ? View.VISIBLE : View.GONE);
        for (ReplayClip clip : clips) libraryContainer.addView(clipRow(clip));
        if (selectedClip != null) {
            boolean stillThere = false;
            for (ReplayClip clip : clips) {
                if (clip.getFile().equals(selectedClip.getFile())) {
                    stillThere = true;
                    break;
                }
            }
            if (!stillThere) closeEditor();
        }
    }

    private View clipRow(ReplayClip clip) {
        boolean selected = selectedClip != null && selectedClip.getFile().equals(clip.getFile());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(rounded(selected ? colorAccentSoft : colorDefault, dp(14),
                selected ? colorAccent : colorInner, selected ? 0x66 : 0xFF, dp(1)));
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(10);
        row.setLayoutParams(rowParams);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = textView(clip.getDisplayName(), 14, colorTextPrimary, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.setMarginEnd(dp(8));
        name.setLayoutParams(nameParams);
        top.addView(name);
        TextView typeChip = chip(clip.getExtension().toUpperCase(Locale.US),
                clip.isRabbitFormat() ? colorAccentText : colorCyan,
                clip.isRabbitFormat() ? colorAccentSoft : withAlpha(colorCyan, 0x22));
        top.addView(typeChip);
        row.addView(top);

        TextView meta = textView(describeClip(clip), 12, colorTextSecondary, false);
        meta.setPadding(0, dp(4), 0, 0);
        row.addView(meta);

        TextView hint = textView(getString(clip.isRabbitFormat()
                ? R.string.replay_library_playable : R.string.replay_library_opaque), 12, colorTextSecondary, false);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(0, dp(4), 0, 0);
        row.addView(hint);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton open = actionButton(getString(R.string.replay_open_editor), Action.PRIMARY, v -> openClip(clip));
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        openParams.topMargin = dp(12);
        openParams.setMarginEnd(dp(8));
        actions.addView(open, openParams);
        MaterialButton delete = actionButton(getString(R.string.replay_delete), Action.DANGER, v -> confirmDelete(clip));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        deleteParams.topMargin = dp(12);
        actions.addView(delete, deleteParams);
        row.addView(actions);
        if (clip.isRabbitFormat()) {
            MaterialButton play = actionButton(getString(R.string.replay_play_in_world), Action.SECONDARY,
                    v -> playInReplayWorld(clip));
            play.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 42, 8));
            row.addView(play);
        }
        return row;
    }

    private void playInReplayWorld(ReplayClip clip) {
        GameVersion version = null;
        try {
            VersionManager manager = VersionManager.get(this);
            if (manager != null) version = manager.getSelectedVersion();
        } catch (Exception ignored) {
        }
        ReplayPlaybackLauncher.LaunchResult result = ReplayPlaybackLauncher.launch(this, clip, version);
        toast(result.getMessage());
    }

    private String describeClip(ReplayClip clip) {
        String size = android.text.format.Formatter.formatShortFileSize(this, clip.getSizeBytes());
        String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(clip.getModifiedAtMs()));
        return size + " · " + date;
    }

    private void confirmDelete(ReplayClip clip) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.replay_delete_title))
                .setMessage(getString(R.string.replay_delete_message, clip.getDisplayName()))
                .setPositiveButton(getString(R.string.replay_delete), (dialog, which) -> runIo(() -> {
                    boolean deleted = catalog.delete(clip);
                    postUi(() -> {
                        toast(getString(deleted ? R.string.replay_delete_done : R.string.replay_delete_failed));
                        if (deleted && selectedClip != null && selectedClip.getFile().equals(clip.getFile())) closeEditor();
                        refreshLibrary(false);
                    });
                }))
                .setNegativeButton(getString(R.string.replay_cancel), null)
                .show();
    }

    private void recoverIncomplete() {
        runIo(() -> {
            StringBuilder message = new StringBuilder();
            try {
                for (kotlin.Pair<File, ReplayRecoveryResult> result : catalog.recoverIncomplete()) {
                    ReplayRecoveryResult value = result.getSecond();
                    if (value instanceof ReplayRecoveryResult.Recovered) {
                        message.append(getString(R.string.replay_recover_done,
                                ((ReplayRecoveryResult.Recovered) value).getSummary().getEventCount())).append("\n");
                    } else if (value instanceof ReplayRecoveryResult.Salvaged) {
                        ReplayRecoveryResult.Salvaged salvaged = (ReplayRecoveryResult.Salvaged) value;
                        message.append(getString(R.string.replay_recover_done, salvaged.getEventsKept())).append("\n");
                    } else if (value instanceof ReplayRecoveryResult.Unrecoverable) {
                        message.append(getString(R.string.replay_recover_failed,
                                ((ReplayRecoveryResult.Unrecoverable) value).getReason())).append("\n");
                    }
                }
            } catch (Exception error) {
                message.append(getString(R.string.replay_recover_failed, message(error)));
            }
            final String text = message.length() == 0
                    ? getString(R.string.replay_recover_none)
                    : message.toString().trim();
            postUi(() -> {
                toast(text);
                refreshLibrary(false);
            });
        });
    }

    // ------------------------------------------------------------------ editor

    private void openClip(ReplayClip clip) {
        selectedClip = clip;
        selectedSummary = null;
        editor = null;
        durationMs = 0L;
        playheadMs = 0L;
        editorSection.setVisibility(View.VISIBLE);
        editorTitle.setText(clip.getDisplayName());
        editorNote.setText(getString(clip.isRabbitFormat()
                ? R.string.replay_editor_none : R.string.replay_editor_opaque));
        editorMeta.setText("");
        editorSection.post(() -> editorSection.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, editorSection.getWidth(), editorSection.getHeight()), true));
        renderLibrary(catalog.list());
        if (!clip.isRabbitFormat()) {
            refreshEditorViews();
            return;
        }
        editorNote.setText("…");
        runIo(() -> {
            try {
                ReplaySummary summary = ReplayFormat.readSummary(clip.getFile());
                ReplayProject project = loadProjectOrNew(clip, summary);
                postUi(() -> {
                    if (selectedClip == null || !selectedClip.getFile().equals(clip.getFile())) return;
                    selectedSummary = summary;
                    durationMs = Math.max(summary.getDurationMs(), project.getDurationMs());
                    editor = new ReplayProjectEditor(project);
                    editorNote.setText(R.string.replay_editor_loaded);
                    refreshEditorViews();
                });
            } catch (ReplayFormatException error) {
                postUi(() -> {
                    if (selectedClip == null || !selectedClip.getFile().equals(clip.getFile())) return;
                    editorNote.setText(getString(R.string.replay_library_invalid, error.getMessage()));
                    refreshEditorViews();
                });
            } catch (Exception error) {
                postUi(() -> {
                    if (selectedClip == null || !selectedClip.getFile().equals(clip.getFile())) return;
                    editorNote.setText(getString(R.string.replay_library_invalid, message(error)));
                    refreshEditorViews();
                });
            }
        });
    }

    private ReplayProject loadProjectOrNew(ReplayClip clip, ReplaySummary summary) {
        try {
            ReplayProject saved = projectStore.load(clip.getDisplayName());
            return saved;
        } catch (Exception ignored) {
        }
        return new ReplayProject(
                1,
                clip.getDisplayName(),
                clip.getFile().getName(),
                System.currentTimeMillis(),
                summary.getDurationMs(),
                new ArrayList<>()
        );
    }

    private void closeEditor() {
        stopPreview();
        selectedClip = null;
        selectedSummary = null;
        editor = null;
        durationMs = 0L;
        playheadMs = 0L;
        editorSection.setVisibility(View.GONE);
    }

    private void setPlayhead(long positionMs) {
        playheadMs = Math.max(0L, durationMs > 0L ? Math.min(positionMs, durationMs) : positionMs);
        if (timeline != null) timeline.setPlayheadMs(playheadMs);
        if (scrubBar != null && durationMs > 0L) {
            scrubBar.setProgress((int) (playheadMs * 1000L / durationMs));
        }
        refreshPathViews();
        updatePlaybackInfo();
    }

    private void refreshEditorViews() {
        if (editorSection.getVisibility() != View.VISIBLE) return;
        boolean hasRecording = editor != null && selectedSummary != null;
        if (hasRecording) {
            editorMeta.setText(getString(R.string.replay_editor_meta,
                    selectedSummary.getEventCount(), selectedSummary.getCheckpointCount(),
                    ReplayTimelineView.formatTime(durationMs)));
            editorMeta.setVisibility(View.VISIBLE);
        } else {
            editorMeta.setVisibility(View.GONE);
        }
        boolean editable = editor != null;
        addKeyframeButton.setEnabled(editable);
        addKeyframeButton.setAlpha(editable ? 1f : 0.45f);
        undoButton.setEnabled(editable && editor.getCanUndo());
        undoButton.setAlpha(editable && editor.getCanUndo() ? 1f : 0.45f);
        redoButton.setEnabled(editable && editor.getCanRedo());
        redoButton.setAlpha(editable && editor.getCanRedo() ? 1f : 0.45f);
        saveProjectButton.setEnabled(editable);
        saveProjectButton.setAlpha(editable ? 1f : 0.45f);
        timeline.setVisibility(editable ? View.VISIBLE : View.GONE);
        scrubBar.setVisibility(editable ? View.VISIBLE : View.GONE);
        playbackGroup.setVisibility(editable ? View.VISIBLE : View.GONE);

        if (!editable) {
            keyframeContainer.removeAllViews();
            keyframeEmpty.setVisibility(View.GONE);
            poseText.setText(R.string.replay_pose_none);
            pathView.setPath(null, null, null);
            return;
        }
        List<CameraKeyframe> keyframes = editor.getProject().getCameraKeyframes();
        List<Long> keyTimes = new ArrayList<>();
        for (CameraKeyframe key : keyframes) keyTimes.add(key.getTimeMs());
        timeline.setData(durationMs, new ArrayList<>(), keyTimes);
        timeline.setPlayheadMs(playheadMs);
        buildKeyframeRows(keyframes);
        refreshPathViews();
    }

    private void buildKeyframeRows(List<CameraKeyframe> keyframes) {
        keyframeContainer.removeAllViews();
        keyframeEmpty.setVisibility(keyframes.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < keyframes.size(); i++) {
            CameraKeyframe key = keyframes.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(6), dp(8));
            row.setBackground(rounded(colorDefault, dp(12), colorInner, 0x80, dp(1)));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.topMargin = dp(8);
            row.setLayoutParams(rowParams);

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView title = textView(String.format(Locale.US, "X %.2f · Y %.2f · Z %.2f", key.getX(), key.getY(), key.getZ()),
                    12, colorTextPrimary, false);
            title.setSingleLine(true);
            labels.addView(title);
            TextView sub = textView(getString(R.string.replay_keyframe_meta,
                    ReplayTimelineView.formatTime(key.getTimeMs()),
                    getString(key.getInterpolation() == CameraInterpolation.SMOOTHSTEP
                            ? R.string.replay_interpolation_smooth : R.string.replay_interpolation_linear),
                    key.getFovDegrees()), 11, colorTextSecondary, false);
            labels.addView(sub);
            LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(labels, labelsParams);

            final int index = i;
            MaterialButton edit = actionButton(getString(R.string.replay_edit), Action.SECONDARY, v -> openKeyframeDialog(index));
            edit.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(36)));
            row.addView(edit);
            MaterialButton remove = actionButton(getString(R.string.replay_remove), Action.DANGER, v -> {
                if (editor != null && editor.removeKeyframe(index)) refreshEditorViews();
            });
            LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(dp(76), dp(36));
            removeParams.setMarginStart(dp(6));
            row.addView(remove, removeParams);
            keyframeContainer.addView(row);
        }
    }

    private void refreshPathViews() {
        if (editor == null) return;
        ReplayProject project = editor.getProject();
        List<CameraKeyframe> keyframes = project.getCameraKeyframes();
        List<CameraPose> keyPoses = new ArrayList<>();
        for (CameraKeyframe key : keyframes) {
            keyPoses.add(new CameraPose(key.getX(), key.getY(), key.getZ(),
                    key.getYawDegrees(), key.getPitchDegrees(), key.getFovDegrees()));
        }
        CameraPose current = ReplayCameraPath.INSTANCE.sample(keyframes, playheadMs);
        if (current == null) {
            poseText.setText(R.string.replay_pose_none);
        } else {
            poseText.setText(getString(R.string.replay_pose_format,
                    current.getX(), current.getY(), current.getZ(),
                    current.getYawDegrees(), current.getPitchDegrees(), current.getFovDegrees()));
        }
        List<CameraPose> samples = ReplayCameraPath.INSTANCE.previewSamples(
                keyframes, Math.max(durationMs, maxKeyTime(keyframes)), 48);
        pathView.setPath(samples, keyPoses, current);
        timeline.setKeyframes(timesOf(keyframes));
        timeline.setPlayheadMs(playheadMs);
    }

    private long maxKeyTime(List<CameraKeyframe> keyframes) {
        long max = 0L;
        for (CameraKeyframe key : keyframes) max = Math.max(max, key.getTimeMs());
        return max;
    }

    private List<Long> timesOf(List<CameraKeyframe> keyframes) {
        List<Long> times = new ArrayList<>();
        for (CameraKeyframe key : keyframes) times.add(key.getTimeMs());
        return times;
    }

    private void openKeyframeDialog(int editIndex) {
        if (editor == null) return;
        boolean editing = editIndex >= 0;
        ReplayProject project = editor.getProject();
        CameraKeyframe existing = editing ? project.getCameraKeyframes().get(editIndex) : null;
        CameraPose base = existing != null
                ? new CameraPose(existing.getX(), existing.getY(), existing.getZ(),
                existing.getYawDegrees(), existing.getPitchDegrees(), existing.getFovDegrees())
                : ReplayCameraPath.INSTANCE.sample(project.getCameraKeyframes(), playheadMs);
        if (base == null) base = new CameraPose(0.0, 64.0, 0.0, 0.0, 0.0, DEFAULT_FOV);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText xField = numberField(form, R.string.replay_field_x, base.getX());
        EditText yField = numberField(form, R.string.replay_field_y, base.getY());
        EditText zField = numberField(form, R.string.replay_field_z, base.getZ());
        EditText yawField = numberField(form, R.string.replay_field_yaw, base.getYawDegrees());
        EditText pitchField = numberField(form, R.string.replay_field_pitch, base.getPitchDegrees());
        EditText fovField = numberField(form, R.string.replay_field_fov, base.getFovDegrees());

        final CameraInterpolation[] interpolation = {
                existing != null ? existing.getInterpolation() : CameraInterpolation.SMOOTHSTEP
        };
        final MaterialButton easingButton = new MaterialButton(this);
        styleButton(easingButton, Action.SECONDARY);
        easingButton.setAllCaps(false);
        easingButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        easingButton.setText(String.format(Locale.US, "%s: %s",
                getString(R.string.replay_interpolation_smooth),
                getString(interpolation[0] == CameraInterpolation.SMOOTHSTEP
                        ? R.string.replay_interpolation_smooth : R.string.replay_interpolation_linear)));
        easingButton.setOnClickListener(v -> {
            interpolation[0] = interpolation[0] == CameraInterpolation.SMOOTHSTEP
                    ? CameraInterpolation.LINEAR : CameraInterpolation.SMOOTHSTEP;
            easingButton.setText(String.format(Locale.US, "%s: %s",
                    getString(R.string.replay_interpolation_smooth),
                    getString(interpolation[0] == CameraInterpolation.SMOOTHSTEP
                            ? R.string.replay_interpolation_smooth : R.string.replay_interpolation_linear)));
        });
        LinearLayout.LayoutParams easingParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        easingParams.topMargin = dp(8);
        form.addView(easingButton, easingParams);

        long keyTime = editing ? existing.getTimeMs() : playheadMs;
        TextView timeLabel = textView("@ " + ReplayTimelineView.formatTime(keyTime), 12, colorTextSecondary, false);
        timeLabel.setPadding(0, dp(10), 0, 0);
        form.addView(timeLabel);

        new AlertDialog.Builder(this)
                .setTitle(getString(editing ? R.string.replay_keyframe_edit_title : R.string.replay_keyframe_add_title))
                .setView(form)
                .setPositiveButton(getString(R.string.replay_ok), (dialog, which) -> {
                    CameraKeyframe keyframe = new CameraKeyframe(
                            keyTime,
                            parseDouble(xField, Double.NaN), parseDouble(yField, Double.NaN),
                            parseDouble(zField, Double.NaN), parseDouble(yawField, Double.NaN),
                            parseDouble(pitchField, Double.NaN), parseDouble(fovField, Double.NaN),
                            interpolation[0]);
                    if (!editor.canAddKeyframe(keyframe)
                            || keyframe.getFovDegrees() < 30.0 || keyframe.getFovDegrees() > 120.0) {
                        toast(getString(R.string.replay_keyframe_bad));
                        return;
                    }
                    boolean changed = editing
                            ? editor.updateKeyframe(editIndex, keyframe)
                            : editor.addKeyframe(keyframe);
                    if (changed) {
                        toast(getString(R.string.replay_keyframe_added, ReplayTimelineView.formatTime(keyTime)));
                        refreshEditorViews();
                    }
                })
                .setNegativeButton(getString(R.string.replay_cancel), null)
                .show();
    }

    private EditText numberField(LinearLayout form, int labelRes, double value) {
        TextView label = textView(getString(labelRes), 11, colorTextSecondary, false);
        label.setPadding(0, dp(6), 0, 0);
        form.addView(label);
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        field.setText(String.format(Locale.US, "%.3f", value));
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        field.setTextColor(colorTextPrimary);
        setFont(field, Typeface.NORMAL);
        form.addView(field);
        return field;
    }

    private double parseDouble(EditText field, double fallback) {
        try {
            return Double.parseDouble(field.getText().toString().trim().replace(',', '.'));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private void saveProject() {
        if (editor == null || selectedClip == null) return;
        ReplayProject current = editor.getProject();
        ReplayProject project = new ReplayProject(
                current.getSchemaVersion(), current.getTitle(), selectedClip.getFile().getName(),
                current.getCreatedAtMs(), Math.max(durationMs, current.getDurationMs()),
                current.getCameraKeyframes());
        runIo(() -> {
            try {
                File file = projectStore.save(project);
                postUi(() -> toast(getString(R.string.replay_project_saved) + " (" + file.getName() + ")"));
            } catch (Exception error) {
                postUi(() -> toast(getString(R.string.replay_project_failed, message(error))));
            }
        });
    }

    private void armRecording() {
        ReplayCapabilities caps = runtime.capabilities();
        if (!caps.getNativeRecording() || runtime.queryStatus().getState() == ReplayState.UNAVAILABLE) {
            toast(getString(R.string.replay_record_unavailable));
            return;
        }
        if (!runtime.armRecording("replay_" + System.currentTimeMillis())) {
            toast(runtime.queryStatus().getMessage() == null
                    ? getString(R.string.replay_record_unavailable) : runtime.queryStatus().getMessage());
            return;
        }
        toast("Recording armed: " + runtime.queryStatus().getMessage());
    }

    private String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
