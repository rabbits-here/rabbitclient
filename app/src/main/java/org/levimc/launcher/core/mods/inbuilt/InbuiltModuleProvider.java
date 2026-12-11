package org.levimc.launcher.core.mods.inbuilt;

import android.app.Activity;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;
import org.levimc.launcher.core.mods.inbuilt.overlay.InbuiltOverlayManager;
import org.levimc.launcher.core.mods.inbuilt.overlay.LauncherTools;
import org.levimc.launcher.core.mods.inbuilt.overlay.MoreButtonsEditor;

import java.util.ArrayList;
import java.util.List;

public final class InbuiltModuleProvider {
    private static final String GROUP_ID = "inbuilt";
    private static final String MOD_ID = "inbuilt";

    private static final String CFG_OVERLAY_SIZE = "overlay_size";
    private static final String CFG_OVERLAY_OPACITY = "overlay_opacity";
    private static final String CFG_OVERLAY_LOCK = "overlay_lock";
    private static final String CFG_OVERLAY_SHOW_EVERYWHERE = "overlay_show_everywhere";
    private static final String CFG_HIDE_LAUNCHER_HUD = "hide_launcher_hud";
    private static final String CFG_ACTIVATION_KEYBIND = "activation_keybind";
    private static final String CFG_EDIT_CONTROLS = "edit_controls";
    private static final String CFG_AUTO_SPRINT_KEYBIND = "auto_sprint_keybind";
    private static final String CFG_CURSOR_SENSITIVITY = "cursor_sensitivity";
    private static final String CFG_ZOOM_LEVEL = "zoom_level";
    private static final String CFG_ZOOM_TRANSITION = "zoom_transition";
    private static final String CFG_ZOOM_KEYBIND = "zoom_keybind";
    private static final String CFG_GYRO_SENSITIVITY_MULTIPLIER = "gyro_sensitivity_multiplier";
    private static final String CFG_GYRO_SENSITIVITY_X = "gyro_sensitivity_x";
    private static final String CFG_GYRO_SENSITIVITY_Y = "gyro_sensitivity_y";
    private static final String CFG_GYRO_INVERT_X = "gyro_invert_x";
    private static final String CFG_GYRO_INVERT_Y = "gyro_invert_y";
    private static final String CFG_GYRO_DEADZONE = "gyro_deadzone";
    private static final String CFG_HOTBAR_ITEM_ICONS = "hotbar_item_icons";
    private static final String CFG_HOTBAR_ITEM_COUNTS = "hotbar_item_counts";
    private static final String CFG_HOTBAR_SLOT_PREFIX = "hotbar_slot_";
    private static final String CFG_HOTBAR_SLOT_ENABLED = "enabled";
    private static final String CFG_HOTBAR_SLOT_SIZE = "size";
    private static final String CFG_HOTBAR_SLOT_OPACITY = "opacity";
    private static final String CFG_CPS_SPLIT = "cps_split";
    private static final String CFG_FPS_GRAPH = "fps_graph";
    private static final String CFG_FPS_MINMAX = "fps_minmax";
    private static final String CFG_SYSTEM_CLOCK = "system_clock";
    private static final String CFG_SYSTEM_CLOCK_24H = "system_clock_24h";
    private static final String CFG_SYSTEM_TIMER = "system_timer";
    private static final String CFG_SYSTEM_RAM = "system_ram";
    private static final String CFG_CROSSHAIR_STYLE = "crosshair_style";
    private static final String CFG_CROSSHAIR_COLOR = "crosshair_color";
    private static final String CFG_CROSSHAIR_SIZE = "crosshair_size";
    private static final String CFG_CROSSHAIR_GAP = "crosshair_gap";
    private static final String CFG_CROSSHAIR_THICKNESS = "crosshair_thickness";
    private static final String CFG_CROSSHAIR_OUTLINE = "crosshair_outline";
    private static final String CFG_PING_HOST = "ping_host";
    private static final String CFG_FOV_VALUE = "fov_value";
    private static final String CFG_SHOW_NOTIFICATIONS = "show_notifications";
    private static final String CFG_PREVIEW_NOTIFICATION = "preview_notification";
    private static final String TOOLS_GROUP_ID = "launcher_tools";

    private InbuiltModuleProvider() {
    }

    public static List<UnifiedMod> load(Activity activity) {
        InbuiltModManager manager = InbuiltModManager.getInstance(activity);
        InbuiltOverlayManager overlayManager = InbuiltOverlayManager.getInstance();
        String groupName = activity.getString(R.string.mod_menu_group_inbuilt);
        List<UnifiedMod> mods = new ArrayList<>();

        mods.add(create(activity, manager, overlayManager, ModIds.QUICK_DROP,
                R.string.inbuilt_mod_quick_drop, R.string.inbuilt_mod_quick_drop_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.CAMERA_PERSPECTIVE,
                R.string.inbuilt_mod_camera, R.string.inbuilt_mod_camera_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.TOGGLE_HUD,
                R.string.inbuilt_mod_hud, R.string.inbuilt_mod_hud_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.AUTO_SPRINT,
                R.string.inbuilt_mod_autosprint, R.string.inbuilt_mod_autosprint_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.CHICK_PET,
                R.string.inbuilt_mod_chick_pet, R.string.inbuilt_mod_chick_pet_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.ZOOM,
                R.string.inbuilt_mod_zoom, R.string.inbuilt_mod_zoom_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.FPS_DISPLAY,
                R.string.inbuilt_mod_fps_display, R.string.inbuilt_mod_fps_display_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.CPS_DISPLAY,
                R.string.inbuilt_mod_cps_display, R.string.inbuilt_mod_cps_display_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.SYSTEM_INFO,
                R.string.inbuilt_mod_system_info, R.string.inbuilt_mod_system_info_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.CUSTOM_CROSSHAIR,
                R.string.inbuilt_mod_custom_crosshair, R.string.inbuilt_mod_custom_crosshair_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.PING_DISPLAY,
                R.string.inbuilt_mod_ping_display, R.string.inbuilt_mod_ping_display_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.SCREENSHOT,
                R.string.inbuilt_mod_screenshot, R.string.inbuilt_mod_screenshot_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.SHOW_COORDINATES,
                R.string.inbuilt_mod_show_coordinates, R.string.inbuilt_mod_show_coordinates_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.FULLBRIGHT,
                R.string.inbuilt_mod_fullbright, R.string.inbuilt_mod_fullbright_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.FOV_CHANGER,
                R.string.inbuilt_mod_fov_changer, R.string.inbuilt_mod_fov_changer_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.STOPWATCH,
                R.string.inbuilt_mod_stopwatch, R.string.inbuilt_mod_stopwatch_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.SNAPLOOK,
                R.string.inbuilt_mod_snaplook, R.string.inbuilt_mod_snaplook_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.VIRTUAL_CURSOR,
                R.string.inbuilt_mod_virtual_cursor, R.string.inbuilt_mod_virtual_cursor_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.GYRO,
                R.string.inbuilt_mod_gyro, R.string.inbuilt_mod_gyro_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.POJAV_CONTROLS,
                R.string.inbuilt_mod_pojav_controls, R.string.inbuilt_mod_pojav_controls_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.MORE_BUTTONS,
                R.string.inbuilt_mod_more_buttons, R.string.inbuilt_mod_more_buttons_desc,
                groupName));
        mods.add(create(activity, manager, overlayManager, ModIds.HOTBAR_SLOT,
                R.string.inbuilt_mod_hotbar_slot, R.string.inbuilt_mod_hotbar_slot_desc,
                groupName));

        String toolsGroup = activity.getString(R.string.mod_menu_group_additional);
        mods.add(create(activity, manager, overlayManager, ModIds.DIRECTION_HUD,
                R.string.inbuilt_mod_direction_hud, R.string.inbuilt_mod_direction_hud_desc,
                TOOLS_GROUP_ID, toolsGroup));
        mods.add(create(activity, manager, overlayManager, ModIds.NOTIFICATION_MANAGER,
                R.string.inbuilt_mod_notification_manager, R.string.inbuilt_mod_notification_manager_desc,
                TOOLS_GROUP_ID, toolsGroup));
        mods.add(create(activity, manager, overlayManager, ModIds.SCREENSHOT_MANAGER,
                R.string.inbuilt_mod_screenshot_manager, R.string.inbuilt_mod_screenshot_manager_desc,
                TOOLS_GROUP_ID, toolsGroup));
        mods.add(create(activity, manager, overlayManager, ModIds.RABBIT_THEMES,
                R.string.inbuilt_mod_rabbit_themes, R.string.inbuilt_mod_rabbit_themes_desc,
                TOOLS_GROUP_ID, toolsGroup));
        mods.add(create(activity, manager, overlayManager, ModIds.RABBIT_PRESETS,
                R.string.inbuilt_mod_rabbit_presets, R.string.inbuilt_mod_rabbit_presets_desc,
                TOOLS_GROUP_ID, toolsGroup));
        mods.add(create(activity, manager, overlayManager, ModIds.RABBIT_DIAGNOSTICS,
                R.string.inbuilt_mod_rabbit_diagnostics, R.string.inbuilt_mod_rabbit_diagnostics_desc,
                TOOLS_GROUP_ID, toolsGroup));

        return mods;
    }

    private static UnifiedMod create(Activity activity, InbuiltModManager manager,
                                     InbuiltOverlayManager overlayManager, String id,
                                     int nameRes, int descRes, String groupName) {
        return create(activity, manager, overlayManager, id, nameRes, descRes, GROUP_ID, groupName);
    }

    private static UnifiedMod create(Activity activity, InbuiltModManager manager,
                                     InbuiltOverlayManager overlayManager, String id,
                                     int nameRes, int descRes, String groupId, String groupName) {
        // These two modules are applied to Minecraft's own settings before a launch instead of
        // drawing an overlay, so their toggle state comes straight from the saved preference.
        boolean launchApplied = ModIds.SHOW_COORDINATES.equals(id) || ModIds.FULLBRIGHT.equals(id)
                || ModIds.FOV_CHANGER.equals(id);
        boolean active = launchApplied
                ? manager.resolveInbuiltModEnabled(id, false)
                : overlayManager != null
                        ? overlayManager.isModActive(id)
                        : manager.resolveInbuiltModEnabled(id, false);
        boolean customConfig = ModIds.MORE_BUTTONS.equals(id);
        UnifiedMod result = new UnifiedMod(
                id,
                activity.getString(nameRes),
                activity.getString(descRes),
                MOD_ID,
                UnifiedMod.Source.INBUILT,
                active,
                createConfigs(activity, manager, id),
                customConfig,
                groupId,
                groupName,
                (mod, enabled) -> setEnabled(manager, mod, enabled),
                (mod, config, value) -> setConfig(activity, manager, mod, config, value),
                ModIds.MORE_BUTTONS.equals(id) ? mod -> MoreButtonsEditor.show(activity) : null
        );
        result.setLocalConfigSchema(createLocalConfigSchema(activity, result));
        return result;
    }

    private static RuntimeConfigSchema createLocalConfigSchema(Context context, UnifiedMod mod) {
        String modId = mod.getId();
        if (ModIds.CHICK_PET.equals(modId) || ModIds.MORE_BUTTONS.equals(modId)
                || ModIds.SHOW_COORDINATES.equals(modId) || ModIds.FULLBRIGHT.equals(modId)) return null;
        boolean hotbar = ModIds.HOTBAR_SLOT.equals(modId);
        boolean gyro = ModIds.GYRO.equals(modId);
        boolean zoom = ModIds.ZOOM.equals(modId);
        boolean cursor = ModIds.VIRTUAL_CURSOR.equals(modId);
        boolean pojav = ModIds.POJAV_CONTROLS.equals(modId);
        try {
            JSONArray categories = new JSONArray();
            JSONArray nodes = new JSONArray();
            String defaultCategory = "behavior";
            if (hotbar) {
                defaultCategory = "slots";
                categories.put(configCategory(context, "slots", R.string.mod_config_category_slots));
                categories.put(configCategory(context, "appearance", R.string.mod_config_category_appearance));
                nodes.put(configNode(context, mod, CFG_HOTBAR_ITEM_ICONS, "slots"));
                nodes.put(configNode(context, mod, CFG_HOTBAR_ITEM_COUNTS, "slots"));
                JSONArray slots = new JSONArray();
                for (int slot = 1; slot <= 9; slot++) {
                    String key = hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_ENABLED);
                    slots.put(new JSONObject().put("key", key).put("value", key)
                            .put("label", mod.findConfigEntry(key).displayName));
                    String section = "slot_" + slot;
                    nodes.put(new JSONObject().put("id", section).put("type", "section")
                            .put("category", "appearance").put("collapsible", true)
                            .put("title", context.getString(R.string.mod_config_hotbar_slot_section, slot)));
                    nodes.put(configNode(context, mod, hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_SIZE), "appearance")
                            .put("section", section));
                    nodes.put(configNode(context, mod, hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_OPACITY), "appearance")
                            .put("section", section));
                }
                nodes.put(new JSONObject().put("id", "visible_slots").put("type", "toggle_group")
                        .put("category", "slots").put("title", context.getString(R.string.mod_config_visible_slots))
                        .put("options", slots));
            } else if (!pojav) {
                if (gyro || cursor || zoom) {
                    defaultCategory = gyro || cursor ? "motion" : "zoom";
                    categories.put(configCategory(context, defaultCategory,
                            zoom ? R.string.inbuilt_mod_zoom : R.string.mod_config_category_motion));
                } else {
                    defaultCategory = "appearance";
                }
                categories.put(configCategory(context, "appearance", R.string.mod_config_category_appearance));
            }
            categories.put(configCategory(context, "behavior", R.string.mod_config_category_behavior));
            for (UnifiedMod.ConfigEntry config : mod.getConfigEntries()) {
                if (hotbar && (config.key.startsWith(CFG_HOTBAR_SLOT_PREFIX)
                        || CFG_HOTBAR_ITEM_ICONS.equals(config.key) || CFG_HOTBAR_ITEM_COUNTS.equals(config.key))) {
                    continue;
                }
                String category = "behavior";
                if (CFG_OVERLAY_SIZE.equals(config.key) || CFG_OVERLAY_OPACITY.equals(config.key)) {
                    category = "appearance";
                } else if (config.key.startsWith("gyro_") || CFG_CURSOR_SENSITIVITY.equals(config.key)) {
                    category = "motion";
                } else if (CFG_ZOOM_LEVEL.equals(config.key) || CFG_ZOOM_TRANSITION.equals(config.key)) {
                    category = "zoom";
                } else if (CFG_FOV_VALUE.equals(config.key)
                        || CFG_CPS_SPLIT.equals(config.key)
                        || CFG_FPS_GRAPH.equals(config.key) || CFG_FPS_MINMAX.equals(config.key)
                        || CFG_SYSTEM_CLOCK.equals(config.key) || CFG_SYSTEM_CLOCK_24H.equals(config.key)
                        || CFG_SYSTEM_TIMER.equals(config.key) || CFG_SYSTEM_RAM.equals(config.key)
                        || config.key.startsWith("crosshair_")) {
                    category = "appearance";
                }
                nodes.put(configNode(context, mod, config.key, category));
            }
            return RuntimeConfigSchema.parse(new JSONObject().put("version", 2)
                    .put("default_category", defaultCategory)
                    .put("categories", categories).put("nodes", nodes).toString());
        } catch (JSONException e) {
            throw new IllegalStateException("Unable to build inbuilt config schema", e);
        }
    }

    private static JSONObject configCategory(Context context, String id, int titleRes) throws JSONException {
        return new JSONObject().put("id", id).put("title", context.getString(titleRes));
    }

    private static JSONObject configNode(Context context, UnifiedMod mod, String key, String category) throws JSONException {
        UnifiedMod.ConfigEntry config = mod.findConfigEntry(key);
        String type;
        switch (config.type) {
            case TOGGLE: type = "toggle"; break;
            case KEYBIND: type = "keybind"; break;
            case BUTTON: type = "button"; break;
            case RADIO: type = "choice"; break;
            case TEXT: type = "text"; break;
            default: type = "slider_int"; break;
        }
        JSONObject node = new JSONObject().put("id", key).put("key", key)
                .put("category", category).put("title", config.displayName)
                .put("type", type)
                .put("default_value", config.defaultValue)
                .put("min_value", config.minValue).put("max_value", config.maxValue);
        if (CFG_CROSSHAIR_STYLE.equals(key)) {
            JSONArray options = new JSONArray();
            options.put(configChoice("cross", context.getString(R.string.mod_crosshair_style_cross)));
            options.put(configChoice("dot", context.getString(R.string.mod_crosshair_style_dot)));
            options.put(configChoice("ring", context.getString(R.string.mod_crosshair_style_ring)));
            options.put(configChoice("hybrid", context.getString(R.string.mod_crosshair_style_hybrid)));
            node.put("style", "segmented").put("options", options);
        }
        if (CFG_CROSSHAIR_COLOR.equals(key)) {
            JSONArray options = new JSONArray();
            options.put(configChoice("white", context.getString(R.string.mod_crosshair_color_white)));
            options.put(configChoice("green", context.getString(R.string.mod_crosshair_color_green)));
            options.put(configChoice("cyan", context.getString(R.string.mod_crosshair_color_cyan)));
            options.put(configChoice("pink", context.getString(R.string.mod_crosshair_color_pink)));
            options.put(configChoice("purple", context.getString(R.string.mod_crosshair_color_purple)));
            options.put(configChoice("red", context.getString(R.string.mod_crosshair_color_red)));
            node.put("style", "dropdown").put("options", options);
        }
        if (CFG_PING_HOST.equals(key)) {
            node.put("placeholder", context.getString(R.string.mod_config_ping_host_placeholder))
                    .put("max_length", 128);
        }
        if (!config.dependsOn.isEmpty()) {
            node.put("enabled_when", new JSONArray().put(new JSONObject()
                    .put("key", config.dependsOn).put("op", "truthy")));
        }
        return node;
    }

    private static JSONObject configChoice(String value, String label) throws JSONException {
        return new JSONObject().put("value", value).put("label", label);
    }

    private static List<UnifiedMod.ConfigEntry> createConfigs(Context context,
                                                              InbuiltModManager manager,
                                                              String modId) {
        List<UnifiedMod.ConfigEntry> configs = new ArrayList<>();
        if (ModIds.MORE_BUTTONS.equals(modId)) return configs;
        if (ModIds.NOTIFICATION_MANAGER.equals(modId)) {
            configs.add(config(CFG_SHOW_NOTIFICATIONS,
                    context.getString(R.string.launcher_tools_notifications),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isNotificationsEnabled())));
            configs.add(config(CFG_PREVIEW_NOTIFICATION,
                    context.getString(R.string.launcher_tools_notifications_preview),
                    UnifiedMod.ConfigType.BUTTON, "", "", "", ""));
            return configs;
        }
        if (ModIds.SHOW_COORDINATES.equals(modId) || ModIds.FULLBRIGHT.equals(modId)) return configs;
        if (ModIds.FOV_CHANGER.equals(modId)) {
            configs.add(config(CFG_FOV_VALUE,
                    context.getString(R.string.mod_config_fov_value),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "60", "30", "110",
                    String.valueOf(manager.getFovChangerValue())));
            return configs;
        }
        if (ModIds.POJAV_CONTROLS.equals(modId)) {
            configs.add(activationKeybind(context, manager, modId));
            configs.add(config(CFG_EDIT_CONTROLS,
                    context.getString(R.string.mod_config_edit_controls),
                    UnifiedMod.ConfigType.BUTTON, "", "", "", ""));
            return configs;
        }
        if (!ModIds.CHICK_PET.equals(modId) && !ModIds.CUSTOM_CROSSHAIR.equals(modId)) {
            if (!ModIds.HOTBAR_SLOT.equals(modId)) {
                configs.add(config(CFG_OVERLAY_SIZE,
                        context.getString(ModIds.FPS_DISPLAY.equals(modId) || ModIds.CPS_DISPLAY.equals(modId)
                                || ModIds.PING_DISPLAY.equals(modId)
                                ? R.string.mod_config_display_size_dp : R.string.mod_config_overlay_button_size_dp),
                        UnifiedMod.ConfigType.SLIDER_INT,
                        "56", "20", "100",
                        String.valueOf(manager.getOverlayButtonSize(modId))));
                configs.add(config(CFG_OVERLAY_OPACITY,
                        context.getString(R.string.mod_config_overlay_opacity_percent),
                        UnifiedMod.ConfigType.SLIDER_INT,
                        "100", "0", "100",
                        String.valueOf(manager.getOverlayOpacity(modId))));
            }
            configs.add(config(CFG_OVERLAY_LOCK,
                    context.getString(R.string.overlay_button_lock),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isOverlayLocked(modId))));
            configs.add(config(CFG_OVERLAY_SHOW_EVERYWHERE,
                    context.getString(R.string.mod_config_overlay_show_everywhere),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isOverlayShowEverywhere(modId))));
        }

        if (ModIds.CUSTOM_CROSSHAIR.equals(modId)) {
            configs.add(config(CFG_CROSSHAIR_STYLE,
                    context.getString(R.string.mod_config_crosshair_style),
                    UnifiedMod.ConfigType.RADIO,
                    "cross", "", "",
                    manager.getCrosshairStyle()));
            configs.add(config(CFG_CROSSHAIR_COLOR,
                    context.getString(R.string.mod_config_crosshair_color),
                    UnifiedMod.ConfigType.RADIO,
                    "white", "", "",
                    manager.getCrosshairColor()));
            configs.add(config(CFG_CROSSHAIR_SIZE,
                    context.getString(R.string.mod_config_crosshair_size),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "22", "8", "64",
                    String.valueOf(manager.getCrosshairSize())));
            configs.add(config(CFG_CROSSHAIR_GAP,
                    context.getString(R.string.mod_config_crosshair_gap),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "4", "0", "24",
                    String.valueOf(manager.getCrosshairGap())));
            configs.add(config(CFG_CROSSHAIR_THICKNESS,
                    context.getString(R.string.mod_config_crosshair_thickness),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "2", "1", "8",
                    String.valueOf(manager.getCrosshairThickness())));
            configs.add(config(CFG_CROSSHAIR_OUTLINE,
                    context.getString(R.string.mod_config_crosshair_outline),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isCrosshairOutlineEnabled())));
        }

        if (ModIds.PING_DISPLAY.equals(modId)) {
            configs.add(config(CFG_PING_HOST,
                    context.getString(R.string.mod_config_ping_host),
                    UnifiedMod.ConfigType.TEXT,
                    "", "", "",
                    manager.getPingHost()));
        }

        if (ModIds.CPS_DISPLAY.equals(modId)) {
            configs.add(config(CFG_CPS_SPLIT,
                    context.getString(R.string.mod_config_cps_separate),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isCpsSeparateSides())));
        }

        if (ModIds.FPS_DISPLAY.equals(modId)) {
            configs.add(config(CFG_FPS_GRAPH,
                    context.getString(R.string.mod_config_fps_graph),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isFpsGraphEnabled())));
            configs.add(config(CFG_FPS_MINMAX,
                    context.getString(R.string.mod_config_fps_minmax),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isFpsMinMaxEnabled())));
        }

        if (ModIds.SYSTEM_INFO.equals(modId)) {
            configs.add(config(CFG_SYSTEM_CLOCK,
                    context.getString(R.string.mod_config_system_clock),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isSystemClockEnabled())));
            configs.add(config(CFG_SYSTEM_CLOCK_24H,
                    context.getString(R.string.mod_config_system_clock_24h),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isSystemClock24Hour())));
            configs.add(config(CFG_SYSTEM_TIMER,
                    context.getString(R.string.mod_config_system_timer),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isSystemTimerEnabled())));
            configs.add(config(CFG_SYSTEM_RAM,
                    context.getString(R.string.mod_config_system_ram),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isSystemRamEnabled())));
        }

        if (ModIds.TOGGLE_HUD.equals(modId)) {
            configs.add(config(CFG_HIDE_LAUNCHER_HUD,
                    context.getString(R.string.mod_config_hide_launcher_hud),
                    UnifiedMod.ConfigType.TOGGLE,
                    "true", "", "",
                    String.valueOf(manager.isLauncherHudHideEnabled())));
        }

        if (ModIds.HOTBAR_SLOT.equals(modId)) {
            configs.add(config(CFG_HOTBAR_ITEM_ICONS,
                    context.getString(R.string.mod_config_hotbar_item_icons),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isHotbarItemIconsEnabled())));
            configs.add(config(CFG_HOTBAR_ITEM_COUNTS,
                    context.getString(R.string.mod_config_hotbar_item_counts),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isHotbarItemCountsEnabled())));
            for (int slot = 1; slot <= 9; slot++) {
                String enabledKey = hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_ENABLED);
                String overlayKey = ModIds.HOTBAR_SLOT + ":" + slot;
                configs.add(config(enabledKey,
                        context.getString(R.string.mod_config_hotbar_slot_enabled, slot),
                        UnifiedMod.ConfigType.TOGGLE,
                        "true", "", "",
                        String.valueOf(manager.isHotbarSlotEnabled(slot))));
                configs.add(config(hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_SIZE),
                        context.getString(R.string.mod_config_hotbar_slot_size, slot),
                        UnifiedMod.ConfigType.SLIDER_INT,
                        "56", "20", "100",
                        String.valueOf(manager.getOverlayButtonSize(overlayKey)), enabledKey));
                configs.add(config(hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_OPACITY),
                        context.getString(R.string.mod_config_hotbar_slot_opacity, slot),
                        UnifiedMod.ConfigType.SLIDER_INT,
                        "100", "0", "100",
                        String.valueOf(manager.getOverlayOpacity(overlayKey)), enabledKey));
            }
        }

        if (ModIds.AUTO_SPRINT.equals(modId)) {
            configs.add(config(CFG_AUTO_SPRINT_KEYBIND,
                    context.getString(R.string.mod_config_auto_sprint_keybind),
                    UnifiedMod.ConfigType.KEYBIND,
                    String.valueOf(manager.getDefaultInbuiltModKeybind(modId)), "", "",
                    String.valueOf(manager.getAutoSprintKeybind())));
        } else if (ModIds.VIRTUAL_CURSOR.equals(modId)) {
            configs.add(config(CFG_CURSOR_SENSITIVITY,
                    context.getString(R.string.mod_config_cursor_sensitivity_percent),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "120", "10", "200",
                    String.valueOf(manager.getCursorSensitivity())));
        } else if (ModIds.ZOOM.equals(modId)) {
            configs.add(config(CFG_ZOOM_LEVEL,
                    context.getString(R.string.mod_config_zoom_level_percent),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "10", "-20", "100",
                    String.valueOf(manager.getZoomLevel())));
            configs.add(config(CFG_ZOOM_TRANSITION,
                    context.getString(R.string.mod_config_zoom_transition),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "150", "0", "1000",
                    String.valueOf(manager.getZoomTransitionDuration())));
            configs.add(config(CFG_ZOOM_KEYBIND,
                    context.getString(R.string.mod_config_zoom_keybind),
                    UnifiedMod.ConfigType.KEYBIND,
                    String.valueOf(manager.getDefaultInbuiltModKeybind(modId)), "", "",
                    String.valueOf(manager.getZoomKeybind())));
        } else if (ModIds.GYRO.equals(modId)) {
            configs.add(config(CFG_GYRO_SENSITIVITY_MULTIPLIER,
                    context.getString(R.string.mod_config_gyro_sensitivity_multiplier),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "100", "25", "5000",
                    String.valueOf(manager.getGyroSensitivityMultiplier())));
            configs.add(config(CFG_GYRO_SENSITIVITY_X,
                    context.getString(R.string.mod_config_gyro_horizontal_speed),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "100", "10", "300",
                    String.valueOf(manager.getGyroSensitivityX())));
            configs.add(config(CFG_GYRO_SENSITIVITY_Y,
                    context.getString(R.string.mod_config_gyro_vertical_speed),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "100", "10", "300",
                    String.valueOf(manager.getGyroSensitivityY())));
            configs.add(config(CFG_GYRO_INVERT_X,
                    context.getString(R.string.mod_config_gyro_invert_x),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isGyroInvertX())));
            configs.add(config(CFG_GYRO_INVERT_Y,
                    context.getString(R.string.mod_config_gyro_invert_y),
                    UnifiedMod.ConfigType.TOGGLE,
                    "false", "", "",
                    String.valueOf(manager.isGyroInvertY())));
            configs.add(config(CFG_GYRO_DEADZONE,
                    context.getString(R.string.mod_config_gyro_small_movement_filter),
                    UnifiedMod.ConfigType.SLIDER_INT,
                    "5", "0", "100",
                    String.valueOf(manager.getGyroDeadzone())));
        }
        if (!ModIds.CHICK_PET.equals(modId) && !ModIds.AUTO_SPRINT.equals(modId) && !ModIds.ZOOM.equals(modId)) {
            configs.add(activationKeybind(context, manager, modId));
        }
        return configs;
    }

    private static UnifiedMod.ConfigEntry activationKeybind(Context context, InbuiltModManager manager, String modId) {
        return config(CFG_ACTIVATION_KEYBIND,
                context.getString(R.string.mod_config_activation_keybind),
                UnifiedMod.ConfigType.KEYBIND,
                String.valueOf(manager.getDefaultInbuiltModKeybind(modId)), "", "",
                String.valueOf(manager.getInbuiltModKeybind(modId)));
    }

    private static UnifiedMod.ConfigEntry config(String key, String displayName,
                                                 UnifiedMod.ConfigType type,
                                                 String defaultValue, String minValue,
                                                 String maxValue, String currentValue) {
        return config(key, displayName, type, defaultValue, minValue, maxValue, currentValue, "");
    }

    private static UnifiedMod.ConfigEntry config(String key, String displayName,
                                                 UnifiedMod.ConfigType type,
                                                 String defaultValue, String minValue,
                                                 String maxValue, String currentValue,
                                                 String dependsOn) {
        return new UnifiedMod.ConfigEntry(
                key, displayName, type, defaultValue, minValue, maxValue,
                currentValue, dependsOn
        );
    }

    private static String hotbarSlotConfigKey(int slot, String setting) {
        return CFG_HOTBAR_SLOT_PREFIX + slot + "_" + setting;
    }

    private static void setEnabled(InbuiltModManager manager, UnifiedMod mod, boolean enabled) {
        manager.setInbuiltModEnabled(mod.getId(), enabled);
        if (ModIds.NOTIFICATION_MANAGER.equals(mod.getId())) {
            manager.setNotificationsEnabled(enabled);
        }
        InbuiltOverlayManager overlayManager = InbuiltOverlayManager.getInstance();
        if (overlayManager != null) {
            overlayManager.handleModToggle(mod.getId(), enabled);
        }
    }

    private static void setConfig(Activity activity, InbuiltModManager manager, UnifiedMod mod,
                                  UnifiedMod.ConfigEntry config, String value) {
        if (ModIds.HOTBAR_SLOT.equals(mod.getId()) && setHotbarSlotConfig(manager, config.key, value)) return;
        switch (config.key) {
            case CFG_SHOW_NOTIFICATIONS:
                manager.setNotificationsEnabled(parseBoolean(value));
                break;
            case CFG_PREVIEW_NOTIFICATION:
                LauncherTools.previewNotification(activity);
                break;
            case CFG_ACTIVATION_KEYBIND:
                manager.setInbuiltModKeybind(mod.getId(), parseInt(value, manager.getInbuiltModKeybind(mod.getId())));
                break;
            case CFG_EDIT_CONTROLS:
                InbuiltOverlayManager overlayManager = InbuiltOverlayManager.getInstance();
                if (overlayManager != null) overlayManager.openPojavControlsEditor();
                break;
            case CFG_OVERLAY_SIZE:
                manager.setOverlayButtonSize(mod.getId(), parseInt(value, manager.getOverlayButtonSize(mod.getId())));
                break;
            case CFG_OVERLAY_OPACITY:
                manager.setOverlayOpacity(mod.getId(), parseInt(value, manager.getOverlayOpacity(mod.getId())));
                break;
            case CFG_OVERLAY_LOCK:
                manager.setOverlayLocked(mod.getId(), parseBoolean(value));
                break;
            case CFG_OVERLAY_SHOW_EVERYWHERE:
                manager.setOverlayShowEverywhere(mod.getId(), parseBoolean(value));
                break;
            case CFG_CPS_SPLIT:
                manager.setCpsSeparateSides(parseBoolean(value));
                InbuiltOverlayManager cpsManager = InbuiltOverlayManager.getInstance();
                if (cpsManager != null) cpsManager.applyConfigurationChanges(ModIds.CPS_DISPLAY);
                break;
            case CFG_FPS_GRAPH:
                manager.setFpsGraphEnabled(parseBoolean(value));
                InbuiltOverlayManager fpsGraphManager = InbuiltOverlayManager.getInstance();
                if (fpsGraphManager != null) fpsGraphManager.applyConfigurationChanges(ModIds.FPS_DISPLAY);
                break;
            case CFG_FPS_MINMAX:
                manager.setFpsMinMaxEnabled(parseBoolean(value));
                InbuiltOverlayManager fpsMinMaxManager = InbuiltOverlayManager.getInstance();
                if (fpsMinMaxManager != null) fpsMinMaxManager.applyConfigurationChanges(ModIds.FPS_DISPLAY);
                break;
            case CFG_CROSSHAIR_STYLE:
            case CFG_CROSSHAIR_COLOR:
            case CFG_CROSSHAIR_SIZE:
            case CFG_CROSSHAIR_GAP:
            case CFG_CROSSHAIR_THICKNESS:
            case CFG_CROSSHAIR_OUTLINE:
                if (CFG_CROSSHAIR_STYLE.equals(config.key)) manager.setCrosshairStyle(value);
                else if (CFG_CROSSHAIR_COLOR.equals(config.key)) manager.setCrosshairColor(value);
                else if (CFG_CROSSHAIR_SIZE.equals(config.key)) manager.setCrosshairSize(parseInt(value, manager.getCrosshairSize()));
                else if (CFG_CROSSHAIR_GAP.equals(config.key)) manager.setCrosshairGap(parseInt(value, manager.getCrosshairGap()));
                else if (CFG_CROSSHAIR_THICKNESS.equals(config.key)) manager.setCrosshairThickness(parseInt(value, manager.getCrosshairThickness()));
                else manager.setCrosshairOutlineEnabled(parseBoolean(value));
                InbuiltOverlayManager crosshairManager = InbuiltOverlayManager.getInstance();
                if (crosshairManager != null) crosshairManager.applyConfigurationChanges(ModIds.CUSTOM_CROSSHAIR);
                break;
            case CFG_FOV_VALUE:
                manager.setFovChangerValue(parseInt(value, manager.getFovChangerValue()));
                break;
            case CFG_PING_HOST:
                manager.setPingHost(value);
                InbuiltOverlayManager pingManager = InbuiltOverlayManager.getInstance();
                if (pingManager != null) pingManager.applyConfigurationChanges(ModIds.PING_DISPLAY);
                break;
            case CFG_SYSTEM_CLOCK:
            case CFG_SYSTEM_CLOCK_24H:
            case CFG_SYSTEM_TIMER:
            case CFG_SYSTEM_RAM:
                if (CFG_SYSTEM_CLOCK.equals(config.key)) manager.setSystemClockEnabled(parseBoolean(value));
                else if (CFG_SYSTEM_CLOCK_24H.equals(config.key)) manager.setSystemClock24Hour(parseBoolean(value));
                else if (CFG_SYSTEM_TIMER.equals(config.key)) manager.setSystemTimerEnabled(parseBoolean(value));
                else manager.setSystemRamEnabled(parseBoolean(value));
                InbuiltOverlayManager systemManager = InbuiltOverlayManager.getInstance();
                if (systemManager != null) systemManager.applyConfigurationChanges(ModIds.SYSTEM_INFO);
                break;
            case CFG_HIDE_LAUNCHER_HUD:
                manager.setLauncherHudHideEnabled(parseBoolean(value));
                InbuiltOverlayManager hudManager = InbuiltOverlayManager.getInstance();
                if (hudManager != null) hudManager.refreshRuntimeVisibility();
                break;
            case CFG_AUTO_SPRINT_KEYBIND:
                manager.setAutoSprintKeybind(parseInt(value, manager.getAutoSprintKeybind()));
                break;
            case CFG_CURSOR_SENSITIVITY:
                manager.setCursorSensitivity(parseInt(value, manager.getCursorSensitivity()));
                break;
            case CFG_ZOOM_LEVEL:
                manager.setZoomLevel(parseInt(value, manager.getZoomLevel()));
                break;
            case CFG_ZOOM_TRANSITION:
                manager.setZoomTransitionDuration(parseInt(value, manager.getZoomTransitionDuration()));
                break;
            case CFG_ZOOM_KEYBIND:
                manager.setZoomKeybind(parseInt(value, manager.getZoomKeybind()));
                break;
            case CFG_GYRO_SENSITIVITY_MULTIPLIER:
                manager.setGyroSensitivityMultiplier(parseInt(value, manager.getGyroSensitivityMultiplier()));
                break;
            case CFG_GYRO_SENSITIVITY_X:
                manager.setGyroSensitivityX(parseInt(value, manager.getGyroSensitivityX()));
                break;
            case CFG_GYRO_SENSITIVITY_Y:
                manager.setGyroSensitivityY(parseInt(value, manager.getGyroSensitivityY()));
                break;
            case CFG_GYRO_INVERT_X:
                manager.setGyroInvertX(parseBoolean(value));
                break;
            case CFG_GYRO_INVERT_Y:
                manager.setGyroInvertY(parseBoolean(value));
                break;
            case CFG_GYRO_DEADZONE:
                manager.setGyroDeadzone(parseInt(value, manager.getGyroDeadzone()));
                break;
            case CFG_HOTBAR_ITEM_ICONS:
                manager.setHotbarItemIconsEnabled(parseBoolean(value));
                break;
            case CFG_HOTBAR_ITEM_COUNTS:
                manager.setHotbarItemCountsEnabled(parseBoolean(value));
                break;
            default:
                break;
        }
    }

    private static boolean setHotbarSlotConfig(InbuiltModManager manager, String key, String value) {
        for (int slot = 1; slot <= 9; slot++) {
            String overlayKey = ModIds.HOTBAR_SLOT + ":" + slot;
            if (hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_ENABLED).equals(key)) {
                manager.setHotbarSlotEnabled(slot, parseBoolean(value));
                return true;
            }
            if (hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_SIZE).equals(key)) {
                manager.setOverlayButtonSize(overlayKey, parseInt(value, manager.getOverlayButtonSize(overlayKey)));
                return true;
            }
            if (hotbarSlotConfigKey(slot, CFG_HOTBAR_SLOT_OPACITY).equals(key)) {
                manager.setOverlayOpacity(overlayKey, parseInt(value, manager.getOverlayOpacity(overlayKey)));
                return true;
            }
        }
        return false;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String value) {
        return "true".equalsIgnoreCase(value) || "1".equals(value);
    }
}
