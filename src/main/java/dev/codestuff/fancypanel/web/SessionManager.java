package dev.codestuff.fancypanel.web;

import dev.codestuff.fancypanel.auth.Permission;
import dev.codestuff.fancypanel.util.PasswordUtil;

import java.util.concurrent.ConcurrentHashMap;

public class SessionManager {

    public static final String COOKIE_NAME = "fnp_session";
    public static final long SESSION_TTL_MS = 7L * 24 * 60 * 60 * 1000;

    public static class Session {
        public final String token;
        public final String username;
        public final Permission permission;
        public volatile long expiresAt;

        Session(String token, String username, Permission permission) {
            this.token = token;
            this.username = username;
            this.permission = permission;
            this.expiresAt = System.currentTimeMillis() + SESSION_TTL_MS;
        }

        Session(String token, String username, Permission permission, long expiresAt) {
            this.token = token;
            this.username = username;
            this.permission = permission;
            this.expiresAt = expiresAt;
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAt;
        }
    }

    private final dev.codestuff.fancypanel.FancyPanel plugin;
    private final java.io.File file;
    private final com.google.gson.Gson gson = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    public SessionManager(dev.codestuff.fancypanel.FancyPanel plugin) {
        this.plugin = plugin;
        this.file = new java.io.File(plugin.getDataFolder(), "fancypanel-sessions.json");
    }

    private static class StoredSession {
        String token;
        String username;
        String permission;
        long expiresAt;
    }

    public void load() {
        if (!file.exists()) return;
        try {
            String json = java.nio.file.Files.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
            if (json.isBlank()) return;
            java.lang.reflect.Type type = new com.google.gson.reflect.TypeToken<java.util.List<StoredSession>>() {}.getType();
            java.util.List<StoredSession> stored = gson.fromJson(json, type);
            if (stored == null) return;
            long now = System.currentTimeMillis();
            for (StoredSession s : stored) {
                if (s.token == null || s.expiresAt <= now) continue;
                Permission permission = Permission.fromString(s.permission);
                sessions.put(s.token, new Session(s.token, s.username, permission, s.expiresAt));
            }
        } catch (java.io.IOException | RuntimeException e) {
            plugin.getLogger().warning("Could not read fancypanel-sessions.json: " + e.getMessage());
        }
    }

    private void save() {
        try {
            if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
            java.util.List<StoredSession> stored = new java.util.ArrayList<>();
            for (Session s : sessions.values()) {
                if (s.isExpired()) continue;
                StoredSession ss = new StoredSession();
                ss.token = s.token;
                ss.username = s.username;
                ss.permission = s.permission.name();
                ss.expiresAt = s.expiresAt;
                stored.add(ss);
            }
            java.nio.file.Files.writeString(file.toPath(), gson.toJson(stored), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            plugin.getLogger().warning("Could not write fancypanel-sessions.json: " + e.getMessage());
        }
    }

    public Session create(String username, Permission permission) {
        String token = PasswordUtil.generateSessionToken();
        Session session = new Session(token, username, permission);
        sessions.put(token, session);
        save();
        return session;
    }

    public Session get(String token) {
        if (token == null) return null;
        Session session = sessions.get(token);
        if (session == null) return null;
        if (session.isExpired()) {
            sessions.remove(token);
            save();
            return null;
        }
        session.expiresAt = System.currentTimeMillis() + SESSION_TTL_MS;
        return session;
    }

    public void invalidate(String token) {
        if (token != null && sessions.remove(token) != null) save();
    }

    public void flush() {
        save();
    }
}
