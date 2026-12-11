package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Launcher-side tools that need no game data: a screenshot gallery, the Mod Menu theme picker,
 * ready-made module presets and a diagnostics report. Every action here reads real launcher
 * state and changes a real setting.
 */
public final class LauncherTools {
    private static final String FOLDER = "Rabbit Client";
    private static final String PREFS = "launcher_tools";
    private static final String KEY_LAST_PRESET = "last_preset";

    private static final String[][] PRESETS = {
            {ModIds.ZOOM, ModIds.AUTO_SPRINT, ModIds.CUSTOM_CROSSHAIR, ModIds.CPS_DISPLAY,
                    ModIds.FPS_DISPLAY, ModIds.SNAPLOOK},
            {ModIds.SYSTEM_INFO, ModIds.DIRECTION_HUD, ModIds.STOPWATCH, ModIds.SCREENSHOT},
            {ModIds.CAMERA_PERSPECTIVE, ModIds.ZOOM, ModIds.HOTBAR_SLOT},
            {ModIds.FPS_DISPLAY, ModIds.SYSTEM_INFO, ModIds.PING_DISPLAY}
    };

    private LauncherTools() {
    }

    private static final class Shot {
        final String name;
        final Uri uri;

        Shot(String name, Uri uri) {
            this.name = name;
            this.uri = uri;
        }
    }

    public static void showGallery(Activity activity, View anchor) {
        List<Shot> shots = loadScreenshots(activity);
        if (shots.isEmpty()) {
            Toast.makeText(activity, R.string.launcher_tools_gallery_empty, Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[shots.size()];
        for (int i = 0; i < shots.size(); i++) labels[i] = shots.get(i).name;
        ModMenuDialogs.choices(anchor(activity, anchor),
                activity.getString(R.string.launcher_tools_gallery_title), labels, -1, null,
                index -> openScreenshot(activity, shots.get(index).uri));
    }

    public static void showThemes(Activity activity, View anchor) {
        String[] presets = ModMenuTheme.PRESETS;
        int current = new ModMenuPreferences(activity).palette();
        ModMenuDialogs.choices(anchor(activity, anchor),
                activity.getString(R.string.launcher_tools_themes_title), presets, current, null,
                index -> {
                    new ModMenuPreferences(activity).put("palette", index);
                    Toast.makeText(activity,
                            activity.getString(R.string.launcher_tools_theme_applied, presets[index]),
                            Toast.LENGTH_SHORT).show();
                });
    }

    public static void showPresets(Activity activity, View anchor) {
        final String[] labels = {
                activity.getString(R.string.launcher_tools_preset_pvp),
                activity.getString(R.string.launcher_tools_preset_survival),
                activity.getString(R.string.launcher_tools_preset_building),
                activity.getString(R.string.launcher_tools_preset_performance)
        };
        int current = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_LAST_PRESET, -1);
        ModMenuDialogs.choices(anchor(activity, anchor),
                activity.getString(R.string.launcher_tools_presets_title), labels, current, null,
                index -> applyPreset(activity, index, labels[index]));
    }

    public static void showDiagnostics(Activity activity, View anchor) {
        ModMenuDialogs.info(anchor(activity, anchor),
                activity.getString(R.string.launcher_tools_diagnostics_title),
                diagnosticsReport(activity), null);
    }

    public static void previewNotification(Activity activity) {
        InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
        if (manager != null && manager.showNotificationPreview()) return;
        Toast.makeText(activity, R.string.launcher_tools_notification_preview_failed,
                Toast.LENGTH_SHORT).show();
    }

    private static void applyPreset(Activity activity, int index, String label) {
        if (index < 0 || index >= PRESETS.length) return;
        InbuiltModManager manager = InbuiltModManager.getInstance(activity);
        InbuiltOverlayManager overlays = InbuiltOverlayManager.getInstance();
        Set<String> wanted = new HashSet<>(Arrays.asList(PRESETS[index]));
        Set<String> all = new HashSet<>();
        for (String[] preset : PRESETS) all.addAll(Arrays.asList(preset));
        for (String modId : all) {
            boolean enabled = wanted.contains(modId);
            manager.setInbuiltModEnabled(modId, enabled);
            if (overlays != null && overlays.isModActive(modId) != enabled) {
                overlays.handleModToggle(modId, enabled);
            }
        }
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_LAST_PRESET, index).apply();
        Toast.makeText(activity, activity.getString(R.string.launcher_tools_preset_applied, label),
                Toast.LENGTH_SHORT).show();
    }

    private static String diagnosticsReport(Activity activity) {
        StringBuilder text = new StringBuilder();
        try {
            android.content.pm.PackageInfo info = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0);
            text.append(activity.getString(R.string.launcher_tools_report_version,
                    info.versionName, info.versionCode)).append('\n');
        } catch (Exception ignored) {
            text.append(activity.getString(R.string.launcher_tools_report_version, "?", 0)).append('\n');
        }
        text.append(activity.getString(R.string.launcher_tools_report_android,
                Build.VERSION.RELEASE, Build.MANUFACTURER, Build.MODEL)).append('\n');

        Runtime runtime = Runtime.getRuntime();
        long usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
        long maxMb = runtime.maxMemory() / (1024L * 1024L);
        text.append(activity.getString(R.string.launcher_tools_report_memory, usedMb, maxMb)).append('\n');

        InbuiltOverlayManager overlays = InbuiltOverlayManager.getInstance();
        text.append(activity.getString(R.string.launcher_tools_report_modules,
                overlays != null ? overlays.getActiveModCount() : 0)).append('\n');

        InbuiltModManager manager = InbuiltModManager.getInstance(activity);
        text.append(activity.getString(R.string.launcher_tools_report_notifications,
                activity.getString(manager.isNotificationsEnabled()
                        ? R.string.launcher_tools_on : R.string.launcher_tools_off))).append('\n');

        int palette = Math.max(0, Math.min(ModMenuTheme.PRESETS.length - 1,
                new ModMenuPreferences(activity).palette()));
        text.append(activity.getString(R.string.launcher_tools_report_theme,
                ModMenuTheme.PRESETS[palette])).append('\n');

        text.append(activity.getString(R.string.launcher_tools_report_screenshots,
                loadScreenshots(activity).size()));
        return text.toString();
    }

    private static View anchor(Activity activity, View anchor) {
        return anchor != null ? anchor : activity.getWindow().getDecorView();
    }

    private static List<Shot> loadScreenshots(Activity activity) {
        List<Shot> shots = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = activity.getContentResolver();
            String[] projection = {
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME
            };
            String selection = MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?";
            String[] args = {"%" + FOLDER + "%"};
            try (Cursor cursor = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection, selection, args, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
                if (cursor != null) {
                    int idColumn = cursor.getColumnIndex(MediaStore.Images.Media._ID);
                    int nameColumn = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
                    while (cursor.moveToNext() && shots.size() < 100) {
                        long id = idColumn >= 0 ? cursor.getLong(idColumn) : -1L;
                        if (id < 0) continue;
                        String name = nameColumn >= 0 ? cursor.getString(nameColumn) : null;
                        if (name == null || name.isEmpty()) name = "Rabbit_" + id + ".png";
                        Uri uri = android.content.ContentUris.withAppendedId(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                        shots.add(new Shot(name, uri));
                    }
                    return shots;
                }
            } catch (Exception ignored) {
            }
        }

        File directory = rabbitPicturesFolder(activity);
        File[] files = directory != null ? directory.listFiles() : null;
        if (files == null) return shots;
        Arrays.sort(files, (left, right) -> Long.compare(right.lastModified(), left.lastModified()));
        for (File file : files) {
            if (shots.size() >= 100) break;
            if (!file.isFile() || !file.getName().toLowerCase(java.util.Locale.US).endsWith(".png")) continue;
            try {
                Uri uri = FileProvider.getUriForFile(activity,
                        activity.getPackageName() + ".fileprovider", file);
                shots.add(new Shot(file.getName(), uri));
            } catch (Exception ignored) {
            }
        }
        return shots;
    }

    private static File rabbitPicturesFolder(Activity activity) {
        File pictures = activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        return pictures == null ? null : new File(pictures, FOLDER);
    }

    private static void openScreenshot(Activity activity, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(intent);
        } catch (Exception error) {
            Toast.makeText(activity, R.string.launcher_tools_gallery_open_failed,
                    Toast.LENGTH_LONG).show();
        }
    }
}
