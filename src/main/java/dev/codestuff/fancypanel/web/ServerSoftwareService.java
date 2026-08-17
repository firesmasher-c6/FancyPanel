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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class ServerSoftwareService {

    private static final String USER_AGENT = "CodeStuff/FancyPanel (https://codestuff.pages.dev)";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 30000;

    public static class SoftwareInfo {
        public String id;
        public String name;
        public String description;
        public String icon;
        public boolean bukkitBased;

        SoftwareInfo(String id, String name, String description, String icon, boolean bukkitBased) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.icon = icon;
            this.bukkitBased = bukkitBased;
        }
    }

    public static class InstallResult {
        public boolean ok = true;
        public String message;
        public String installedAs;
        public long jarSize;
        public boolean manualStartupChangeNeeded;
    }

    private static final List<SoftwareInfo> SOFTWARE_LIST = List.of(
            new SoftwareInfo("paper", "Paper", "A high-performance Minecraft server built on Spigot, with a huge catalog of extra API and a large plugin ecosystem. The most widely used server software for plugin-based servers, and what FancyPanel itself runs as a plugin on top of.", "PA", true),
            new SoftwareInfo("purpur", "Purpur", "A drop-in replacement for Paper that adds a long list of extra gameplay and configuration options on top of everything Paper already provides. Fully plugin-compatible with Paper/Spigot, so FancyPanel keeps working after switching to it.", "PU", true),
            new SoftwareInfo("fabric", "Fabric", "A lightweight, modern mod loader for Minecraft. Fabric servers run mods, not Bukkit/Spigot plugins - FancyPanel is a Bukkit plugin, so it cannot run on a Fabric server.", "FA", false),
            new SoftwareInfo("vanilla", "Vanilla", "The official, unmodified Minecraft server from Mojang. No plugin or mod support of any kind - just the base game exactly as Mojang ships it.", "VA", false),
            new SoftwareInfo("forge", "Forge", "One of the oldest and most widely supported Minecraft mod loaders, with a massive library of mods going back many versions. Forge servers run mods, not Bukkit/Spigot plugins - FancyPanel cannot run on a Forge server.", "FO", false),
            new SoftwareInfo("velocity", "Velocity", "A modern, high-performance Minecraft server proxy, built by the PaperMC team, for running a network of multiple servers behind one address. A proxy isn't a game server at all, so nothing in plugins/ - including FancyPanel - runs on it.", "VE", false)
    );

    public List<SoftwareInfo> listSoftware() {
        return SOFTWARE_LIST;
    }

    public SoftwareInfo find(String id) {
        for (SoftwareInfo s : SOFTWARE_LIST) {
            if (s.id.equalsIgnoreCase(id)) return s;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Versions
    // ------------------------------------------------------------------

    public List<String> listVersions(String type) throws IOException {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "paper" -> listFillProjectVersions("paper");
            case "velocity" -> listFillProjectVersions("velocity");
            case "purpur" -> listPurpurVersions();
            case "vanilla" -> listVanillaVersions();
            case "fabric" -> listFabricVersions();
            case "forge" -> listForgeVersions();
            default -> throw new IOException("Unknown server software: " + type);
        };
    }

    private List<String> listFillProjectVersions(String project) throws IOException {
        JsonElement root = getJson("https://fill.papermc.io/v3/projects/" + project);
        JsonObject o = root.getAsJsonObject();
        List<String> versions = new ArrayList<>();
        if (o.has("versions")) {
            JsonElement v = o.get("versions");
            if (v.isJsonObject()) {
                for (Map.Entry<String, JsonElement> group : v.getAsJsonObject().entrySet()) {
                    if (group.getValue().isJsonArray()) {
                        for (JsonElement el : group.getValue().getAsJsonArray()) {
                            versions.add(el.getAsString());
                        }
                    }
                }
            } else if (v.isJsonArray()) {
                for (JsonElement el : v.getAsJsonArray()) {
                    versions.add(el.isJsonObject() ? str(el.getAsJsonObject(), "version") : el.getAsString());
                }
            }
        }
        versions.removeIf(s -> s == null || s.isBlank());
        return reversedIfLooksNewestLast(versions);
    }

    private List<String> listPurpurVersions() throws IOException {
        JsonObject o = getJson("https://api.purpurmc.org/v2/purpur").getAsJsonObject();
        List<String> versions = new ArrayList<>();
        if (o.has("versions")) {
            for (JsonElement el : o.getAsJsonArray("versions")) versions.add(el.getAsString());
        }
        return reversedIfLooksNewestLast(versions);
    }

    private List<String> listVanillaVersions() throws IOException {
        JsonObject o = getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json").getAsJsonObject();
        List<String> versions = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray("versions")) {
            JsonObject v = el.getAsJsonObject();
            if ("release".equals(str(v, "type"))) versions.add(str(v, "id"));
        }
        return versions;
    }

    private List<String> listFabricVersions() throws IOException {
        JsonArray arr = getJson("https://meta.fabricmc.net/v2/versions/game").getAsJsonArray();
        List<String> versions = new ArrayList<>();
        for (JsonElement el : arr) {
            JsonObject v = el.getAsJsonObject();
            if (v.has("stable") && v.get("stable").getAsBoolean()) versions.add(str(v, "version"));
        }
        return versions;
    }

    private List<String> listForgeVersions() throws IOException {
        JsonObject promos = getJson("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")
                .getAsJsonObject().getAsJsonObject("promos");
        Set<String> mcVersions = new LinkedHashSet<>();
        if (promos != null) {
            for (String key : promos.keySet()) {
                if (key.endsWith("-recommended") || key.endsWith("-latest")) {
                    mcVersions.add(key.substring(0, key.lastIndexOf('-')));
                }
            }
        }
        List<String> sorted = new ArrayList<>(mcVersions);
        sorted.sort((a, b) -> compareKeys(versionSortKey(b), versionSortKey(a)));
        return sorted;
    }

    private static List<Integer> versionSortKey(String v) {
        List<Integer> parts = new ArrayList<>();
        for (String p : v.split("[.\\-]")) {
            try {
                parts.add(Integer.parseInt(p));
            } catch (NumberFormatException e) {
                parts.add(0);
            }
        }
        return parts;
    }

    private static List<String> reversedIfLooksNewestLast(List<String> versions) {
        List<Integer> first = versions.isEmpty() ? List.of() : versionSortKey(versions.get(0));
        List<Integer> last = versions.isEmpty() ? List.of() : versionSortKey(versions.get(versions.size() - 1));
        if (compareKeys(first, last) < 0) {
            List<String> copy = new ArrayList<>(versions);
            java.util.Collections.reverse(copy);
            return copy;
        }
        return versions;
    }

    private static int compareKeys(List<Integer> a, List<Integer> b) {
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            int av = i < a.size() ? a.get(i) : 0;
            int bv = i < b.size() ? b.get(i) : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    // ------------------------------------------------------------------
    // Install
    // ------------------------------------------------------------------

    public InstallResult install(String type, String version, Path serverRoot) throws IOException {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "paper" -> installFillProject("paper", version, serverRoot);
            case "velocity" -> installFillProject("velocity", version, serverRoot);
            case "purpur" -> installPurpur(version, serverRoot);
            case "vanilla" -> installVanilla(version, serverRoot);
            case "fabric" -> installFabric(version, serverRoot);
            case "forge" -> installForge(version, serverRoot);
            default -> throw new IOException("Unknown server software: " + type);
        };
    }

    private InstallResult installFillProject(String project, String version, Path root) throws IOException {
        JsonArray builds = getJson("https://fill.papermc.io/v3/projects/" + project + "/versions/" + enc(version) + "/builds").getAsJsonArray();
        if (builds.isEmpty()) throw new IOException("No builds found for " + project + " " + version + ".");

        JsonObject chosen = null;
        for (JsonElement el : builds) {
            JsonObject b = el.getAsJsonObject();
            String channel = str(b, "channel");
            if ("STABLE".equalsIgnoreCase(channel) || "RECOMMENDED".equalsIgnoreCase(channel)) {
                chosen = b;
                break;
            }
        }
        if (chosen == null) chosen = builds.get(0).getAsJsonObject();

        JsonObject downloads = chosen.getAsJsonObject("downloads");
        JsonObject file = downloads.has("server:default") ? downloads.getAsJsonObject("server:default") : firstDownload(downloads);
        if (file == null) throw new IOException("That build has no downloadable server jar.");
        String url = str(file, "url");
        String build = chosen.has("build") ? chosen.get("build").getAsString() : "?";

        long size = replaceServerJar(url, root);
        InstallResult result = new InstallResult();
        result.installedAs = "server.jar";
        result.jarSize = size;
        result.message = capitalize(project) + " " + version + " (build " + build + ") installed as server.jar. A restart is required to load it.";
        return result;
    }

    private JsonObject firstDownload(JsonObject downloads) {
        for (Map.Entry<String, JsonElement> e : downloads.entrySet()) {
            if (e.getValue().isJsonObject()) return e.getValue().getAsJsonObject();
        }
        return null;
    }

    private InstallResult installPurpur(String version, Path root) throws IOException {
        String url = "https://api.purpurmc.org/v2/purpur/" + enc(version) + "/latest/download";
        long size = replaceServerJar(url, root);
        InstallResult result = new InstallResult();
        result.installedAs = "server.jar";
        result.jarSize = size;
        result.message = "Purpur " + version + " (latest build) installed as server.jar. A restart is required to load it.";
        return result;
    }

    private InstallResult installVanilla(String version, Path root) throws IOException {
        JsonObject manifest = getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json").getAsJsonObject();
        String versionUrl = null;
        for (JsonElement el : manifest.getAsJsonArray("versions")) {
            JsonObject v = el.getAsJsonObject();
            if (version.equals(str(v, "id"))) {
                versionUrl = str(v, "url");
                break;
            }
        }
        if (versionUrl == null) throw new IOException("Unknown vanilla version: " + version);

        JsonObject versionMeta = getJson(versionUrl).getAsJsonObject();
        JsonObject server = versionMeta.getAsJsonObject("downloads").getAsJsonObject("server");
        String url = str(server, "url");

        long size = replaceServerJar(url, root);
        InstallResult result = new InstallResult();
        result.installedAs = "server.jar";
        result.jarSize = size;
        result.message = "Vanilla " + version + " installed as server.jar. A restart is required to load it.";
        return result;
    }

    private InstallResult installFabric(String version, Path root) throws IOException {
        String loaderVersion = latestStable("https://meta.fabricmc.net/v2/versions/loader");
        String installerVersion = latestStable("https://meta.fabricmc.net/v2/versions/installer");
        if (loaderVersion == null || installerVersion == null) {
            throw new IOException("Could not resolve a Fabric loader/installer version.");
        }
        String url = "https://meta.fabricmc.net/v2/versions/loader/" + enc(version) + "/" + enc(loaderVersion) + "/" + enc(installerVersion) + "/server/jar";

        long size = replaceServerJar(url, root);
        InstallResult result = new InstallResult();
        result.installedAs = "server.jar";
        result.jarSize = size;
        result.message = "Fabric " + version + " (loader " + loaderVersion + ") installed as server.jar. This is the Fabric server launcher - it downloads the vanilla base jar itself on first boot. A restart is required.";
        return result;
    }

    private String latestStable(String url) throws IOException {
        JsonArray arr = getJson(url).getAsJsonArray();
        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("stable") && o.get("stable").getAsBoolean()) return str(o, "version");
        }
        return arr.isEmpty() ? null : str(arr.get(0).getAsJsonObject(), "version");
    }

    private InstallResult installForge(String version, Path root) throws IOException {
        JsonObject promos = getJson("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")
                .getAsJsonObject().getAsJsonObject("promos");
        String forgeVersion = promos != null ? str(promos, version + "-recommended") : null;
        if (forgeVersion == null && promos != null) forgeVersion = str(promos, version + "-latest");
        if (forgeVersion == null) throw new IOException("No Forge build found for Minecraft " + version + ".");

        String installerUrl = "https://maven.minecraftforge.net/net/minecraftforge/forge/" + version + "-" + forgeVersion
                + "/forge-" + version + "-" + forgeVersion + "-installer.jar";

        Path installerPath = root.resolve("forge-installer.jar");
        downloadToFile(installerUrl, installerPath);

        backupExisting(root.resolve("server.jar"));
        Files.deleteIfExists(root.resolve("server.jar"));

        try {
            ProcessBuilder pb = new ProcessBuilder("java", "-jar", installerPath.getFileName().toString(), "--installServer");
            pb.directory(root.toFile());
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(readAll(in), StandardCharsets.UTF_8);
            }
            boolean finished = process.waitFor(180, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IOException("The Forge installer timed out after 3 minutes.");
            }
            if (process.exitValue() != 0) {
                throw new IOException("The Forge installer exited with code " + process.exitValue() + ":\n" + tail(output, 800));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while running the Forge installer.", e);
        } finally {
            Files.deleteIfExists(installerPath);
            Files.deleteIfExists(root.resolve(installerPath.getFileName() + ".log"));
        }

        InstallResult result = new InstallResult();
        result.installedAs = "run.sh / run.bat";
        result.manualStartupChangeNeeded = true;
        result.message = "Forge " + version + " (" + forgeVersion + ") installed. Forge doesn't produce a single server.jar - "
                + "it wrote run.sh/run.bat and a libraries/ folder instead. Update the Startup tab's command to launch "
                + "run.sh (or run.bat) instead of \"-jar server.jar\" before starting the server.";
        return result;
    }

    // ------------------------------------------------------------------
    // Shared download/backup plumbing
    // ------------------------------------------------------------------
    private long replaceServerJar(String url, Path root) throws IOException {
        Path target = root.resolve("server.jar");
        backupExisting(target);
        downloadToFile(url, target);
        try {
            return Files.size(target);
        } catch (IOException e) {
            return 0;
        }
    }

    private void backupExisting(Path target) throws IOException {
        if (Files.exists(target)) {
            Files.copy(target, target.resolveSibling(target.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void downloadToFile(String url, Path destination) throws IOException {
        Path temp = Files.createTempFile("fancypanel-software-", ".jar");
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("Download returned HTTP " + code + " for " + url);
            try (InputStream in = conn.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.createDirectories(destination.getParent());
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String tail(String s, int maxChars) {
        if (s == null) return "";
        return s.length() <= maxChars ? s : s.substring(s.length() - maxChars);
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String str(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private JsonElement getJson(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(CONNECT_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/json");
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = new String(readAll(stream), StandardCharsets.UTF_8);
        if (code >= 400) throw new IOException("Request to " + url + " returned HTTP " + code + ": " + body);
        return JsonParser.parseString(body);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toByteArray();
    }
}
