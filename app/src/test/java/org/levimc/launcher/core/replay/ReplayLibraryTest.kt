package org.levimc.launcher.core.replay

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayLibraryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun library(maxBytes: Long = 1024L * 1024L): ReplayLibrary =
        ReplayLibrary(File(temp.root, "replays"), maxBytes)

    @Test
    fun existingDirectoryIsAcceptedAndNonDirectoryIsRejected() {
        val existing = File(temp.root, "existing-replays")
        assertTrue(existing.mkdirs())
        val library = ReplayLibrary(existing)
        assertTrue(library.directory().isDirectory)

        val notDirectory = File(temp.root, "not-a-replay-dir")
        notDirectory.writeText("plain file")
        try {
            ReplayLibrary(notDirectory)
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Could not create Rabbit replay directory"))
        }
    }

    @Test
    fun importsRbrAndFlrreplay() {
        val library = library()
        val rbr = library.importStream("match.rbr", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        assertEquals("match.rbr", rbr.file.name)
        assertEquals(ReplayConstants.EXT_RBR, rbr.extension)
        assertTrue(rbr.isRabbitFormat)

        val flr = library.importStream("session.FLRREPLAY", ByteArrayInputStream(byteArrayOf(9, 9)))
        assertEquals("flrreplay", flr.extension)
        assertTrue(flr.isOpaqueFormat)
        assertEquals(2, library.list().size)
    }

    @Test
    fun rejectsUnsupportedExtension() {
        val library = library()
        try {
            library.importStream("clip.mp4", ByteArrayInputStream(byteArrayOf(1)))
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Unsupported replay file"))
        }
        assertTrue(library.list().isEmpty())
    }

    @Test
    fun rejectsMissingOrEmptyName() {
        val library = library()
        for (name in listOf(null, "", "   ")) {
            try {
                library.importStream(name, ByteArrayInputStream(byteArrayOf(1)))
                fail("Expected IOException for name=$name")
            } catch (error: IOException) {
                // Expected: unsupported, empty, or file is empty/small.
            }
        }
        assertTrue(library.list().isEmpty())
    }

    @Test
    fun rejectsEmptyFileAndLeavesNoTempFiles() {
        val library = library()
        try {
            library.importStream("empty.rbr", ByteArrayInputStream(ByteArray(0)))
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("empty"))
        }
        assertTrue(library.list().isEmpty())
        val leftovers = library.directory().listFiles()!!.filter { it.name.startsWith(".") }
        assertTrue("Temp files were left behind: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun rejectsLargeFileAndDeletesPartialImport() {
        val library = library(maxBytes = 1024L)
        val big = ByteArray(4096)
        try {
            library.importStream("big.rbr", ByteArrayInputStream(big))
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("too large"))
        }
        assertTrue(library.list().isEmpty())
        assertTrue(library.directory().listFiles()!!.none { it.name.contains("importing") })
    }

    @Test
    fun duplicateNamesGetNumberedSuffix() {
        val library = library()
        val first = library.importStream("run.rbr", ByteArrayInputStream(byteArrayOf(1)))
        val second = library.importStream("run.rbr", ByteArrayInputStream(byteArrayOf(2)))
        val third = library.importStream("run.rbr", ByteArrayInputStream(byteArrayOf(3)))
        assertEquals("run.rbr", first.file.name)
        assertEquals("run (1).rbr", second.file.name)
        assertEquals("run (2).rbr", third.file.name)
        // The original import is untouched.
        assertEquals(1L, first.file.length())
    }

    @Test
    fun unsafeNamesStayInsideLibraryDirectory() {
        val library = library()
        val clip = library.importStream("../../escape.rbr", ByteArrayInputStream(byteArrayOf(1)))
        assertEquals(library.directory().canonicalFile, clip.file.parentFile.canonicalFile)
        assertFalse(File(temp.root, "escape.rbr").exists())
        assertFalse(clip.file.name.contains(".."))
    }

    @Test
    fun deleteInsideLibraryWorks() {
        val library = library()
        val clip = library.importStream("delete-me.rbr", ByteArrayInputStream(byteArrayOf(1)))
        assertTrue(library.delete(clip))
        assertFalse(clip.file.exists())
        assertTrue(library.list().isEmpty())
    }

    @Test
    fun deleteOutsideLibraryIsRefused() {
        val library = library()
        library.list()
        val outside = File(temp.root, "outside.rbr")
        outside.writeBytes(byteArrayOf(1, 2, 3))
        val clip = ReplayClip(outside, outside.length(), outside.lastModified(), "rbr")
        assertFalse(library.delete(clip))
        assertTrue("Outside file must not be deleted", outside.exists())
    }

    @Test
    fun deleteDirectoryOrSubdirectoryIsRefused() {
        val library = library()
        val subDir = File(library.directory(), "nested.rbr").also { it.mkdirs() }
        val clip = ReplayClip(subDir, 0, 0, "rbr")
        assertFalse(library.delete(clip))
        assertTrue(subDir.exists())
        subDir.delete()
    }

    @Test
    fun listIgnoresPartialAndImportingFilesAndSortsNewestFirst() {
        val library = library()
        val older = library.importStream("old.rbr", ByteArrayInputStream(byteArrayOf(1)))
        older.file.setLastModified(1_000_000L)
        val newer = library.importStream("new.flrreplay", ByteArrayInputStream(byteArrayOf(2)))
        newer.file.setLastModified(2_000_000L)
        File(library.directory(), "hidden.rbr.partial").writeBytes(byteArrayOf(1))
        File(library.directory(), ".importing.rbr.importing").writeBytes(byteArrayOf(1))
        File(library.directory(), "notes.txt").writeText("x")
        val listed = library.list()
        assertEquals(listOf("new.flrreplay", "old.rbr"), listed.map { it.file.name })
    }
}
