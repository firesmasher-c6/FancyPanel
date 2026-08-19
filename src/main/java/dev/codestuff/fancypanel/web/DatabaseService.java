package dev.codestuff.fancypanel.web;

import dev.codestuff.fancypanel.util.PasswordUtil;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.bukkit.configuration.file.YamlConfiguration;

public class DatabaseService {

    public static final int MAX_DATABASES = 10;
    public static final long MAX_DATABASE_SIZE_BYTES = 300L * 1024 * 1024;

    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,48}$");
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$");

    private final Path databasesDir;
    private final Path confDir;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    static {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("sqlite-jdbc driver not found on classpath", e);
        }
    }

    public DatabaseService(Path pluginDataFolder) {
        this.databasesDir = pluginDataFolder.resolve("databases");
        this.confDir = databasesDir.resolve("conf");
    }

    public static class DatabaseConfig {
        public String description = "";
        public String password = "";
        public long size = 0;
        public boolean importedDB = false;
        public String hash = "";
    }

    public static void validateName(String name) throws IOException {
        if (name == null || !NAME_PATTERN.matcher(name).matches()) {
            throw new IOException("Database names must be 1-48 characters: letters, numbers, underscore, or hyphen.");
        }
    }

    private static void validateIdentifier(String identifier, String kind) throws IOException {
        if (identifier == null || !IDENTIFIER_PATTERN.matcher(identifier).matches()) {
            throw new IOException("Invalid " + kind + " name: \"" + identifier + "\".");
        }
    }

    public Path dbFile(String name) {
        return databasesDir.resolve(name + ".db");
    }

    private Path confFile(String name) {
        return confDir.resolve(name + ".json");
    }

    public synchronized List<String> listNames() throws IOException {
        if (!Files.isDirectory(databasesDir)) return new ArrayList<>();
        List<String> names = new ArrayList<>();
        try (var stream = Files.list(databasesDir)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".db"))
                    .forEach(p -> {
                        String fn = p.getFileName().toString();
                        names.add(fn.substring(0, fn.length() - 3));
                    });
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    public JsonObject summarize(String name) throws IOException {
        DatabaseConfig cfg = readConfig(name);
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("description", cfg.description == null ? "" : cfg.description);
        o.addProperty("size", currentSizeBytes(name));
        o.addProperty("sizeLimit", MAX_DATABASE_SIZE_BYTES);
        o.addProperty("hasPassword", cfg.password != null && !cfg.password.isBlank());
        o.addProperty("importedDB", cfg.importedDB);
        o.addProperty("hash", cfg.hash == null ? "" : cfg.hash);
        return o;
    }

    public synchronized void create(String name, String password, String description) throws IOException {
        validateName(name);
        Files.createDirectories(confDir);
        if (listNames().size() >= MAX_DATABASES) {
            throw new IOException("You've reached the maximum of " + MAX_DATABASES + " databases.");
        }
        if (Files.exists(dbFile(name)) || Files.exists(confFile(name))) {
            throw new IOException("A database named \"" + name + "\" already exists.");
        }

        try (Connection conn = connect(name)) {

        } catch (SQLException e) {
            throw new IOException("Could not create database: " + e.getMessage());
        }

        DatabaseConfig cfg = new DatabaseConfig();
        cfg.description = description == null ? "" : description;
        cfg.password = (password == null || password.isBlank()) ? "" : PasswordUtil.sha256(password);
        cfg.size = 0;
        writeConfig(name, cfg);
    }

    public synchronized void delete(String name) throws IOException {
        validateName(name);
        Files.deleteIfExists(dbFile(name));
        Files.deleteIfExists(Path.of(dbFile(name) + "-wal"));
        Files.deleteIfExists(Path.of(dbFile(name) + "-shm"));
        Files.deleteIfExists(confFile(name));
    }

    public boolean exists(String name) {
        try {
            validateName(name);
        } catch (IOException e) {
            return false;
        }
        return Files.exists(dbFile(name));
    }

    private void requireExists(String name) throws IOException {
        if (!exists(name)) throw new IOException("No database named \"" + name + "\".");
    }

    public long currentSizeBytes(String name) {
        try {
            return Files.exists(dbFile(name)) ? Files.size(dbFile(name)) : 0L;
        } catch (IOException e) {
            return 0L;
        }
    }

    public synchronized DatabaseConfig readConfig(String name) throws IOException {
        validateName(name);
        Path file = confFile(name);
        if (!Files.exists(file)) {
            DatabaseConfig cfg = new DatabaseConfig();
            return cfg;
        }
        String json = Files.readString(file, StandardCharsets.UTF_8);
        if (json.isBlank()) return new DatabaseConfig();
        DatabaseConfig cfg = gson.fromJson(json, DatabaseConfig.class);
        return cfg != null ? cfg : new DatabaseConfig();
    }

    public synchronized void writeConfig(String name, DatabaseConfig cfg) throws IOException {
        Files.createDirectories(confDir);
        cfg.size = currentSizeBytes(name);
        Files.writeString(confFile(name), gson.toJson(cfg), StandardCharsets.UTF_8);
    }

    public void setPassword(String name, String currentPassword, String rawPasswordOrBlank) throws IOException {
        requireExists(name);
        DatabaseConfig cfg = readConfig(name);
        if (cfg.password != null && !cfg.password.isBlank()) {
            if (!PasswordUtil.matches(currentPassword, cfg.password)) {
                throw new PasswordMismatchException("Current password is incorrect.");
            }
        }
        cfg.password = (rawPasswordOrBlank == null || rawPasswordOrBlank.isBlank()) ? "" : PasswordUtil.sha256(rawPasswordOrBlank);
        writeConfig(name, cfg);
    }

    public void setDescription(String name, String description) throws IOException {
        requireExists(name);
        DatabaseConfig cfg = readConfig(name);
        cfg.description = description == null ? "" : description;
        writeConfig(name, cfg);
    }

    public synchronized void rename(String name, String newName) throws IOException {
        requireExists(name);
        validateName(newName);
        if (newName.equals(name)) return;
        if (Files.exists(dbFile(newName)) || Files.exists(confFile(newName))) {
            throw new IOException("A database named \"" + newName + "\" already exists.");
        }
        Files.move(dbFile(name), dbFile(newName));
        Path walOld = Path.of(dbFile(name) + "-wal");
        Path shmOld = Path.of(dbFile(name) + "-shm");
        if (Files.exists(walOld)) Files.move(walOld, Path.of(dbFile(newName) + "-wal"));
        if (Files.exists(shmOld)) Files.move(shmOld, Path.of(dbFile(newName) + "-shm"));
        if (Files.exists(confFile(name))) {
            Files.move(confFile(name), confFile(newName));
        }
    }

    public void checkAccess(String name, String method, String providedPassword) throws IOException {
        requireExists(name);
        DatabaseConfig cfg = readConfig(name);
        if (cfg.password == null || cfg.password.isBlank()) {
            return;
        }
        if ("GET".equalsIgnoreCase(method) && (providedPassword == null)) {
            throw new PasswordRequiredException("This database is password protected. Send a POST request with {\"password\": \"...\"} instead.");
        }
        if (!PasswordUtil.matches(providedPassword, cfg.password)) {
            throw new PasswordMismatchException("Incorrect database password.");
        }
    }

    public static class PasswordRequiredException extends IOException {
        public PasswordRequiredException(String message) { super(message); }
    }

    public static class PasswordMismatchException extends IOException {
        public PasswordMismatchException(String message) { super(message); }
    }

    private Connection connect(String name) throws SQLException, IOException {
        try {
            Files.createDirectories(databasesDir);
        } catch (IOException e) {
            throw new IOException("Could not prepare databases directory: " + e.getMessage());
        }
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile(name).toAbsolutePath());
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode=DELETE");
            st.execute("PRAGMA busy_timeout=5000");
        }
        return conn;
    }

    private void enforceWritable(String name) throws IOException {
        if (currentSizeBytes(name) >= MAX_DATABASE_SIZE_BYTES) {
            throw new IOException("This database is at its 300 MB limit. Delete some data before writing more.");
        }
    }

    public JsonObject listTables(String name) throws IOException {
        requireExists(name);
        JsonArray tables = new JsonArray();
        try (Connection conn = connect(name)) {
            List<String> tableNames = new ArrayList<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name")) {
                while (rs.next()) tableNames.add(rs.getString(1));
            }
            for (String table : tableNames) {
                JsonObject t = new JsonObject();
                t.addProperty("name", table);
                JsonArray cols = new JsonArray();
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("PRAGMA table_info(" + quoteIdentifier(table) + ")")) {
                    while (rs.next()) {
                        JsonObject c = new JsonObject();
                        c.addProperty("name", rs.getString("name"));
                        c.addProperty("type", rs.getString("type"));
                        c.addProperty("notNull", rs.getInt("notnull") != 0);
                        c.addProperty("primaryKey", rs.getInt("pk") != 0);
                        cols.add(c);
                    }
                }
                t.add("columns", cols);
                long rowCount = 0;
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + quoteIdentifier(table))) {
                    if (rs.next()) rowCount = rs.getLong(1);
                }
                t.addProperty("rowCount", rowCount);
                tables.add(t);
            }
        } catch (SQLException e) {
            throw new IOException("Could not list tables: " + e.getMessage());
        }
        JsonObject result = new JsonObject();
        result.add("tables", tables);
        return result;
    }

    private static final int TABLE_ROW_LIMIT = 1000;

    public JsonObject getTableJson(String name, String table) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        JsonObject result = new JsonObject();
        result.addProperty("table", table);
        JsonArray columns = new JsonArray();
        JsonArray rows = new JsonArray();
        try (Connection conn = connect(name)) {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("PRAGMA table_info(" + quoteIdentifier(table) + ")")) {
                boolean any = false;
                while (rs.next()) {
                    any = true;
                    columns.add(rs.getString("name"));
                }
                if (!any) throw new IOException("No table named \"" + table + "\".");
            }
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT rowid AS _rowid_, * FROM " + quoteIdentifier(table) + " LIMIT " + (TABLE_ROW_LIMIT + 1))) {
                ResultSetMetaData meta = rs.getMetaData();
                int colCount = meta.getColumnCount();
                int count = 0;
                while (rs.next()) {
                    count++;
                    if (count > TABLE_ROW_LIMIT) {
                        result.addProperty("truncated", true);
                        break;
                    }
                    JsonObject row = new JsonObject();
                    for (int i = 1; i <= colCount; i++) {
                        addSqlValue(row, meta.getColumnLabel(i), rs, i);
                    }
                    rows.add(row);
                }
            }
        } catch (SQLException e) {
            throw new IOException("Could not read table: " + e.getMessage());
        }
        result.add("columns", columns);
        result.add("rows", rows);
        if (!result.has("truncated")) result.addProperty("truncated", false);
        return result;
    }

    private void addSqlValue(JsonObject row, String label, ResultSet rs, int i) throws SQLException {
        Object value = rs.getObject(i);
        if (value == null) {
            row.add(label, JsonNull.INSTANCE);
        } else if (value instanceof Number n) {
            row.add(label, new JsonPrimitive(n));
        } else if (value instanceof Boolean b) {
            row.add(label, new JsonPrimitive(b));
        } else if (value instanceof byte[] bytes) {
            row.addProperty(label, "<blob:" + bytes.length + " bytes>");
        } else {
            row.addProperty(label, value.toString());
        }
    }

    public void insertRow(String name, String table, JsonObject values) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        enforceWritable(name);
        List<String> cols = new ArrayList<>(values.keySet());
        for (String c : cols) validateIdentifier(c, "column");

        StringBuilder sql = new StringBuilder("INSERT INTO ").append(quoteIdentifier(table));
        if (!cols.isEmpty()) {
            sql.append(" (");
            sql.append(String.join(", ", cols.stream().map(DatabaseService::quoteIdentifier).toList()));
            sql.append(") VALUES (");
            sql.append(String.join(", ", cols.stream().map(c -> "?").toList()));
            sql.append(")");
        } else {
            sql.append(" DEFAULT VALUES");
        }

        try (Connection conn = connect(name); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            for (String c : cols) bindJsonValue(ps, idx++, values.get(c));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Could not insert row: " + e.getMessage());
        }
    }

    public void updateRow(String name, String table, long rowid, JsonObject values) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        enforceWritable(name);
        List<String> cols = new ArrayList<>(values.keySet());
        for (String c : cols) validateIdentifier(c, "column");
        if (cols.isEmpty()) throw new IOException("No columns to update.");

        StringBuilder sql = new StringBuilder("UPDATE ").append(quoteIdentifier(table)).append(" SET ");
        sql.append(String.join(", ", cols.stream().map(c -> quoteIdentifier(c) + " = ?").toList()));
        sql.append(" WHERE rowid = ?");

        try (Connection conn = connect(name); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            for (String c : cols) bindJsonValue(ps, idx++, values.get(c));
            ps.setLong(idx, rowid);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Could not update row: " + e.getMessage());
        }
    }

    public void deleteRow(String name, String table, long rowid) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        String sql = "DELETE FROM " + quoteIdentifier(table) + " WHERE rowid = ?";
        try (Connection conn = connect(name); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, rowid);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Could not delete row: " + e.getMessage());
        }
    }

    private void bindJsonValue(PreparedStatement ps, int idx, com.google.gson.JsonElement el) throws SQLException {
        if (el == null || el.isJsonNull()) {
            ps.setNull(idx, Types.VARCHAR);
        } else if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            double d = el.getAsDouble();
            if (d == Math.floor(d) && !Double.isInfinite(d)) {
                ps.setLong(idx, el.getAsLong());
            } else {
                ps.setDouble(idx, d);
            }
        } else if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            ps.setBoolean(idx, el.getAsBoolean());
        } else {
            ps.setString(idx, el.getAsString());
        }
    }

    public void addColumn(String name, String table, String column, String type) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        validateIdentifier(column, "column");
        String colType = sanitizeType(type);
        String sql = "ALTER TABLE " + quoteIdentifier(table) + " ADD COLUMN " + quoteIdentifier(column) + " " + colType;
        try (Connection conn = connect(name); Statement st = conn.createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw new IOException("Could not add column: " + e.getMessage());
        }
    }

    public void dropColumn(String name, String table, String column) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        validateIdentifier(column, "column");
        String sql = "ALTER TABLE " + quoteIdentifier(table) + " DROP COLUMN " + quoteIdentifier(column);
        try (Connection conn = connect(name); Statement st = conn.createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw new IOException("Could not drop column: " + e.getMessage());
        }
    }

    public void createTable(String name, String table, List<String[]> columns) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        if (columns == null || columns.isEmpty()) throw new IOException("A table needs at least one column.");
        StringBuilder sql = new StringBuilder("CREATE TABLE ").append(quoteIdentifier(table)).append(" (");
        List<String> defs = new ArrayList<>();
        for (String[] col : columns) {
            validateIdentifier(col[0], "column");
            defs.add(quoteIdentifier(col[0]) + " " + sanitizeType(col.length > 1 ? col[1] : "TEXT"));
        }
        sql.append(String.join(", ", defs)).append(")");
        try (Connection conn = connect(name); Statement st = conn.createStatement()) {
            st.execute(sql.toString());
        } catch (SQLException e) {
            throw new IOException("Could not create table: " + e.getMessage());
        }
    }

    public void dropTable(String name, String table) throws IOException {
        requireExists(name);
        validateIdentifier(table, "table");
        try (Connection conn = connect(name); Statement st = conn.createStatement()) {
            st.execute("DROP TABLE " + quoteIdentifier(table));
        } catch (SQLException e) {
            throw new IOException("Could not drop table: " + e.getMessage());
        }
    }

    private static final List<String> ALLOWED_TYPES = List.of("TEXT", "INTEGER", "REAL", "BLOB", "NUMERIC", "BOOLEAN", "DATETIME");

    private String sanitizeType(String type) throws IOException {
        if (type == null || type.isBlank()) return "TEXT";
        String upper = type.trim().toUpperCase(java.util.Locale.ROOT);
        for (String allowed : ALLOWED_TYPES) {
            if (upper.equals(allowed)) return allowed;
        }
        throw new IOException("Unsupported column type \"" + type + "\". Use one of: " + String.join(", ", ALLOWED_TYPES) + ".");
    }

    public JsonObject runQuery(String name, String sql) throws IOException {
        requireExists(name);
        if (sql == null || sql.isBlank()) throw new IOException("No SQL statement given.");
        String trimmed = sql.trim();
        boolean isSelect = trimmed.length() >= 6 && trimmed.substring(0, 6).equalsIgnoreCase("SELECT")
                || trimmed.toUpperCase(java.util.Locale.ROOT).startsWith("PRAGMA")
                || trimmed.toUpperCase(java.util.Locale.ROOT).startsWith("EXPLAIN");

        if (!isSelect) enforceWritable(name);

        JsonObject result = new JsonObject();
        try (Connection conn = connect(name); Statement st = conn.createStatement()) {
            boolean hasResultSet = st.execute(trimmed);
            if (hasResultSet) {
                try (ResultSet rs = st.getResultSet()) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int colCount = meta.getColumnCount();
                    JsonArray columns = new JsonArray();
                    for (int i = 1; i <= colCount; i++) columns.add(meta.getColumnLabel(i));
                    JsonArray rows = new JsonArray();
                    int count = 0;
                    while (rs.next()) {
                        count++;
                        if (count > TABLE_ROW_LIMIT) {
                            result.addProperty("truncated", true);
                            break;
                        }
                        JsonObject row = new JsonObject();
                        for (int i = 1; i <= colCount; i++) addSqlValue(row, meta.getColumnLabel(i), rs, i);
                        rows.add(row);
                    }
                    result.add("columns", columns);
                    result.add("rows", rows);
                    if (!result.has("truncated")) result.addProperty("truncated", false);
                }
            } else {
                result.addProperty("updated", st.getUpdateCount());
            }
        } catch (SQLException e) {
            throw new IOException("SQL error: " + e.getMessage());
        }
        return result;
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    // ------------------------------------------------------------------
    // Export / Import
    // ------------------------------------------------------------------

    public synchronized byte[] exportDatabase(String name, String serverIp, String serverId, String subUserName) throws IOException {
        requireExists(name);
        Path db = dbFile(name);
        Path conf = confFile(name);

        byte[] dbBytes = Files.readAllBytes(db);
        byte[] confBytes;
        if (Files.exists(conf)) {
            confBytes = Files.readAllBytes(conf);
        } else {
            confBytes = gson.toJson(readConfig(name)).getBytes(StandardCharsets.UTF_8);
        }

        String ip = serverIp == null ? "" : serverIp;
        String base64Ip = Base64.getEncoder().encodeToString(ip.getBytes(StandardCharsets.UTF_8));
        String hashHex = sha3_256Hex(ip);

        String dbFileName = name + ".db";
        String dbConfName = name + ".json";
        String manifest = buildManifestYaml(serverId, subUserName, dbFileName, dbConfName, hashHex, base64Ip);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeZipEntry(zos, dbFileName, dbBytes);
            writeZipEntry(zos, dbConfName, confBytes);
            writeZipEntry(zos, "manifest.yml", manifest.getBytes(StandardCharsets.UTF_8));
        }
        return baos.toByteArray();
    }

    public static class ImportResult {
        public boolean imported;
        public boolean certificateValid;
        public String name;
        public String reason;
    }

    public synchronized ImportResult importDatabase(byte[] zipBytes, String currentServerIp, boolean force) throws IOException {
        Files.createDirectories(confDir);

        byte[] manifestBytes = null;
        byte[] dbBytes = null;
        String dbEntryName = null;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String en = entry.getName();
                String base = en.contains("/") ? en.substring(en.lastIndexOf('/') + 1) : en;
                byte[] data = zis.readAllBytes();
                if (base.equalsIgnoreCase("manifest.yml")) {
                    manifestBytes = data;
                } else if (base.toLowerCase(java.util.Locale.ROOT).endsWith(".db")) {
                    dbBytes = data;
                    dbEntryName = base;
                }
            }
        } catch (IOException e) {
            throw new IOException("Could not read the uploaded zip: " + e.getMessage());
        }

        if (manifestBytes == null) {
            throw new IOException("This zip has no manifest.yml \u2014 it doesn't look like a FancyPanel database export.");
        }
        if (dbBytes == null || dbEntryName == null) {
            throw new IOException("This zip has no .db file.");
        }

        String manifestText = new String(manifestBytes, StandardCharsets.UTF_8);
        YamlConfiguration manifestYml = new YamlConfiguration();
        try {
            manifestYml.loadFromString(manifestText);
        } catch (Exception e) {
            throw new IOException("manifest.yml is corrupt or unreadable: " + e.getMessage());
        }

        String claimedHash = manifestYml.getString("certificate.hash", "");
        String claimedBase64 = manifestYml.getString("certificate.base64", "");
        String dbFileFromManifest = manifestYml.getString("extract.dbfile", dbEntryName);

        String name = dbFileFromManifest.toLowerCase(java.util.Locale.ROOT).endsWith(".db")
                ? dbFileFromManifest.substring(0, dbFileFromManifest.length() - 3)
                : dbEntryName.substring(0, dbEntryName.length() - 3);
        validateName(name);

        boolean certificateValid;
        try {
            byte[] decoded = Base64.getDecoder().decode(claimedBase64);
            String decodedIp = new String(decoded, StandardCharsets.UTF_8);
            String recomputedHash = sha3_256Hex(decodedIp);
            certificateValid = !claimedHash.isBlank() && recomputedHash.equalsIgnoreCase(claimedHash.trim());
        } catch (IllegalArgumentException e) {
            certificateValid = false;
        }

        ImportResult result = new ImportResult();
        result.name = name;
        result.certificateValid = certificateValid;

        if (!certificateValid && !force) {
            result.imported = false;
            result.reason = "certificate is invalid";
            return result;
        }

        if (!exists(name) && listNames().size() >= MAX_DATABASES) {
            throw new IOException("You've reached the maximum of " + MAX_DATABASES + " databases.");
        }
        if (exists(name)) {
            throw new IOException("A database named \"" + name + "\" already exists. Rename or delete it first.");
        }

        Files.write(dbFile(name), dbBytes);

        DatabaseConfig cfg = new DatabaseConfig();
        cfg.description = "important: Never Delete";
        cfg.password = "";
        cfg.importedDB = true;
        cfg.hash = claimedHash;
        writeConfig(name, cfg);

        result.imported = true;
        return result;
    }

    private String buildManifestYaml(String serverId, String subUserName, String dbFileName, String dbConfName, String hashHex, String base64Ip) {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("exported.timestamp", Instant.now().toString());
        yml.set("exported.author.server-id", serverId == null ? "" : serverId);
        yml.set("exported.author.sub-user", subUserName == null ? "" : subUserName);
        yml.set("extract.dbfile", dbFileName);
        yml.set("extract.dbconf", dbConfName);
        yml.set("certificate.hash", hashHex);
        yml.set("certificate.base64", base64Ip);
        return yml.saveToString();
    }

    private static void writeZipEntry(ZipOutputStream zos, String entryName, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(entryName);
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    private static String sha3_256Hex(String input) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA3-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA3-256 not available: " + e.getMessage());
        }
    }
}
