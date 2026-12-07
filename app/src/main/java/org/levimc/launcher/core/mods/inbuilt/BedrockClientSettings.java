package org.levimc.launcher.core.mods.inbuilt;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.levimc.launcher.core.content.OptionsEditor;
import org.levimc.launcher.core.content.nbt.NativeNbt;
import org.levimc.launcher.core.content.nbt.NbtDocument;
import org.levimc.launcher.core.content.nbt.NbtTag;
import org.levimc.launcher.core.content.world.WorldSession;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;
import org.levimc.launcher.util.LauncherStorage;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Applies the inbuilt modules that work through Minecraft's own settings files:
 * Fullbright writes the game's Brightness slider ({@code gfx_gamma} in {@code options.txt}) and
 * Show Coordinates writes the {@code showcoordinates} world rule into every world's
 * {@code level.dat}. Both run before Minecraft starts, keep the values the player had, and put
 * them back when the module is turned off, so nothing is faked with an overlay.
 */
public final class BedrockClientSettings {
    private static final String TAG = "BedrockClientSettings";

    private static final String PREFS_NAME = "inbuilt_bedrock_client_settings";
    private static final String KEY_FULLBRIGHT_SAVED = "fullbright_saved_gamma";
    private static final String KEY_FOV_SAVED = "fov_changer_saved_value";
    private static final String KEY_COORDINATES_SAVED = "coordinates_saved_worlds";

    private static final String GAMMA_KEY = "gfx_gamma";
    private static final String FOV_KEY = "gfx_field_of_view";
    private static final String DEFAULT_FOV = "60.000000";
    private static final String FULLBRIGHT_GAMMA = "1.000000";
    private static final String DEFAULT_GAMMA = "0.500000";

    private static final String SHOW_COORDINATES_KEY = "showcoordinates";
    private static final String WORLD_BACKUP_NAME = "level.dat.rabbit-backup";

    private BedrockClientSettings() {
    }

    /**
     * Runs during launch preparation, before the game process reads its settings.
     *
     * @return a short human readable summary when something changed, otherwise {@code null}
     */
    public static String applyForLaunch(Context context, String profileId, boolean versionIsolation) {
        if (context == null || profileId == null) return null;
        Context app = context.getApplicationContext();
        InbuiltModManager manager = InbuiltModManager.getInstance(app);
        boolean fullbright = manager.resolveInbuiltModEnabled(ModIds.FULLBRIGHT, false);
        boolean coordinates = manager.resolveInbuiltModEnabled(ModIds.SHOW_COORDINATES, false);
        boolean fovChanger = manager.resolveInbuiltModEnabled(ModIds.FOV_CHANGER, false);

        List<File> gameDataDirs = resolveGameDataDirs(app, profileId, versionIsolation);
        List<String> notes = new ArrayList<>();
        applyFullbright(app, fullbright, gameDataDirs, notes);
        applyCoordinates(app, coordinates, gameDataDirs, notes);
        applyFovChanger(app, fovChanger, manager, gameDataDirs, notes);
        if (notes.isEmpty()) return null;
        String summary = android.text.TextUtils.join(" | ", notes);
        Log.i(TAG, summary);
        return summary;
    }

    private static List<File> resolveGameDataDirs(Context context, String profileId, boolean versionIsolation) {
        Set<File> dirs = new LinkedHashSet<>();
        dirs.add(LauncherStorage.getStorageGameDataDir(context, profileId, versionIsolation, false));
        dirs.add(LauncherStorage.getStorageGameDataDir(context, profileId, versionIsolation, true));
        List<File> result = new ArrayList<>();
        for (File dir : dirs) {
            if (dir != null) result.add(dir);
        }
        return result;
    }

    private static File findOptionsFile(List<File> gameDataDirs) {
        for (File dir : gameDataDirs) {
            File options = new File(new File(dir, "minecraftpe"), "options.txt");
            if (options.isFile()) return options;
        }
        return null;
    }

    private static void applyFullbright(Context context, boolean enabled,
                                        List<File> gameDataDirs, List<String> notes) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean hasSavedValue = prefs.contains(KEY_FULLBRIGHT_SAVED);
        if (!enabled && !hasSavedValue) return;

        File optionsFile = findOptionsFile(gameDataDirs);
        if (optionsFile == null) {
            if (enabled) notes.add("Fullbright waits for options.txt; start Minecraft once");
            return;
        }

        try {
            OptionsEditor editor = new OptionsEditor(optionsFile);
            editor.load();
            String current = editor.getValue(GAMMA_KEY);
            if (enabled) {
                if (FULLBRIGHT_GAMMA.equals(current)) return;
                if (!hasSavedValue) {
                    prefs.edit()
                            .putString(KEY_FULLBRIGHT_SAVED,
                                    current == null || current.isEmpty() ? DEFAULT_GAMMA : current)
                            .apply();
                }
                editor.setValue(GAMMA_KEY, FULLBRIGHT_GAMMA);
                editor.save();
                notes.add("Fullbright on (gfx_gamma " + FULLBRIGHT_GAMMA + ")");
            } else {
                String saved = prefs.getString(KEY_FULLBRIGHT_SAVED, DEFAULT_GAMMA);
                String restored = saved == null || saved.isEmpty() ? DEFAULT_GAMMA : saved;
                if (!restored.equals(current)) {
                    editor.setValue(GAMMA_KEY, restored);
                    editor.save();
                    notes.add("Fullbright off (gfx_gamma restored to " + restored + ")");
                }
                prefs.edit().remove(KEY_FULLBRIGHT_SAVED).apply();
            }
        } catch (Exception error) {
            Log.w(TAG, "Unable to update options.txt", error);
            notes.add("Fullbright failed: " + error.getMessage());
        }
    }

    private static void applyFovChanger(Context context, boolean enabled, InbuiltModManager manager,
                                        List<File> gameDataDirs, List<String> notes) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean hasSavedValue = prefs.contains(KEY_FOV_SAVED);
        if (!enabled && !hasSavedValue) return;

        File optionsFile = findOptionsFile(gameDataDirs);
        if (optionsFile == null) {
            if (enabled) notes.add("FOV Changer waits for options.txt; start Minecraft once");
            return;
        }

        try {
            OptionsEditor editor = new OptionsEditor(optionsFile);
            editor.load();
            String current = editor.getValue(FOV_KEY);
            if (enabled) {
                String target = String.format(Locale.US, "%.6f", (float) manager.getFovChangerValue());
                if (target.equals(current)) return;
                if (!hasSavedValue) {
                    prefs.edit()
                            .putString(KEY_FOV_SAVED,
                                    current == null || current.isEmpty() ? DEFAULT_FOV : current)
                            .apply();
                }
                editor.setValue(FOV_KEY, target);
                editor.save();
                notes.add("FOV Changer on (" + FOV_KEY + " " + target + ")");
            } else {
                String saved = prefs.getString(KEY_FOV_SAVED, DEFAULT_FOV);
                String restored = saved == null || saved.isEmpty() ? DEFAULT_FOV : saved;
                if (!restored.equals(current)) {
                    editor.setValue(FOV_KEY, restored);
                    editor.save();
                    notes.add("FOV Changer off (" + FOV_KEY + " restored to " + restored + ")");
                }
                prefs.edit().remove(KEY_FOV_SAVED).apply();
            }
        } catch (Exception error) {
            Log.w(TAG, "Unable to update options.txt for FOV", error);
            notes.add("FOV Changer failed: " + error.getMessage());
        }
    }

    private static void applyCoordinates(Context context, boolean enabled,
                                         List<File> gameDataDirs, List<String> notes) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject saved = readSavedWorlds(prefs);
        if (!enabled && saved.length() == 0) return;

        int changed = 0;
        for (File dir : gameDataDirs) {
            File worlds = new File(dir, "minecraftWorlds");
            File[] children = worlds.listFiles(File::isDirectory);
            if (children == null) continue;
            for (File world : children) {
                File levelDat = new File(world, "level.dat");
                if (!levelDat.isFile()) continue;
                String key = world.getAbsolutePath();
                try {
                    if (enabled) {
                        NbtDocument document = NativeNbt.read(levelDat, NativeNbt.LEVEL_DAT);
                        NbtTag tag = document.root.getTag(SHOW_COORDINATES_KEY);
                        boolean byteTag = tag != null && tag.getType() == NbtTag.TAG_BYTE;
                        int existing = byteTag ? tag.getByte() : -1;
                        if (existing == 1) continue;
                        // Keep one untouched copy of the world header before the first edit so the
                        // player can recover it by hand even if the preference record is lost.
                        ensureWorldBackup(levelDat);
                        if (!saved.has(key)) {
                            saved.put(key, byteTag ? (Object) existing : JSONObject.NULL);
                        }
                        if (byteTag) {
                            tag.setValue((byte) 1);
                        } else {
                            document.root.putTag(SHOW_COORDINATES_KEY,
                                    new NbtTag(NbtTag.TAG_BYTE, SHOW_COORDINATES_KEY, (byte) 1));
                        }
                        WorldSession.atomic(levelDat, document.encode());
                        changed++;
                    } else if (saved.has(key)) {
                        NbtDocument document = NativeNbt.read(levelDat, NativeNbt.LEVEL_DAT);
                        NbtTag tag = document.root.getTag(SHOW_COORDINATES_KEY);
                        if (tag == null || tag.getType() != NbtTag.TAG_BYTE) {
                            saved.remove(key);
                            continue;
                        }
                        Object previous = saved.get(key);
                        if (previous == JSONObject.NULL) {
                            document.root.getCompound().remove(SHOW_COORDINATES_KEY);
                        } else if (previous instanceof Number) {
                            tag.setValue((byte) ((Number) previous).intValue());
                        }
                        WorldSession.atomic(levelDat, document.encode());
                        saved.remove(key);
                        changed++;
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "Unable to update " + levelDat.getAbsolutePath(), error);
                }
            }
        }

        writeSavedWorlds(prefs, saved);
        if (changed > 0) {
            notes.add(enabled
                    ? "Show Coordinates on in " + changed + " world(s)"
                    : "Show Coordinates restored in " + changed + " world(s)");
        }
    }

    /** Copies {@code level.dat} once, before the game rule is changed by this module. */
    private static void ensureWorldBackup(File levelDat) throws java.io.IOException {
        File backup = new File(levelDat.getParentFile(), WORLD_BACKUP_NAME);
        if (backup.isFile()) return;
        byte[] source = java.nio.file.Files.readAllBytes(levelDat.toPath());
        WorldSession.atomic(backup, source);
    }

    private static JSONObject readSavedWorlds(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_COORDINATES_SAVED, "");
        if (raw == null || raw.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (JSONException error) {
            Log.w(TAG, "Discarding unreadable saved world settings", error);
            return new JSONObject();
        }
    }

    private static void writeSavedWorlds(SharedPreferences prefs, JSONObject saved) {
        prefs.edit().putString(KEY_COORDINATES_SAVED, saved.toString()).apply();
    }
}
