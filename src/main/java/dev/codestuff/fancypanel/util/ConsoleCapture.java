package dev.codestuff.fancypanel.util;

import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.layout.PatternLayout;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public class ConsoleCapture extends AbstractAppender {

    private static final int BUFFER_SIZE = 500;
    private static final java.util.regex.Pattern IP_PATTERN =
            java.util.regex.Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    private final Deque<String> buffer = new ArrayDeque<>();
    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    protected ConsoleCapture(String name, Layout<?> layout) {
        super(name, null, layout, true, null);
    }

    public static ConsoleCapture createAppender() {
        Layout<?> layout = PatternLayout.newBuilder()
                .withPattern("[%d{HH:mm:ss} %level] %msg%n")
                .build();
        ConsoleCapture appender = new ConsoleCapture("FancyPanelAppender", layout);
        appender.start();
        return appender;
    }

    @Override
    public void append(LogEvent event) {
        String line = new String(getLayout().toByteArray(event), java.nio.charset.StandardCharsets.UTF_8);
        synchronized (lock) {
            buffer.addLast(line);
            while (buffer.size() > BUFFER_SIZE) buffer.removeFirst();
        }
        for (Consumer<String> listener : listeners) {
            try {
                listener.accept(line);
            } catch (Exception ignored) {
            }
        }
    }

    public void addListener(Consumer<String> listener) {
        listeners.add(listener);
    }

    public void removeListener(Consumer<String> listener) {
        listeners.remove(listener);
    }

    public List<String> snapshot() {
        synchronized (lock) {
            return new java.util.ArrayList<>(buffer);
        }
    }

    public static String redactIps(String line) {
        return IP_PATTERN.matcher(line).replaceAll("[redacted]");
    }

    public void install() {
        org.apache.logging.log4j.core.Logger rootLogger =
                (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger();
        rootLogger.addAppender(this);
    }

    public void uninstall() {
        org.apache.logging.log4j.core.Logger rootLogger =
                (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger();
        rootLogger.removeAppender(this);
        stop();
    }
}
