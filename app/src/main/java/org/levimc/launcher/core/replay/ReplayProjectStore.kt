package org.levimc.launcher.core.replay

import android.content.Context
import com.google.gson.GsonBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Pure JSON project storage. Projects live in their own directory; the source replay file is
 * never written or modified by the editor.
 */
class ReplayProjectFiles(private val directory: File) {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    init {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create replay project directory")
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun save(project: ReplayProject): File {
        if (project.schemaVersion != PROJECT_SCHEMA_VERSION) {
            throw IOException("Unsupported replay project schema (${project.schemaVersion})")
        }
        val target = projectFile(project.title)
        val temp = File(directory, ".${target.name}.tmp")
        try {
            OutputStreamWriter(FileOutputStream(temp), Charsets.UTF_8).use { writer ->
                gson.toJson(project, writer)
                writer.flush()
            }
            if (!temp.renameTo(target)) throw IOException("Could not save replay project")
            return target
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun load(title: String): ReplayProject {
        val file = projectFile(title)
        if (!file.isFile) throw IOException("Replay project was not found")
        FileInputStream(file).use { input ->
            InputStreamReader(input, Charsets.UTF_8).use { reader ->
                val project = gson.fromJson(reader, ReplayProject::class.java)
                    ?: throw IOException("Replay project is empty or invalid")
                if (project.schemaVersion != PROJECT_SCHEMA_VERSION) {
                    throw IOException("This replay project was created by an unsupported version")
                }
                return project.copy(cameraKeyframes = ReplayCameraPath.normalize(project.cameraKeyframes))
            }
        }
    }

    fun list(): List<File> = directory.listFiles { file ->
        file.isFile && file.extension.equals("json", ignoreCase = true)
    }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun delete(title: String): Boolean = projectFile(title).let { it.isFile && it.delete() }

    fun directory(): File = directory

    private fun projectFile(title: String): File {
        val safe = title.trim().replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim().trimStart('.').take(ReplayConstants.MAX_PROJECT_TITLE_LENGTH)
            .ifBlank { "Untitled Replay" }
        return File(directory, "$safe.json")
    }

    companion object {
        const val PROJECT_SCHEMA_VERSION = 1
    }
}

/** Android-facing project store: keeps projects in the app's private files directory. */
class ReplayProjectStore(context: Context) {
    private val files = ReplayProjectFiles(File(context.applicationContext.filesDir, "replay-projects"))

    fun save(project: ReplayProject): File = files.save(project)
    fun load(title: String): ReplayProject = files.load(title)
    fun list(): List<File> = files.list()
    fun delete(title: String): Boolean = files.delete(title)
    fun directory(): File = files.directory()
}

/**
 * Small keyframe editor model with undo/redo. It edits the camera project only; the original
 * recording is untouched. Keyframes are kept in time order, and adding a keyframe at an
 * existing timestamp replaces it.
 */
class ReplayProjectEditor(initial: ReplayProject) {
    var project: ReplayProject = initial.copy(cameraKeyframes = ReplayCameraPath.normalize(initial.cameraKeyframes))
        private set

    private val undoStack = ArrayDeque<ReplayProject>()
    private val redoStack = ArrayDeque<ReplayProject>()
    private val historyLimit = 64

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun canAddKeyframe(keyframe: CameraKeyframe): Boolean =
        keyframe.timeMs >= 0L && keyframe.x.isFinite() && keyframe.y.isFinite() && keyframe.z.isFinite() &&
            keyframe.yawDegrees.isFinite() && keyframe.pitchDegrees.isFinite() && keyframe.fovDegrees.isFinite()

    /** Adds a keyframe, replacing an existing keyframe at the same time. */
    fun addKeyframe(keyframe: CameraKeyframe): Boolean {
        if (!canAddKeyframe(keyframe)) return false
        val existing = project.cameraKeyframes.indexOfFirst { it.timeMs == keyframe.timeMs }
        val next = if (existing >= 0) {
            project.cameraKeyframes.toMutableList().also { it[existing] = keyframe }
        } else {
            project.cameraKeyframes + keyframe
        }
        return commit(project.copy(
            cameraKeyframes = ReplayCameraPath.normalize(next),
            durationMs = maxOf(project.durationMs, keyframe.timeMs)
        ))
    }

    fun removeKeyframe(index: Int): Boolean {
        val keys = project.cameraKeyframes
        if (index !in keys.indices) return false
        return commit(project.copy(cameraKeyframes = keys.filterIndexed { i, _ -> i != index }))
    }

    fun updateKeyframe(index: Int, keyframe: CameraKeyframe): Boolean {
        val keys = project.cameraKeyframes
        if (index !in keys.indices || !canAddKeyframe(keyframe)) return false
        val next = keys.toMutableList().also { it[index] = keyframe }
        return commit(project.copy(
            cameraKeyframes = ReplayCameraPath.normalize(next),
            durationMs = maxOf(project.durationMs, keyframe.timeMs)
        ))
    }

    fun setDurationMs(durationMs: Long): Boolean {
        if (durationMs < 0L || durationMs == project.durationMs) return false
        return commit(project.copy(durationMs = durationMs))
    }

    fun rename(title: String): Boolean {
        val clean = title.trim().take(ReplayConstants.MAX_PROJECT_TITLE_LENGTH)
        if (clean.isEmpty() || clean == project.title) return false
        return commit(project.copy(title = clean))
    }

    fun undo(): Boolean {
        val previous = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(project)
        if (redoStack.size > historyLimit) redoStack.removeFirst()
        project = previous
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(project)
        if (undoStack.size > historyLimit) undoStack.removeFirst()
        project = next
        return true
    }

    fun sampleAt(timeMs: Long): CameraPose? = ReplayCameraPath.sample(project.cameraKeyframes, timeMs)

    private fun commit(updated: ReplayProject): Boolean {
        if (updated == project) return false
        undoStack.addLast(project)
        if (undoStack.size > historyLimit) undoStack.removeFirst()
        redoStack.clear()
        project = updated
        return true
    }
}
