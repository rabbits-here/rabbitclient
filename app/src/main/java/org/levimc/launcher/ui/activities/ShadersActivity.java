package org.levimc.launcher.ui.activities;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
    private static final int CARD_FILL = 0xCC131922;
    private static final int CARD_STROKE = 0x33FFFFFF;
    private static final int TEXT_PRIMARY = 0xFFF4F7FB;
    private static final int TEXT_SECONDARY = 0xFF9AA6B4;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ShaderPackStore store;
    private GameVersion version;
    private LinearLayout packsContainer;
    private TextView packsEmpty;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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

    private View buildUi() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(22);
        content.setPadding(padding, padding, padding, padding);

        TextView title = new TextView(this);
        title.setText(R.string.shaders_title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        content.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.shaders_subtitle);
        subtitle.setTextColor(TEXT_SECONDARY);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setPadding(0, dp(2), 0, dp(12));
        content.addView(subtitle);

        content.addView(packsCard());

        statusText = new TextView(this);
        statusText.setTextColor(TEXT_SECONDARY);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setPadding(dp(4), dp(10), dp(4), dp(4));
        statusText.setVisibility(View.GONE);
        content.addView(statusText);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.setBackgroundColor(0xFF0A0D12);
        return scroll;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xCC1A2230, CARD_FILL});
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), CARD_STROKE);
        card.setBackground(background);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(12);
        card.setLayoutParams(params);
        return card;
    }

    private View packsCard() {
        LinearLayout card = card();

        Button importButton = pillButton(R.string.shaders_import, v -> startImport());
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, 0, 0, dp(6));
        row.addView(importButton, weightParams());
        card.addView(row);

        packsContainer = new LinearLayout(this);
        packsContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(packsContainer);

        packsEmpty = body(getString(R.string.shaders_packs_empty));
        packsEmpty.setPadding(0, dp(8), 0, 0);
        card.addView(packsEmpty);
        return card;
    }

    private TextView body(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(TEXT_SECONDARY);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        view.setLineSpacing(dp(3), 1f);
        return view;
    }

    private Button pillButton(int text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(TEXT_PRIMARY);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(12));
        background.setColor(0x33FFFFFF);
        background.setStroke(dp(1), 0x33FFFFFF);
        button.setBackground(background);
        button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMarginEnd(dp(8));
        return params;
    }

    private void refresh() {
        packsContainer.removeAllViews();
        List<ShaderPackStore.Pack> packs = store.list();
        packsEmpty.setVisibility(packs.isEmpty() ? View.VISIBLE : View.GONE);
        for (ShaderPackStore.Pack pack : packs) packsContainer.addView(packRow(pack));
    }

    private View packRow(ShaderPackStore.Pack pack) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(14));
        background.setColor(pack.enabled ? 0x3314B8A6 : 0x1AFFFFFF);
        background.setStroke(dp(1), pack.enabled ? 0x5514B8A6 : 0x22FFFFFF);
        row.setBackground(background);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        row.setLayoutParams(params);

        TextView name = new TextView(this);
        name.setText(pack.name);
        name.setTextColor(TEXT_PRIMARY);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name);

        TextView detail = new TextView(this);
        detail.setText(getString(R.string.shaders_pack_state,
                getString(pack.enabled ? R.string.shaders_pack_enabled : R.string.shaders_pack_disabled),
                android.text.format.Formatter.formatShortFileSize(this, pack.bytes)));
        detail.setTextColor(TEXT_SECONDARY);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        detail.setPadding(0, dp(2), 0, dp(6));
        row.addView(detail);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        if (!pack.archive) {
            Button toggle = pillButton(pack.enabled ? R.string.shaders_disable : R.string.shaders_enable,
                    v -> toggle(pack));
            actions.addView(toggle, weightParams());
        }
        Button delete = pillButton(R.string.shaders_delete, v -> delete(pack));
        actions.addView(delete, weightParams());
        row.addView(actions);
        return row;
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
