package org.levimc.launcher.ui.activities;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;

import org.levimc.launcher.R;
import org.levimc.launcher.core.packages.Catalog;
import org.levimc.launcher.core.packages.CatalogModels;
import org.levimc.launcher.core.packages.InstalledPackages;
import org.levimc.launcher.core.packages.LeviLamina;
import org.levimc.launcher.core.packages.PackageService;
import org.levimc.launcher.core.packages.engine.Cancel;
import org.levimc.launcher.core.packages.engine.Listener;
import org.levimc.launcher.core.shaders.ShaderPackStore;
import org.levimc.launcher.core.versions.GameVersion;
import org.levimc.launcher.core.versions.VersionManager;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Rabbit Shaders: import a Java Edition shader pack and turn packs on and off.
 *
 * Packs go to mods/arke/shaderpacks, where Arke reads them. Arke needs LeviLamina, so this screen
 * installs LeviLamina and Arke for the instance when they are missing.
 */
public final class ShadersActivity extends BaseActivity {
    private static final String ARKE_ID = "github.com/LiteLDev/Arke";
    private static final int REQUEST_IMPORT = 5201;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ShaderPackStore store;
    private GameVersion version;
    private Typeface font;
    private LinearLayout packsContainer;
    private LinearLayout emptyState;
    private TextView packsCount;
    private TextView statusText;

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        resolveColors();
        font = ResourcesCompat.getFont(this, R.font.misans);
        VersionManager versionManager = VersionManager.get(this);
        version = versionManager == null ? null : versionManager.getSelectedVersion();
        store = new ShaderPackStore(version == null ? null : version.modsDir);
        setContentView(buildUi());
        refresh();
        ensureShadersReady();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void setFont(TextView view, int style) {
        view.setTypeface(font == null ? Typeface.defaultFromStyle(style) : Typeface.create(font, style));
    }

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
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(colorBackground);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, pad, pad, dp(32));

        TextView title = new TextView(this);
        title.setText(R.string.shaders_title);
        title.setTextColor(colorAccentText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        setFont(title, Typeface.BOLD);
        title.setIncludeFontPadding(false);
        content.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.shaders_subtitle);
        subtitle.setTextColor(colorTextSecondary);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setFont(subtitle, Typeface.NORMAL);
        subtitle.setLineSpacing(dp(2), 1f);
        subtitle.setPadding(0, dp(6), 0, 0);
        content.addView(subtitle);

        statusText = new TextView(this);
        statusText.setTextColor(colorAccentText);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setFont(statusText, Typeface.NORMAL);
        statusText.setPadding(dp(14), dp(12), dp(14), dp(12));
        statusText.setBackground(rounded(colorAccentSoft, dp(14), colorAccent, 0x33, dp(1)));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(14);
        statusText.setLayoutParams(statusParams);
        statusText.setVisibility(View.GONE);
        content.addView(statusText);

        content.addView(packsCard());

        TextView hint = new TextView(this);
        hint.setText(R.string.shaders_packs_hint);
        hint.setTextColor(colorTextSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        setFont(hint, Typeface.NORMAL);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(dp(6), dp(14), dp(6), 0);
        content.addView(hint);

        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private View packsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(colorSurface, dp(18), colorStroke, 0xFF, dp(1)));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setElevation(dp(1));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin = dp(16);
        card.setLayoutParams(cardParams);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView sectionTitle = new TextView(this);
        sectionTitle.setText(R.string.shaders_packs_title);
        sectionTitle.setTextColor(colorTextPrimary);
        sectionTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        setFont(sectionTitle, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sectionTitle.setLayoutParams(titleParams);
        header.addView(sectionTitle);

        packsCount = new TextView(this);
        packsCount.setTextColor(colorAccentText);
        packsCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        setFont(packsCount, Typeface.BOLD);
        packsCount.setBackground(rounded(colorAccentSoft, dp(999), 0, 0, 0));
        packsCount.setPadding(dp(9), dp(3), dp(9), dp(3));
        packsCount.setText("0");
        header.addView(packsCount);
        card.addView(header);

        MaterialButton importButton = actionButton(R.string.shaders_import, Action.PRIMARY, v -> startImport());
        importButton.setLayoutParams(heightParams(ViewGroup.LayoutParams.MATCH_PARENT, 46, 12));
        card.addView(importButton);

        packsContainer = new LinearLayout(this);
        packsContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(packsContainer);

        emptyState = new LinearLayout(this);
        emptyState.setOrientation(LinearLayout.VERTICAL);
        emptyState.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyState.setPadding(dp(12), dp(22), dp(12), dp(14));

        ImageView emptyIcon = new ImageView(this);
        emptyIcon.setImageResource(R.drawable.ic_ui_puzzle);
        emptyIcon.setImageTintList(ColorStateList.valueOf(colorTextSecondary));
        emptyIcon.setAlpha(0.6f);
        emptyState.addView(emptyIcon, new LinearLayout.LayoutParams(dp(32), dp(32)));

        TextView emptyText = new TextView(this);
        emptyText.setText(R.string.shaders_packs_empty);
        emptyText.setTextColor(colorTextSecondary);
        emptyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setFont(emptyText, Typeface.NORMAL);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyParams.topMargin = dp(10);
        emptyText.setLayoutParams(emptyParams);
        emptyState.addView(emptyText);
        card.addView(emptyState);

        return card;
    }

    private void refresh() {
        packsContainer.removeAllViews();
        List<ShaderPackStore.Pack> packs = store.list();
        packsCount.setText(String.valueOf(packs.size()));
        emptyState.setVisibility(packs.isEmpty() ? View.VISIBLE : View.GONE);
        for (ShaderPackStore.Pack pack : packs) packsContainer.addView(packRow(pack));
    }

    private View packRow(ShaderPackStore.Pack pack) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int rowFill = pack.enabled ? colorAccentSoft : colorDefault;
        int rowStroke = pack.enabled ? colorAccent : colorInner;
        row.setBackground(rounded(rowFill, dp(14), rowStroke, pack.enabled ? 0x66 : 0xFF, dp(1)));
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        row.setLayoutParams(params);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(pack.name);
        name.setTextColor(colorTextPrimary);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        setFont(name, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.setMarginEnd(dp(8));
        name.setLayoutParams(nameParams);
        top.addView(name);

        TextView chip = new TextView(this);
        chip.setText(pack.enabled ? R.string.shaders_pack_enabled : R.string.shaders_pack_disabled);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        setFont(chip, Typeface.NORMAL);
        chip.setTextColor(pack.enabled ? 0xFFFFFFFF : colorTextSecondary);
        chip.setBackground(rounded(pack.enabled ? colorAccent : colorDefault, dp(999), 0, 0, 0));
        chip.setPadding(dp(9), dp(3), dp(9), dp(3));
        top.addView(chip);
        row.addView(top);

        TextView detail = new TextView(this);
        detail.setText(android.text.format.Formatter.formatShortFileSize(this, pack.bytes));
        detail.setTextColor(colorTextSecondary);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        setFont(detail, Typeface.NORMAL);
        detail.setPadding(0, dp(4), 0, 0);
        row.addView(detail);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        if (!pack.archive) {
            MaterialButton toggle = actionButton(pack.enabled ? R.string.shaders_disable : R.string.shaders_enable,
                    pack.enabled ? Action.SECONDARY : Action.PRIMARY, v -> toggle(pack));
            toggle.setLayoutParams(weightParams(true));
            actions.addView(toggle);
        }
        MaterialButton delete = actionButton(R.string.shaders_delete, Action.DANGER, v -> delete(pack));
        delete.setLayoutParams(weightParams(false));
        actions.addView(delete);
        row.addView(actions);
        return row;
    }

    private enum Action { PRIMARY, SECONDARY, DANGER }

    private MaterialButton actionButton(int text, Action action, View.OnClickListener listener) {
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
        int fill;
        int label;
        if (action == Action.PRIMARY) {
            fill = colorAccent;
            label = 0xFFFFFFFF;
        } else if (action == Action.DANGER) {
            fill = colorDangerSoft;
            label = colorDanger;
        } else {
            fill = colorDefault;
            label = colorTextPrimary;
        }
        button.setBackgroundTintList(ColorStateList.valueOf(fill));
        button.setTextColor(label);
        button.setRippleColor(ColorStateList.valueOf(0x33FFFFFF));
        button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout.LayoutParams heightParams(int width, int heightDp, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                width, dp(heightDp));
        params.topMargin = dp(topMarginDp);
        return params;
    }

    private LinearLayout.LayoutParams weightParams(boolean withEndMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(42), 1f);
        params.topMargin = dp(12);
        if (withEndMargin) params.setMarginEnd(dp(8));
        return params;
    }

    private GradientDrawable rounded(int fill, int radius, int strokeColor, int strokeAlpha, int strokeWidth) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(radius);
        if (strokeWidth > 0) {
            background.setStroke(strokeWidth, withAlpha(strokeColor, strokeAlpha));
        }
        return background;
    }

    private int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private void toggle(ShaderPackStore.Pack pack) {
        io.execute(() -> {
            try {
                store.setEnabled(pack, !pack.enabled);
                runOnUiThread(this::refresh);
            } catch (Exception error) {
                runOnUiThread(() -> toast(getString(R.string.shaders_error, message(error))));
            }
        });
    }

    private void delete(ShaderPackStore.Pack pack) {
        io.execute(() -> {
            try {
                store.delete(pack);
                runOnUiThread(this::refresh);
            } catch (Exception error) {
                runOnUiThread(() -> toast(getString(R.string.shaders_error, message(error))));
            }
        });
    }

    private void startImport() {
        if (!store.hasInstance()) {
            toast(getString(R.string.shaders_no_instance));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        } catch (Exception error) {
            toast(getString(R.string.shaders_error, "No file picker"));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        String name = uri.getLastPathSegment();
        toast(getString(R.string.shaders_importing));
        io.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IllegalStateException("Cannot open the file");
                String folder = store.importZip(input, name);
                runOnUiThread(() -> {
                    refresh();
                    toast(getString(R.string.shaders_imported, folder));
                });
            } catch (Exception error) {
                runOnUiThread(() -> toast(getString(R.string.shaders_error, message(error))));
            }
        });
    }

    /** Installs LeviLamina and Arke for the instance when they are missing; Arke runs the packs. */
    private void ensureShadersReady() {
        if (version == null || !store.hasInstance()) return;
        io.execute(() -> {
            boolean leviLamina = leviLaminaInstalled();
            boolean arke = arkeInstalled();
            if (leviLamina && arke) return;

            Cancel cancel = new Cancel().withTimeout(PackageService.TASK_TIMEOUT_MS);
            if (!leviLamina) {
                runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_running)));
                String code;
                try {
                    code = LeviLamina.install(cancel, Listener.NONE, version, "");
                } catch (Exception error) {
                    String detail = message(error);
                    runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_failed, detail)));
                    return;
                }
                if (code != null && !code.isEmpty()) {
                    runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_failed, code)));
                    return;
                }
            }

            if (!arkeInstalled()) {
                runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_arke_running)));
                String code;
                try {
                    String arkeVersion = arkeVersion();
                    if (arkeVersion.isEmpty()) {
                        runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_arke_failed,
                                "No Android build for this device")));
                        return;
                    }
                    code = PackageService.get().installPackage(cancel, Listener.NONE, version, ARKE_ID, arkeVersion);
                } catch (Exception error) {
                    String detail = message(error);
                    runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_arke_failed, detail)));
                    return;
                }
                if (code != null && !code.isEmpty()) {
                    runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_arke_failed, code)));
                    return;
                }
            }
            if (isFinishing() || isDestroyed()) return;
            runOnUiThread(() -> showStatus(getString(R.string.shaders_setup_done)));
        });
    }

    /** The newest Arke version the catalogue lists for this device. */
    private String arkeVersion() throws PackageService.Failure {
        CatalogModels.Pkg pkg = Catalog.get().findPackage(new Cancel().withTimeout(PackageService.TASK_TIMEOUT_MS), ARKE_ID);
        CatalogModels.Variant variant = pkg.defaultVariant();
        if (variant == null) return "";
        List<String> candidates = new ArrayList<>();
        for (CatalogModels.PackageFile file : variant.sortedFiles()) {
            if (file.availability(PackageService.rid()) != CatalogModels.Availability.UNAVAILABLE) {
                candidates.add(file.version);
            }
        }
        return CatalogModels.Versions.pickTargetVersion(candidates);
    }

    /** True when the instance has LeviLamina, read from the package list it keeps. */
    private boolean leviLaminaInstalled() {
        InstalledPackages installed = installedPackages();
        if (installed != null && installed.leviLamina() != null) return true;
        return store.leviLaminaInstalled();
    }

    /** True when the instance has Arke, read from the package list it keeps. */
    private boolean arkeInstalled() {
        InstalledPackages installed = installedPackages();
        if (installed != null && installed.byId(ARKE_ID) != null) return true;
        return store.arkeInstalled();
    }

    private InstalledPackages installedPackages() {
        File modsDir = version == null ? null : version.modsDir;
        File instanceDir = modsDir == null ? null : modsDir.getParentFile();
        if (instanceDir != null
                && (new File(instanceDir, ".lip/state.json").isFile()
                || new File(instanceDir, "tooth_lock.json").isFile())) {
            try {
                return InstalledPackages.read(instanceDir);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void showStatus(String message) {
        if (isFinishing() || isDestroyed()) return;
        statusText.setText(message);
        statusText.setVisibility(View.VISIBLE);
    }

    private String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
