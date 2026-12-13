package org.levimc.launcher.core.mods.inbuilt.overlay;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

/**
 * Icons of the built-in modules. Every icon is a Rabbit Client original: a rounded badge in the
 * module's family colour with a white glyph (see tools/gen_module_icons.py).
 */
public class ModIconHelper {
    public static int getModIcon(String modId) {
        return switch (modId) {
            case ModIds.QUICK_DROP -> R.drawable.ic_rc_quick_drop;
            case ModIds.CAMERA_PERSPECTIVE -> R.drawable.ic_rc_camera;
            case ModIds.TOGGLE_HUD -> R.drawable.ic_rc_hud;
            case ModIds.AUTO_SPRINT -> R.drawable.ic_rc_sprint;
            case ModIds.CHICK_PET -> R.drawable.ic_rc_chick;
            case ModIds.ZOOM -> R.drawable.ic_rc_zoom;
            case ModIds.FPS_DISPLAY -> R.drawable.ic_rc_fps;
            case ModIds.CPS_DISPLAY -> R.drawable.ic_rc_cps;
            case ModIds.SYSTEM_INFO -> R.drawable.ic_rc_system;
            case ModIds.CUSTOM_CROSSHAIR -> R.drawable.ic_rc_crosshair;
            case ModIds.PING_DISPLAY -> R.drawable.ic_rc_ping;
            case ModIds.SCREENSHOT -> R.drawable.ic_rc_screenshot;
            case ModIds.SHOW_COORDINATES -> R.drawable.ic_rc_coordinates;
            case ModIds.FULLBRIGHT -> R.drawable.ic_rc_fullbright;
            case ModIds.FOV_CHANGER -> R.drawable.ic_rc_fov;
            case ModIds.STOPWATCH -> R.drawable.ic_rc_stopwatch;
            case ModIds.SNAPLOOK -> R.drawable.ic_rc_snaplook;
            case ModIds.VIRTUAL_CURSOR -> R.drawable.ic_rc_cursor;
            case ModIds.GYRO -> R.drawable.ic_rc_gyro;
            case ModIds.POJAV_CONTROLS -> R.drawable.ic_rc_controls;
            case ModIds.MORE_BUTTONS -> R.drawable.ic_rc_more_buttons;
            case ModIds.HOTBAR_SLOT -> R.drawable.ic_rc_hotbar;
            case ModIds.DIRECTION_HUD -> R.drawable.ic_rc_compass;
            case ModIds.NOTIFICATION_MANAGER -> R.drawable.ic_rc_bell;
            case ModIds.SCREENSHOT_MANAGER -> R.drawable.ic_rc_gallery;
            case ModIds.RABBIT_THEMES -> R.drawable.ic_rc_palette;
            case ModIds.RABBIT_PRESETS -> R.drawable.ic_rc_layers;
            case ModIds.RABBIT_DIAGNOSTICS -> R.drawable.ic_rc_diagnostics;
            default -> R.drawable.ic_settings;
        };
    }
}
