package dev.codestuff.fancypanel.web;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public class PluginManagerService {

    private final Path root;
    private final Path pluginsDir;
    private final PluginManager bukkitPluginManager;

    public PluginManagerService(Path root, PluginManager bukkitPluginManager) {
        this.root = root.toAbsolutePath().normalize();
        this.pluginsDir = this.root.resolve("plugins");
        this.bukkitPluginManager = bukkitPluginManager;
    }

    public static class PluginEntry {
        public String name;
        public String version;
        public String description;
        public String authors;
        public boolean loaded;
        public boolean enabled;
        public String jarPath;
        public String dataFolderPath;
    }

    public List<PluginEntry> list() throws IOException {
        List<PluginEntry> entries = new ArrayList<>();
        if (!Files.isDirectory(pluginsDir)) return entries;

        try (Stream<Path> stream = Files.list(pluginsDir)) {
            List<Path> jars = stream
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .sorted(java.util.Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .toList();

            for (Path jar : jars) {
                PluginEntry entry = readJarDescriptor(jar);
                if (entry == null) continue;

                Plugin loadedPlugin = bukkitPluginManager.getPlugin(entry.name);
                if (loadedPlugin != null) {
                    entry.loaded = true;
                    entry.enabled = loadedPlugin.isEnabled();
                    entry.version = loadedPlugin.getDescription().getVersion();
                    Path dataFolder = loadedPlugin.getDataFolder().toPath();
                    if (Files.isDirectory(dataFolder)) {
                        entry.dataFolderPath = relativize(dataFolder);
                    }
                } else {
                    Path guessedDataFolder = pluginsDir.resolve(entry.name);
                    if (Files.isDirectory(guessedDataFolder)) {
                        entry.dataFolderPath = relativize(guessedDataFolder);
                    }
                }

                entries.add(entry);
            }
        }

        for (Plugin p : bukkitPluginManager.getPlugins()) {
            boolean alreadyListed = entries.stream().anyMatch(e -> e.name.equalsIgnoreCase(p.getName()));
            if (alreadyListed) continue;
            PluginEntry entry = new PluginEntry();
            entry.name = p.getName();
            entry.version = p.getDescription().getVersion();
            entry.description = p.getDescription().getDescription();
            entry.authors = String.join(", ", p.getDescription().getAuthors());
            entry.loaded = true;
            entry.enabled = p.isEnabled();
            entries.add(entry);
        }

        entries.sort(java.util.Comparator.comparing(e -> e.name.toLowerCase()));
        return entries;
    }

    private PluginEntry readJarDescriptor(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry descriptor = jar.getJarEntry("plugin.yml");
            if (descriptor == null) return null;
            try (InputStream in = jar.getInputStream(descriptor);
                 Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(reader);
                PluginEntry entry = new PluginEntry();
                entry.name = yaml.getString("name");
                if (entry.name == null || entry.name.isBlank()) return null;
                entry.version = yaml.getString("version", "unknown");
                entry.description = yaml.getString("description", "");
                List<String> authors = new ArrayList<>();
                if (yaml.isString("author")) authors.add(yaml.getString("author"));
                if (yaml.isList("authors")) {
                    for (Object a : yaml.getList("authors")) authors.add(String.valueOf(a));
                }
                entry.authors = String.join(", ", authors);
                entry.jarPath = relativize(jarPath);
                return entry;
            }
        } catch (IOException e) {
            return null;
        }
    }

    public void deletePlugin(String jarRelativePath, String dataFolderRelativePath) throws IOException {
        if (jarRelativePath != null) {
            Path jar = requireDirectChildOfPlugins(jarRelativePath);
            Files.deleteIfExists(jar);
        }
        if (dataFolderRelativePath != null) {
            Path folder = requireDirectChildOfPlugins(dataFolderRelativePath);
            deleteRecursively(folder);
        }
    }

    public void clearData(String dataFolderRelativePath) throws IOException {
        Path folder = requireDirectChildOfPlugins(dataFolderRelativePath);
        deleteRecursively(folder);
    }

    private Path requireDirectChildOfPlugins(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IOException("No path given.");
        }
        Path resolved = root.resolve(relativePath).normalize();
        if (!resolved.getParent().equals(pluginsDir)) {
            throw new SecurityException("Refusing to touch a path outside plugins/: " + relativePath);
        }
        if (resolved.equals(pluginsDir)) {
            throw new SecurityException("Refusing to delete the plugins folder itself.");
        }
        return resolved;
    }

    private void deleteRecursively(Path target) throws IOException {
        if (!Files.exists(target)) return;
        if (Files.isDirectory(target)) {
            try (Stream<Path> walk = Files.walk(target)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.delete(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        } else {
            Files.deleteIfExists(target);
        }
    }

    private String relativize(Path p) {
        return root.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }
}
