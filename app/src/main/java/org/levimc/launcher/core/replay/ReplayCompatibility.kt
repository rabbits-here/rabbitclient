package org.levimc.launcher.core.replay

import org.levimc.launcher.core.minecraft.MinecraftVersion

/**
 * Version check for the Bedrock Script API add-on recorder.
 *
 * The add-on uses only the stable `@minecraft/server` 1.17.0 module, which is available on
 * Minecraft Bedrock 1.21.60 and newer (official script module version table). This check
 * compares the launcher's selected Minecraft version with that minimum. It never enables
 * native recording, playback or camera control.
 */
data class ReplayCompatibilityResult(
    val installedVersion: String?,
    val minimumVersion: String,
    val requiredScriptModule: String,
    /** true = supported, false = too old, null = version unknown. */
    val supported: Boolean?,
    val status: String,
    val detail: String
)

object ReplayCompatibility {
    const val MIN_MINECRAFT_VERSION = "1.21.60"
    const val REQUIRED_SCRIPT_MODULE = "1.17.0"
    const val MIN_ENGINE_VERSION = "1.21.60"

    @JvmStatic
    fun isSupported(version: String?): Boolean {
        val clean = normalize(version) ?: return false
        return MinecraftVersion.isAtLeast(clean, MIN_MINECRAFT_VERSION)
    }

    @JvmStatic
    fun check(version: String?): ReplayCompatibilityResult {
        val clean = normalize(version)
        if (clean == null) {
            return ReplayCompatibilityResult(
                installedVersion = version,
                minimumVersion = MIN_MINECRAFT_VERSION,
                requiredScriptModule = REQUIRED_SCRIPT_MODULE,
                supported = null,
                status = "Unknown Minecraft version",
                detail = "Select or install Minecraft Bedrock $MIN_MINECRAFT_VERSION or newer to use the Script API add-on recorder."
            )
        }
        val ok = MinecraftVersion.isAtLeast(clean, MIN_MINECRAFT_VERSION)
        return ReplayCompatibilityResult(
            installedVersion = clean,
            minimumVersion = MIN_MINECRAFT_VERSION,
            requiredScriptModule = REQUIRED_SCRIPT_MODULE,
            supported = ok,
            status = if (ok) "Supported" else "Not supported",
            detail = if (ok) {
                "Minecraft Bedrock $clean supports the add-on recorder " +
                    "(@minecraft/server $REQUIRED_SCRIPT_MODULE stable track, minimum $MIN_MINECRAFT_VERSION)."
            } else {
                "Minecraft Bedrock $clean is older than $MIN_MINECRAFT_VERSION. " +
                    "The add-on recorder needs @minecraft/server $REQUIRED_SCRIPT_MODULE, so it will not load."
            }
        )
    }

    private fun normalize(version: String?): String? {
        val trimmed = version?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.equals("unknown", ignoreCase = true)) return null
        if (trimmed.equals("null", ignoreCase = true)) return null
        if (trimmed.equals("Unknown version", ignoreCase = true)) return null
        return trimmed
    }
}
