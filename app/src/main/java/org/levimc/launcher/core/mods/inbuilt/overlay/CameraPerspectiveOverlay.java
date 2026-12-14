package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.view.KeyEvent;
import android.widget.ImageButton;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

public class CameraPerspectiveOverlay extends BaseOverlayButton {
    public CameraPerspectiveOverlay(Activity activity) {
        super(activity);
    }

    @Override
    protected String getModId() {
        return ModIds.CAMERA_PERSPECTIVE;
    }

    @Override
    protected int getIconResource() {
        return ModIconHelper.getModIcon(ModIds.CAMERA_PERSPECTIVE);
    }

    @Override
    protected void onButtonPressStart() {
        setPressedIcon(true);
    }

    @Override
    protected void onButtonPressEnd() {
        setPressedIcon(false);
    }

    private void setPressedIcon(boolean pressed) {
        if (overlayView instanceof ImageButton) {
            ((ImageButton) overlayView).setImageResource(ModIconHelper.getModIcon(ModIds.CAMERA_PERSPECTIVE));
            overlayView.setAlpha(pressed ? 0.7f : getButtonOpacity());
        }
    }

    @Override
    protected void onButtonClick() {
        sendKey(KeyEvent.KEYCODE_F5);
    }
}
