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

public class ModrinthService {

    private static final String API_BASE = "https://api.modrinth.com/v2";
    private static final String USER_AGENT = "CodeStuff/FancyPanel (https://codestuff.pages.dev)";
    private static final int TIMEOUT_MS = 8000;

    public static class SearchHit extends PluginSourceModels.SearchHit {
    }

    public static class VersionInfo extends PluginSourceModels.VersionInfo {
    }

    public List<PluginSourceModels.SearchHit> search(String query, int limit) throws IOException {
        String facets = URLEncoder.encode("[[\"project_type:plugin\"]]", StandardCharsets.UTF_8);
        String url = API_BASE + "/search?query=" + URLEncoder.encode(query == null ? "" : query, StandardCharsets.UTF_8)
                + "&facets=" + facets
                + "&limit=" + Math.max(1, Math.min(limit, 50))
                + "&index=relevance";
        JsonObject response = getJson(url).getAsJsonObject();
        List<PluginSourceModels.SearchHit> hits = new ArrayList<>();
        for (JsonElement el : response.getAsJsonArray("hits")) {
            JsonObject o = el.getAsJsonObject();
            SearchHit hit = new SearchHit();
            hit.source = "modrinth";
            hit.projectId = str(o, "project_id");
            hit.slug = str(o, "slug");
            hit.title = str(o, "title");
            hit.description = str(o, "description");
            hit.iconUrl = str(o, "icon_url");
            hit.author = str(o, "author");
            hit.downloads = o.has("downloads") ? o.get("downloads").getAsLong() : 0;
            if (o.has("display_categories")) {
                for (JsonElement c : o.getAsJsonArray("display_categories")) {
                    hit.loaders.add(c.getAsString());
                }
            }
            hits.add(hit);
        }
        return hits;
    }
    public List<PluginSourceModels.VersionInfo> listVersions(String projectId) throws IOException {
        String url = API_BASE + "/project/" + URLEncoder.encode(projectId, StandardCharsets.UTF_8) + "/version";
        JsonArray response = getJson(url).getAsJsonArray();
        List<PluginSourceModels.VersionInfo> versions = new ArrayList<>();
        for (JsonElement el : response) {
            JsonObject o = el.getAsJsonObject();
            VersionInfo v = new VersionInfo();
            v.source = "modrinth";
            v.versionId = str(o, "id");
            v.versionNumber = str(o, "version_number");
            v.name = str(o, "name");
            if (o.has("game_versions")) {
                for (JsonElement g : o.getAsJsonArray("game_versions")) v.gameVersions.add(g.getAsString());
            }
            if (o.has("loaders")) {
                for (JsonElement l : o.getAsJsonArray("loaders")) v.loaders.add(l.getAsString());
            }
            JsonObject primaryFile = null;
            if (o.has("files")) {
                for (JsonElement fEl : o.getAsJsonArray("files")) {
                    JsonObject f = fEl.getAsJsonObject();
                    if (primaryFile == null) primaryFile = f;
                    if (f.has("primary") && f.get("primary").getAsBoolean()) {
                        primaryFile = f;
                        break;
                    }
                }
            }
            if (primaryFile != null) {
                v.fileUrl = str(primaryFile, "url");
                v.fileName = str(primaryFile, "filename");
                v.fileSize = primaryFile.has("size") ? primaryFile.get("size").getAsLong() : 0;
                if (primaryFile.has("hashes")) {
                    JsonObject hashes = primaryFile.getAsJsonObject("hashes");
                    v.sha1 = str(hashes, "sha1");
                    v.sha512 = str(hashes, "sha512");
                }
            }
            if (v.fileUrl != null) versions.add(v);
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
            if (code != 200) throw new IOException("Modrinth returned HTTP " + code + " for the file download.");
            try (InputStream in = conn.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }

            if (version.sha1 != null && !version.sha1.isBlank()) {
                String actual = sha1Hex(temp);
                if (!actual.equalsIgnoreCase(version.sha1)) {
                    throw new IOException("Downloaded file's checksum didn't match what Modrinth reported - refusing to install it.");
                }
            }

            Files.createDirectories(destination.getParent());
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String sha1Hex(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) != -1) digest.update(buf, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 not available on this JVM", e);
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
            throw new IOException("Modrinth returned HTTP " + code + ": " + body);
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
