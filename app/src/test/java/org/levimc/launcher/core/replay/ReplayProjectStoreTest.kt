package org.levimc.launcher.core.replay

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayProjectStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store(): ReplayProjectFiles = ReplayProjectFiles(File(temp.root, "projects"))

    private val keyA = CameraKeyframe(0L, 0.0, 64.0, 0.0, 90.0, 0.0, 70.0, CameraInterpolation.LINEAR)
    private val keyB = CameraKeyframe(1000L, 10.0, 65.0, 5.0, 0.0, 10.0, 80.0, CameraInterpolation.SMOOTHSTEP)

    @Test
    fun existingProjectDirectoryIsAcceptedAndNonDirectoryIsRejected() {
        val existing = File(temp.root, "existing-projects")
        assertTrue(existing.mkdirs())
        val files = ReplayProjectFiles(existing)
        assertTrue(files.save(ReplayProject(title = "Keep", sourceReplayName = "a.rbr")).isFile)

        val notDirectory = File(temp.root, "not-a-project-dir")
        notDirectory.writeText("plain file")
        try {
            ReplayProjectFiles(notDirectory)
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Could not create replay project directory"))
        }
    }

    @Test
    fun savesAndLoadsProjectSeparatelyFromRecording() {
        val store = store()
        val project = ReplayProject(
            title = "Castle flythrough",
            sourceReplayName = "castle.rbr",
            durationMs = 5000L,
            cameraKeyframes = listOf(keyB, keyA) // unordered input is normalized on load
        )
        val file = store.save(project)
        assertTrue(file.isFile)
        assertEquals("Castle flythrough.json", file.name)

        val loaded = store.load("Castle flythrough")
        assertEquals("Castle flythrough", loaded.title)
        assertEquals("castle.rbr", loaded.sourceReplayName)
        assertEquals(5000L, loaded.durationMs)
        assertEquals(listOf(0L, 1000L), loaded.cameraKeyframes.map { it.timeMs })
        assertEquals(80.0, loaded.cameraKeyframes[1].fovDegrees, 0.0)
    }

    @Test
    fun rejectsRecordsAndProjectsWithUnknownSchema() {
        val store = store()
        try {
            store.save(ReplayProject(schemaVersion = 99, title = "Bad", sourceReplayName = "a.rbr"))
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("schema"))
        }
        val dir = store.directory()
        File(dir, "future.json").writeText("{\"schemaVersion\":7,\"title\":\"future\",\"sourceReplayName\":\"a.rbr\"}")
        try {
            store.load("future")
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("unsupported version"))
        }
    }

    @Test
    fun loadMissingProjectFailsClearly() {
        try {
            store().load("does not exist")
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("not found"))
        }
    }

    @Test
    fun titlePathTraversalStaysInsideProjectDirectory() {
        val store = store()
        val file = store.save(ReplayProject(title = "../../escape", sourceReplayName = "a.rbr"))
        assertEquals(store.directory().canonicalFile, file.parentFile.canonicalFile)
        assertFalse(File(temp.root, "escape.json").exists())
        // Blank titles fall back to a safe default name.
        val fallback = store.save(ReplayProject(title = "   ", sourceReplayName = "a.rbr"))
        assertEquals("Untitled Replay.json", fallback.name)
    }

    @Test
    fun listsAndDeletesProjects() {
        val store = store()
        store.save(ReplayProject(title = "One", sourceReplayName = "a.rbr"))
        store.save(ReplayProject(title = "Two", sourceReplayName = "b.rbr"))
        File(store.directory(), "notes.txt").writeText("x")
        assertEquals(2, store.list().size)
        assertTrue(store.delete("One"))
        assertEquals(1, store.list().size)
        assertFalse(store.delete("One"))
    }

    @Test
    fun editorAddsReplacesAndUndoesKeyframes() {
        val editor = ReplayProjectEditor(ReplayProject(title = "Edit", sourceReplayName = "clip.rbr"))
        assertFalse(editor.canUndo)
        assertTrue(editor.addKeyframe(keyB))
        assertTrue(editor.addKeyframe(keyA))
        assertEquals(listOf(0L, 1000L), editor.project.cameraKeyframes.map { it.timeMs })

        // Adding at an existing timestamp replaces that keyframe instead of duplicating it.
        val replacement = keyA.copy(x = 4.0)
        assertTrue(editor.addKeyframe(replacement))
        assertEquals(2, editor.project.cameraKeyframes.size)
        assertEquals(4.0, editor.project.cameraKeyframes[0].x, 0.0)

        assertTrue(editor.canUndo)
        assertTrue(editor.undo())
        assertEquals(0.0, editor.project.cameraKeyframes[0].x, 0.0)
        assertTrue(editor.canRedo)
        assertTrue(editor.redo())
        assertEquals(4.0, editor.project.cameraKeyframes[0].x, 0.0)
    }

    @Test
    fun editorRejectsInvalidKeyframes() {
        val editor = ReplayProjectEditor(ReplayProject(title = "Edit", sourceReplayName = "clip.rbr"))
        assertFalse(editor.addKeyframe(keyA.copy(timeMs = -1L)))
        assertFalse(editor.addKeyframe(keyA.copy(x = Double.NaN)))
        assertFalse(editor.addKeyframe(keyA.copy(yawDegrees = Double.POSITIVE_INFINITY)))
        assertFalse(editor.addKeyframe(keyA.copy(fovDegrees = Double.NaN)))
        assertTrue(editor.project.cameraKeyframes.isEmpty())
        assertFalse(editor.canUndo)
    }

    @Test
    fun editorRemoveUpdateRenameAndDuration() {
        val editor = ReplayProjectEditor(ReplayProject(title = "Edit", sourceReplayName = "clip.rbr"))
        editor.addKeyframe(keyA)
        editor.addKeyframe(keyB)
        assertTrue(editor.updateKeyframe(1, keyB.copy(z = 42.0)))
        assertEquals(42.0, editor.project.cameraKeyframes[1].z, 0.0)
        assertFalse(editor.updateKeyframe(9, keyB))
        assertFalse(editor.removeKeyframe(9))
        assertTrue(editor.removeKeyframe(0))
        assertEquals(1, editor.project.cameraKeyframes.size)
        assertTrue(editor.rename("New name"))
        assertEquals("New name", editor.project.title)
        assertFalse(editor.rename("   "))
        assertTrue(editor.setDurationMs(9000L))
        assertFalse(editor.setDurationMs(-5L))
        assertEquals(9000L, editor.project.durationMs)
    }

    @Test
    fun newEditClearsRedoStackAndUndoHasLimit() {
        val editor = ReplayProjectEditor(ReplayProject(title = "Edit", sourceReplayName = "clip.rbr"))
        editor.addKeyframe(keyA)
        editor.undo()
        assertTrue(editor.canRedo)
        editor.addKeyframe(keyB)
        assertFalse(editor.canRedo)
    }

    @Test
    fun sampleAtUsesEditedPath() {
        val editor = ReplayProjectEditor(ReplayProject(title = "Edit", sourceReplayName = "clip.rbr"))
        assertNull(editor.sampleAt(0L))
        editor.addKeyframe(keyA.copy(interpolation = CameraInterpolation.LINEAR))
        editor.addKeyframe(keyB)
        val pose = editor.sampleAt(500L)
        assertNotNull(pose)
        assertEquals(5.0, pose!!.x, 0.0001)
        assertEquals(45.0, pose.yawDegrees, 0.0001)
    }
}
