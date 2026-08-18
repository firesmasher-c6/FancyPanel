package dev.codestuff.fancypanel.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class HangarService {

    private static final String API_BASE = "https://hangar.papermc.io/api/v1";
    private static final String USER_AGENT = "CodeStuff/FancyPanel (https://codestuff.pages.dev)";
    private static final int TIMEOUT_MS = 8000;

    public List<PluginSourceModels.SearchHit> search(String query, int limit) throws IOException {
        String url = API_BASE + "/projects?limit=" + Math.max(1, Math.min(limit, 50))
                + "&offset=0&sort=-stars"
                + "&q=" + URLEncoder.encode(query == null ? "" : query, StandardCharsets.UTF_8);
        JsonObject response = getJson(url).getAsJsonObject();
        List<PluginSourceModels.SearchHit> hits = new ArrayList<>();
        if (!response.has("result")) return hits;
        for (JsonElement el : response.getAsJsonArray("result")) {
            JsonObject o = el.getAsJsonObject();
            PluginSourceModels.SearchHit hit = new PluginSourceModels.SearchHit();
            hit.source = "hangar";
            JsonObject namespace = o.has("namespace") ? o.getAsJsonObject("namespace") : null;
            String owner = namespace != null ? str(namespace, "owner") : null;
            String slug = namespace != null ? str(namespace, "slug") : str(o, "name");
            hit.slug = slug;
            hit.projectId = owner != null && slug != null ? owner + "/" + slug : slug;
            hit.title = str(o, "name");
            hit.description = str(o, "description");
            hit.iconUrl = str(o, "avatarUrl");
            hit.author = owner;
            if (o.has("stats") && o.getAsJsonObject("stats").has("downloads")) {
                hit.downloads = o.getAsJsonObject("stats").get("downloads").getAsLong();
            }
            hits.add(hit);
        }
        return hits;
    }

    public List<PluginSourceModels.VersionInfo> listVersions(String ownerSlashSlug) throws IOException {
        String[] parts = ownerSlashSlug.split("/", 2);
        if (parts.length != 2) throw new IOException("Invalid Hangar project id (expected owner/slug).");
        String url = API_BASE + "/projects/" + URLEncoder.encode(parts[0], StandardCharsets.UTF_8)
                + "/" + URLEncoder.encode(parts[1], StandardCharsets.UTF_8) + "/versions?limit=25&offset=0";
        JsonObject response = getJson(url).getAsJsonObject();
        List<PluginSourceModels.VersionInfo> versions = new ArrayList<>();
        if (!response.has("result")) return versions;

        for (JsonElement el : response.getAsJsonArray("result")) {
            JsonObject o = el.getAsJsonObject();
            String versionName = str(o, "name");
            String channel = null;
            if (o.has("channel") && o.get("channel").isJsonObject()) {
                channel = str(o.getAsJsonObject("channel"), "name");
            }
            if (!o.has("downloads") || !o.get("downloads").isJsonObject()) continue;
            JsonObject downloads = o.getAsJsonObject("downloads");

            JsonObject platformDeps = o.has("platformDependencies") && o.get("platformDependencies").isJsonObject()
                    ? o.getAsJsonObject("platformDependencies") : null;

            for (String platform : downloads.keySet()) {
                JsonElement platformDownloadEl = downloads.get(platform);
                if (!platformDownloadEl.isJsonObject()) continue;
                JsonObject platformDownload = platformDownloadEl.getAsJsonObject();

                String downloadUrl = str(platformDownload, "downloadUrl");
                if (downloadUrl == null) downloadUrl = str(platformDownload, "externalUrl");
                if (downloadUrl == null) continue;

                PluginSourceModels.VersionInfo v = new PluginSourceModels.VersionInfo();
                v.source = "hangar";
                v.versionId = ownerSlashSlug + "@" + versionName + "@" + platform;
                v.versionNumber = versionName;
                v.name = versionName + (channel != null ? " (" + channel + ")" : "");
                v.loaders.add(platform.toLowerCase(Locale.ROOT));
                if (platformDeps != null && platformDeps.has(platform) && platformDeps.get(platform).isJsonArray()) {
                    for (JsonElement g : platformDeps.getAsJsonArray(platform)) v.gameVersions.add(g.getAsString());
                }
                v.fileUrl = downloadUrl;

                if (platformDownload.has("fileInfo") && platformDownload.get("fileInfo").isJsonObject()) {
                    JsonObject fileInfo = platformDownload.getAsJsonObject("fileInfo");
                    v.fileName = str(fileInfo, "name");
                    v.fileSize = fileInfo.has("sizeBytes") ? fileInfo.get("sizeBytes").getAsLong() : 0;
                    v.sha256 = str(fileInfo, "sha256Hash");
                }
                if (v.fileName == null) {
                    v.fileName = parts[1] + "-" + versionName + "-" + platform.toLowerCase(Locale.ROOT) + ".jar";
                }
                versions.add(v);
            }
        }
        return versions;
    }

    public void downloadTo(PluginSourceModels.VersionInfo version, Path destination) throws IOException {
        Path temp = Files.createTempFile("fancypanel-install-", ".jar");
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(version.fileUrl).toURL().openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("Hangar returned HTTP " + code + " for the file download.");
            try (InputStream in = conn.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }

            if (version.sha256 != null && !version.sha256.isBlank()) {
                String actual = sha256Hex(temp);
                if (!actual.equalsIgnoreCase(version.sha256)) {
                    throw new IOException("Downloaded file's checksum didn't match what Hangar reported - refusing to install it.");
                }
            }

            Files.createDirectories(destination.getParent());
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String sha256Hex(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) != -1) digest.update(buf, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 not available on this JVM", e);
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private JsonElement getJson(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/json");
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = readAll(stream);
        if (code >= 400) {
            throw new IOException("Hangar returned HTTP " + code + ": " + body);
        }
        return JsonParser.parseString(body);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }
}
