package dev.codestuff.fancypanel.auth;

public class SubUser {

    private String username;
    private String permission;

    public SubUser() {
    }

    public SubUser(String username, Permission permission) {
        this.username = username;
        this.permission = permission.name();
    }

    public String getUsername() {
        return username;
    }

    public Permission getPermission() {
        return Permission.fromString(permission);
    }

    public void setPermission(Permission permission) {
        this.permission = permission.name();
    }
}
