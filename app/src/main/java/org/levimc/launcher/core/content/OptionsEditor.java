package org.levimc.launcher.core.content;

import android.util.AtomicFile;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class OptionsEditor {
    private static final String TAG = "OptionsEditor";

    private final File optionsFile;
    private final Map<String, String> options = new LinkedHashMap<>();
    /**
     * The lines exactly as they were read. Saving replays them in order so comments, blank lines
     * and keys this editor does not know about survive a round trip untouched.
     */
    private final List<String> originalLines = new ArrayList<>();
    private boolean loaded = false;

    public OptionsEditor(File optionsFile) {
        this.optionsFile = optionsFile;
    }

    public void load() throws IOException {
        options.clear();
        originalLines.clear();

        if (!optionsFile.exists()) {
            loaded = true;
            return;
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(optionsFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                originalLines.add(line);

                int colonIndex = line.indexOf(':');
                if (colonIndex > 0) {
                    String key = line.substring(0, colonIndex).trim();
                    String value = colonIndex < line.length() - 1
                            ? line.substring(colonIndex + 1).trim()
                            : "";
                    options.put(key, value);
                }
            }
        }

        loaded = true;
        Log.d(TAG, "Loaded " + options.size() + " options from " + optionsFile.getAbsolutePath());
    }

    /**
     * Writes the file through {@link AtomicFile}, so a crash or a full disk leaves the previous
     * {@code options.txt} intact instead of a half written file. A plain copy is kept next to it
     * as {@code options.txt.backup}. Lines that were not understood are written back verbatim.
     */
    public void save() throws IOException {
        File parentDir = optionsFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }

        if (optionsFile.exists()) {
            File backup = new File(parentDir, optionsFile.getName() + ".backup");
            copyFile(optionsFile, backup);
        }

        byte[] content = buildContent().getBytes(StandardCharsets.UTF_8);
        AtomicFile atomicFile = new AtomicFile(optionsFile);
        FileOutputStream stream = null;
        try {
            stream = atomicFile.startWrite();
            stream.write(content);
            atomicFile.finishWrite(stream);
        } catch (IOException error) {
            if (stream != null) atomicFile.failWrite(stream);
            throw error;
        }

        Log.d(TAG, "Saved " + options.size() + " options to " + optionsFile.getAbsolutePath());
    }

    private String buildContent() {
        StringBuilder content = new StringBuilder(options.size() * 32);
        Set<String> written = new HashSet<>();
        for (String line : originalLines) {
            int colonIndex = line.indexOf(':');
            if (colonIndex <= 0) {
                content.append(line).append('\n');
                continue;
            }
            String key = line.substring(0, colonIndex).trim();
            String value = options.get(key);
            if (value == null) continue;
            if (!written.add(key)) continue;
            content.append(key).append(':').append(value).append('\n');
        }
        for (Map.Entry<String, String> entry : options.entrySet()) {
            if (!written.add(entry.getKey())) continue;
            content.append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
        }
        return content.toString();
    }

    public boolean isLoaded() {
        return loaded;
    }

    public boolean hasOptionsFile() {
        return optionsFile.exists();
    }

    public Map<String, String> getOptions() {
        return new LinkedHashMap<>(options);
    }

    public String getValue(String key) {
        return options.get(key);
    }

    public void setValue(String key, String value) {
        options.put(key, value);
    }

    public List<OptionProperty> getOptionProperties() {
        List<OptionProperty> properties = new ArrayList<>();
        for (Map.Entry<String, String> entry : options.entrySet()) {
            properties.add(new OptionProperty(entry.getKey(), entry.getValue()));
        }
        return properties;
    }

    private void copyFile(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = fis.read(buffer)) > 0) {
                fos.write(buffer, 0, len);
            }
        }
    }

    public static class OptionProperty {
        private final String key;
        private String value;
        private final String category;

        public OptionProperty(String key, String value) {
            this.key = key;
            this.value = value;
            this.category = categorize(key);
        }

        public String getKey() { return key; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public String getCategory() { return category; }

        public String getDisplayName() {
            return formatName(key);
        }

        private String formatName(String name) {
            StringBuilder result = new StringBuilder();
            boolean capitalizeNext = true;
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (c == '_') {
                    result.append(' ');
                    capitalizeNext = true;
                } else if (capitalizeNext) {
                    result.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    result.append(c);
                }
            }
            return result.toString();
        }

        private String categorize(String key) {
            String lower = key.toLowerCase();
            if (lower.contains("gfx") || lower.contains("render") || lower.contains("graphics") 
                    || lower.contains("texture") || lower.contains("particle") || lower.contains("fancy")) {
                return "Graphics";
            }
            if (lower.contains("audio") || lower.contains("sound") || lower.contains("music") 
                    || lower.contains("volume")) {
                return "Audio";
            }
            if (lower.contains("control") || lower.contains("sensitivity") || lower.contains("invert") 
                    || lower.contains("button") || lower.contains("key")) {
                return "Controls";
            }
            if (lower.contains("gui") || lower.contains("ui") || lower.contains("hud") 
                    || lower.contains("screen") || lower.contains("safe")) {
                return "Interface";
            }
            if (lower.contains("game") || lower.contains("difficulty") || lower.contains("view") 
                    || lower.contains("fov") || lower.contains("distance")) {
                return "Game";
            }
            if (lower.contains("dev") || lower.contains("debug") || lower.contains("log")) {
                return "Developer";
            }
            if (lower.contains("server") || lower.contains("multiplayer") || lower.contains("realms") 
                    || lower.contains("online")) {
                return "Multiplayer";
            }
            if (lower.contains("vr") || lower.contains("3d")) {
                return "VR";
            }
            return "Other";
        }
    }
}
