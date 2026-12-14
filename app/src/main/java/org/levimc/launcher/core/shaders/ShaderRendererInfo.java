package org.levimc.launcher.core.shaders;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Locale;

/**
 * What the device can render with. Read from the system only: Rabbit Client does not open a
 * GL or Vulkan context and does not change the backend that Minecraft picks for itself.
 */
public final class ShaderRendererInfo {
    public final String openGlVersion;
    public final String vulkanVersion;
    public final boolean vulkanSupported;
    public final String deviceSummary;

    private ShaderRendererInfo(String openGlVersion, String vulkanVersion,
                               boolean vulkanSupported, String deviceSummary) {
        this.openGlVersion = openGlVersion;
        this.vulkanVersion = vulkanVersion;
        this.vulkanSupported = vulkanSupported;
        this.deviceSummary = deviceSummary;
    }

    public static ShaderRendererInfo detect(Context context) {
        String openGl = openGlVersion(context);
        String vulkan = null;
        boolean vulkanSupported = false;
        try {
            PackageManager pm = context.getPackageManager();
            vulkanSupported = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION);
            if (vulkanSupported) {
                int encoded = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0)
                        ? versionField(context) : 0;
                vulkan = encoded > 0 ? formatVulkan(encoded) : "1.0 or later";
            }
        } catch (Exception ignored) {
        }
        return new ShaderRendererInfo(openGl, vulkan, vulkanSupported, deviceName());
    }

    private static String openGlVersion(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "unknown";
            String version = am.getDeviceConfigurationInfo().getGlEsVersion();
            return version == null || version.isEmpty() ? "unknown" : version;
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private static int versionField(Context context) {
        // The system exposes the Vulkan instance version as the feature version code.
        try {
            PackageManager pm = context.getPackageManager();
            for (android.content.pm.FeatureInfo info : pm.getSystemAvailableFeatures()) {
                if (info != null && PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(info.name)) {
                    return info.version;
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    /** Vulkan encodes the version as major(10), minor(10), patch(12). */
    private static String formatVulkan(int encoded) {
        int major = (encoded >> 22) & 0x3FF;
        int minor = (encoded >> 12) & 0x3FF;
        int patch = encoded & 0xFFF;
        if (major == 0) return "1.0 or later";
        return String.format(Locale.ROOT, "%d.%d.%d", major, minor, patch);
    }

    private static String deviceName() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        StringBuilder name = new StringBuilder();
        if (!manufacturer.isEmpty()) name.append(manufacturer);
        if (!model.isEmpty()) {
            if (name.length() > 0 && !model.toLowerCase(Locale.ROOT).startsWith(
                    manufacturer.toLowerCase(Locale.ROOT))) {
                name.append(' ');
            }
            name.append(model);
        }
        return name.length() == 0 ? "unknown device" : name.toString();
    }

    /** A backend name for the UI when the system reports support for it. */
    public String recommendedBackend() {
        return vulkanSupported ? "Vulkan" : "OpenGL ES";
    }
}
