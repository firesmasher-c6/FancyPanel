package dev.codestuff.fancypanel;

import dev.codestuff.fancypanel.auth.SubUser;
import dev.codestuff.fancypanel.auth.SubUserManager;
import dev.codestuff.fancypanel.commands.FnpCommand;
import dev.codestuff.fancypanel.config.ConfigManager;
import dev.codestuff.fancypanel.util.ActivityLog;
import dev.codestuff.fancypanel.util.ConsoleCapture;
import dev.codestuff.fancypanel.util.ConsoleHistoryService;
import dev.codestuff.fancypanel.util.NotificationService;
import dev.codestuff.fancypanel.web.DiscordWebhookService;
import dev.codestuff.fancypanel.web.PanelServer;
import org.bukkit.plugin.java.JavaPlugin;

public class FancyPanel extends JavaPlugin {

    private ConfigManager configManager;
    private SubUserManager subUserManager;
    private ActivityLog activityLog;
    private PanelServer panelServer;
    private ConsoleCapture consoleCapture;
    private ConsoleHistoryService consoleHistoryService;
    private NotificationService notificationService;
    private DiscordWebhookService discordWebhookService;
    private boolean waitingForPassword = false;

    @Override
    public void onEnable() {
        this.configManager = new ConfigManager(this);
        configManager.load();

        if (!configManager.isEnabled()) {
            getLogger().info("FancyPanel is disabled in fancypanel.yml (main.enabled: false).");
            return;
        }

        this.subUserManager = new SubUserManager(this);
        subUserManager.load();

        SubUser bootstrappedOwner = subUserManager.ensureOwnerExists();
        if (bootstrappedOwner != null) {
            getLogger().warning("=======================================================");
            getLogger().warning(" FancyPanel: no Owner account existed yet, so one was");
            getLogger().warning(" created automatically: '" + bootstrappedOwner.getUsername() + "'");
            getLogger().warning(" Log in to the panel with that username and the panel");
            getLogger().warning(" password.");
            getLogger().warning("=======================================================");
        }

        this.activityLog = new ActivityLog(this);
        activityLog.load();

        this.consoleCapture = ConsoleCapture.createAppender();
        consoleCapture.install();

        this.consoleHistoryService = new ConsoleHistoryService(this);
        consoleHistoryService.load();

        this.notificationService = new NotificationService(this);
        notificationService.load();

        this.discordWebhookService = new DiscordWebhookService(this);

        this.panelServer = new PanelServer(this);

        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            notificationService.checkForUpdate();
        }, 20L * 10, 20L * 60 * 60 * 6);

        FnpCommand fnpCommand = new FnpCommand(this);
        var command = getCommand("fnp");
        if (command != null) {
            command.setExecutor(fnpCommand);
            command.setTabCompleter(fnpCommand);
        }

        if (!configManager.hasPassword()) {
            waitingForPassword = configManager.isImmediateStart();
            getLogger().warning("=======================================================");
            getLogger().warning(" FancyPanel: no panel password set yet.");
            getLogger().warning(" The panel will NOT start until you run, from the server");
            getLogger().warning(" console (not in-game):");
            getLogger().warning("   /fnp password <password>");
            getLogger().warning("=======================================================");
        } else if (configManager.isImmediateStart()) {
            panelServer.start();
        }

        getLogger().info("FancyPanel enabled.");
    }

    public void onPasswordSet() {
        if (waitingForPassword && panelServer != null && !panelServer.isRunning()) {
            waitingForPassword = false;
            panelServer.start();
        }
    }

    @Override
    public void onDisable() {
        if (panelServer != null) {
            panelServer.getSessionManager().flush();
            panelServer.stop();
        }
        if (consoleCapture != null) consoleCapture.uninstall();
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public SubUserManager getSubUserManager() {
        return subUserManager;
    }

    public ActivityLog getActivityLog() {
        return activityLog;
    }

    public PanelServer getPanelServer() {
        return panelServer;
    }

    public ConsoleCapture getConsoleCapture() {
        return consoleCapture;
    }

    public ConsoleHistoryService getConsoleHistoryService() {
        return consoleHistoryService;
    }

    public NotificationService getNotificationService() {
        return notificationService;
    }

    public DiscordWebhookService getDiscordWebhookService() {
        return discordWebhookService;
    }
}
