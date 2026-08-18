package dev.codestuff.fancypanel.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public class FileManagerService {

    private static final long MAX_READ_SIZE = 5L * 1024 * 1024;

    private final Path root;

    public FileManagerService(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path resolve(String relativePath) throws SecurityException {
        if (relativePath == null || relativePath.isBlank()) relativePath = ".";
        Path resolved = root.resolve(relativePath).normalize();
        if (!resolved.startsWith(root)) {
            throw new SecurityException("Path escapes the server root: " + relativePath);
        }
        return resolved;
    }

    public Path getRoot() {
        return root;
    }

    public static class Entry {
        public String name;
        public String path;
        public boolean directory;
        public long size;
        public long modified;
    }

    public List<Entry> list(String relativePath) throws IOException {
        Path dir = resolve(relativePath);
        if (!Files.isDirectory(dir)) throw new IOException("Not a directory: " + relativePath);
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                Entry e = new Entry();
                e.name = p.getFileName().toString();
                e.path = root.relativize(p).toString().replace('\\', '/');
                e.directory = Files.isDirectory(p);
                try {
                    e.size = e.directory ? 0 : Files.size(p);
                    e.modified = Files.getLastModifiedTime(p).toMillis();
                } catch (IOException ignored) {
                }
                entries.add(e);
            }
        }
        entries.sort(Comparator.comparing((Entry e) -> !e.directory).thenComparing(e -> e.name.toLowerCase()));
        return entries;
    }

    public String readText(String relativePath) throws IOException {
        Path file = resolve(relativePath);
        if (Files.size(file) > MAX_READ_SIZE) {
            throw new IOException("File is too large to open in the editor (limit 5 MiB).");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public byte[] readBytes(String relativePath) throws IOException {
        return Files.readAllBytes(resolve(relativePath));
    }

    public void write(String relativePath, String content) throws IOException {
        Path file = resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    public void writeBytes(String relativePath, byte[] content) throws IOException {
        Path file = resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    public void mkdir(String relativePath) throws IOException {
        Files.createDirectories(resolve(relativePath));
    }

    public String rename(String relativePath, String newName) throws IOException {
        if (newName == null || newName.isBlank()) {
            throw new IOException("New name can't be blank.");
        }
        String safeName = Path.of(newName.trim()).getFileName().toString();
        if (!safeName.equals(newName.trim())) {
            throw new IOException("New name can't contain path separators.");
        }
        Path source = resolve(relativePath);
        if (source.equals(root)) throw new IOException("Refusing to rename the server root.");
        if (!Files.exists(source)) throw new IOException("Not found: " + relativePath);
        Path destination = source.resolveSibling(safeName);
        if (!destination.normalize().startsWith(root)) {
            throw new SecurityException("Path escapes the server root: " + newName);
        }
        if (Files.exists(destination) && !destination.equals(source)) {
            throw new IOException("\"" + safeName + "\" already exists here.");
        }
        Files.move(source, destination);
        return root.relativize(destination).toString().replace('\\', '/');
    }

    public void delete(String relativePath) throws IOException {
        Path target = resolve(relativePath);
        if (target.equals(root)) throw new IOException("Refusing to delete the server root.");
        if (Files.isDirectory(target)) {
            try (Stream<Path> walk = Files.walk(target)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.delete(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        } else {
            Files.deleteIfExists(target);
        }
    }

    private static final long MAX_URL_DOWNLOAD_SIZE = 50L * 1024 * 1024; // 50 MB

    public void downloadFromUrl(String urlStr, String targetDirRelative, String filename) throws IOException {
        if (filename == null || filename.isBlank()) throw new IOException("Filename can't be blank.");
        String safeName = Path.of(filename.trim()).getFileName().toString();
        if (!safeName.equals(filename.trim())) throw new IOException("Filename can't contain path separators.");

        java.net.URI uri;
        try {
            uri = new java.net.URI(urlStr);
        } catch (java.net.URISyntaxException e) {
            throw new IOException("Not a valid URL.");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IOException("Only http:// and https:// URLs are supported.");
        }

        Path targetDir = resolve(targetDirRelative);
        Files.createDirectories(targetDir);
        Path destination = targetDir.resolve(safeName).normalize();
        if (!destination.startsWith(root)) {
            throw new SecurityException("Path escapes the server root: " + targetDirRelative);
        }

        Path temp = Files.createTempFile("fancypanel-url-", ".part");
        try {
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) uri.toURL().openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "CodeStuff/FancyPanel (https://codestuff.pages.dev)");
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("The URL returned HTTP " + status + ".");

            long contentLength = conn.getContentLengthLong();
            if (contentLength > MAX_URL_DOWNLOAD_SIZE) {
                throw new IOException("That file is " + humanSize(contentLength) + ", which is over the 50 MB download limit.");
            }

            long total = 0;
            byte[] buffer = new byte[8192];
            try (java.io.InputStream in = conn.getInputStream();
                 java.io.OutputStream out = Files.newOutputStream(temp)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_URL_DOWNLOAD_SIZE) {
                        throw new IOException("That file is over the 50 MB download limit - stopped partway through.");
                    }
                    out.write(buffer, 0, read);
                }
            }

            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format("%.1f KB", kb);
        return String.format("%.1f MB", kb / 1024.0);
    }
}
