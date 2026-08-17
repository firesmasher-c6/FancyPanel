package dev.codestuff.fancypanel.util;

import dev.codestuff.fancypanel.FancyPanel;
import dev.codestuff.fancypanel.auth.Permission;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

public class ActivityLog {

    private static final Type LIST_TYPE = new TypeToken<List<Entry>>() {}.getType();
    private static final int MAX_ENTRIES = 500;

    public static class Entry {
        public String username;
        public String permission;
        public String action;
        public String detail;
        public long timestamp;

        Entry() {
        }

        Entry(String username, Permission permission, String action, String detail) {
            this.username = username;
            this.permission = permission.name();
            this.action = action;
            this.detail = detail;
            this.timestamp = System.currentTimeMillis();
        }
    }

    private final FancyPanel plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final ReentrantLock lock = new ReentrantLock();

    public ActivityLog(FancyPanel plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fancypanel-activity.json");
    }

    public void load() {
        lock.lock();
        try {
            entries.clear();
            if (!file.exists()) return;
            String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            List<Entry> list = gson.fromJson(json, LIST_TYPE);
            if (list != null) {
                for (Entry e : list) entries.addLast(e);
            }
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to read fancypanel-activity.json: " + e.getMessage());
        } finally {
            lock.unlock();
        }
    }

    private void save() {
        try {
            Files.writeString(file.toPath(), gson.toJson(new ArrayList<>(entries), LIST_TYPE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to write fancypanel-activity.json: " + e.getMessage());
        }
    }

    public void log(String username, Permission permission, String action) {
        log(username, permission, action, null);
    }

    public void log(String username, Permission permission, String action, String detail) {
        lock.lock();
        try {
            entries.addFirst(new Entry(username, permission, action, detail));
            while (entries.size() > MAX_ENTRIES) entries.removeLast();
            save();
        } finally {
            lock.unlock();
        }
    }

    /** Newest-first snapshot. */
    public List<Entry> recent() {
        lock.lock();
        try {
            return new ArrayList<>(entries);
        } finally {
            lock.unlock();
        }
    }
}
