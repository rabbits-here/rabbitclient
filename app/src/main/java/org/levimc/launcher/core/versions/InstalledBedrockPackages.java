package org.levimc.launcher.core.versions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Rules for recognising Minecraft Bedrock packages that are already installed on the device and
 * for choosing the exact package Rabbit Client may launch.
 *
 * <p>This class deliberately avoids Android types so the detection and selection rules can be
 * unit-tested on the JVM. {@link VersionManager} feeds it the values it reads from
 * {@code PackageManager}, and {@code MinecraftLauncher} uses the same rules as a launch preflight,
 * so listing and launching cannot disagree about which package was selected.</p>
 */
public final class InstalledBedrockPackages {

    public static final String OFFICIAL_PACKAGE = "com.mojang.minecraftpe";
    public static final String PREVIEW_PACKAGE = "com.mojang.minecraftpreview";
    public static final String UNKNOWN_VERSION = "Unknown version";

    /** Which Bedrock build a package name identifies. */
    public enum Kind {
        OFFICIAL,
        PREVIEW,
        CUSTOM
    }

    /** Whether a detected package can be launched by Rabbit Client's integrated runtime. */
    public enum Support {
        READY,
        PACKAGE_MISSING,
        PACKAGE_DISABLED,
        NO_GAME_SOURCE,
        NO_NATIVE_LIBRARIES,
        ABI_UNSUPPORTED,
        UNKNOWN_ABI
    }

    /** What the launcher read about one installed package. */
    public static final class Installed {
        public final String packageName;
        public final String versionName;
        public final String label;
        public final String primaryAbi;
        public final boolean enabled;
        public final boolean installed;
        public final boolean hasGameSource;
        public final boolean hasNativeLibraries;

        public Installed(String packageName,
                         String versionName,
                         String label,
                         String primaryAbi,
                         boolean enabled,
                         boolean installed,
                         boolean hasGameSource,
                         boolean hasNativeLibraries) {
            this.packageName = normalizePackageName(packageName);
            this.versionName = normalizeVersionName(versionName);
            this.label = label == null || label.trim().isEmpty() ? "Minecraft" : label.trim();
            this.primaryAbi = primaryAbi == null ? "" : primaryAbi.trim();
            this.enabled = enabled;
            this.installed = installed;
            this.hasGameSource = hasGameSource;
            this.hasNativeLibraries = hasNativeLibraries;
        }

        public Kind kind() {
            return kindOf(packageName);
        }

        public String displayName() {
            return label + " (" + versionName + ")";
        }
    }

    private InstalledBedrockPackages() {
    }

    static String normalizePackageName(String packageName) {
        return packageName == null ? "" : packageName.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Accepted package names: the official Bedrock package, the Preview package, and locally
     * installed/repacked builds that still identify themselves as a Mojang Minecraft package.
     * Arbitrary packages are never accepted, and acceptance here is not a promise of runtime
     * compatibility — {@link #supportOf} still checks source, native libraries and ABI.
     */
    public static boolean isBedrockPackageName(String packageName) {
        String normalized = normalizePackageName(packageName);
        if (normalized.isEmpty()) return false;
        if (OFFICIAL_PACKAGE.equals(normalized) || PREVIEW_PACKAGE.equals(normalized)) return true;
        return normalized.startsWith("com.mojang.") && normalized.contains("minecraft");
    }

    public static Kind kindOf(String packageName) {
        String normalized = normalizePackageName(packageName);
        if (OFFICIAL_PACKAGE.equals(normalized)) return Kind.OFFICIAL;
        if (PREVIEW_PACKAGE.equals(normalized)) return Kind.PREVIEW;
        return Kind.CUSTOM;
    }

    public static boolean isPreview(String packageName) {
        return kindOf(packageName) == Kind.PREVIEW;
    }

    /** Stable discovery/fallback order: official, then Preview, then local builds by name. */
    public static int priority(String packageName) {
        switch (kindOf(packageName)) {
            case OFFICIAL:
                return 0;
            case PREVIEW:
                return 1;
            default:
                return 2;
        }
    }

    public static String normalizeVersionName(String versionName) {
        if (versionName == null) return UNKNOWN_VERSION;
        String normalized = versionName.trim();
        return normalized.isEmpty() || "null".equalsIgnoreCase(normalized)
                ? UNKNOWN_VERSION
                : normalized;
    }

    /**
     * Installed, enabled Bedrock packages in a deterministic order, one entry per package name.
     * A package that appears more than once (for example from both enumeration and a launcher
     * activity query) is listed once.
     */
    public static List<Installed> sortedUsable(List<Installed> candidates) {
        Map<String, Installed> byPackage = new LinkedHashMap<>();
        if (candidates != null) {
            for (Installed candidate : candidates) {
                if (candidate == null || !candidate.installed || !candidate.enabled) continue;
                if (!isBedrockPackageName(candidate.packageName)) continue;
                if (byPackage.containsKey(candidate.packageName)) continue;
                byPackage.put(candidate.packageName, candidate);
            }
        }
        List<Installed> result = new ArrayList<>(byPackage.values());
        result.sort((left, right) -> {
            int byPriority = Integer.compare(priority(left.packageName), priority(right.packageName));
            return byPriority != 0
                    ? byPriority
                    : left.packageName.compareToIgnoreCase(right.packageName);
        });
        return result;
    }

    /** The exact package the user chose, or {@code null} when that package is not installed. */
    public static Installed findExact(List<Installed> installed, String packageName) {
        String wanted = normalizePackageName(packageName);
        if (wanted.isEmpty() || installed == null) return null;
        for (Installed candidate : installed) {
            if (candidate != null && wanted.equals(candidate.packageName)) return candidate;
        }
        return null;
    }

    /**
     * Chooses the package to launch: the user's exact choice when it is installed, otherwise the
     * highest-priority installed package. Callers that must launch exactly one package (the launch
     * pipeline) use {@link #findExact} instead and fail rather than substitute another build.
     */
    public static Installed select(List<Installed> installed, String preferredPackageName) {
        List<Installed> usable = sortedUsable(installed);
        if (usable.isEmpty()) return null;
        Installed exact = findExact(usable, preferredPackageName);
        return exact != null ? exact : usable.get(0);
    }

    /** Whether the device ABI can host this package's native library in the launcher process. */
    public static Support supportOf(Installed installedPackage, String deviceAbi) {
        if (installedPackage == null || !installedPackage.installed) {
            return Support.PACKAGE_MISSING;
        }
        if (!installedPackage.enabled) {
            return Support.PACKAGE_DISABLED;
        }
        if (!installedPackage.hasGameSource) {
            return Support.NO_GAME_SOURCE;
        }
        if (!installedPackage.hasNativeLibraries) {
            return Support.NO_NATIVE_LIBRARIES;
        }
        if (installedPackage.primaryAbi.isEmpty()) {
            return Support.UNKNOWN_ABI;
        }
        String device = deviceAbi == null ? "" : deviceAbi.trim();
        if (device.isEmpty()) {
            return Support.UNKNOWN_ABI;
        }
        return installedPackage.primaryAbi.equalsIgnoreCase(device)
                ? Support.READY
                : Support.ABI_UNSUPPORTED;
    }

    public static boolean isLaunchable(Support support) {
        return support == Support.READY;
    }

    /** Short, user-facing explanation for a package that cannot be launched. */
    public static String supportMessage(Support support) {
        switch (support) {
            case READY:
                return "ready";
            case PACKAGE_MISSING:
                return "the package is not installed";
            case PACKAGE_DISABLED:
                return "the package is disabled for this Android user";
            case NO_GAME_SOURCE:
                return "the installed package has no readable game source";
            case NO_NATIVE_LIBRARIES:
                return "the installed package has no native libraries";
            case ABI_UNSUPPORTED:
                return "the package's CPU architecture does not match this device";
            case UNKNOWN_ABI:
            default:
                return "the package does not report a supported CPU architecture";
        }
    }
}
