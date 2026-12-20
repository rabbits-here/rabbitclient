package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.Intent;

import org.levimc.launcher.core.mods.inbuilt.model.ModIds;
import org.levimc.launcher.ui.activities.ReplayStudioActivity;

/**
 * Floating button for a launcher-side tool. The button itself is the module: it appears when the
 * module is on and opens the tool when tapped, so the toggle has a visible, working effect.
 */
public class ToolButtonOverlay extends BaseOverlayButton {
    private final String modId;

    public ToolButtonOverlay(Activity activity, String modId) {
        super(activity);
        this.modId = modId;
    }

    @Override
    protected String getModId() {
        return modId;
    }

    @Override
    protected int getIconResource() {
        return ModIconHelper.getModIcon(modId);
    }

    @Override
    protected void onButtonClick() {
        switch (modId) {
            case ModIds.SCREENSHOT_MANAGER:
                LauncherTools.showGallery(activity, overlayView);
                break;
            case ModIds.RABBIT_THEMES:
                LauncherTools.showThemes(activity, overlayView);
                break;
            case ModIds.RABBIT_PRESETS:
                LauncherTools.showPresets(activity, overlayView);
                break;
            case ModIds.RABBIT_DIAGNOSTICS:
                LauncherTools.showDiagnostics(activity, overlayView);
                break;
            case ModIds.RABBIT_REPLAY:
                activity.startActivity(new Intent(activity, ReplayStudioActivity.class));
                break;
            default:
                break;
        }
    }
}
