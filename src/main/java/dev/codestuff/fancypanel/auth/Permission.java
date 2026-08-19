package dev.codestuff.fancypanel.auth;

public enum Permission {
    REGULAR(0),
    STAFF(1),
    DEV(2),
    OWNER(3);

    private final int rank;

    Permission(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(Permission other) {
        return this.rank >= other.rank;
    }

    public boolean canViewConsole() {
        return true;
    }

    public boolean canRunCommands() {
        return atLeast(DEV);
    }

    public boolean canEditFiles() {
        return atLeast(STAFF);
    }

    public boolean canUploadFiles() {
        return atLeast(DEV);
    }

    public boolean canManagePower() {
        return atLeast(DEV);
    }

    public boolean canManageUsers() {
        return this == OWNER;
    }

    public boolean canManageNotifications() {
        return atLeast(DEV);
    }

    public boolean canManageDatabases() {
        return this == OWNER;
    }

    public static Permission fromString(String s) {
        if (s == null) return REGULAR;
        try {
            return Permission.valueOf(s.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return REGULAR;
        }
    }
}
