package org.levimc.launcher.core.mods.inbuilt;

import android.app.Activity;

import org.levimc.launcher.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Requested modules that this launcher cannot honestly implement on Bedrock Android.
 * They are listed with an explicit Unavailable or Planned status instead of a toggle that
 * would do nothing; anything that can work lives in {@link InbuiltModuleProvider} with a real
 * implementation. Planned entries are launcher-side work that does not need game hooks.
 */
public final class AdditionalModuleProvider {
    private static final String GROUP_ID = "additional";

    private static final class Entry {
        final String id;
        final int nameRes;
        final int descRes;
        final boolean planned;

        Entry(String id, int nameRes, int descRes, boolean planned) {
            this.id = id;
            this.nameRes = nameRes;
            this.descRes = descRes;
            this.planned = planned;
        }
    }

    private static final Entry[] ENTRIES = {
            new Entry("toggle_sneak", R.string.additional_mod_toggle_sneak, R.string.additional_mod_toggle_sneak_desc, false),
            new Entry("hit_color", R.string.additional_mod_hit_color, R.string.additional_mod_hit_color_desc, false),
            new Entry("combo_counter", R.string.additional_mod_combo_counter, R.string.additional_mod_combo_counter_desc, false),
            new Entry("hit_indicator", R.string.additional_mod_hit_indicator, R.string.additional_mod_hit_indicator_desc, false),
            new Entry("reach_display", R.string.additional_mod_reach_display, R.string.additional_mod_reach_display_desc, false),
            new Entry("keystrokes", R.string.additional_mod_keystrokes, R.string.additional_mod_keystrokes_desc, false),
            new Entry("armor_hud", R.string.additional_mod_armor_hud, R.string.additional_mod_armor_hud_desc, false),
            new Entry("potion_hud", R.string.additional_mod_potion_hud, R.string.additional_mod_potion_hud_desc, false),
            new Entry("direction_hud", R.string.additional_mod_direction_hud, R.string.additional_mod_direction_hud_desc, false),
            new Entry("biome_display", R.string.additional_mod_biome_display, R.string.additional_mod_biome_display_desc, false),
            new Entry("speedometer", R.string.additional_mod_speedometer, R.string.additional_mod_speedometer_desc, false),
            new Entry("boss_bar_customizer", R.string.additional_mod_boss_bar_customizer, R.string.additional_mod_boss_bar_customizer_desc, false),
            new Entry("damage_indicator", R.string.additional_mod_damage_indicator, R.string.additional_mod_damage_indicator_desc, false),
            new Entry("target_information", R.string.additional_mod_target_information, R.string.additional_mod_target_information_desc, false),
            new Entry("chat_customizer", R.string.additional_mod_chat_customizer, R.string.additional_mod_chat_customizer_desc, false),
            new Entry("notification_manager", R.string.additional_mod_notification_manager, R.string.additional_mod_notification_manager_desc, true),
            new Entry("motion_blur", R.string.additional_mod_motion_blur, R.string.additional_mod_motion_blur_desc, false),
            new Entry("custom_sky", R.string.additional_mod_custom_sky, R.string.additional_mod_custom_sky_desc, false),
            new Entry("low_fire", R.string.additional_mod_low_fire, R.string.additional_mod_low_fire_desc, false),
            new Entry("clear_water", R.string.additional_mod_clear_water, R.string.additional_mod_clear_water_desc, false),
            new Entry("custom_weather", R.string.additional_mod_custom_weather, R.string.additional_mod_custom_weather_desc, false),
            new Entry("nametag_customizer", R.string.additional_mod_nametag_customizer, R.string.additional_mod_nametag_customizer_desc, false),
            new Entry("particles_customizer", R.string.additional_mod_particles_customizer, R.string.additional_mod_particles_customizer_desc, false),
            new Entry("damage_particles", R.string.additional_mod_damage_particles, R.string.additional_mod_damage_particles_desc, false),
            new Entry("custom_totem", R.string.additional_mod_custom_totem, R.string.additional_mod_custom_totem_desc, false),
            new Entry("cape_preview", R.string.additional_mod_cape_preview, R.string.additional_mod_cape_preview_desc, true),
            new Entry("main_menu_background", R.string.additional_mod_main_menu_background, R.string.additional_mod_main_menu_background_desc, true),
            new Entry("auto_tool", R.string.additional_mod_auto_tool, R.string.additional_mod_auto_tool_desc, false),
            new Entry("inventory_search", R.string.additional_mod_inventory_search, R.string.additional_mod_inventory_search_desc, false),
            new Entry("quick_craft", R.string.additional_mod_quick_craft, R.string.additional_mod_quick_craft_desc, false),
            new Entry("quick_settings", R.string.additional_mod_quick_settings, R.string.additional_mod_quick_settings_desc, true),
            new Entry("screenshot_manager", R.string.additional_mod_screenshot_manager, R.string.additional_mod_screenshot_manager_desc, true),
            new Entry("rabbit_hud", R.string.additional_mod_rabbit_hud, R.string.additional_mod_rabbit_hud_desc, true),
            new Entry("rabbit_cosmetics", R.string.additional_mod_rabbit_cosmetics, R.string.additional_mod_rabbit_cosmetics_desc, false),
            new Entry("rabbit_profiles", R.string.additional_mod_rabbit_profiles, R.string.additional_mod_rabbit_profiles_desc, true),
            new Entry("rabbit_themes", R.string.additional_mod_rabbit_themes, R.string.additional_mod_rabbit_themes_desc, true),
            new Entry("rabbit_presets", R.string.additional_mod_rabbit_presets, R.string.additional_mod_rabbit_presets_desc, true),
            new Entry("rabbit_config_sync", R.string.additional_mod_rabbit_config_sync, R.string.additional_mod_rabbit_config_sync_desc, true),
            new Entry("rabbit_diagnostics", R.string.additional_mod_rabbit_diagnostics, R.string.additional_mod_rabbit_diagnostics_desc, true),
    };

    private AdditionalModuleProvider() {
    }

    public static List<UnifiedMod> load(Activity activity) {
        String groupName = activity.getString(R.string.mod_menu_group_additional);
        List<UnifiedMod> modules = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            UnifiedMod module = new UnifiedMod(entry.id, activity.getString(entry.nameRes),
                    activity.getString(entry.descRes), GROUP_ID, UnifiedMod.Source.INBUILT,
                    false, Collections.emptyList(), false, GROUP_ID, groupName, null, null);
            module.setToggleAvailable(false);
            module.setStatusLabel(activity.getString(entry.planned
                    ? R.string.additional_status_planned : R.string.additional_status_unavailable));
            modules.add(module);
        }
        return modules;
    }
}
