package dev.codestuff.fancypanel.util;

import dev.codestuff.fancypanel.FancyPanel;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ConsoleHistoryService {

    private static final int MAX_HISTORY = 500;

    private final FancyPanel plugin;
    private final File historyFile;
    private final List<String> history = Collections.synchronizedList(new ArrayList<>());

    public ConsoleHistoryService(FancyPanel plugin) {
        this.plugin = plugin;
        this.historyFile = new File(plugin.getDataFolder(), "fancypanel.console_history");
    }

    public void load() {
        if (!historyFile.exists()) return;
        try {
            List<String> lines = Files.readAllLines(historyFile.toPath(), StandardCharsets.UTF_8);
            synchronized (history) {
                history.clear();
                for (String line : lines) {
                    if (!line.isBlank()) history.add(line);
                }
                trimToMax();
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read fancypanel.console_history: " + e.getMessage());
        }
    }

    public void record(String command) {
        if (command == null || command.isBlank()) return;
        String trimmed = command.strip();
        synchronized (history) {
            if (!history.isEmpty() && history.get(history.size() - 1).equals(trimmed)) return;
            history.add(trimmed);
            trimToMax();
            persist();
        }
    }

    public List<String> getHistory() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }

    private void trimToMax() {
        while (history.size() > MAX_HISTORY) history.remove(0);
    }

    private void persist() {
        try {
            if (!historyFile.getParentFile().exists()) historyFile.getParentFile().mkdirs();
            Files.write(historyFile.toPath(), history, StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write fancypanel.console_history: " + e.getMessage());
        }
    }
}
