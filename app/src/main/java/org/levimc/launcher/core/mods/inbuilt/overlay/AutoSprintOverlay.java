package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.widget.ImageButton;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;
import org.levimc.launcher.core.mods.inbuilt.nativemod.AutoSprintMod;

public class AutoSprintOverlay extends BaseOverlayButton {
    private boolean isActive = false;

    public AutoSprintOverlay(Activity activity) {
        super(activity);
    }

    @Override
    protected String getModId() {
        return ModIds.AUTO_SPRINT;
    }

    @Override
    protected int getIconResource() {
        return ModIconHelper.getModIcon(ModIds.AUTO_SPRINT);
    }

    @Override
    protected void onButtonClick() {
        boolean nextState = !isActive;
        if (!AutoSprintMod.setEnabled(nextState)) {
            nextState = false;
        }
        isActive = nextState;
        updateButtonState(isActive);
    }

    private void updateButtonState(boolean active) {
        if (overlayView != null) {
            ImageButton btn = overlayView.findViewById(R.id.mod_overlay_button);
            if (btn != null) {
                btn.setAlpha(active ? 1f : getButtonOpacity());
                btn.setImageResource(ModIconHelper.getModIcon(ModIds.AUTO_SPRINT));
            }
        }
    }

    @Override
    public void hide() {
        if (isActive) {
            AutoSprintMod.setEnabled(false);
            isActive = false;
            updateButtonState(false);
        }
        super.hide();
    }
}
