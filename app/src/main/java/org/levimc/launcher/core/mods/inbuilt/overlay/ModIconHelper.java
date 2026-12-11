package org.levimc.launcher.core.mods.inbuilt.overlay;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

public class ModIconHelper {
    public static int getModIcon(String modId) {
        return switch (modId) {
            case ModIds.QUICK_DROP -> R.drawable.ic_quick_drop;
            case ModIds.CAMERA_PERSPECTIVE -> R.drawable.ic_camera;
            case ModIds.TOGGLE_HUD -> R.drawable.ic_toggle_hud_normal;
            case ModIds.AUTO_SPRINT -> R.drawable.ic_sprint_normal;
            case ModIds.CHICK_PET -> R.drawable.chick_idle_1;
            case ModIds.ZOOM -> R.drawable.ic_zoom_normal;
            case ModIds.FPS_DISPLAY -> R.drawable.ic_fps;
            case ModIds.CPS_DISPLAY -> R.drawable.ic_cps;
            case ModIds.CUSTOM_CROSSHAIR -> R.drawable.ic_crosshair;
            case ModIds.PING_DISPLAY -> R.drawable.ic_ping;
            case ModIds.SCREENSHOT -> R.drawable.ic_screenshot_white;
            case ModIds.SHOW_COORDINATES -> R.drawable.ic_coordinates;
            case ModIds.FULLBRIGHT -> R.drawable.ic_fullbright;
            case ModIds.FOV_CHANGER -> R.drawable.ic_fov;
            case ModIds.STOPWATCH -> R.drawable.ic_stopwatch;
            case ModIds.SNAPLOOK -> R.drawable.ic_snaplook_normal;
            case ModIds.VIRTUAL_CURSOR -> R.drawable.ic_virtual_cursor;
            case ModIds.GYRO -> R.drawable.ic_gyro_normal;
            case ModIds.POJAV_CONTROLS -> R.drawable.ic_pojav_controls;
            case ModIds.MORE_BUTTONS -> R.drawable.ic_more_buttons_normal;
            case ModIds.HOTBAR_SLOT -> R.drawable.ic_hotbar_slot;
            case ModIds.DIRECTION_HUD -> R.drawable.ic_coordinates;
            case ModIds.NOTIFICATION_MANAGER -> R.drawable.ic_modmenu_bell;
            case ModIds.SCREENSHOT_MANAGER -> R.drawable.ic_ui_image;
            case ModIds.RABBIT_THEMES -> R.drawable.ic_modmenu_palette;
            case ModIds.RABBIT_PRESETS -> R.drawable.ic_modmenu_layers;
            case ModIds.RABBIT_DIAGNOSTICS -> R.drawable.ic_fps;
            default -> R.drawable.ic_settings;
        };
    }
}
