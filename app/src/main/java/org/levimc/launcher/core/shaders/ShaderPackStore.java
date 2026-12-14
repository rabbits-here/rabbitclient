package org.levimc.launcher.core.shaders;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Arke's shader pack folders inside one instance.
 *
 * Arke reads Java Edition (Iris/OptiFine) packs from mods/arke/shaderpacks. A pack is a folder
 * there, so "disabled" means the folder is moved to mods/arke/shaderpacks-disabled: Arke does not
 * read it, and no pack file is deleted.
 */
public final class ShaderPackStore {
    private static final String ACTIVE = "arke/shaderpacks";
    private static final String DISABLED = "arke/shaderpacks-disabled";
    private static final long MAX_ENTRY_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_ENTRIES = 20000;

    private final File modsDir;

    public ShaderPackStore(File modsDir) {
        this.modsDir = modsDir;
    }

    public boolean hasInstance() {
        return modsDir != null;
    }

    public File activeDir() {
        return modsDir == null ? null : new File(modsDir, ACTIVE);
    }

    public File disabledDir() {
        return modsDir == null ? null : new File(modsDir, DISABLED);
    }

    public boolean arkeInstalled() {
        return hasModFolder("arke");
    }

    public boolean leviLaminaInstalled() {
        return hasModFolder("levilamina");
    }

    private boolean hasModFolder(String needle) {
        if (modsDir == null) return false;
        if (new File(modsDir, needle).isDirectory()) return true;
        File[] entries = modsDir.listFiles();
        if (entries == null) return false;
        for (File entry : entries) {
            if (entry.getName().toLowerCase(Locale.ROOT).contains(needle)) return true;
        }
        return false;
    }

    public static final class Pack {
        public final String name;
        public final boolean enabled;
        public final boolean readable;
        public final boolean archive;
        public final long bytes;
        public final String note;
        public final File path;

        Pack(String name, boolean enabled, boolean readable, boolean archive, long bytes,
             String note, File path) {
            this.name = name;
            this.enabled = enabled;
            this.readable = readable;
            this.archive = archive;
            this.bytes = bytes;
            this.note = note;
            this.path = path;
        }
    }

    public List<Pack> list() {
        ArrayList<Pack> packs = new ArrayList<>();
        collect(activeDir(), true, packs);
        collect(disabledDir(), false, packs);
        Collections.sort(packs, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return packs;
    }

    private void collect(File dir, boolean enabled, List<Pack> out) {
        if (dir == null || !dir.isDirectory()) return;
        File[] entries = dir.listFiles();
        if (entries == null) return;
        for (File entry : entries) {
            if (entry.isFile() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                out.add(new Pack(entry.getName(), enabled, false, true, entry.length(),
                        "Zip archive. Import it so Arke can read the shader files.", entry));
                continue;
            }
            if (!entry.isDirectory()) continue;
            File shaders = new File(entry, "shaders");
            int shaderFiles = countShaderFiles(shaders);
            boolean readable = shaders.isDirectory() && shaderFiles > 0;
            out.add(new Pack(entry.getName(), enabled, readable, false, sizeOf(entry),
                    readable
                            ? shaderFiles + " shader files in shaders/."
                            : "No shaders/ folder with shader files. Arke cannot read this pack.",
                    entry));
        }
    }

    private int countShaderFiles(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File file : files) {
            if (file.isDirectory()) {
                count += countShaderFiles(file);
                if (count > 9999) return count;
                continue;
            }
            String name = file.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".vsh") || name.endsWith(".fsh") || name.endsWith(".glsl")
                    || name.endsWith(".frag") || name.endsWith(".vert")
                    || name.endsWith(".shaders")) {
                count++;
            }
        }
        return count;
    }

    private long sizeOf(File dir) {
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File file : files) total += file.isDirectory() ? sizeOf(file) : file.length();
        return total;
    }

    /** Moves a pack folder in or out of the folder that Arke reads. */
    public void setEnabled(Pack pack, boolean enabled) throws IOException {
        if (pack == null || pack.path == null || pack.archive || pack.enabled == enabled) return;
        File targetDir = enabled ? activeDir() : disabledDir();
        if (targetDir == null) throw new IOException("No instance selected");
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("Cannot create " + targetDir.getAbsolutePath());
        }
        File target = new File(targetDir, pack.path.getName());
        if (target.exists()) throw new IOException("A pack with that name already exists");
        if (!pack.path.renameTo(target)) throw new IOException("Cannot move the pack folder");
    }

    public void delete(Pack pack) throws IOException {
        if (pack == null || pack.path == null) return;
        deleteRecursive(pack.path);
    }

    private void deleteRecursive(File file) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteRecursive(child);
        }
        if (file.exists() && !file.delete()) throw new IOException("Cannot delete " + file.getName());
    }

    /**
     * Unpacks a pack archive into the folder Arke reads. Existing packs are never overwritten.
     */
    public String importZip(InputStream input, String requestedName) throws IOException {
        String name = sanitize(requestedName);
        File targetDir = activeDir();
        if (targetDir == null) throw new IOException("No instance selected");
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("Cannot create " + targetDir.getAbsolutePath());
        }
        File target = new File(targetDir, name);
        int suffix = 2;
        while (target.exists()) target = new File(targetDir, name + " (" + suffix++ + ")");
        if (!target.mkdirs()) throw new IOException("Cannot create " + target.getAbsolutePath());
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("Too many files in the archive");
                File out = safeTarget(target, entry.getName());
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) {
                        throw new IOException("Cannot create " + out.getName());
                    }
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create " + parent.getName());
                }
                long written = 0;
                try (FileOutputStream output = new FileOutputStream(out)) {
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        written += read;
                        if (written > MAX_ENTRY_BYTES) throw new IOException("File too large in archive");
                        output.write(buffer, 0, read);
                    }
                }
            }
        } catch (IOException error) {
            try {
                deleteRecursive(target);
            } catch (IOException ignored) {
            }
            throw error;
        }
        return target.getName();
    }

    /** Keeps every entry inside the pack folder (zip-slip guard). */
    private File safeTarget(File root, String entryName) throws IOException {
        if (entryName == null) throw new IOException("Broken entry in archive");
        String cleaned = entryName.replace('\\', '/');
        while (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        File candidate = new File(root, cleaned);
        String rootPath = root.getCanonicalPath() + File.separator;
        if (!candidate.getCanonicalPath().startsWith(rootPath)
                && !candidate.getCanonicalPath().equals(root.getCanonicalPath())) {
            throw new IOException("Unsafe path in archive");
        }
        return candidate;
    }

    private String sanitize(String value) {
        if (value == null) return "";
        String name = value.trim();
        int dot = name.toLowerCase(Locale.ROOT).lastIndexOf(".zip");
        if (dot > 0) name = name.substring(0, dot);
        name = name.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (name.isEmpty()) name = "shader pack";
        return name.length() > 64 ? name.substring(0, 64) : name;
    }
}
