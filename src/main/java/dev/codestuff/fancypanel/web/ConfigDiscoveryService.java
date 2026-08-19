package dev.codestuff.fancypanel.web;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class ConfigDiscoveryService {

    private final Path root;

    public ConfigDiscoveryService(Path root) {
        this.root = root;
    }

    public static class Entry {
        public String label;
        public String path;

        public Entry(String label, String path) {
            this.label = label;
            this.path = path;
        }
    }

    public static class Group {
        public String category;
        public List<Entry> entries = new ArrayList<>();

        public Group(String category) {
            this.category = category;
        }
    }

    private static final String[][] SERVER_CANDIDATES = {
            {"server.properties", "server.properties"},
            {"bukkit.yml", "bukkit.yml"},
            {"spigot.yml", "spigot.yml"},
            {"paper-global.yml", "config/paper-global.yml"},
            {"paper-world-defaults.yml", "config/paper-world-defaults.yml"},
            {"purpur.yml", "purpur.yml"},
            {"pufferfish.yml", "pufferfish.yml"},
            {"divinemc.yml", "divinemc.yml"},
            {"leaves.yml", "leaves.yml"},
            {"canvas.yml", "canvas.yml"},
            {"commands.yml", "commands.yml"},
            {"permissions.yml", "permissions.yml"},
            {"help.yml", "help.yml"},
            {"wepif.yml", "wepif.yml"},
    };

    private static final Set<String> PLUGIN_CONFIG_EXTENSIONS =
            Set.of("yml", "yaml", "json", "properties", "conf", "toml");

    public List<Group> discover() {
        List<Group> groups = new ArrayList<>();

        Group serverGroup = new Group("Server");
        for (String[] candidate : SERVER_CANDIDATES) {
            if (Files.isRegularFile(root.resolve(candidate[1]))) {
                serverGroup.entries.add(new Entry(candidate[0], candidate[1]));
            }
        }
        if (!serverGroup.entries.isEmpty()) groups.add(serverGroup);

        Group pluginGroup = new Group("Plugins");
        File[] pluginFolders = root.resolve("plugins").toFile().listFiles(File::isDirectory);
        if (pluginFolders != null) {
            Arrays.sort(pluginFolders, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            for (File pluginFolder : pluginFolders) {
                File[] files = pluginFolder.listFiles(File::isFile);
                if (files == null) continue;
                Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
                for (File f : files) {
                    if (!PLUGIN_CONFIG_EXTENSIONS.contains(extensionOf(f.getName()))) continue;
                    String relPath = root.relativize(f.toPath()).toString().replace('\\', '/');
                    pluginGroup.entries.add(new Entry(pluginFolder.getName() + " / " + f.getName(), relPath));
                }
            }
        }
        if (!pluginGroup.entries.isEmpty()) groups.add(pluginGroup);

        return groups;
    }

    private static String extensionOf(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }
}
