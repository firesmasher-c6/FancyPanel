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

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAt;
        }
    }

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    public Session create(String username, Permission permission) {
        String token = PasswordUtil.generateSessionToken();
        Session session = new Session(token, username, permission);
        sessions.put(token, session);
        return session;
    }

    public Session get(String token) {
        if (token == null) return null;
        Session session = sessions.get(token);
        if (session == null) return null;
        if (session.isExpired()) {
            sessions.remove(token);
            return null;
        }
        session.expiresAt = System.currentTimeMillis() + SESSION_TTL_MS;
        return session;
    }

    public void invalidate(String token) {
        if (token != null) sessions.remove(token);
    }
}
