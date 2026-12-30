package vn.nghiensmp.dialogs;

import fr.xephi.authme.AuthMe;
import fr.xephi.authme.api.v3.AuthMeApi;
import fr.xephi.authme.events.LoginEvent;
import fr.xephi.authme.events.RegisterEvent;
import fr.xephi.authme.events.RestoreSessionEvent;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

/**
 * Bridge to AuthMe-6.0.1-Paper.jar on Paper 26.3:
 *  1) Automatically disables AuthMe's built-in English preJoin & postJoin Paper dialogs
 *     (both on disk in plugins/AuthMe/config.yml + live reload, AND by unregistering PaperDialogFlowListener)
 *     so ForcePack ALWAYS loads NghienSMP_RP_v5_Ultra_Java.zip FIRST, followed by our Vietnamese Royal Book UI!
 *  2) Also sets AuthMe SaveQuitLocation: false so AuthMe NEVER snaps players back to SMP right after login,
 *     letting players wait in the Multiverse 'spawn' Lobby until they select a mode in the Hoplite 3D Mode Selector!
 */
public final class AuthMeHook implements Listener {

    private final NghienSMPDialogsPlugin plugin;

    public AuthMeHook(NghienSMPDialogsPlugin plugin) {
        this.plugin = plugin;
    }

    public void registerEvents() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void disableBuiltInAuthMeDialogs() {
        Plugin authMePlugin = Bukkit.getPluginManager().getPlugin("AuthMe");
        if (authMePlugin == null) return;

        // 1. Unregister AuthMe's PaperDialogFlowListener from ALL Paper/Bukkit HandlerLists immediately!
        int unregisteredCount = 0;
        try {
            for (HandlerList hl : HandlerList.getHandlerLists()) {
                for (RegisteredListener rl : hl.getRegisteredListeners()) {
                    if (rl.getPlugin() == authMePlugin
                            && rl.getListener().getClass().getName().contains("PaperDialogFlowListener")) {
                        hl.unregister(rl.getListener());
                        unregisteredCount++;
                    }
                }
            }
            if (unregisteredCount > 0) {
                plugin.getLogger().info("Disabled AuthMe built-in English PaperDialogFlowListener (" + unregisteredCount + " hooks) so ForcePack RP loads first!");
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not inspect HandlerLists for PaperDialogFlowListener: " + t.getMessage());
        }

        // 2. Patch plugins/AuthMe/config.yml (preJoin.enable: false, postJoin.enable: false, SaveQuitLocation: false) + reload AuthMe Settings
        try {
            File cfgFile = new File(authMePlugin.getDataFolder(), "config.yml");
            if (cfgFile.isFile()) {
                List<String> lines = Files.readAllLines(cfgFile.toPath(), StandardCharsets.UTF_8);
                boolean inDialogBlock = false;
                int patched = 0;
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String trimmed = line.trim();
                    if (trimmed.equals("dialog:")) {
                        inDialogBlock = true;
                    } else if (inDialogBlock && !trimmed.isEmpty() && !trimmed.startsWith("#")) {
                        int indent = 0;
                        while (indent < line.length() && line.charAt(indent) == ' ') indent++;
                        if (indent <= 8) {
                            inDialogBlock = false;
                        }
                    }
                    if (inDialogBlock && trimmed.equals("enable: true")) {
                        lines.set(i, line.replace("enable: true", "enable: false"));
                        patched++;
                    } else if (trimmed.equals("SaveQuitLocation: true")) {
                        lines.set(i, line.replace("SaveQuitLocation: true", "SaveQuitLocation: false"));
                        patched++;
                    } else if (trimmed.equals("hideChat: false")) {
                        lines.set(i, line.replace("hideChat: false", "hideChat: true"));
                        patched++;
                    }
                }
                if (patched > 0) {
                    Files.write(cfgFile.toPath(), lines, StandardCharsets.UTF_8);
                    plugin.getLogger().info("Patched plugins/AuthMe/config.yml (" + patched + " settings updated for RP-first & Waiting Lobby).");
                    if (authMePlugin instanceof AuthMe authMe) {
                        Field settingsField = AuthMe.class.getDeclaredField("settings");
                        settingsField.setAccessible(true);
                        Object settingsObj = settingsField.get(authMe);
                        if (settingsObj != null) {
                            Method reloadMethod = settingsObj.getClass().getMethod("reload");
                            reloadMethod.invoke(settingsObj);
                            plugin.getLogger().info("Reloaded AuthMe Settings in memory immediately!");
                        }
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not auto-patch AuthMe config.yml: " + t.getMessage());
        }
    }

    public boolean isAvailable() {
        return AuthMeApi.getInstance() != null;
    }

    public boolean isAuthenticated(Player player) {
        AuthMeApi api = AuthMeApi.getInstance();
        return api == null || api.isAuthenticated(player);
    }

    public boolean isRegistered(String name) {
        AuthMeApi api = AuthMeApi.getInstance();
        return api != null && api.isRegistered(name);
    }

    public boolean checkPassword(String name, String password) {
        AuthMeApi api = AuthMeApi.getInstance();
        return api != null && api.checkPassword(name, password);
    }

    public void forceLogin(Player player) {
        AuthMeApi api = AuthMeApi.getInstance();
        if (api != null) {
            api.forceLogin(player);
        }
    }

    public void forceRegisterAndLogin(Player player, String password) {
        AuthMeApi api = AuthMeApi.getInstance();
        if (api != null) {
            api.forceRegister(player, password, true);
        }
    }

    public void changePassword(String name, String newPassword) {
        AuthMeApi api = AuthMeApi.getInstance();
        if (api != null) {
            api.changePassword(name, newPassword);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAuthMeLogin(LoginEvent event) {
        Player p = event.getPlayer();
        if (p != null) {
            plugin.handleAuthenticatedTransition(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAuthMeRegister(RegisterEvent event) {
        Player p = event.getPlayer();
        if (p != null) {
            plugin.handleAuthenticatedTransition(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAuthMeRestoreSession(RestoreSessionEvent event) {
        Player p = event.getPlayer();
        if (p != null) {
            plugin.handleAuthenticatedTransition(p);
        }
    }
}
