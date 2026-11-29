package org.levimc.launcher.core.versions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Package detection and selected-package priority for installs where several Bedrock builds
 * (official, Preview, local/repacked) are present on the same device.
 */
public class InstalledBedrockPackagesTest {

    private static InstalledBedrockPackages.Installed pkg(String packageName) {
        return pkg(packageName, "1.21.80", "Minecraft", "arm64-v8a");
    }

    private static InstalledBedrockPackages.Installed pkg(
            String packageName,
            String versionName,
            String label,
            String abi
    ) {
        return new InstalledBedrockPackages.Installed(
                packageName, versionName, label, abi, true, true, true, true);
    }

    @Test
    public void officialPreviewAndLocalBedrockPackagesAreDetected() {
        assertTrue(InstalledBedrockPackages.isBedrockPackageName("com.mojang.minecraftpe"));
        assertTrue(InstalledBedrockPackages.isBedrockPackageName("com.mojang.minecraftpreview"));
        assertTrue(InstalledBedrockPackages.isBedrockPackageName("com.mojang.minecraftpe.local"));
        assertTrue(InstalledBedrockPackages.isBedrockPackageName("  com.mojang.minecraftpreview  "));
        assertFalse(InstalledBedrockPackages.isBedrockPackageName("com.example.minecraftpe"));
        assertFalse(InstalledBedrockPackages.isBedrockPackageName("com.mojang.notagame"));
        assertFalse(InstalledBedrockPackages.isBedrockPackageName(""));
        assertFalse(InstalledBedrockPackages.isBedrockPackageName(null));
    }

    @Test
    public void packageKindsAndPriorityAreStable() {
        assertEquals(InstalledBedrockPackages.Kind.OFFICIAL,
                InstalledBedrockPackages.kindOf("com.mojang.minecraftpe"));
        assertEquals(InstalledBedrockPackages.Kind.PREVIEW,
                InstalledBedrockPackages.kindOf("com.mojang.minecraftpreview"));
        assertEquals(InstalledBedrockPackages.Kind.CUSTOM,
                InstalledBedrockPackages.kindOf("com.mojang.minecraftpe.local"));
        assertTrue(InstalledBedrockPackages.isPreview("com.mojang.minecraftpreview"));
        assertFalse(InstalledBedrockPackages.isPreview("com.mojang.minecraftpe"));
        assertTrue(InstalledBedrockPackages.priority("com.mojang.minecraftpe")
                < InstalledBedrockPackages.priority("com.mojang.minecraftpreview"));
        assertTrue(InstalledBedrockPackages.priority("com.mojang.minecraftpreview")
                < InstalledBedrockPackages.priority("com.mojang.minecraftpe.local"));
    }

    @Test
    public void everyInstalledBuildIsListedOnceInLaunchPriorityOrder() {
        List<InstalledBedrockPackages.Installed> discovered = Arrays.asList(
                pkg("com.mojang.minecraftpe.local"),
                pkg("com.mojang.minecraftpreview"),
                pkg("com.mojang.minecraftpe"),
                pkg("com.mojang.minecraftpreview"));

        List<InstalledBedrockPackages.Installed> usable =
                InstalledBedrockPackages.sortedUsable(discovered);

        assertEquals(3, usable.size());
        assertEquals("com.mojang.minecraftpe", usable.get(0).packageName);
        assertEquals("com.mojang.minecraftpreview", usable.get(1).packageName);
        assertEquals("com.mojang.minecraftpe.local", usable.get(2).packageName);
    }

    @Test
    public void disabledPackagesAndForeignPackagesAreNotLaunchableEntries() {
        InstalledBedrockPackages.Installed disabled = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpreview", "1.21.90", "Minecraft Preview", "arm64-v8a",
                false, true, true, true);
        InstalledBedrockPackages.Installed foreign =
                pkg("com.example.minecraftpe");

        assertTrue(InstalledBedrockPackages.sortedUsable(Arrays.asList(disabled, foreign)).isEmpty());
        assertEquals(InstalledBedrockPackages.Support.PACKAGE_DISABLED,
                InstalledBedrockPackages.supportOf(disabled, "arm64-v8a"));
    }

    @Test
    public void userChoiceWinsWhenOfficialAndCustomBuildsAreBothInstalled() {
        List<InstalledBedrockPackages.Installed> installed = Arrays.asList(
                pkg("com.mojang.minecraftpe"),
                pkg("com.mojang.minecraftpreview"),
                pkg("com.mojang.minecraftpe.local"));

        InstalledBedrockPackages.Installed chosen = InstalledBedrockPackages.select(
                installed, "com.mojang.minecraftpe.local");

        assertNotNull(chosen);
        assertEquals("com.mojang.minecraftpe.local", chosen.packageName);
    }

    @Test
    public void userChoiceOfThePreviewPackageIsNotReplacedByTheOfficialBuild() {
        List<InstalledBedrockPackages.Installed> installed = Arrays.asList(
                pkg("com.mojang.minecraftpe"),
                pkg("com.mojang.minecraftpreview"));

        InstalledBedrockPackages.Installed chosen =
                InstalledBedrockPackages.findExact(installed, "com.mojang.minecraftpreview");

        assertNotNull(chosen);
        assertEquals("com.mojang.minecraftpreview", chosen.packageName);
        // The strict launcher lookup must not substitute the official build.
        assertNull(InstalledBedrockPackages.findExact(installed, "com.mojang.minecraftpe.other"));
    }

    @Test
    public void choosingAPackageThatIsNotInstalledFallsBackOnlyForListing() {
        List<InstalledBedrockPackages.Installed> installed = Arrays.asList(
                pkg("com.mojang.minecraftpe"),
                pkg("com.mojang.minecraftpe.local"));

        // Listing/dropdown fallback is deterministic and prefers the official build.
        assertEquals("com.mojang.minecraftpe",
                InstalledBedrockPackages.select(installed, "com.mojang.minecraftpreview").packageName);
        // The strict lookup, used by the launch pipeline, refuses to guess.
        assertNull(InstalledBedrockPackages.findExact(installed, "com.mojang.minecraftpreview"));
    }

    @Test
    public void noInstalledMinecraftYieldsNoSelection() {
        assertNull(InstalledBedrockPackages.select(Collections.emptyList(), null));
        assertNull(InstalledBedrockPackages.select(null, "com.mojang.minecraftpe"));
        assertNull(InstalledBedrockPackages.findExact(Collections.emptyList(), "com.mojang.minecraftpe"));
        assertNull(InstalledBedrockPackages.select(
                Collections.singletonList(pkg("com.example.minecraftpe")), null));
    }

    @Test
    public void supportChecksPackageSourceLibrariesAndAbi() {
        InstalledBedrockPackages.Installed ready = pkg("com.mojang.minecraftpe");
        assertEquals(InstalledBedrockPackages.Support.READY,
                InstalledBedrockPackages.supportOf(ready, "arm64-v8a"));
        assertTrue(InstalledBedrockPackages.isLaunchable(
                InstalledBedrockPackages.supportOf(ready, "arm64-v8a")));

        InstalledBedrockPackages.Installed noSource = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpe", "1.21.80", "Minecraft", "arm64-v8a", true, true, false, true);
        assertEquals(InstalledBedrockPackages.Support.NO_GAME_SOURCE,
                InstalledBedrockPackages.supportOf(noSource, "arm64-v8a"));

        InstalledBedrockPackages.Installed noLibs = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpe", "1.21.80", "Minecraft", "arm64-v8a", true, true, true, false);
        assertEquals(InstalledBedrockPackages.Support.NO_NATIVE_LIBRARIES,
                InstalledBedrockPackages.supportOf(noLibs, "arm64-v8a"));

        InstalledBedrockPackages.Installed wrongAbi = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpe", "1.21.80", "Minecraft", "armeabi-v7a", true, true, true, true);
        assertEquals(InstalledBedrockPackages.Support.ABI_UNSUPPORTED,
                InstalledBedrockPackages.supportOf(wrongAbi, "arm64-v8a"));

        InstalledBedrockPackages.Installed unknownAbi = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpe", "1.21.80", "Minecraft", "", true, true, true, true);
        assertEquals(InstalledBedrockPackages.Support.UNKNOWN_ABI,
                InstalledBedrockPackages.supportOf(unknownAbi, "arm64-v8a"));

        InstalledBedrockPackages.Installed missing = new InstalledBedrockPackages.Installed(
                "com.mojang.minecraftpe", "1.21.80", "Minecraft", "arm64-v8a", true, false, true, true);
        assertEquals(InstalledBedrockPackages.Support.PACKAGE_MISSING,
                InstalledBedrockPackages.supportOf(missing, "arm64-v8a"));
        assertEquals(InstalledBedrockPackages.Support.PACKAGE_MISSING,
                InstalledBedrockPackages.supportOf(null, "arm64-v8a"));
    }

    @Test
    public void unsupportedBuildsGetAConcreteReason() {
        assertFalse(InstalledBedrockPackages.supportMessage(
                InstalledBedrockPackages.Support.ABI_UNSUPPORTED).isEmpty());
        assertFalse(InstalledBedrockPackages.supportMessage(
                InstalledBedrockPackages.Support.NO_NATIVE_LIBRARIES).isEmpty());
    }

    @Test
    public void versionNamesAreNeverInvented() {
        assertEquals("1.21.80.3", InstalledBedrockPackages.normalizeVersionName(" 1.21.80.3 "));
        assertEquals(InstalledBedrockPackages.UNKNOWN_VERSION,
                InstalledBedrockPackages.normalizeVersionName(null));
        assertEquals(InstalledBedrockPackages.UNKNOWN_VERSION,
                InstalledBedrockPackages.normalizeVersionName("null"));
        assertEquals(InstalledBedrockPackages.UNKNOWN_VERSION,
                InstalledBedrockPackages.normalizeVersionName("   "));
    }

    @Test
    public void selectionKeepsTheSameInstance() {
        InstalledBedrockPackages.Installed official = pkg("com.mojang.minecraftpe");
        List<InstalledBedrockPackages.Installed> installed = Arrays.asList(official,
                pkg("com.mojang.minecraftpreview"));
        assertSame(official, InstalledBedrockPackages.select(installed, "com.mojang.minecraftpe"));
    }
}
