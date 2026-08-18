package dev.codestuff.fancypanel.auth;

import dev.codestuff.fancypanel.FancyPanel;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

public class SubUserManager {

    private static final Type LIST_TYPE = new TypeToken<List<SubUser>>() {}.getType();

    private final FancyPanel plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final ConcurrentHashMap<String, SubUser> users = new ConcurrentHashMap<>();
    private final ReentrantLock ioLock = new ReentrantLock();

    public SubUserManager(FancyPanel plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fancypanel-users.json");
    }

    public void load() {
        users.clear();
        if (!file.exists()) {
            return;
        }
        try {
            String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            List<SubUser> list = gson.fromJson(json, LIST_TYPE);
            if (list != null) {
                for (SubUser u : list) {
                    users.put(u.getUsername().toLowerCase(), u);
                }
            }
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to read fancypanel-users.json: " + e.getMessage());
        }
    }

    public void save() {
        ioLock.lock();
        try {
            String json = gson.toJson(new ArrayList<>(users.values()), LIST_TYPE);
            Files.writeString(file.toPath(), json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to write fancypanel-users.json: " + e.getMessage());
        } finally {
            ioLock.unlock();
        }
    }

    public Optional<SubUser> get(String username) {
        if (username == null) return Optional.empty();
        return Optional.ofNullable(users.get(username.toLowerCase()));
    }

    public boolean exists(String username) {
        return users.containsKey(username.toLowerCase());
    }

    public void addUser(String username, Permission permission) {
        users.put(username.toLowerCase(), new SubUser(username, permission));
        save();
    }

    public boolean removeUser(String username) {
        boolean removed = users.remove(username.toLowerCase()) != null;
        if (removed) save();
        return removed;
    }

    public boolean setPermission(String username, Permission permission) {
        SubUser user = users.get(username.toLowerCase());
        if (user == null) return false;
        user.setPermission(permission);
        save();
        return true;
    }

    public List<SubUser> all() {
        return new ArrayList<>(users.values());
    }

    public boolean hasOwner() {
        return users.values().stream().anyMatch(u -> u.getPermission() == Permission.OWNER);
    }

    public long countOwners() {
        return users.values().stream().filter(u -> u.getPermission() == Permission.OWNER).count();
    }

    public SubUser ensureOwnerExists() {
        if (hasOwner()) return null;
        String name = "owner";
        int suffix = 1;
        while (users.containsKey(name.toLowerCase())) {
            suffix++;
            name = "owner" + suffix;
        }
        SubUser owner = new SubUser(name, Permission.OWNER);
        users.put(name.toLowerCase(), owner);
        save();
        return owner;
    }
}
