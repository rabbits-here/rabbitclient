package org.levimc.launcher.core.replay

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import org.levimc.launcher.R
import java.io.File

/**
 * Builds the Android share intent for the exported `.mcpack`.
 *
 * The `.mcpack` lives in app-specific external storage and is exposed with the app's
 * FileProvider. ClipData and the read grant are both set so every chooser target (including
 * Minecraft) can read the URI on Android 10-15. This never requests broad storage access.
 */
object ReplayPackSharing {
    const val MIME_TYPE = "application/octet-stream"

    @JvmStatic
    fun buildChooser(activity: Activity, mcpack: File): Intent {
        val uri = FileProvider.getUriForFile(
            activity,
            activity.packageName + ".fileprovider",
            mcpack
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, mcpack.name)
            clipData = ClipData.newRawUri(mcpack.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, activity.getString(R.string.replay_pack_share_title)).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    @JvmStatic
    fun share(activity: Activity, mcpack: File): Boolean = try {
        activity.startActivity(buildChooser(activity, mcpack))
        true
    } catch (_: Exception) {
        false
    }
}
