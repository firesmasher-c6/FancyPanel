package dev.codestuff.fancypanel.web;

import dev.codestuff.fancypanel.FancyPanel;
import dev.codestuff.fancypanel.auth.Permission;
import dev.codestuff.fancypanel.auth.SubUser;
import dev.codestuff.fancypanel.util.ConsoleCapture;
import dev.codestuff.fancypanel.util.NotificationService;
import dev.codestuff.fancypanel.util.SystemStats;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class PanelServer {

    private final FancyPanel plugin;
    private final SessionManager sessionManager;
    private final Gson gson = new Gson();
    private final FileManagerService fileManager;
    private final SystemStats systemStats;
    private final ConfigDiscoveryService configDiscovery;
    private final Map<String, CachedAsset> staticAssetCache = new ConcurrentHashMap<>();

    private record CachedAsset(byte[] data, String contentType, String etag) {
    }
    private final ModrinthService modrinthService;
    private final HangarService hangarService;
    private final PluginManagerService pluginManagerService;
    private final ServerSoftwareService serverSoftwareService;
    private final DiscordWebhookService discordWebhookService;
    private final DatabaseService databaseService;

    private HttpServer server;
    private ExecutorService executor;
    private boolean running = false;
    private com.sun.net.httpserver.HttpHandler authedDatabasesHandler;

    private volatile String cachedPublicIp = null;
    private volatile long cachedPublicIpAt = 0L;
    private static final long PUBLIC_IP_CACHE_MS = 10 * 60 * 1000L;

    private volatile String cachedStorageJson = null;
    private volatile long cachedStorageAt = 0L;
    private static final long STORAGE_CACHE_MS = 10 * 1000L;

    public PanelServer(FancyPanel plugin) {
        this.plugin = plugin;
        this.sessionManager = new SessionManager(plugin);
        sessionManager.load();
        Path serverRoot = Path.of("").toAbsolutePath();
        this.fileManager = new FileManagerService(serverRoot);
        this.systemStats = new SystemStats(serverRoot.toFile());
        this.configDiscovery = new ConfigDiscoveryService(fileManager.getRoot());
        this.modrinthService = new ModrinthService();
        this.hangarService = new HangarService();
        this.pluginManagerService = new PluginManagerService(fileManager.getRoot(), plugin.getServer().getPluginManager());
        this.serverSoftwareService = new ServerSoftwareService();
        this.discordWebhookService = plugin.getDiscordWebhookService();
        this.databaseService = new DatabaseService(plugin.getDataFolder().toPath());
    }

    public boolean isRunning() {
        return running;
    }

    public SessionManager getSessionManager() {
        return sessionManager;
    }

    public void start() {
        if (running) return;
        int port = plugin.getConfigManager().getPort();
        try {
            server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException e) {
            plugin.getLogger().severe("FancyPanel could not bind to port " + port + ": " + e.getMessage());
            return;
        }
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);

        server.createContext("/", this::handleStatic);
        server.createContext("/editor/files", this::handleEditorPage);
        server.createContext("/databases", this::handleDatabasesPage);
        this.authedDatabasesHandler = auth(this::handleDatabasesApi, Permission.OWNER);
        server.createContext("/api/databases", this::handleDatabasesApiEntry);
        server.createContext("/api/login", this::handleLogin);
        server.createContext("/api/logout", this::handleLogout);
        server.createContext("/api/session", auth(this::handleSessionCheck, Permission.REGULAR));
        server.createContext("/api/stats", auth(this::handleStats, Permission.REGULAR));
        server.createContext("/api/console/stream", auth(this::handleConsoleStream, Permission.REGULAR));
        server.createContext("/api/console/history", auth(this::handleConsoleHistory, Permission.REGULAR));
        server.createContext("/api/console/command", auth(this::handleConsoleCommand, Permission.DEV));
        server.createContext("/api/power/start", auth(this::handlePowerStart, Permission.DEV));
        server.createContext("/api/power/restart", auth(this::handlePowerRestart, Permission.DEV));
        server.createContext("/api/power/kill", auth(this::handlePowerKill, Permission.DEV));
        server.createContext("/api/files/list", auth(this::handleFilesList, Permission.REGULAR));
        server.createContext("/api/files/read", auth(this::handleFilesRead, Permission.REGULAR));
        server.createContext("/api/files/download", auth(this::handleFilesDownload, Permission.REGULAR));
        server.createContext("/api/files/write", auth(this::handleFilesWrite, Permission.STAFF));
        server.createContext("/api/files/mkdir", auth(this::handleFilesMkdir, Permission.STAFF));
        server.createContext("/api/files/rename", auth(this::handleFilesRename, Permission.OWNER));
        server.createContext("/api/files/delete", auth(this::handleFilesDelete, Permission.DEV));
        server.createContext("/api/files/upload", auth(this::handleFilesUpload, Permission.DEV));
        server.createContext("/api/files/download-url", auth(this::handleFilesDownloadUrl, Permission.OWNER));
        server.createContext("/api/users/list", auth(this::handleUsersList, Permission.OWNER));
        server.createContext("/api/users/add", auth(this::handleUsersAdd, Permission.OWNER));
        server.createContext("/api/users/edit", auth(this::handleUsersEdit, Permission.OWNER));
        server.createContext("/api/users/remove", auth(this::handleUsersRemove, Permission.OWNER));
        server.createContext("/api/activity/list", auth(this::handleActivityList, Permission.OWNER));
        server.createContext("/api/players/list", auth(this::handlePlayersList, Permission.OWNER));
        server.createContext("/api/players/kick", auth(this::handlePlayersKick, Permission.OWNER));
        server.createContext("/api/players/gamemode", auth(this::handlePlayersGamemode, Permission.OWNER));
        server.createContext("/api/players/op", auth(this::handlePlayersOp, Permission.OWNER));
        server.createContext("/api/server/info", auth(this::handleServerInfo, Permission.REGULAR));
        server.createContext("/api/server/startup", auth(this::handleStartupInfo, Permission.REGULAR));
        server.createContext("/api/server/startup/create", auth(this::handleStartupCreate, Permission.OWNER));
        server.createContext("/api/server/storage", auth(this::handleServerStorage, Permission.REGULAR));
        server.createContext("/api/config/list", auth(this::handleConfigList, Permission.REGULAR));
        server.createContext("/api/plugins/search", auth(this::handlePluginsSearch, Permission.REGULAR));
        server.createContext("/api/plugins/versions", auth(this::handlePluginsVersions, Permission.REGULAR));
        server.createContext("/api/plugins/installed", auth(this::handlePluginsInstalled, Permission.REGULAR));
        server.createContext("/api/plugins/install", auth(this::handlePluginsInstall, Permission.OWNER));
        server.createContext("/api/plugins/delete", auth(this::handlePluginsDelete, Permission.OWNER));
        server.createContext("/api/plugins/clear-data", auth(this::handlePluginsClearData, Permission.OWNER));
        server.createContext("/api/software/list", auth(this::handleSoftwareList, Permission.OWNER));
        server.createContext("/api/software/versions", auth(this::handleSoftwareVersions, Permission.OWNER));
        server.createContext("/api/software/install", auth(this::handleSoftwareInstall, Permission.OWNER));
        server.createContext("/api/notifications/list", auth(this::handleNotificationsList, Permission.DEV));
        server.createContext("/api/notifications/dismiss", auth(this::handleNotificationsDismiss, Permission.DEV));
        server.createContext("/api/notifications/update", auth(this::handleNotificationsUpdate, Permission.DEV));
        server.createContext("/api/webhook/status", auth(this::handleWebhookStatus, Permission.DEV));
        server.createContext("/api/webhook/set", auth(this::handleWebhookSet, Permission.DEV));
        server.createContext("/api/webhook/test", auth(this::handleWebhookTest, Permission.DEV));
        server.createContext("/api/webhook/remove", auth(this::handleWebhookRemove, Permission.DEV));

        server.start();
        running = true;
        for (String address : dev.codestuff.fancypanel.util.NetworkUtil.getReachableAddresses()) {
            plugin.getLogger().info("FancyPanel web panel available at http://" + address + ":" + port);
        }
    }

    public void stop() {
        if (!running) return;
        server.stop(0);
        executor.shutdownNow();
        running = false;
        plugin.getLogger().info("FancyPanel web panel stopped.");
    }

    private interface AuthedHandler {
        void handle(HttpExchange exchange, SessionManager.Session session) throws IOException;
    }

    private static final java.util.Map<String, String> ACTIVITY_LABELS = java.util.Map.ofEntries(
            java.util.Map.entry("/api/console/command", "console.command"),
            java.util.Map.entry("/api/power/start", "power.start"),
            java.util.Map.entry("/api/power/restart", "power.restart"),
            java.util.Map.entry("/api/power/kill", "power.kill"),
            java.util.Map.entry("/api/files/list", "files.list"),
            java.util.Map.entry("/api/config/list", "config.list"),
            java.util.Map.entry("/api/files/read", "files.read"),
            java.util.Map.entry("/api/files/download", "files.download"),
            java.util.Map.entry("/api/files/write", "files.write"),
            java.util.Map.entry("/api/files/mkdir", "files.mkdir"),
            java.util.Map.entry("/api/files/rename", "files.rename"),
            java.util.Map.entry("/api/files/delete", "files.delete"),
            java.util.Map.entry("/api/files/upload", "files.upload"),
            java.util.Map.entry("/api/files/download-url", "files.download-url"),
            java.util.Map.entry("/api/users/list", "users.list"),
            java.util.Map.entry("/api/users/add", "users.add"),
            java.util.Map.entry("/api/users/edit", "users.edit"),
            java.util.Map.entry("/api/users/remove", "users.remove"),
            java.util.Map.entry("/api/players/kick", "players.kick"),
            java.util.Map.entry("/api/players/gamemode", "players.gamemode"),
            java.util.Map.entry("/api/players/op", "players.op"),
            java.util.Map.entry("/api/plugins/install", "plugins.install"),
            java.util.Map.entry("/api/plugins/delete", "plugins.delete"),
            java.util.Map.entry("/api/plugins/clear-data", "plugins.clear-data"),
            java.util.Map.entry("/api/software/install", "software.install"),
            java.util.Map.entry("/api/server/startup/create", "server.startup.create"),
            java.util.Map.entry("/api/notifications/dismiss", "notifications.dismiss"),
            java.util.Map.entry("/api/notifications/update", "notifications.update"),
            java.util.Map.entry("/api/webhook/set", "webhook.set"),
            java.util.Map.entry("/api/webhook/test", "webhook.test"),
            java.util.Map.entry("/api/webhook/remove", "webhook.remove")
    );

    private com.sun.net.httpserver.HttpHandler auth(AuthedHandler handler, Permission minimum) {
        return exchange -> {
            String token = HttpUtil.cookie(exchange, SessionManager.COOKIE_NAME);
            SessionManager.Session session = sessionManager.get(token);
            if (session == null) {
                HttpUtil.sendError(exchange, 401, "Not authenticated.");
                return;
            }
            if (!session.permission.atLeast(minimum)) {
                HttpUtil.sendError(exchange, 403, "Your permission tier (" + session.permission + ") can't do that.");
                return;
            }
            try {
                handler.handle(exchange, session);
                String label = ACTIVITY_LABELS.get(exchange.getRequestURI().getPath());
                if (label != null) {
                    plugin.getActivityLog().log(session.username, session.permission, label);
                }
            } catch (SecurityException e) {
                HttpUtil.sendError(exchange, 400, e.getMessage());
            } catch (Exception e) {
                plugin.getLogger().warning("FancyPanel request error: " + e.getMessage());
                HttpUtil.sendError(exchange, 500, "Internal error: " + e.getMessage());
            }
        };
    }

    private void handleLogin(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpUtil.sendError(exchange, 405, "Use POST.");
            return;
        }
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();

        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        String password = body.has("password") ? body.get("password").getAsString().trim() : "";
        String storedHash = plugin.getConfigManager().getStoredPasswordHash();
        if (!dev.codestuff.fancypanel.util.PasswordUtil.sha256(password).equals(storedHash)) {
            HttpUtil.sendError(exchange, 401, "Wrong password.");
            return;
        }
        if (username.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Enter your username.");
            return;
        }
        var subUserOpt = plugin.getSubUserManager().get(username);
        if (subUserOpt.isEmpty()) {
            HttpUtil.sendError(exchange, 401, "No user named '" + username + "'.");
            return;
        }

        String sessionUsername = subUserOpt.get().getUsername();
        Permission sessionPermission = subUserOpt.get().getPermission();

        SessionManager.Session session = sessionManager.create(sessionUsername, sessionPermission);
        plugin.getActivityLog().log(sessionUsername, sessionPermission, "auth.login");
        respondWithSession(exchange, session);
    }

    private void respondWithSession(HttpExchange exchange, SessionManager.Session session) throws IOException {
        long maxAgeSeconds = SessionManager.SESSION_TTL_MS / 1000;
        exchange.getResponseHeaders().add("Set-Cookie",
                SessionManager.COOKIE_NAME + "=" + session.token + "; Path=/; Max-Age=" + maxAgeSeconds
                        + "; HttpOnly; SameSite=Strict");
        JsonObject resp = new JsonObject();
        resp.addProperty("username", session.username);
        resp.addProperty("permission", session.permission.name());
        HttpUtil.sendJson(exchange, 200, gson.toJson(resp));
    }

    private void handleSessionCheck(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject resp = new JsonObject();
        resp.addProperty("username", session.username);
        resp.addProperty("permission", session.permission.name());
        HttpUtil.sendJson(exchange, 200, gson.toJson(resp));
    }

    private void handleLogout(HttpExchange exchange) throws IOException {
        String token = HttpUtil.cookie(exchange, SessionManager.COOKIE_NAME);
        SessionManager.Session session = sessionManager.get(token);
        if (session != null) {
            plugin.getActivityLog().log(session.username, session.permission, "auth.logout");
        }
        sessionManager.invalidate(token);
        exchange.getResponseHeaders().add("Set-Cookie", SessionManager.COOKIE_NAME + "=; Path=/; Max-Age=0");
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleStats(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("cpuProcess", systemStats.cpuProcessLoad());
        json.addProperty("cpuSystem", systemStats.cpuSystemLoad());
        json.addProperty("ramUsed", systemStats.ramUsedBytes());
        json.addProperty("ramMax", systemStats.ramMaxBytes());
        json.addProperty("diskUsed", systemStats.diskUsedBytes());
        json.addProperty("diskTotal", systemStats.diskTotalBytes());
        json.addProperty("tps", getTps());
        json.addProperty("online", plugin.getServer().getOnlinePlayers().size());
        json.addProperty("maxPlayers", plugin.getServer().getMaxPlayers());
        HttpUtil.sendJson(exchange, 200, gson.toJson(json));
    }

    private double getTps() {
        try {
            double[] tps = plugin.getServer().getTPS();
            return tps.length > 0 ? Math.min(20.0, tps[0]) : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private void handleConsoleStream(HttpExchange exchange, SessionManager.Session session) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();

        boolean redact = session.permission == Permission.REGULAR;
        ConsoleCapture capture = plugin.getConsoleCapture();

        for (String line : capture.snapshot()) {
            writeSseLine(out, redact ? ConsoleCapture.redactIps(line) : line);
        }

        Consumer<String> listener = line -> {
            try {
                writeSseLine(out, redact ? ConsoleCapture.redactIps(line) : line);
            } catch (IOException e) {
                capture.removeListener(this.currentListener);
            }
        };
        this.currentListener = listener;
        capture.addListener(listener);

        try {
            while (true) {
                Thread.sleep(15_000);
                writeSseComment(out);
            }
        } catch (Exception e) {
        } finally {
            capture.removeListener(listener);
            exchange.close();
        }
    }

    private Consumer<String> currentListener;

    private void writeSseLine(OutputStream out, String line) throws IOException {
        for (String part : line.split("\n")) {
            out.write(("data: " + part + "\n").getBytes(StandardCharsets.UTF_8));
        }
        out.write("\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private void writeSseComment(OutputStream out) throws IOException {
        out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private void handleConsoleHistory(HttpExchange exchange, SessionManager.Session session) throws IOException {
        HttpUtil.sendJson(exchange, 200, gson.toJson(plugin.getConsoleHistoryService().getHistory()));
    }

    private void handleConsoleCommand(HttpExchange exchange, SessionManager.Session session) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpUtil.sendError(exchange, 405, "Use POST.");
            return;
        }
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String command = body.has("command") ? body.get("command").getAsString() : "";
        if (command.isBlank()) {
            HttpUtil.sendError(exchange, 400, "No command given.");
            return;
        }

        plugin.getConsoleHistoryService().record(command);
        plugin.getServer().getScheduler().runTask(plugin, () ->
                plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), command));
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handlePowerStart(HttpExchange exchange, SessionManager.Session session) throws IOException {
        HttpUtil.sendJson(exchange, 200,
                "{\"ok\":false,\"message\":\"The server is already running (a plugin can't start its own JVM). Use restart instead.\"}");
    }

    private void handlePowerRestart(HttpExchange exchange, SessionManager.Session session) throws IOException {
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().spigot().restart());
    }

    private void handlePowerKill(HttpExchange exchange, SessionManager.Session session) throws IOException {
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");

        new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }
            Runtime.getRuntime().halt(1);
        }).start();
    }

    private void handleFilesList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        String path = HttpUtil.queryParams(exchange).getOrDefault("path", ".");
        List<FileManagerService.Entry> entries = fileManager.list(path);
        HttpUtil.sendJson(exchange, 200, gson.toJson(entries));
    }

    private void handleFilesRead(HttpExchange exchange, SessionManager.Session session) throws IOException {
        String path = HttpUtil.queryParams(exchange).getOrDefault("path", "");
        String content = fileManager.readText(path);
        JsonObject json = new JsonObject();
        json.addProperty("path", path);
        json.addProperty("content", content);
        HttpUtil.sendJson(exchange, 200, gson.toJson(json));
    }

    private void handleFilesDownload(HttpExchange exchange, SessionManager.Session session) throws IOException {
        String path = HttpUtil.queryParams(exchange).getOrDefault("path", "");
        byte[] data = fileManager.readBytes(path);
        String filename = fileManager.resolve(path).getFileName().toString();
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        HttpUtil.sendBytes(exchange, 200, "application/octet-stream", data);
    }

    private void handleFilesWrite(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String path = body.get("path").getAsString();
        String content = body.has("content") ? body.get("content").getAsString() : "";
        fileManager.write(path, content);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleFilesMkdir(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        fileManager.mkdir(body.get("path").getAsString());
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleFilesDelete(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        fileManager.delete(body.get("path").getAsString());
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleFilesRename(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String path = body.get("path").getAsString();
        String newName = body.get("newName").getAsString();
        String newPath = fileManager.rename(path, newName);
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("path", newPath);
        HttpUtil.sendJson(exchange, 200, gson.toJson(o));
    }

    private void handleFilesUpload(HttpExchange exchange, SessionManager.Session session) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.contains("multipart/form-data")) {
            HttpUtil.sendError(exchange, 400, "Expected multipart/form-data.");
            return;
        }
        String boundary = "--" + contentType.substring(contentType.indexOf("boundary=") + 9);
        byte[] body = HttpUtil.readAll(exchange.getRequestBody());
        String bodyStr = new String(body, StandardCharsets.ISO_8859_1);

        String targetDir = ".";
        String uploadedName = null;
        byte[] fileBytes = null;

        for (String part : bodyStr.split(java.util.regex.Pattern.quote(boundary))) {
            if (!part.contains("Content-Disposition")) continue;
            int headerEnd = part.indexOf("\r\n\r\n");
            if (headerEnd < 0) continue;
            String headers = part.substring(0, headerEnd);
            String content = part.substring(headerEnd + 4);
            if (content.endsWith("\r\n")) content = content.substring(0, content.length() - 2);

            if (headers.contains("name=\"path\"")) {
                targetDir = content.trim();
            } else if (headers.contains("name=\"file\"")) {
                var m = java.util.regex.Pattern.compile("filename=\"(.*?)\"").matcher(headers);
                if (m.find()) uploadedName = m.group(1);
                fileBytes = content.getBytes(StandardCharsets.ISO_8859_1);
            }
        }

        if (uploadedName == null || fileBytes == null || uploadedName.isBlank()) {
            HttpUtil.sendError(exchange, 400, "No file part found in upload.");
            return;
        }
        String relativePath = (targetDir.equals(".") ? "" : targetDir + "/") + uploadedName;
        fileManager.writeBytes(relativePath, fileBytes);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true,\"path\":\"" + HttpUtil.jsonEscape(relativePath) + "\"}");
    }

    private void handleFilesDownloadUrl(HttpExchange exchange, SessionManager.Session session) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpUtil.sendError(exchange, 405, "Use POST.");
            return;
        }
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String url = body.has("url") && !body.get("url").isJsonNull() ? body.get("url").getAsString().trim() : "";
        String path = body.has("path") && !body.get("path").isJsonNull() ? body.get("path").getAsString().trim() : ".";
        String filename = body.has("filename") && !body.get("filename").isJsonNull() ? body.get("filename").getAsString().trim() : "";

        if (url.isBlank()) {
            HttpUtil.sendError(exchange, 400, "No URL given.");
            return;
        }
        if (filename.isBlank()) {
            HttpUtil.sendError(exchange, 400, "No filename given.");
            return;
        }

        try {
            fileManager.downloadFromUrl(url, path, filename);
            String relativePath = (path.isBlank() || path.equals(".") ? "" : path + "/") + filename;
            HttpUtil.sendJson(exchange, 200, "{\"ok\":true,\"path\":\"" + HttpUtil.jsonEscape(relativePath) + "\"}");
        } catch (SecurityException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, e.getMessage());
        }
    }

    private JsonObject readJsonBodyOrEmpty(HttpExchange exchange) throws IOException {
        String body = HttpUtil.readBody(exchange);
        if (body == null || body.isBlank()) return new JsonObject();
        try {
            JsonElement el = JsonParser.parseString(body);
            return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private String jsonString(JsonObject o, String key) {
        return (o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsString() : null;
    }

    private void checkDbAccess(HttpExchange exchange, String name, JsonObject body) throws IOException {
        String password = jsonString(body, "password");
        try {
            databaseService.checkAccess(name, exchange.getRequestMethod(), password);
        } catch (DatabaseService.PasswordRequiredException e) {
            throw new DbHttpException(401, e.getMessage());
        } catch (DatabaseService.PasswordMismatchException e) {
            throw new DbHttpException(403, e.getMessage());
        }
    }

    private static class DbHttpException extends IOException {
        final int status;
        DbHttpException(int status, String message) {
            super(message);
            this.status = status;
        }
    }
    
    private boolean isAnonymousDbEndpoint(String path) {
        String prefix = "/api/databases";
        String rest = path.length() > prefix.length() ? path.substring(prefix.length()) : "";
        if (rest.startsWith("/")) rest = rest.substring(1);
        String[] parts = rest.isEmpty() ? new String[0] : rest.split("/");
        return parts.length == 4 && parts[1].equals("table") && parts[3].equals("json");
    }

    private void handleDatabasesApiEntry(HttpExchange exchange) throws IOException {
        if (plugin.getConfigManager().isAllowAnonymousDbRequests()
                && isAnonymousDbEndpoint(exchange.getRequestURI().getPath())) {
            try {
                handleDatabasesApi(exchange, null);
            } catch (SecurityException e) {
                HttpUtil.sendError(exchange, 400, e.getMessage());
            } catch (Exception e) {
                plugin.getLogger().warning("FancyPanel request error: " + e.getMessage());
                HttpUtil.sendError(exchange, 500, "Internal error: " + e.getMessage());
            }
            return;
        }
        authedDatabasesHandler.handle(exchange);
    }

    private void handleDatabasesApi(HttpExchange exchange, SessionManager.Session session) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String prefix = "/api/databases";
        String rest = path.length() > prefix.length() ? path.substring(prefix.length()) : "";
        if (rest.startsWith("/")) rest = rest.substring(1);
        String[] parts = rest.isEmpty() ? new String[0] : rest.split("/");
        String method = exchange.getRequestMethod();

        try {
            if (parts.length == 0) {
                if ("GET".equalsIgnoreCase(method)) {
                    handleDbList(exchange);
                } else if ("POST".equalsIgnoreCase(method)) {
                    handleDbCreate(exchange);
                } else {
                    HttpUtil.sendError(exchange, 405, "Use GET or POST.");
                }
                return;
            }

            if (parts.length == 1 && parts[0].equals("import")) {
                requirePost(exchange, method);
                handleDbImport(exchange);
                return;
            }

            String name = parts[0];
            DatabaseService.validateName(name);

            if (parts.length == 2 && parts[1].equals("delete")) {
                requirePost(exchange, method);
                databaseService.delete(name);
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 2 && parts[1].equals("size")) {
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                HttpUtil.sendJson(exchange, 200, gson.toJson(databaseService.summarize(name)));
                return;
            }
            if (parts.length == 2 && parts[1].equals("password")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                databaseService.setPassword(name, jsonString(body, "currentPassword"), jsonString(body, "password"));
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 2 && parts[1].equals("description")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                databaseService.setDescription(name, jsonString(body, "description"));
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 2 && parts[1].equals("rename")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                String newName = jsonString(body, "name");
                DatabaseService.validateName(newName);
                databaseService.rename(name, newName);
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 2 && parts[1].equals("export")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                handleDbExport(exchange, name, session);
                return;
            }
            if (parts.length == 2 && parts[1].equals("query")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                String sql = jsonString(body, "sql");
                HttpUtil.sendJson(exchange, 200, gson.toJson(databaseService.runQuery(name, sql)));
                return;
            }
            if (parts.length == 3 && parts[1].equals("tables") && parts[2].equals("json")) {
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                HttpUtil.sendJson(exchange, 200, gson.toJson(databaseService.listTables(name)));
                return;
            }
            if (parts.length == 3 && parts[1].equals("table") && parts[2].equals("create")) {
                requirePost(exchange, method);
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                String table = jsonString(body, "table");
                List<String[]> cols = new ArrayList<>();
                if (body.has("columns") && body.get("columns").isJsonArray()) {
                    for (JsonElement el : body.getAsJsonArray("columns")) {
                        JsonObject c = el.getAsJsonObject();
                        cols.add(new String[]{jsonString(c, "name"), jsonString(c, "type")});
                    }
                }
                databaseService.createTable(name, table, cols);
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 4 && parts[1].equals("table") && parts[3].equals("json")) {
                String table = parts[2];
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                HttpUtil.sendJson(exchange, 200, gson.toJson(databaseService.getTableJson(name, table)));
                return;
            }
            if (parts.length == 4 && parts[1].equals("table") && parts[3].equals("drop")) {
                requirePost(exchange, method);
                String table = parts[2];
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                databaseService.dropTable(name, table);
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 5 && parts[1].equals("table") && parts[3].equals("column")) {
                requirePost(exchange, method);
                String table = parts[2];
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                String column = jsonString(body, "column");
                if (parts[4].equals("add")) {
                    databaseService.addColumn(name, table, column, jsonString(body, "type"));
                } else if (parts[4].equals("drop")) {
                    databaseService.dropColumn(name, table, column);
                } else {
                    HttpUtil.sendError(exchange, 404, "Unknown endpoint.");
                    return;
                }
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }
            if (parts.length == 5 && parts[1].equals("table") && parts[3].equals("row")) {
                requirePost(exchange, method);
                String table = parts[2];
                JsonObject body = readJsonBodyOrEmpty(exchange);
                checkDbAccess(exchange, name, body);
                JsonObject values = body.has("values") && body.get("values").isJsonObject() ? body.getAsJsonObject("values") : new JsonObject();
                switch (parts[4]) {
                    case "insert" -> databaseService.insertRow(name, table, values);
                    case "update" -> {
                        if (!body.has("rowid")) throw new IOException("Missing rowid.");
                        databaseService.updateRow(name, table, body.get("rowid").getAsLong(), values);
                    }
                    case "delete" -> {
                        if (!body.has("rowid")) throw new IOException("Missing rowid.");
                        databaseService.deleteRow(name, table, body.get("rowid").getAsLong());
                    }
                    default -> {
                        HttpUtil.sendError(exchange, 404, "Unknown endpoint.");
                        return;
                    }
                }
                HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
                return;
            }

            HttpUtil.sendError(exchange, 404, "Unknown database endpoint.");
        } catch (DbHttpException e) {
            HttpUtil.sendError(exchange, e.status, e.getMessage());
        } catch (SecurityException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
        }
    }

    private void requirePost(HttpExchange exchange, String method) throws IOException {
        if (!"POST".equalsIgnoreCase(method)) {
            throw new DbHttpException(405, "Use POST.");
        }
    }

    private void handleDbList(HttpExchange exchange) throws IOException {
        JsonArray arr = new JsonArray();
        for (String n : databaseService.listNames()) {
            arr.add(databaseService.summarize(n));
        }
        JsonObject result = new JsonObject();
        result.add("databases", arr);
        result.addProperty("max", DatabaseService.MAX_DATABASES);
        HttpUtil.sendJson(exchange, 200, gson.toJson(result));
    }

    private void handleDbCreate(HttpExchange exchange) throws IOException {
        JsonObject body = readJsonBodyOrEmpty(exchange);
        String name = jsonString(body, "name");
        if (name == null || name.isBlank()) throw new IOException("Database name can't be blank.");
        databaseService.create(name, jsonString(body, "password"), jsonString(body, "description"));
        JsonObject result = new JsonObject();
        result.addProperty("ok", true);
        result.addProperty("name", name);
        HttpUtil.sendJson(exchange, 200, gson.toJson(result));
    }

    private void handleDbExport(HttpExchange exchange, String name, SessionManager.Session session) throws IOException {
        String serverIp = resolvePublicIp();
        String serverId = plugin.getConfigManager().getServerId();
        String subUser = session != null ? session.username : "unknown";
        byte[] zip = databaseService.exportDatabase(name, serverIp, serverId, subUser);
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + name + "-export.zip\"");
        HttpUtil.sendBytes(exchange, 200, "application/zip", zip);
    }

    private void handleDbImport(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.contains("multipart/form-data")) {
            HttpUtil.sendError(exchange, 400, "Expected multipart/form-data.");
            return;
        }
        String boundary = "--" + contentType.substring(contentType.indexOf("boundary=") + 9);
        byte[] rawBody = HttpUtil.readAll(exchange.getRequestBody());
        String bodyStr = new String(rawBody, StandardCharsets.ISO_8859_1);

        byte[] zipBytes = null;
        boolean force = false;

        for (String part : bodyStr.split(java.util.regex.Pattern.quote(boundary))) {
            if (!part.contains("Content-Disposition")) continue;
            int headerEnd = part.indexOf("\r\n\r\n");
            if (headerEnd < 0) continue;
            String headers = part.substring(0, headerEnd);
            String content = part.substring(headerEnd + 4);
            if (content.endsWith("\r\n")) content = content.substring(0, content.length() - 2);

            if (headers.contains("name=\"force\"")) {
                force = content.trim().equalsIgnoreCase("true");
            } else if (headers.contains("name=\"file\"")) {
                zipBytes = content.getBytes(StandardCharsets.ISO_8859_1);
            }
        }

        if (zipBytes == null || zipBytes.length == 0) {
            HttpUtil.sendError(exchange, 400, "No file part found in upload.");
            return;
        }

        String serverIp = resolvePublicIp();
        try {
            DatabaseService.ImportResult result = databaseService.importDatabase(zipBytes, serverIp, force);
            JsonObject o = new JsonObject();
            o.addProperty("imported", result.imported);
            o.addProperty("certificateValid", result.certificateValid);
            o.addProperty("name", result.name);
            if (result.reason != null) o.addProperty("reason", result.reason);
            HttpUtil.sendJson(exchange, 200, gson.toJson(o));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
        }
    }

    private void handleDatabasesPage(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.endsWith("/table-editor") || path.endsWith("/console")) {
            CachedAsset asset = loadCachedAsset("web/databases.html");
            if (asset == null) {
                sendNotFoundPage(exchange);
                return;
            }
            sendCachedAsset(exchange, asset);
            return;
        }
        sendNotFoundPage(exchange);
    }

    private void handleUsersList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        List<SubUser> users = plugin.getSubUserManager().all();
        HttpUtil.sendJson(exchange, 200, gson.toJson(users));
    }

    private void handleUsersAdd(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        Permission permission = Permission.fromString(body.has("permission") ? body.get("permission").getAsString() : "");
        if (username.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Username can't be blank.");
            return;
        }
        if (plugin.getSubUserManager().exists(username)) {
            HttpUtil.sendError(exchange, 400, "A user named '" + username + "' already exists.");
            return;
        }
        plugin.getSubUserManager().addUser(username, permission);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleUsersEdit(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        Permission permission = Permission.fromString(body.has("permission") ? body.get("permission").getAsString() : "");

        var existing = plugin.getSubUserManager().get(username);
        if (existing.isEmpty()) {
            HttpUtil.sendError(exchange, 404, "No user named '" + username + "'.");
            return;
        }
        if (existing.get().getPermission() == Permission.OWNER && permission != Permission.OWNER
                && plugin.getSubUserManager().countOwners() <= 1) {
            HttpUtil.sendError(exchange, 400, "Can't change the last remaining Owner's permission - add another Owner first.");
            return;
        }
        plugin.getSubUserManager().setPermission(username, permission);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleUsersRemove(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        if (username.equalsIgnoreCase(session.username)) {
            HttpUtil.sendError(exchange, 400, "You can't remove the account you're currently logged in as.");
            return;
        }
        var existing = plugin.getSubUserManager().get(username);
        if (existing.isEmpty()) {
            HttpUtil.sendError(exchange, 404, "No user named '" + username + "'.");
            return;
        }
        if (existing.get().getPermission() == Permission.OWNER && plugin.getSubUserManager().countOwners() <= 1) {
            HttpUtil.sendError(exchange, 400, "Can't remove the last remaining Owner account.");
            return;
        }
        plugin.getSubUserManager().removeUser(username);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleActivityList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        List<dev.codestuff.fancypanel.util.ActivityLog.Entry> entries = plugin.getActivityLog().recent();
        HttpUtil.sendJson(exchange, 200, gson.toJson(entries));
    }

    private void handlePlayersList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (org.bukkit.entity.Player p : plugin.getServer().getOnlinePlayers()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.getName());
            o.addProperty("uuid", p.getUniqueId().toString());
            o.addProperty("ping", p.getPing());
            o.addProperty("gamemode", p.getGameMode().name());
            o.addProperty("op", p.isOp());
            o.addProperty("world", p.getWorld().getName());
            o.addProperty("health", p.getHealth());
            o.addProperty("level", p.getLevel());
            arr.add(o);
        }
        HttpUtil.sendJson(exchange, 200, gson.toJson(arr));
    }

    private void handlePlayersKick(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        String reason = body.has("reason") && !body.get("reason").getAsString().isBlank()
                ? body.get("reason").getAsString() : "Kicked by an administrator.";
        if (username.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Username can't be blank.");
            return;
        }
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            org.bukkit.entity.Player target = plugin.getServer().getPlayerExact(username);
            if (target != null) {
                target.kick(net.kyori.adventure.text.Component.text(reason));
            }
        });
    }

    private void handlePlayersGamemode(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        String gamemodeRaw = body.has("gamemode") ? body.get("gamemode").getAsString().trim().toUpperCase(Locale.ROOT) : "";
        org.bukkit.GameMode gamemode;
        try {
            gamemode = org.bukkit.GameMode.valueOf(gamemodeRaw);
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, "Unknown game mode: " + gamemodeRaw);
            return;
        }
        if (username.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Username can't be blank.");
            return;
        }
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            org.bukkit.entity.Player target = plugin.getServer().getPlayerExact(username);
            if (target != null) target.setGameMode(gamemode);
        });
    }

    private void handlePlayersOp(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String username = body.has("username") ? body.get("username").getAsString().trim() : "";
        boolean op = body.has("op") && body.get("op").getAsBoolean();
        if (username.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Username can't be blank.");
            return;
        }
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            org.bukkit.entity.Player target = plugin.getServer().getPlayerExact(username);
            if (target != null) target.setOp(op);
        });
    }

    private void handleConfigList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        List<ConfigDiscoveryService.Group> groups = configDiscovery.discover();
        HttpUtil.sendJson(exchange, 200, gson.toJson(groups));
    }

    private void handlePluginsSearch(HttpExchange exchange, SessionManager.Session session) throws IOException {
        var params = HttpUtil.queryParams(exchange);
        String query = params.getOrDefault("q", "");
        String source = params.getOrDefault("source", "modrinth");
        int limit = 24;
        try {
            if (params.containsKey("limit")) limit = Integer.parseInt(params.get("limit"));
        } catch (NumberFormatException ignored) {
        }
        try {
            List<? extends PluginSourceModels.SearchHit> hits = "hangar".equalsIgnoreCase(source)
                    ? hangarService.search(query, limit)
                    : modrinthService.search(query, limit);
            HttpUtil.sendJson(exchange, 200, gson.toJson(hits));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Could not reach " + (("hangar".equalsIgnoreCase(source)) ? "Hangar" : "Modrinth") + ": " + e.getMessage());
        }
    }

    private void handlePluginsVersions(HttpExchange exchange, SessionManager.Session session) throws IOException {
        var params = HttpUtil.queryParams(exchange);
        String projectId = params.get("id");
        String source = params.getOrDefault("source", "modrinth");
        if (projectId == null || projectId.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Missing 'id' query parameter.");
            return;
        }
        try {
            List<? extends PluginSourceModels.VersionInfo> versions = "hangar".equalsIgnoreCase(source)
                    ? hangarService.listVersions(projectId)
                    : modrinthService.listVersions(projectId);
            HttpUtil.sendJson(exchange, 200, gson.toJson(versions));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Could not reach " + (("hangar".equalsIgnoreCase(source)) ? "Hangar" : "Modrinth") + ": " + e.getMessage());
        }
    }

    private void handlePluginsInstalled(HttpExchange exchange, SessionManager.Session session) throws IOException {
        List<PluginManagerService.PluginEntry> entries = pluginManagerService.list();
        HttpUtil.sendJson(exchange, 200, gson.toJson(entries));
    }
    private void handlePluginsInstall(HttpExchange exchange, SessionManager.Session session) throws IOException {
        PluginSourceModels.VersionInfo version = gson.fromJson(HttpUtil.readBody(exchange), PluginSourceModels.VersionInfo.class);
        if (version == null || version.fileUrl == null || version.fileName == null) {
            HttpUtil.sendError(exchange, 400, "Missing version/file details.");
            return;
        }
        String safeName = Path.of(version.fileName).getFileName().toString();
        if (!safeName.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            HttpUtil.sendError(exchange, 400, "That file isn't a .jar - refusing to install it.");
            return;
        }
        Path destination = fileManager.getRoot().resolve("plugins").resolve(safeName);
        boolean isHangar = "hangar".equalsIgnoreCase(version.source);
        try {
            if (isHangar) hangarService.downloadTo(version, destination);
            else modrinthService.downloadTo(version, destination);
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.addProperty("installedAs", "plugins/" + safeName);
            o.addProperty("message", "Installed. A server restart is required to load it.");
            HttpUtil.sendJson(exchange, 200, gson.toJson(o));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Install failed: " + e.getMessage());
        }
    }

    private void handlePluginsDelete(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String jarPath = body.has("jarPath") && !body.get("jarPath").isJsonNull() ? body.get("jarPath").getAsString() : null;
        String dataFolderPath = body.has("dataFolderPath") && !body.get("dataFolderPath").isJsonNull() ? body.get("dataFolderPath").getAsString() : null;
        pluginManagerService.deletePlugin(jarPath, dataFolderPath);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handlePluginsClearData(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String dataFolderPath = body.get("dataFolderPath").getAsString();
        pluginManagerService.clearData(dataFolderPath);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleSoftwareList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        HttpUtil.sendJson(exchange, 200, gson.toJson(serverSoftwareService.listSoftware()));
    }

    private void handleSoftwareVersions(HttpExchange exchange, SessionManager.Session session) throws IOException {
        var params = HttpUtil.queryParams(exchange);
        String type = params.get("type");
        if (type == null || serverSoftwareService.find(type) == null) {
            HttpUtil.sendError(exchange, 400, "Unknown or missing 'type' query parameter.");
            return;
        }
        try {
            HttpUtil.sendJson(exchange, 200, gson.toJson(serverSoftwareService.listVersions(type)));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Could not reach the " + type + " download API: " + e.getMessage());
        }
    }

    private void handleSoftwareInstall(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String type = body.has("type") && !body.get("type").isJsonNull() ? body.get("type").getAsString() : null;
        String version = body.has("version") && !body.get("version").isJsonNull() ? body.get("version").getAsString() : null;
        if (type == null || serverSoftwareService.find(type) == null) {
            HttpUtil.sendError(exchange, 400, "Unknown or missing 'type'.");
            return;
        }
        if (version == null || version.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Missing 'version'.");
            return;
        }
        try {
            ServerSoftwareService.InstallResult result = serverSoftwareService.install(type, version, fileManager.getRoot());
            HttpUtil.sendJson(exchange, 200, gson.toJson(result));
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Install failed: " + e.getMessage());
        }
    }

    private void handleNotificationsList(HttpExchange exchange, SessionManager.Session session) throws IOException {
        NotificationService notifications = plugin.getNotificationService();
        HttpUtil.sendJson(exchange, 200, gson.toJson(notifications.list()));
    }

    private void handleNotificationsDismiss(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String id = body.has("id") && !body.get("id").isJsonNull() ? body.get("id").getAsString() : null;
        if (id == null || id.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Missing 'id'.");
            return;
        }
        boolean removed = plugin.getNotificationService().dismiss(id);
        if (!removed) {
            HttpUtil.sendError(exchange, 404, "No notification with that id.");
            return;
        }
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleNotificationsUpdate(HttpExchange exchange, SessionManager.Session session) throws IOException {
        try {
            String version = plugin.getNotificationService().applyUpdate();
            HttpUtil.sendJson(exchange, 200, "{\"ok\":true,\"staged\":\"" + HttpUtil.jsonEscape(version) + "\"}");
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Could not fetch the update from Hangar: " + e.getMessage());
        }
    }

    private void handleWebhookStatus(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject o = new JsonObject();
        boolean configured = discordWebhookService.isConfigured();
        o.addProperty("configured", configured);
        if (configured) {
            String url = discordWebhookService.getWebhookUrl();

            o.addProperty("urlPreview", maskWebhookUrl(url));
        }
        HttpUtil.sendJson(exchange, 200, gson.toJson(o));
    }

    private void handleWebhookSet(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject body = JsonParser.parseString(HttpUtil.readBody(exchange)).getAsJsonObject();
        String url = body.has("url") && !body.get("url").isJsonNull() ? body.get("url").getAsString().trim() : null;
        if (url == null || url.isBlank()) {
            HttpUtil.sendError(exchange, 400, "Missing 'url'.");
            return;
        }
        if (!url.startsWith("https://discord.com/api/webhooks/") && !url.startsWith("https://discordapp.com/api/webhooks/")) {
            HttpUtil.sendError(exchange, 400, "That doesn't look like a Discord webhook URL.");
            return;
        }
        discordWebhookService.setWebhookUrl(url);
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private void handleWebhookTest(HttpExchange exchange, SessionManager.Session session) throws IOException {
        try {
            discordWebhookService.sendTest();
            HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
        } catch (IllegalStateException | IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
        } catch (IOException e) {
            HttpUtil.sendError(exchange, 502, "Discord didn't accept the message: " + e.getMessage());
        }
    }

    private void handleWebhookRemove(HttpExchange exchange, SessionManager.Session session) throws IOException {
        discordWebhookService.clearWebhookUrl();
        HttpUtil.sendJson(exchange, 200, "{\"ok\":true}");
    }

    private static String maskWebhookUrl(String url) {
        int idx = url.lastIndexOf('/');
        if (idx < 0 || idx == url.length() - 1) return "•••";
        String id = url.substring("https://discord.com/api/webhooks/".length()).split("/")[0];
        return "…/webhooks/" + id + "/••••••••";
    }

    private void handleServerInfo(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject o = new JsonObject();

        o.addProperty("publicIp", resolvePublicIp());
        o.addProperty("bindAddress", plugin.getServer().getIp().isBlank() ? "0.0.0.0 (all interfaces)" : plugin.getServer().getIp());
        o.addProperty("serverPort", plugin.getServer().getPort());
        o.addProperty("panelPort", plugin.getConfigManager().getPort());

        o.addProperty("minecraftVersion", resolveMinecraftVersion());
        o.addProperty("bukkitVersion", plugin.getServer().getBukkitVersion());
        o.addProperty("serverSoftware", plugin.getServer().getName());
        o.addProperty("serverVersion", plugin.getServer().getVersion());

        java.lang.management.RuntimeMXBean runtimeMx = java.lang.management.ManagementFactory.getRuntimeMXBean();
        o.addProperty("javaVersion", System.getProperty("java.version", "unknown"));
        o.addProperty("javaVendor", System.getProperty("java.vendor", "unknown"));
        o.addProperty("jvmName", runtimeMx.getVmName());
        o.addProperty("jvmUptimeMs", runtimeMx.getUptime());

        o.addProperty("cpuModel", systemStats.cpuModel());
        o.addProperty("cpuCoreCount", systemStats.cpuCoreCount());
        o.addProperty("cpuThreadCount", systemStats.cpuThreadCount());
        o.addProperty("cpuUsagePercent", systemStats.cpuSystemLoad());

        o.addProperty("systemRamTotalBytes", systemStats.systemRamTotalBytes());
        o.addProperty("systemRamUsedBytes", systemStats.systemRamUsedBytes());
        o.addProperty("systemRamAvailableBytes", systemStats.systemRamAvailableBytes());

        o.addProperty("heapUsedBytes", systemStats.heapUsedBytes());
        o.addProperty("heapAllocatedBytes", systemStats.heapAllocatedBytes());
        o.addProperty("heapMaxBytes", systemStats.heapMaxBytes());

        o.addProperty("diskTotalBytes", systemStats.diskTotalBytes());
        o.addProperty("diskUsedBytes", systemStats.diskUsedBytes());
        o.addProperty("diskFreeBytes", systemStats.diskUsableBytes());
        o.addProperty("diskUsagePercent", systemStats.diskUsagePercent());

        o.addProperty("serverUptimeMs", runtimeMx.getUptime());
        o.addProperty("onlineMode", plugin.getServer().getOnlineMode());
        o.addProperty("whitelistEnabled", plugin.getServer().hasWhitelist());
        o.addProperty("maxPlayers", plugin.getServer().getMaxPlayers());
        o.addProperty("onlinePlayers", plugin.getServer().getOnlinePlayers().size());
        o.addProperty("viewDistance", resolveViewDistance());
        o.addProperty("simulationDistance", resolveSimulationDistance());

        java.util.List<org.bukkit.World> worlds = plugin.getServer().getWorlds();
        o.addProperty("worldCount", worlds.size());

        com.google.gson.JsonArray worldNames = new com.google.gson.JsonArray();
        for (org.bukkit.World world : worlds) {
            worldNames.add(world.getName());
        }
        o.add("worldNames", worldNames);

        long[] chunkAndEntityCounts = callSync(() -> {
            long chunks = 0;
            long entities = 0;
            for (org.bukkit.World world : worlds) {
                chunks += world.getLoadedChunks().length;
                entities += world.getEntities().size();
            }
            return new long[]{chunks, entities};
        }, new long[]{-1, -1});
        o.addProperty("loadedChunkCount", chunkAndEntityCounts[0]);
        o.addProperty("entityCount", chunkAndEntityCounts[1]);

        int loadedPluginCount = 0;
        for (org.bukkit.plugin.Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            if (p.isEnabled()) loadedPluginCount++;
        }
        o.addProperty("loadedPluginCount", loadedPluginCount);

        HttpUtil.sendJson(exchange, 200, gson.toJson(o));
    }

    private <T> T callSync(java.util.concurrent.Callable<T> task, T fallback) {
        try {
            java.util.concurrent.Future<T> future = plugin.getServer().getScheduler().callSyncMethod(plugin, task);
            return future.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return fallback;
        }
    }

    private int resolveViewDistance() {
        try {
            return plugin.getServer().getViewDistance();
        } catch (NoSuchMethodError | Exception ignored) {
            return -1;
        }
    }

    private int resolveSimulationDistance() {

        try {
            return plugin.getServer().getSimulationDistance();
        } catch (NoSuchMethodError | Exception ignored) {
            return -1;
        }
    }

    private static final String STARTUP_SCRIPT_NAME = "start.sh";
    private static final String DEFAULT_STARTUP_SCRIPT =
            "#!/bin/sh\n" +
            "# Generated by FancyPanel\n" +
            "java -Xms1G -Xmx2G -jar server.jar --nogui\n";

    private void handleStartupInfo(HttpExchange exchange, SessionManager.Session session) throws IOException {
        JsonObject o = new JsonObject();

        java.io.File script = fileManager.getRoot().resolve(STARTUP_SCRIPT_NAME).toFile();
        boolean exists = script.isFile();
        o.addProperty("exists", exists);
        o.addProperty("fileName", STARTUP_SCRIPT_NAME);
        if (exists) {
            o.addProperty("executable", script.canExecute());
            o.addProperty("sizeBytes", script.length());
            o.addProperty("modified", script.lastModified());
            try {
                o.addProperty("command", fileManager.readText(STARTUP_SCRIPT_NAME));
            } catch (IOException ignored) {

            }
        }

        o.addProperty("javaVersion", System.getProperty("java.version", "unknown"));
        o.addProperty("javaVendor", System.getProperty("java.vendor", "unknown"));
        o.addProperty("jvmName", java.lang.management.ManagementFactory.getRuntimeMXBean().getVmName());

        HttpUtil.sendJson(exchange, 200, gson.toJson(o));
    }

    private void handleStartupCreate(HttpExchange exchange, SessionManager.Session session) throws IOException {
        java.io.File script = fileManager.getRoot().resolve(STARTUP_SCRIPT_NAME).toFile();
        if (script.exists()) {
            HttpUtil.sendError(exchange, 409, "start.sh already exists.");
            return;
        }
        fileManager.write(STARTUP_SCRIPT_NAME, DEFAULT_STARTUP_SCRIPT);
        script.setExecutable(true, false);

        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("command", DEFAULT_STARTUP_SCRIPT);
        HttpUtil.sendJson(exchange, 200, gson.toJson(o));
    }

    private void handleServerStorage(HttpExchange exchange, SessionManager.Session session) throws IOException {
        long now = System.currentTimeMillis();
        String json = cachedStorageJson;
        if (json == null || (now - cachedStorageAt) >= STORAGE_CACHE_MS) {
            json = buildStorageJson();
            cachedStorageJson = json;
            cachedStorageAt = now;
        }
        HttpUtil.sendJson(exchange, 200, json);
    }

    private String buildStorageJson() {
        File root = fileManager.getRoot().toFile();

        JsonObject o = new JsonObject();
        o.addProperty("diskTotalBytes", systemStats.diskTotalBytes());
        o.addProperty("diskUsedBytes", systemStats.diskUsedBytes());
        o.addProperty("diskFreeBytes", systemStats.diskUsableBytes());
        o.addProperty("diskUsagePercent", systemStats.diskUsagePercent());

        SystemStats.StorageScan scan = systemStats.scanServerDirectory(root, 5);
        o.addProperty("serverDirSizeBytes", scan.totalSizeBytes);

        com.google.gson.JsonArray folders = new com.google.gson.JsonArray();
        for (SystemStats.FolderEntry entry : scan.topLevel) {
            JsonObject f = new JsonObject();
            f.addProperty("name", entry.name);
            f.addProperty("sizeBytes", entry.sizeBytes);
            f.addProperty("directory", entry.directory);
            f.addProperty("percent", scan.totalSizeBytes > 0 ? (entry.sizeBytes / (double) scan.totalSizeBytes) * 100.0 : 0.0);
            folders.add(f);
        }
        o.add("folders", folders);

        com.google.gson.JsonArray largest = new com.google.gson.JsonArray();
        for (SystemStats.FileEntry entry : scan.largestFiles) {
            JsonObject f = new JsonObject();
            f.addProperty("path", entry.path);
            f.addProperty("sizeBytes", entry.sizeBytes);
            largest.add(f);
        }
        o.add("largestFiles", largest);

        com.google.gson.JsonArray worlds = new com.google.gson.JsonArray();
        for (org.bukkit.World world : plugin.getServer().getWorlds()) {
            JsonObject w = new JsonObject();
            w.addProperty("name", world.getName());
            w.addProperty("sizeBytes", systemStats.dirSizeBytes(world.getWorldFolder()));
            worlds.add(w);
        }
        o.add("worlds", worlds);

        return gson.toJson(o);
    }

    private String resolveMinecraftVersion() {
        try {
            return plugin.getServer().getMinecraftVersion();
        } catch (NoSuchMethodError | Exception ignored) {
            String bukkitVersion = plugin.getServer().getBukkitVersion();
            int dash = bukkitVersion.indexOf('-');
            return dash > 0 ? bukkitVersion.substring(0, dash) : bukkitVersion;
        }
    }

    private String resolvePublicIp() {
        long now = System.currentTimeMillis();
        if (cachedPublicIp != null && (now - cachedPublicIpAt) < PUBLIC_IP_CACHE_MS) {
            return cachedPublicIp;
        }
        String ip = fetchPublicIpFrom("https://api.ipify.org");
        if (ip == null) ip = fetchPublicIpFrom("https://ifconfig.me/ip");
        if (ip == null) ip = "Unavailable (no outbound network access)";
        cachedPublicIp = ip;
        cachedPublicIpAt = now;
        return ip;
    }

    private String fetchPublicIpFrom(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            conn.setRequestMethod("GET");
            try (InputStream in = conn.getInputStream()) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                if (body.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
                    return body;
                }
                return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void handleStatic(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        String resourcePath = "web" + path;

        if (path.startsWith("/api/")) {
            HttpUtil.sendError(exchange, 404, "Unknown endpoint.");
            return;
        }

        CachedAsset asset = loadCachedAsset(resourcePath);
        if (asset == null) {
            sendNotFoundPage(exchange);
            return;
        }
        sendCachedAsset(exchange, asset);
    }

    private void sendNotFoundPage(HttpExchange exchange) throws IOException {
        CachedAsset asset = loadCachedAsset("web/404.html");
        if (asset == null) {
            HttpUtil.sendError(exchange, 404, "Not found.");
            return;
        }

        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        HttpUtil.sendBytes(exchange, 404, asset.contentType(), asset.data());
    }

    private void handleEditorPage(HttpExchange exchange) throws IOException {
        CachedAsset asset = loadCachedAsset("web/editor.html");
        if (asset == null) {
            sendNotFoundPage(exchange);
            return;
        }
        sendCachedAsset(exchange, asset);
    }

    private CachedAsset loadCachedAsset(String resourcePath) throws IOException {
        CachedAsset cached = staticAssetCache.get(resourcePath);
        if (cached != null) return cached;

        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            if (is == null) return null;
            byte[] data = HttpUtil.readAll(is);
            CachedAsset asset = new CachedAsset(data, guessContentType(resourcePath), '"' + sha1Hex(data) + '"');
            staticAssetCache.put(resourcePath, asset);
            return asset;
        }
    }

    private void sendCachedAsset(HttpExchange exchange, CachedAsset asset) throws IOException {
        exchange.getResponseHeaders().set("ETag", asset.etag());
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");

        String ifNoneMatch = exchange.getRequestHeaders().getFirst("If-None-Match");
        if (asset.etag().equals(ifNoneMatch)) {
            exchange.sendResponseHeaders(304, -1);
            exchange.close();
            return;
        }
        HttpUtil.sendBytes(exchange, 200, asset.contentType(), asset.data());
    }

    private static String sha1Hex(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(java.util.Arrays.hashCode(data));
        }
    }

    private String guessContentType(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }
}