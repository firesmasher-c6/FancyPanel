package dev.codestuff.fancypanel.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.codestuff.fancypanel.FancyPanel;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

public class DiscordWebhookService {

    private static final String USER_AGENT = "CodeStuff/FancyPanel (https://codestuff.pages.dev)";
    private static final int TIMEOUT_MS = 8000;
    private static final int EMBED_COLOR = 0xA374FF;

    private final FancyPanel plugin;

    public DiscordWebhookService(FancyPanel plugin) {
        this.plugin = plugin;
    }

    public boolean isConfigured() {
        String url = plugin.getConfigManager().getDiscordWebhookUrl();
        return url != null && !url.isBlank();
    }

    public void setWebhookUrl(String url) {
        plugin.getConfigManager().setDiscordWebhookUrl(url);
    }

    public void clearWebhookUrl() {
        plugin.getConfigManager().setDiscordWebhookUrl(null);
    }

    public String getWebhookUrl() {
        return plugin.getConfigManager().getDiscordWebhookUrl();
    }

    public void sendTest() throws IOException {
        send("FancyPanel Connected", "This webhook is now linked to your FancyPanel instance. " +
                "You'll get an embed here whenever a new notification shows up on the panel.", null);
    }

    public void sendNotification(String title, String message, String actionLabel) throws IOException {
        send(title, message, actionLabel);
    }

    private void send(String title, String description, String footerAction) throws IOException {
        String webhookUrl = getWebhookUrl();
        if (webhookUrl == null || webhookUrl.isBlank()) {
            throw new IllegalStateException("No Discord webhook URL is configured.");
        }
        if (!webhookUrl.startsWith("https://discord.com/api/webhooks/")
                && !webhookUrl.startsWith("https://discordapp.com/api/webhooks/")) {
            throw new IllegalArgumentException("That doesn't look like a Discord webhook URL.");
        }

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("description", description);
        embed.addProperty("color", EMBED_COLOR);
        JsonObject footer = new JsonObject();
        footer.addProperty("text", footerAction != null ? "FancyPanel • " + footerAction : "FancyPanel");
        embed.add("footer", footer);

        JsonArray embeds = new JsonArray();
        embeds.add(embed);

        JsonObject body = new JsonObject();
        body.addProperty("username", "FancyPanel");
        body.add("embeds", embeds);

        HttpURLConnection conn = (HttpURLConnection) URI.create(webhookUrl).toURL().openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setDoOutput(true);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }

        int code = conn.getResponseCode();
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new IOException("Discord returned HTTP " + code + " - check the webhook URL is still valid.");
        }
    }
}
