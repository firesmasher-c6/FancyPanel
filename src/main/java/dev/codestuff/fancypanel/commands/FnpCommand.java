package dev.codestuff.fancypanel.commands;

import dev.codestuff.fancypanel.FancyPanel;
import dev.codestuff.fancypanel.auth.Permission;
import dev.codestuff.fancypanel.auth.SubUser;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

public class FnpCommand implements CommandExecutor, TabCompleter {

    private final FancyPanel plugin;

    public FnpCommand(FancyPanel plugin) {
        this.plugin = plugin;
    }

    private void msg(CommandSender sender, String message) {
        sender.sendMessage(ChatColor.GOLD + "[FancyPanel] " + ChatColor.RESET + message);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("fancypanel.admin")) {
            msg(sender, ChatColor.RED + "You don't have permission to use this command.");
            return true;
        }

        if (args.length == 0) {
            msg(sender, "Usage: /fnp <stop|port-set|user|permissions|password>");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "stop" -> {
                plugin.getPanelServer().stop();
                msg(sender, "Panel stopped. Use a server restart or a future /fnp start to bring it back.");
            }
            case "port-set" -> {
                if (args.length < 2) {
                    msg(sender, "Usage: /fnp port-set <port>");
                    return true;
                }
                try {
                    int port = Integer.parseInt(args[1]);
                    if (port < 1 || port > 65535) throw new NumberFormatException();
                    plugin.getConfigManager().setPort(port);
                    msg(sender, "Panel port set to " + port + ". Restart the panel (or the server) for it to take effect.");
                } catch (NumberFormatException e) {
                    msg(sender, ChatColor.RED + "That's not a valid port (1-65535).");
                }
            }
            case "user" -> handleUser(sender, args);
            case "password" -> handlePassword(sender, args);
            case "permissions" -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("list")) {
                    msg(sender, "Available permissions: " + Arrays.stream(Permission.values())
                            .map(Enum::name).collect(Collectors.joining(", ")));
                } else {
                    msg(sender, "Usage: /fnp permissions list");
                }
            }
            default -> msg(sender, "Unknown subcommand. Usage: /fnp <stop|port-set|user|permissions|password>");
        }
        return true;
    }

    private void handlePassword(CommandSender sender, String[] args) {
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender)) {
            msg(sender, ChatColor.RED + "This can only be run from the server console, not in-game or via the panel - even OWNER/OP can't change it this way.");
            return;
        }
        if (args.length < 2 || args[1].isBlank()) {
            msg(sender, "Usage: /fnp password <password>");
            return;
        }
        String newPassword = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        plugin.getConfigManager().setPassword(newPassword);
        msg(sender, "Panel password set. Every registered user now logs in with it.");
        plugin.onPasswordSet();
    }

    private void handleUser(CommandSender sender, String[] args) {
        if (args.length < 2) {
            msg(sender, "Usage: /fnp user <add|remove> <name> [permission]  OR  /fnp user <name> permission <grant|remove> <permission>");
            return;
        }

        if (args[1].equalsIgnoreCase("add")) {
            if (args.length < 3) {
                msg(sender, "Usage: /fnp user add <name> [permission]");
                return;
            }
            String name = args[2];
            if (plugin.getSubUserManager().exists(name)) {
                msg(sender, ChatColor.RED + "A sub-user named '" + name + "' already exists.");
                return;
            }
            Permission perm = args.length >= 4 ? Permission.fromString(args[3]) : Permission.REGULAR;
            plugin.getSubUserManager().addUser(name, perm);
            msg(sender, "Created sub-user '" + name + "' with permission " + perm.name() + ".");
            msg(sender, "They log in with username '" + name + "' and the panel's regular password - there's no separate password to give them.");
            return;
        }

        if (args[1].equalsIgnoreCase("remove")) {
            if (args.length < 3) {
                msg(sender, "Usage: /fnp user remove <name>");
                return;
            }
            boolean removed = plugin.getSubUserManager().removeUser(args[2]);
            msg(sender, removed ? "Removed sub-user '" + args[2] + "'." : ChatColor.RED + "No such sub-user.");
            return;
        }

        String name = args[1];
        if (args.length < 5 || !args[2].equalsIgnoreCase("permission")) {
            msg(sender, "Usage: /fnp user <name> permission <grant|remove> <permission>");
            return;
        }
        var userOpt = plugin.getSubUserManager().get(name);
        if (userOpt.isEmpty()) {
            msg(sender, ChatColor.RED + "No such sub-user.");
            return;
        }
        Permission perm = Permission.fromString(args[4]);
        String action = args[3];
        if (action.equalsIgnoreCase("grant")) {
            plugin.getSubUserManager().setPermission(name, perm);
            msg(sender, "Set '" + name + "' permission to " + perm.name() + ".");
        } else if (action.equalsIgnoreCase("remove")) {
            plugin.getSubUserManager().setPermission(name, Permission.REGULAR);
            msg(sender, "Reset '" + name + "' permission to REGULAR.");
        } else {
            msg(sender, "Usage: /fnp user <name> permission <grant|remove> <permission>");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(Arrays.asList("stop", "port-set", "user", "permissions", "password"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("password")) {
        } else if (args.length == 2 && args[0].equalsIgnoreCase("user")) {
            options.addAll(Arrays.asList("add", "remove"));
            for (SubUser u : plugin.getSubUserManager().all()) options.add(u.getUsername());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("permissions")) {
            options.add("list");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("user")) {
            options.addAll(Arrays.asList("permission", "password"));
        } else if (args.length == 4 && args[0].equalsIgnoreCase("user")) {
            options.addAll(Arrays.asList("grant", "remove"));
        } else if (args.length == 5 && args[0].equalsIgnoreCase("user")) {
            for (Permission p : Permission.values()) options.add(p.name());
        }
        String current = args[args.length - 1].toLowerCase();
        return options.stream().filter(o -> o.toLowerCase().startsWith(current)).collect(Collectors.toList());
    }
}
