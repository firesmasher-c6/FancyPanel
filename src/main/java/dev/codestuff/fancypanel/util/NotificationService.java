package dev.codestuff.fancypanel.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.codestuff.fancypanel.FancyPanel;
import dev.codestuff.fancypanel.web.HangarService;
import dev.codestuff.fancypanel.web.PluginSourceModels;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class NotificationService {

    private static final String FANCYPANEL_HANGAR_PROJECT = "firesmasher/FancyPanel";

    private final FancyPanel plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final HangarService hangarService = new HangarService();

    private final List<JsonObject> notifications = new ArrayList<>();

    public NotificationService(FancyPanel plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fancypanel.notifications.json");
    }

    public synchronized void load() {
        notifications.clear();
        if (!file.exists()) {
            save();
            return;
        }
        try {
            String raw = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return;
            JsonArray arr = JsonParser.parseString(raw).getAsJsonArray();
            for (var el : arr) notifications.add(el.getAsJsonObject());
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Could not read fancypanel.notifications.json: " + e.getMessage());
        }
    }

    private synchronized void save() {
        try {
            if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
            JsonArray arr = new JsonArray();
            notifications.forEach(arr::add);
            Files.writeString(file.toPath(), gson.toJson(arr), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save fancypanel.notifications.json: " + e.getMessage());
        }
    }

    public synchronized List<JsonObject> list() {
        return new ArrayList<>(notifications);
    }

    public synchronized JsonObject push(String key, String type, String title, String message, String actionLabel) {
        for (JsonObject existing : notifications) {
            if (key.equals(str(existing, "key"))) return existing;
        }
        JsonObject n = new JsonObject();
        n.addProperty("id", UUID.randomUUID().toString());
        n.addProperty("key", key);
        n.addProperty("type", type);
        n.addProperty("title", title);
        n.addProperty("message", message);
        if (actionLabel != null) n.addProperty("actionLabel", actionLabel);
        n.addProperty("createdAt", System.currentTimeMillis());
        notifications.add(0, n);
        save();
        return n;
    }

    public synchronized boolean dismiss(String id) {
        boolean removed = notifications.removeIf(n -> id.equals(str(n, "id")));
        if (removed) save();
        return removed;
    }

    public void checkForUpdate() {
        try {
            List<PluginSourceModels.VersionInfo> versions = hangarService.listVersions(FANCYPANEL_HANGAR_PROJECT);
            if (versions.isEmpty()) return;
            PluginSourceModels.VersionInfo latest = versions.get(0);
            String latestVersion = latest.name;
            String current = plugin.getDescription().getVersion();
            if (latestVersion == null || latestVersion.equalsIgnoreCase(current)) return;

            String key = "update-" + latestVersion;
            boolean alreadyKnown;
            synchronized (this) {
                alreadyKnown = notifications.stream().anyMatch(n -> key.equals(str(n, "key")));
            }

            String title = "New FancyPanel version available!";
            String message = "Fetched from Hangar. Click update to update now, click dismiss to delete this notification!";
            push(key, "update", title, message, "Update");

            if (!alreadyKnown && plugin.getDiscordWebhookService() != null && plugin.getDiscordWebhookService().isConfigured()) {
                try {
                    plugin.getDiscordWebhookService().sendNotification(title, message, "Update");
                } catch (IOException e) {
                    plugin.getLogger().info("Could not forward update notification to Discord: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            plugin.getLogger().info("FancyPanel update check skipped: " + e.getMessage());
        }
    }

    public String applyUpdate() throws IOException {
        List<PluginSourceModels.VersionInfo> versions = hangarService.listVersions(FANCYPANEL_HANGAR_PROJECT);
        if (versions.isEmpty()) throw new IOException("No versions found on Hangar.");
        PluginSourceModels.VersionInfo latest = versions.get(0);
        if (latest.fileUrl == null || latest.fileUrl.isBlank()) {
            throw new IOException("Latest Hangar release has no downloadable file.");
        }

        File pluginsFolder = plugin.getDataFolder().getParentFile();
        File updateFolder = new File(pluginsFolder, "update");
        if (!updateFolder.exists()) updateFolder.mkdirs();

        String jarName = latest.fileName != null && !latest.fileName.isBlank()
                ? latest.fileName : "FancyPanel-" + latest.name + ".jar";
        Path destination = new File(updateFolder, jarName).toPath();

        HttpURLConnection conn = (HttpURLConnection) URI.create(latest.fileUrl).toURL().openConnection();
        conn.setRequestProperty("User-Agent", "CodeStuff/FancyPanel (https://codestuff.pages.dev)");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        try (InputStream in = conn.getInputStream()) {
            Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            conn.disconnect();
        }

        return latest.name;
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }
}
