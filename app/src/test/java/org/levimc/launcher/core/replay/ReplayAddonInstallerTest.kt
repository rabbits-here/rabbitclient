package org.levimc.launcher.core.replay

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayAddonInstallerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val pack = mapOf(
        "manifest.json" to "{\"format_version\":2,\"header\":{\"name\":\"new\"}}".toByteArray(),
        "scripts/main.js" to "// main v2".toByteArray(),
        "scripts/trace.js" to "// trace v2".toByteArray()
    )

    private fun root(name: String = "development_behavior_packs"): File =
        File(temp.root, name).apply { assertTrue(mkdirs()) }

    private fun write(dir: File, name: String, text: String) {
        val file = File(dir, name)
        assertTrue(file.parentFile == null || file.parentFile.isDirectory || file.parentFile.mkdirs())
        file.writeText(text)
    }

    @Test
    fun alreadyExistingStagingDirectoryIsAccepted() {
        val root = root()
        val staging = File(root, ".rabbit_replay_bp.tmp-existing")
        assertTrue(File(staging, "scripts").mkdirs())
        assertTrue(staging.isDirectory)

        val installed = ReplayAddonInstaller.installIntoRoot(
            root = root,
            assets = pack,
            staging = staging,
            backup = File(root, ".rabbit_replay_bp.old-existing")
        )

        assertNotNull(installed)
        val destination = File(root, ReplayAddonInstaller.PACK_FOLDER)
        assertEquals(destination.canonicalFile, installed!!.canonicalFile)
        assertEquals("// main v2", File(destination, "scripts/main.js").readText())
        assertEquals("// trace v2", File(destination, "scripts/trace.js").readText())
        assertTrue(File(destination, "manifest.json").readText().contains("\"name\":\"new\""))
        assertFalse("existing staging folder must be moved, not left behind", staging.exists())
    }

    @Test
    fun missingScriptsDirectoriesAreCreated() {
        val root = root()

        val installed = ReplayAddonInstaller.installIntoRoot(root, pack)

        assertNotNull(installed)
        val destination = File(root, ReplayAddonInstaller.PACK_FOLDER)
        assertTrue(File(destination, "scripts").isDirectory)
        assertEquals("// main v2", File(destination, "scripts/main.js").readText())
        assertEquals("// trace v2", File(destination, "scripts/trace.js").readText())
        assertTrue(File(destination, "manifest.json").isFile)
        val leftovers = root.listFiles().orEmpty().filter { it.name.startsWith(".rabbit_replay_bp.") }
        assertTrue("no staging or backup folders should remain: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun existingPackFilesAreSafelyReplaced() {
        val root = root()
        val oldPack = File(root, ReplayAddonInstaller.PACK_FOLDER)
        write(oldPack, "manifest.json", "{\"format_version\":2,\"header\":{\"name\":\"old\"}}")
        write(oldPack, "scripts/main.js", "// main old")
        write(oldPack, "old-extra.txt", "remove me")

        val installed = ReplayAddonInstaller.installIntoRoot(root, pack)

        assertNotNull(installed)
        assertEquals("// main v2", File(oldPack, "scripts/main.js").readText())
        assertEquals("// trace v2", File(oldPack, "scripts/trace.js").readText())
        assertTrue(File(oldPack, "manifest.json").readText().contains("\"name\":\"new\""))
        assertFalse("stale files from the old pack must not survive", File(oldPack, "old-extra.txt").exists())
        val leftovers = root.listFiles().orEmpty().filter { it.name.startsWith(".rabbit_replay_bp.") }
        assertTrue("backup folder must be removed after a successful swap: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun failedInstallRestoresOldPack() {
        val root = root()
        val destination = File(root, ReplayAddonInstaller.PACK_FOLDER)
        write(destination, "manifest.json", "old manifest")
        write(destination, "scripts/main.js", "// main old")
        val staging = File(root, ".rabbit_replay_bp.tmp-test")
        val backup = File(root, ".rabbit_replay_bp.old-test")

        val installed = ReplayAddonInstaller.installIntoRoot(
            root = root,
            assets = pack,
            staging = staging,
            backup = backup,
            rename = { from, to ->
                // Let the old pack move to backup, but fail the final staging -> destination swap.
                if (from == staging) false else from.renameTo(to)
            }
        )

        assertNull(installed)
        assertTrue(destination.isDirectory)
        assertEquals("old manifest", File(destination, "manifest.json").readText())
        assertEquals("// main old", File(destination, "scripts/main.js").readText())
        assertFalse("new pack files must not leak into the restored pack", File(destination, "scripts/trace.js").exists())
        assertFalse("staging folder must be cleaned up", staging.exists())
        assertFalse("backup folder must be moved back, not deleted", backup.exists())
    }

    @Test
    fun failedInstallPreservesExportedMcpack() {
        val exportDir = File(temp.root, "exports")
        assertTrue(exportDir.mkdirs())
        val mcpack = ReplayAddonInstaller.exportMcpack(exportDir, pack)
        assertTrue(mcpack.isFile)
        val before = mcpack.readBytes()

        val notDirectory = File(temp.root, "not-a-directory")
        notDirectory.writeText("plain file")
        val result = ReplayAddonInstaller.installOrExport(mcpack, listOf(notDirectory), pack)

        assertFalse(result.installed)
        assertNull(result.directory)
        assertEquals(mcpack.canonicalFile, result.mcpack.canonicalFile)
        assertTrue("the exported .mcpack must remain after a failed install", mcpack.isFile)
        assertTrue(before.contentEquals(mcpack.readBytes()))
        assertTrue(result.message.contains(ReplayAddonInstaller.MCPACK_NAME))

        ZipFile(mcpack).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(setOf("manifest.json", "scripts/main.js", "scripts/trace.js"), names)
            val manifest = zip.getInputStream(zip.getEntry("manifest.json")).use { it.readBytes() }
            assertTrue(manifest.contentEquals(pack.getValue("manifest.json")))
            val trace = zip.getInputStream(zip.getEntry("scripts/trace.js")).use { it.readBytes() }
            assertTrue(trace.contentEquals(pack.getValue("scripts/trace.js")))
        }
    }

    @Test
    fun installUsesSecondRootWhenFirstRootFails() {
        val badRoot = File(temp.root, "bad-root")
        badRoot.writeText("not a folder")
        val goodRoot = root("second-root")

        val result = ReplayAddonInstaller.installOrExport(
            File(temp.root, "unused.mcpack"),
            listOf(badRoot, goodRoot),
            pack
        )

        assertTrue(result.installed)
        val expected = File(goodRoot, ReplayAddonInstaller.PACK_FOLDER)
        assertEquals(expected.absolutePath, result.directory)
        assertTrue(File(expected, "scripts/trace.js").isFile)
    }
}
