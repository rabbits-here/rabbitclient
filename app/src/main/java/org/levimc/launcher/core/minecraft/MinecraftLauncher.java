package org.levimc.launcher.core.minecraft;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.widget.Toast;

import org.levimc.launcher.R;
import org.levimc.launcher.core.versions.GameVersion;
import org.levimc.launcher.core.versions.InstalledBedrockPackages;
import org.levimc.launcher.util.LauncherStorage;
import org.levimc.launcher.util.LauncherBackgroundController;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;

public class MinecraftLauncher {
    private static final String TAG = "MinecraftLauncher";
    private final Context context;
    public static final String MC_PACKAGE_NAME = "com.mojang.minecraftpe";
    public static final String EXTRA_MOD_MENU_ENABLED = "org.levimc.launcher.extra.MOD_MENU_ENABLED";
    public static final String EXTRA_GAME_VERSION = "org.levimc.launcher.extra.GAME_VERSION";
    public static final String EXTRA_GAME_PACKAGE_NAME = "org.levimc.launcher.extra.GAME_PACKAGE_NAME";
    public static final String EXTRA_STORAGE_PROFILE_ID = "org.levimc.launcher.extra.STORAGE_PROFILE_ID";
    public static final String EXTRA_STORAGE_FILES_DIR = "org.levimc.launcher.extra.STORAGE_FILES_DIR";
    public static final String EXTRA_STORAGE_EXTERNAL_FILES_DIR = "org.levimc.launcher.extra.STORAGE_EXTERNAL_FILES_DIR";
    public static final String EXTRA_STORAGE_DATA_DIR = "org.levimc.launcher.extra.STORAGE_DATA_DIR";
    public static final String EXTRA_STORAGE_CACHE_DIR = "org.levimc.launcher.extra.STORAGE_CACHE_DIR";

    public interface LaunchCallback {
        void onLaunchStarted();
        void onLaunchFailed(Exception e);
    }

    public MinecraftLauncher(Context context) {
        this.context = context;
    }

    public static String abiToSystemLibDir(String abi) {
        if ("arm64-v8a".equals(abi)) return "arm64";
        if ("armeabi-v7a".equals(abi)) return "arm";
        return abi;
    }

    public static File getRuntimeLibDir(Context context, String profileId) {
        return new File(context.getFilesDir(), "minecraft_libs/" + LauncherStorage.sanitizeProfileId(profileId));
    }

    public static String getRuntimeAbi() {
        String[] supported = android.os.Process.is64Bit()
                ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS;
        if (supported.length == 0) {
            throw new IllegalStateException("No ABI matches the launcher process");
        }
        return supported[0];
    }

    public static File getRuntimeLibAbiDir(Context context, String profileId, String abi) {
        return new File(getRuntimeLibDir(context, profileId), abiToSystemLibDir(abi));
    }

    public ApplicationInfo createFakeApplicationInfo(GameVersion version, String packageName) {
        ApplicationInfo fakeInfo = new ApplicationInfo();
        File apkFile = new File(version.versionDir, "base.apk.levi");
        fakeInfo.sourceDir = apkFile.getAbsolutePath();
        fakeInfo.publicSourceDir = fakeInfo.sourceDir;
        File dstLibDir = getRuntimeLibAbiDir(context, getRuntimeProfileId(version), getRuntimeAbi());
        fakeInfo.nativeLibraryDir = dstLibDir.getAbsolutePath();
        fakeInfo.packageName = packageName;
        fakeInfo.dataDir = LauncherStorage.getProfileDataRoot(context, getStorageProfileId(version)).getAbsolutePath();

        File splitsFolder = new File(version.versionDir, "splits");
        if (splitsFolder.exists() && splitsFolder.isDirectory()) {
            File[] splits = splitsFolder.listFiles();
            if (splits != null) {
                ArrayList<String> splitPathList = new ArrayList<>();
                for (File f : splits) {
                    if (f.isFile() && f.getName().endsWith(".apk.levi")) {
                        splitPathList.add(f.getAbsolutePath());
                    }
                }
                if (!splitPathList.isEmpty()) {
                    java.util.Collections.sort(splitPathList);
                    fakeInfo.splitSourceDirs = splitPathList.toArray(new String[0]);
                    fakeInfo.splitPublicSourceDirs = fakeInfo.splitSourceDirs;
                }
            }
        }
        return fakeInfo;
    }

    public void launch(Intent sourceIntent, GameVersion version) {
        launch(sourceIntent, version, null);
    }

    public void launch(Intent sourceIntent, GameVersion version, LaunchCallback callback) {
        Activity activity = (Activity) context;

        try {
            if (version == null) {
                Log.e(TAG, "Launch denied: no installed Minecraft version");
                activity.runOnUiThread(() -> showNotInstalledDialog(
                        activity, activity.getString(R.string.minecraft_not_installed_required)));
                notifyLaunchFailed(callback, new IllegalStateException("Minecraft is not installed"));
                return;
            }

            if (version.needsRepair) {
                activity.runOnUiThread(() ->
                        org.levimc.launcher.core.versions.VersionManager.attemptRepairLibs(activity, version)
                );
                notifyLaunchFailed(callback, new IllegalStateException("Selected version needs repair"));
                return;
            }

            activity.runOnUiThread(() -> {
                try {
                    InstalledBedrockPackages.Support support = evaluateLaunchSupport(version);
                    if (!InstalledBedrockPackages.isLaunchable(support)) {
                        String reason = InstalledBedrockPackages.supportMessage(support);
                        Log.w(TAG, "Launch denied for " + describePackage(version) + ": " + support + " (" + reason + ")");
                        if (support == InstalledBedrockPackages.Support.PACKAGE_MISSING) {
                            // Minecraft is not installed (any more): say exactly that.
                            showNotInstalledDialog(activity,
                                    activity.getString(R.string.minecraft_not_installed_required));
                        } else {
                            new org.levimc.launcher.ui.dialogs.CustomAlertDialog(activity)
                                    .setTitleText(activity.getString(R.string.minecraft_installation_unavailable_title))
                                    .setMessage(activity.getString(R.string.minecraft_unsupported_build_message,
                                            describePackage(version), reason))
                                    .setPositiveButton(activity.getString(R.string.dialog_positive_ok), null)
                                    .show();
                        }
                        notifyLaunchFailed(callback, new IllegalStateException(
                                "Selected Minecraft package cannot be launched: " + reason));
                        return;
                    }
                    launchMinecraftActivity(sourceIntent, version, false);
                    notifyLaunchStarted(callback);
                } catch (Exception e) {
                    LauncherBackgroundController.launchFailed(activity);
                    Log.e(TAG, "Launch failed: " + e.getMessage(), e);
                    showLaunchErrorOnUi("Launch failed: " + e.getMessage());
                    notifyLaunchFailed(callback, e);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Launch failed: " + e.getMessage(), e);
            showLaunchErrorOnUi("Launch failed: " + e.getMessage());
            notifyLaunchFailed(callback, e);
        }
    }

    /**
     * Preflight for the exact package the user selected. An installed version is only launchable when
     * that same package is installed and exposed by Android; Rabbit Client never falls back to a
     * different installed Bedrock build. This does not authenticate a Microsoft account, grant a
     * license, or bypass server-side checks performed by Minecraft.
     */
    private InstalledBedrockPackages.Support evaluateLaunchSupport(GameVersion version) {
        if (version == null) return InstalledBedrockPackages.Support.PACKAGE_MISSING;

        if (!version.isInstalled) {
            File importedApk = version.versionDir == null
                    ? null : new File(version.versionDir, "base.apk.levi");
            return importedApk != null && importedApk.isFile() && importedApk.length() > 0
                    ? InstalledBedrockPackages.Support.READY
                    : InstalledBedrockPackages.Support.NO_GAME_SOURCE;
        }

        String packageName = version.packageName == null ? "" : version.packageName.trim();
        if (!InstalledBedrockPackages.isBedrockPackageName(packageName)) {
            return InstalledBedrockPackages.Support.NO_GAME_SOURCE;
        }

        android.content.pm.ApplicationInfo info;
        try {
            info = context.getPackageManager().getApplicationInfo(packageName, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return InstalledBedrockPackages.Support.PACKAGE_MISSING;
        } catch (RuntimeException ignored) {
            return InstalledBedrockPackages.Support.NO_GAME_SOURCE;
        }

        boolean hasSource = info.sourceDir != null && !info.sourceDir.isEmpty()
                && new File(info.sourceDir).isFile();
        boolean hasNativeLibraries = info.nativeLibraryDir != null
                && new File(info.nativeLibraryDir).isDirectory()
                && hasSoFiles(new File(info.nativeLibraryDir));
        String deviceAbi;
        try {
            deviceAbi = getRuntimeAbi();
        } catch (RuntimeException ignored) {
            deviceAbi = "";
        }
        InstalledBedrockPackages.Installed recorded = new InstalledBedrockPackages.Installed(
                packageName,
                version.versionCode,
                packageName,
                resolvePackageAbi(info.nativeLibraryDir, info.sourceDir, deviceAbi),
                info.enabled,
                true,
                hasSource,
                hasNativeLibraries);
        return InstalledBedrockPackages.supportOf(recorded, deviceAbi);
    }

    /** ABI the package's native libraries were installed for, or "" when it cannot be established. */
    private static String resolvePackageAbi(String nativeLibDir, String sourceDir, String deviceAbi) {
        String fromDir = inferNativeAbi(nativeLibDir);
        if (!fromDir.isEmpty()) return fromDir;
        // Some install layouts do not put the ABI in the native library path: ask the APK itself.
        String device = deviceAbi == null ? "" : deviceAbi.trim();
        if (device.isEmpty() || sourceDir == null || sourceDir.isEmpty()) return "";
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(sourceDir)) {
            if (zip.getEntry("lib/" + device + "/libminecraftpe.so") != null) return device;
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String inferNativeAbi(String nativeLibDir) {
        if (nativeLibDir == null) return "";
        String dir = nativeLibDir.toLowerCase(java.util.Locale.ROOT);
        if (dir.contains("arm64")) return "arm64-v8a";
        if (dir.contains("armeabi") || dir.endsWith("/arm") || dir.contains("/arm/")) {
            return "armeabi-v7a";
        }
        if (dir.contains("x86_64")) return "x86_64";
        if (dir.contains("x86")) return "x86";
        return "";
    }

    private static boolean hasSoFiles(File nativeLibDir) {
        File[] files = nativeLibDir.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (file.getName().endsWith(".so")) return true;
        }
        return false;
    }

    private static String describePackage(GameVersion version) {
        if (version == null) return MC_PACKAGE_NAME;
        if (version.packageName != null && !version.packageName.trim().isEmpty()) {
            return version.packageName.trim();
        }
        return version.directoryName == null ? MC_PACKAGE_NAME : version.directoryName;
    }

    private static void showNotInstalledDialog(Activity activity, String message) {
        new org.levimc.launcher.ui.dialogs.CustomAlertDialog(activity)
                .setTitleText(activity.getString(org.levimc.launcher.R.string.minecraft_not_installed_title))
                .setMessage(message)
                .setPositiveButton(activity.getString(org.levimc.launcher.R.string.dialog_positive_ok), null)
                .show();
    }

    public static String getStorageProfileId(GameVersion version) {
        if (version == null) return LauncherStorage.INSTALLED_MINECRAFT_PROFILE_ID;
        if (version.isInstalled) return LauncherStorage.INSTALLED_MINECRAFT_PROFILE_ID;
        return LauncherStorage.sanitizeProfileId(version.directoryName);
    }

    /**
     * Profile used for the runtime library cache. Installed builds are keyed by package name so the
     * official build and a Preview or local build cannot load each other's native libraries, while
     * installed game data keeps using the shared installed profile.
     */
    public static String getRuntimeProfileId(GameVersion version) {
        if (version == null) return LauncherStorage.INSTALLED_MINECRAFT_PROFILE_ID;
        if (version.isInstalled) {
            String packageName = version.packageName == null || version.packageName.trim().isEmpty()
                    ? MC_PACKAGE_NAME : version.packageName.trim();
            return LauncherStorage.sanitizeProfileId(packageName);
        }
        return getStorageProfileId(version);
    }

    private void fillIntentWithStoragePaths(Intent sourceIntent, GameVersion version) {
        String profileId = getStorageProfileId(version);
        boolean versionIsolation = version.versionIsolation;

        File filesDir = LauncherStorage.getStorageFilesRoot(context, profileId, versionIsolation, false);
        File externalFilesDir = LauncherStorage.getStorageFilesRoot(context, profileId, versionIsolation, true);
        File dataDir = LauncherStorage.getStorageDataRoot(context, profileId, versionIsolation);
        File cacheDir = LauncherStorage.getStorageCacheRoot(context, profileId, versionIsolation);

        sourceIntent.putExtra("MC_PATH", version.versionDir == null ? "" : version.versionDir.getAbsolutePath());
        sourceIntent.putExtra("IS_INSTALLED", version.isInstalled);
        sourceIntent.putExtra("VERSION_ISOLATION", versionIsolation);
        sourceIntent.putExtra(EXTRA_STORAGE_PROFILE_ID, profileId);
        sourceIntent.putExtra(EXTRA_STORAGE_FILES_DIR, filesDir.getAbsolutePath());
        sourceIntent.putExtra(EXTRA_STORAGE_EXTERNAL_FILES_DIR, externalFilesDir.getAbsolutePath());
        sourceIntent.putExtra(EXTRA_STORAGE_DATA_DIR, dataDir.getAbsolutePath());
        sourceIntent.putExtra(EXTRA_STORAGE_CACHE_DIR, cacheDir.getAbsolutePath());
    }

    private void launchMinecraftActivity(Intent sourceIntent, GameVersion version, boolean modsEnabled) {
        Activity activity = (Activity) context;

        Intent launchIntent = sourceIntent == null ? new Intent() : new Intent(sourceIntent);
        LaunchTrace trace = LaunchTrace.ensure(launchIntent);
        trace.mark("Building MinecraftLoadingActivity intent");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            launchIntent.putExtra("DISABLE_SPLASH_SCREEN", true);
        }
        fillIntentWithStoragePaths(launchIntent, version);
        launchIntent.setClass(context, MinecraftLoadingActivity.class);
        launchIntent.putExtra(EXTRA_GAME_VERSION, version);
        launchIntent.putExtra(EXTRA_GAME_PACKAGE_NAME,
                version.packageName == null || version.packageName.isEmpty()
                        ? MC_PACKAGE_NAME : version.packageName);
        launchIntent.putExtra("MODS_ENABLED", modsEnabled);
        launchIntent.putExtra("MINECRAFT_VERSION", version.versionCode);
        launchIntent.putExtra("MINECRAFT_VERSION_DIR", version.directoryName);
        launchIntent.putExtra("LAUNCH_VERTICALLY", version.launchVertically);
        launchIntent.putExtra(EXTRA_MOD_MENU_ENABLED,
                org.levimc.launcher.core.versions.VersionManager.get(context).isInstanceModMenuEnabled(version));
        launchIntent.putExtra("VERSION_ISOLATION", version.versionIsolation);
        launchIntent.removeExtra("LAUNCH_WITH_URI");

        LauncherBackgroundController.suspendForMinecraft();
        activity.startActivity(launchIntent);
        activity.overridePendingTransition(R.anim.fade_in, R.anim.fade_out);
        trace.mark("MinecraftLoadingActivity startActivity called");
    }

    private void showLaunchErrorOnUi(String message) {
        Activity activity = (Activity) context;
        activity.runOnUiThread(() -> Toast.makeText(
                activity, activity.getString(R.string.dialog_message_launch_failed, message), Toast.LENGTH_LONG).show()
        );
    }

    private void notifyLaunchStarted(LaunchCallback callback) {
        if (callback != null) {
            callback.onLaunchStarted();
        }
    }

    private void notifyLaunchFailed(LaunchCallback callback, Exception e) {
        if (callback != null) {
            callback.onLaunchFailed(e);
        }
    }
}
