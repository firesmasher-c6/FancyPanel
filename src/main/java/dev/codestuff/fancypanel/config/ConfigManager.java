package dev.codestuff.fancypanel.config;

import dev.codestuff.fancypanel.FancyPanel;
import dev.codestuff.fancypanel.util.PasswordUtil;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;

public class ConfigManager {

    private final FancyPanel plugin;
    private final File configFile;
    private final File passKeyFile;
    private FileConfiguration config;

    public ConfigManager(FancyPanel plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "fancypanel.yml");
        this.passKeyFile = new File(plugin.getDataFolder(), "fancypanel-pass.key");
    }

    public void load() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        if (!configFile.exists()) {
            plugin.saveResource("fancypanel.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);
    }

    public boolean hasPassword() {
        return passKeyFile.exists();
    }

    public void setPassword(String rawPassword) {
        writePasswordKey(rawPassword);
    }

    private void writePasswordKey(String rawPassword) {
        try {
            if (!passKeyFile.getParentFile().exists()) passKeyFile.getParentFile().mkdirs();
            java.nio.file.Files.writeString(passKeyFile.toPath(), PasswordUtil.sha256(rawPassword));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write fancypanel-pass.key: " + e.getMessage());
        }
    }

    public String getStoredPasswordHash() {
        try {
            if (passKeyFile.exists()) {
                return java.nio.file.Files.readString(passKeyFile.toPath()).trim();
            }
        } catch (IOException ignored) {
        }
        return "";
    }

    public void save() {
        try {
            config.save(configFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save fancypanel.yml: " + e.getMessage());
        }
    }

    public void reload() {
        config = YamlConfiguration.loadConfiguration(configFile);
    }

    public boolean isEnabled() {
        return config.getBoolean("main.enabled", true);
    }

    public boolean isImmediateStart() {
        return config.getBoolean("main.immediateStart", true);
    }

    public int getPort() {
        return config.getInt("main.port", 25565);
    }

    public void setPort(int port) {
        config.set("main.port", port);
        save();
    }

    public String getProtocol() {
        return config.getString("main.protocol", "TCP");
    }

    public boolean isAllowAnonymousDbRequests() {
        return config.getBoolean("main.allow-anonymous-db-requests", false);
    }

    public String getServerId() {
        String id = config.getString("main.serverId", "");
        if (id == null || id.isBlank()) {
            id = java.util.UUID.randomUUID().toString();
            config.set("main.serverId", id);
            save();
        }
        return id;
    }

    public String getDiscordWebhookUrl() {
        return config.getString("notifications.discordWebhookUrl", "");
    }

    public void setDiscordWebhookUrl(String url) {
        config.set("notifications.discordWebhookUrl", url == null ? "" : url);
        save();
    }
}
