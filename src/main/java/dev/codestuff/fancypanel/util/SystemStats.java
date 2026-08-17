package dev.codestuff.fancypanel.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class SystemStats {

    private final File diskRoot;

    private volatile String cpuModelCache;
    private volatile int cpuCoreCountCache = -1;
    private volatile int cpuThreadCountCache = -1;

    public SystemStats(File diskRoot) {
        this.diskRoot = diskRoot;
    }

    // ------------------------------------------------------------------
    // CPU
    // ------------------------------------------------------------------

    public double cpuProcessLoad() {
        Object bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            double load = sunBean.getProcessCpuLoad();
            return load < 0 ? -1 : load * 100.0;
        }
        return -1;
    }

    public double cpuSystemLoad() {
        Object bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            double load = sunBean.getCpuLoad();
            return load < 0 ? -1 : load * 100.0;
        }
        return -1;
    }

    public String cpuModel() {
        if (cpuModelCache == null) {
            cpuModelCache = detectCpuModel();
        }
        return cpuModelCache;
    }

    public int cpuThreadCount() {
        if (cpuThreadCountCache < 0) {
            cpuThreadCountCache = Runtime.getRuntime().availableProcessors();
        }
        return cpuThreadCountCache;
    }

    public int cpuCoreCount() {
        if (cpuCoreCountCache < 0) {
            cpuCoreCountCache = detectCpuCoreCount();
        }
        return cpuCoreCountCache;
    }

    private String detectCpuModel() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String out = runCommand(3, "wmic", "cpu", "get", "Name");
                for (String line : out.split("\\R")) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.equalsIgnoreCase("Name")) {
                        return trimmed;
                    }
                }
            } else if (os.contains("mac")) {
                String out = runCommand(3, "sysctl", "-n", "machdep.cpu.brand_string");
                if (!out.isBlank()) return out.trim();
            } else {
                File cpuinfo = new File("/proc/cpuinfo");
                if (cpuinfo.exists()) {
                    try (BufferedReader r = new BufferedReader(new FileReader(cpuinfo))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            if (line.toLowerCase(Locale.ROOT).startsWith("model name")) {
                                int idx = line.indexOf(':');
                                if (idx >= 0) return line.substring(idx + 1).trim();
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {

        }
        return "Unknown";
    }

    private int detectCpuCoreCount() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String out = runCommand(3, "wmic", "cpu", "get", "NumberOfCores");
                int total = 0;
                boolean found = false;
                for (String line : out.split("\\R")) {
                    String trimmed = line.trim();
                    if (trimmed.matches("\\d+")) {
                        total += Integer.parseInt(trimmed);
                        found = true;
                    }
                }
                if (found && total > 0) return total;
            } else if (os.contains("mac")) {
                String out = runCommand(3, "sysctl", "-n", "hw.physicalcpu").trim();
                if (out.matches("\\d+")) return Integer.parseInt(out);
            } else {
                File cpuinfo = new File("/proc/cpuinfo");
                if (cpuinfo.exists()) {
                    Set<String> cores = new HashSet<>();
                    String physicalId = "0";
                    try (BufferedReader r = new BufferedReader(new FileReader(cpuinfo))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            String lower = line.toLowerCase(Locale.ROOT);
                            if (lower.startsWith("physical id")) {
                                int idx = line.indexOf(':');
                                if (idx >= 0) physicalId = line.substring(idx + 1).trim();
                            } else if (lower.startsWith("core id")) {
                                int idx = line.indexOf(':');
                                if (idx >= 0) cores.add(physicalId + ":" + line.substring(idx + 1).trim());
                            }
                        }
                    }
                    if (!cores.isEmpty()) return cores.size();
                }
            }
        } catch (Exception ignored) {

        }
        return cpuThreadCount();
    }

    private String runCommand(int timeoutSeconds, String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (InputStream in = process.getInputStream();
             BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        process.destroyForcibly();
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // System RAM (physical memory of the host machine)
    // ------------------------------------------------------------------

    public long systemRamTotalBytes() {
        Object bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            return sunBean.getTotalMemorySize();
        }
        return -1;
    }

    public long systemRamAvailableBytes() {
        Object bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            return sunBean.getFreeMemorySize();
        }
        return -1;
    }

    public long systemRamUsedBytes() {
        long total = systemRamTotalBytes();
        long available = systemRamAvailableBytes();
        if (total < 0 || available < 0) return -1;
        return total - available;
    }

    // ------------------------------------------------------------------
    // JVM heap (Minecraft server process memory)
    // ------------------------------------------------------------------

    public long heapUsedBytes() {
        return heapUsage().getUsed();
    }

    public long heapAllocatedBytes() {
        return heapUsage().getCommitted();
    }

    public long heapMaxBytes() {
        return heapUsage().getMax();
    }

    private MemoryUsage heapUsage() {
        MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();
        return memBean.getHeapMemoryUsage();
    }

    public long ramUsedBytes() {
        return heapUsedBytes();
    }

    public long ramMaxBytes() {
        return heapMaxBytes();
    }

    // ------------------------------------------------------------------
    // Disk
    // ------------------------------------------------------------------

    public long diskUsableBytes() {
        return diskRoot.getUsableSpace();
    }

    public long diskTotalBytes() {
        return diskRoot.getTotalSpace();
    }

    public long diskUsedBytes() {
        return diskTotalBytes() - diskUsableBytes();
    }

    public double diskUsagePercent() {
        long total = diskTotalBytes();
        if (total <= 0) return -1;
        return (diskUsedBytes() / (double) total) * 100.0;
    }

    // ------------------------------------------------------------------
    // Directory-size scanning (server directory storage overview)
    // ------------------------------------------------------------------

    public long dirSizeBytes(File dir) {
        return scanDir(dir, null, null);
    }

    public static final class FolderEntry {
        public final String name;
        public final long sizeBytes;
        public final boolean directory;

        public FolderEntry(String name, long sizeBytes, boolean directory) {
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.directory = directory;
        }
    }

    public static final class FileEntry {
        public final String path;
        public final long sizeBytes;

        public FileEntry(String path, long sizeBytes) {
            this.path = path;
            this.sizeBytes = sizeBytes;
        }
    }

    public static final class StorageScan {
        public final long totalSizeBytes;
        public final List<FolderEntry> topLevel;
        public final List<FileEntry> largestFiles;

        public StorageScan(long totalSizeBytes, List<FolderEntry> topLevel, List<FileEntry> largestFiles) {
            this.totalSizeBytes = totalSizeBytes;
            this.topLevel = topLevel;
            this.largestFiles = largestFiles;
        }
    }

    public StorageScan scanServerDirectory(File root, int largestFilesLimit) {
        List<FolderEntry> entries = new ArrayList<>();
        List<FileEntry> largest = new ArrayList<>();
        long total = 0;

        File[] children = root.listFiles();
        if (children == null) {
            return new StorageScan(0, entries, largest);
        }

        long looseFilesTotal = 0;
        for (File child : children) {
            if (child.isDirectory()) {
                long size = scanDir(child, root.toPath(), largest);
                entries.add(new FolderEntry(child.getName(), size, true));
                total += size;
            } else {
                long size = safeLength(child);
                looseFilesTotal += size;
                total += size;
                trackLargestFile(largest, root.toPath().relativize(child.toPath()).toString(), size, largestFilesLimit);
            }
        }
        if (looseFilesTotal > 0) {
            entries.add(new FolderEntry("other", looseFilesTotal, false));
        }

        entries.sort(Comparator.comparingLong((FolderEntry e) -> e.sizeBytes).reversed());
        largest.sort(Comparator.comparingLong((FileEntry e) -> e.sizeBytes).reversed());
        if (largest.size() > largestFilesLimit) {
            largest = new ArrayList<>(largest.subList(0, largestFilesLimit));
        }

        return new StorageScan(total, entries, largest);
    }

    private long scanDir(File dir, Path relativizeAgainst, List<FileEntry> largestFilesSink) {
        Path start = dir.toPath();
        long[] size = {0};
        try {
            Files.walkFileTree(start, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class), Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    long len = attrs.isRegularFile() ? attrs.size() : 0L;
                    size[0] += len;
                    if (largestFilesSink != null && relativizeAgainst != null) {
                        trackLargestFile(largestFilesSink, relativizeAgainst.relativize(file).toString(), len, 25);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, java.io.IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (java.io.IOException ignored) {

        }
        return size[0];
    }

    private static void trackLargestFile(List<FileEntry> sink, String path, long size, int limit) {
        if (size <= 0) return;
        sink.add(new FileEntry(path, size));
        if (sink.size() > limit * 4) {
            sink.sort(Comparator.comparingLong((FileEntry e) -> e.sizeBytes).reversed());
            while (sink.size() > limit) {
                sink.remove(sink.size() - 1);
            }
        }
    }

    private static long safeLength(File f) {
        try {
            return f.length();
        } catch (Exception e) {
            return 0;
        }
    }
}
