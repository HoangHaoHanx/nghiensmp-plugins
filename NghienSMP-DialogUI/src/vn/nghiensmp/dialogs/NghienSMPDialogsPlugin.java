package vn.nghiensmp.dialogs;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.boss.KeyedBossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * NghienSMPDialogsPlugin v2.3.0 — Official Paper 26.3 Clean Waiting-Lobby HUD & Pre-Login Device Flow:
 *
 *  1) Complete Waiting-Lobby HUD Silence (Zero Chat, Zero Scoreboard, Zero BossBar until entering game!):
 *     - Netty Outbound Chat Filter ('nghiensmp_lobby_silence') + AsyncChatEvent filter + AuthMe hideChat: true
 *       blocks 100% of ClearLag, AuthMe '/login', announcements & chat spam while in Waiting Lobby.
 *     - Automatic TAB v6.2.1 Scoreboard toggle (setScoreboardVisible false in lobby -> true on mode join).
 *     - Automatic Bukkit KeyedBossBar ('smp:<uuid>' Thuế thị trường) & Adventure BossBar hide in lobby -> restore on mode join.
 *  2) Device Choice FIRST (Điện thoại vs Máy tính BEFORE Login / Register):
 *     - Điện thoại: Clean, frameless native Login / Register / Change-Password UI (NO book image \uE200..\uE202!)
 *       -> directly opens Simple Native Button Mode Selector (zero ClickEvent bitmap glitches!).
 *     - Máy tính: Extended Royal Books (\uE200 164px, \uE201 & \uE202 180px with Contraband Vial Emblem & 232px flush inputs)
 *       -> directly opens Hoplite 3D Mode Selector (\uE210..\uE213)!
 *  3) Anti-Stuck Mobile Back-Button Recovery:
 *     - If a player accidentally dismisses a Waiting Lobby dialog (e.g. mobile launcher Back gesture),
 *       touching/looking around immediately reopens their exact current step without interrupting password typing!
 *  4) Live Online + Ping (ms) status bar on Mode Selector & quick '/doimk' button when opening '/menu' mid-game.
 */
public final class NghienSMPDialogsPlugin extends JavaPlugin implements Listener {

    private static final Key UI_FONT = Key.key("nghiensmp:ui");
    private static final ShadowColor NO_SHADOW = ShadowColor.shadowColor(0, 0, 0, 0);
    private static final TextColor COL_WHITE = TextColor.color(0xFFFFFF);
    private static final String NETTY_HANDLER_NAME = "nghiensmp_lobby_silence";

    public static final String DEVICE_MOBILE = "mobile";
    public static final String DEVICE_PC = "pc";

    private AuthMeHook authMeHook;
    private File playerDataFile;
    private FileConfiguration playerData;
    private BukkitTask lobbyHudKeeperTask;

    private final Set<UUID> rpLoaded = new HashSet<>();
    private final Map<UUID, Integer> rpLoadedCount = new HashMap<>();
    private final Map<UUID, BukkitTask> rpDebounceTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> rpFallbackTasks = new HashMap<>();

    /** Thread-safe set so Netty I/O thread can check waiting state in O(1) without locking */
    private final Set<UUID> waitingModeSelection = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Location> waitingAnchorLoc = new HashMap<>();
    private final Map<UUID, String> sessionDeviceMode = new HashMap<>();
    private final Map<UUID, Set<NamespacedKey>> suppressedKeyedBossBars = new HashMap<>();
    private final Map<UUID, Long> lastDialogShownMs = new HashMap<>();
    private final Set<UUID> postLoginHandled = new HashSet<>();
    private final Set<UUID> viewingSubAuthDialog = new HashSet<>();
    private final Set<UUID> fallbackAuthed = new HashSet<>();
    private final Map<UUID, Integer> failedAttempts = new HashMap<>();
    private final Map<UUID, Long> lastCombatMs = new HashMap<>();

    // Cached Netty reflection handles (resolved lazily once on first real CraftPlayer join)
    private static volatile boolean nettyCacheInit = false;
    private static volatile Method ctxBindMethod;
    private static volatile Method ctxConnectMethod;
    private static volatile Method ctxDisconnectMethod;
    private static volatile Method ctxCloseMethod;
    private static volatile Method ctxDeregisterMethod;
    private static volatile Method ctxReadMethod;
    private static volatile Method ctxWriteMethod;
    private static volatile Method ctxFlushMethod;
    private static volatile Method ctxFireExcMethod;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPlayerData();

        Bukkit.getPluginManager().registerEvents(this, this);

        if (Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
            try {
                authMeHook = new AuthMeHook(this);
                authMeHook.registerEvents();
                authMeHook.disableBuiltInAuthMeDialogs();
                getLogger().info("Hooked into AuthMe-6.0.1-Paper & enabled Waiting-Lobby chat silence!");
            } catch (Throwable t) {
                getLogger().warning("Could not hook AuthMe API, using built-in auth fallback: " + t.getMessage());
                authMeHook = null;
            }
        }

        bindCommand("chedo");
        bindCommand("doimk");
        bindCommand("dangnhapui");

        // Periodic 10-tick keeper ensures TAB Scoreboard & Skript BossBars stay 100% hidden while in Waiting Lobby
        lobbyHudKeeperTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (waitingModeSelection.isEmpty()) return;
            for (UUID u : List.copyOf(waitingModeSelection)) {
                Player p = Bukkit.getPlayer(u);
                if (p != null && p.isOnline()) {
                    suppressWaitingLobbyHud(p);
                }
            }
        }, 10L, 10L);

        for (Player p : Bukkit.getOnlinePlayers()) {
            rpLoaded.add(p.getUniqueId());
            if (isPlayerAuthenticated(p)) {
                postLoginHandled.add(p.getUniqueId());
            }
        }

        getLogger().info("NghienSMPDialogs v2.3.0 enabled for Paper 26.3 (Pre-Auth Device Choice + Clean Lobby HUD + Anti-Stuck)!");
    }

    @Override
    public void onDisable() {
        if (lobbyHudKeeperTask != null) {
            lobbyHudKeeperTask.cancel();
            lobbyHudKeeperTask = null;
        }
        for (BukkitTask t : rpDebounceTasks.values()) {
            if (t != null) t.cancel();
        }
        rpDebounceTasks.clear();
        for (BukkitTask t : rpFallbackTasks.values()) {
            if (t != null) t.cancel();
        }
        rpFallbackTasks.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            exitWaitingLobbyState(p);
        }
        savePlayerData();
    }

    private void bindCommand(String cmdName) {
        PluginCommand cmd = getCommand(cmdName);
        if (cmd != null) {
            cmd.setExecutor(this);
        }
    }

    private void loadPlayerData() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        playerDataFile = new File(getDataFolder(), "players.yml");
        if (!playerDataFile.exists()) {
            try {
                playerDataFile.createNewFile();
            } catch (Exception ignored) {}
        }
        playerData = YamlConfiguration.loadConfiguration(playerDataFile);
    }

    private void savePlayerData() {
        if (playerData != null && playerDataFile != null) {
            try {
                playerData.save(playerDataFile);
            } catch (Exception e) {
                getLogger().warning("Failed to save players.yml: " + e.getMessage());
            }
        }
    }

    private void showTrackedDialog(Player player, Dialog dialog) {
        lastDialogShownMs.put(player.getUniqueId(), System.currentTimeMillis());
        player.showDialog(dialog);
    }

    // ==========================================================================
    // WAITING LOBBY HUD SILENCER (CHAT + TAB SCOREBOARD + BOSSBAR)
    // ==========================================================================

    private void suppressWaitingLobbyHud(Player p) {
        if (!waitingModeSelection.contains(p.getUniqueId())) return;

        // 1. Hide TAB Scoreboard silently (me.neznamy.tab.api.TabAPI)
        setTabScoreboardVisible(p, false);

        // 2. Remove player from all active Bukkit KeyedBossBars (e.g. caidat.sk 'smp:<uuid>' Thuế thị trường)
        try {
            Iterator<KeyedBossBar> it = Bukkit.getBossBars();
            if (it != null) {
                while (it.hasNext()) {
                    KeyedBossBar bar = it.next();
                    if (bar != null && bar.getPlayers().contains(p)) {
                        suppressedKeyedBossBars
                                .computeIfAbsent(p.getUniqueId(), k -> new HashSet<>())
                                .add(bar.getKey());
                        bar.removePlayer(p);
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 3. Hide any Adventure BossBars attached directly to the Audience
        try {
            Iterable<? extends BossBar> active = p.activeBossBars();
            if (active != null) {
                List<BossBar> copy = new ArrayList<>();
                for (BossBar bb : active) copy.add(bb);
                for (BossBar bb : copy) p.hideBossBar(bb);
            }
        } catch (Throwable ignored) {}
    }

    private void restoreGameplayHud(Player p) {
        UUID u = p.getUniqueId();
        detachNettyChatSilencer(p);

        // Restore TAB Scoreboard (immediately + 10 ticks after world change so TAB refreshes world conditions cleanly)
        setTabScoreboardVisible(p, true);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline() && !waitingModeSelection.contains(u)) {
                setTabScoreboardVisible(p, true);
                restoreSuppressedBossBars(p);
            }
        }, 10L);

        restoreSuppressedBossBars(p);
    }

    private void restoreSuppressedBossBars(Player p) {
        Set<NamespacedKey> keys = suppressedKeyedBossBars.remove(p.getUniqueId());
        if (keys == null || keys.isEmpty()) return;
        try {
            for (NamespacedKey key : keys) {
                KeyedBossBar bar = Bukkit.getBossBar(key);
                if (bar != null) {
                    bar.addPlayer(p);
                    bar.setVisible(true);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void setTabScoreboardVisible(Player p, boolean visible) {
        try {
            Class<?> tabApiCls = Class.forName("me.neznamy.tab.api.TabAPI");
            Object api = tabApiCls.getMethod("getInstance").invoke(null);
            if (api == null) return;
            Object tabPlayer = tabApiCls.getMethod("getPlayer", UUID.class).invoke(api, p.getUniqueId());
            Object sbMgr = tabApiCls.getMethod("getScoreboardManager").invoke(api);
            if (tabPlayer == null || sbMgr == null) return;

            Class<?> tabPlayerCls = Class.forName("me.neznamy.tab.api.TabPlayer");
            boolean currentlyVis = (Boolean) sbMgr.getClass()
                    .getMethod("hasScoreboardVisible", tabPlayerCls)
                    .invoke(sbMgr, tabPlayer);
            if (currentlyVis != visible) {
                sbMgr.getClass()
                        .getMethod("setScoreboardVisible", tabPlayerCls, boolean.class, boolean.class)
                        .invoke(sbMgr, tabPlayer, visible, false);
            }
        } catch (Throwable ignored) {}
    }

    /** Attaches a lightweight Netty ChannelOutboundHandler that drops chat packets while in Waiting Lobby */
    private void attachNettyChatSilencer(Player player) {
        if (!supportsNativeDialogs(player)) return;
        try {
            Object channel = extractPlayerNettyChannel(player);
            if (channel == null) return;
            ClassLoader cl = channel.getClass().getClassLoader();
            Class<?> ctxCls = Class.forName("io.netty.channel.ChannelHandlerContext", true, cl);
            Class<?> promiseCls = Class.forName("io.netty.channel.ChannelPromise", true, cl);
            Class<?> handlerIface = Class.forName("io.netty.channel.ChannelHandler", true, cl);
            Class<?> outboundIface = Class.forName("io.netty.channel.ChannelOutboundHandler", true, cl);

            if (!nettyCacheInit) {
                ctxBindMethod = ctxCls.getMethod("bind", SocketAddress.class, promiseCls);
                ctxConnectMethod = ctxCls.getMethod("connect", SocketAddress.class, SocketAddress.class, promiseCls);
                ctxDisconnectMethod = ctxCls.getMethod("disconnect", promiseCls);
                ctxCloseMethod = ctxCls.getMethod("close", promiseCls);
                ctxDeregisterMethod = ctxCls.getMethod("deregister", promiseCls);
                ctxReadMethod = ctxCls.getMethod("read");
                ctxWriteMethod = ctxCls.getMethod("write", Object.class, promiseCls);
                ctxFlushMethod = ctxCls.getMethod("flush");
                ctxFireExcMethod = ctxCls.getMethod("fireExceptionCaught", Throwable.class);
                nettyCacheInit = true;
            }

            final UUID uuid = player.getUniqueId();
            final Method trySuccessMethod = promiseCls.getMethod("trySuccess");

            Object proxyHandler = Proxy.newProxyInstance(cl, new Class<?>[]{outboundIface}, (proxy, method, args) -> {
                String mn = method.getName();
                switch (mn) {
                    case "write" -> {
                        Object ctx = args[0];
                        Object msg = args[1];
                        Object promise = args[2];
                        if (waitingModeSelection.contains(uuid) && msg != null && isOutboundChatBoxPacket(msg)) {
                            if (promise != null) trySuccessMethod.invoke(promise);
                            return null;
                        }
                        return ctxWriteMethod.invoke(ctx, msg, promise);
                    }
                    case "flush" -> { return ctxFlushMethod.invoke(args[0]); }
                    case "read" -> { return ctxReadMethod.invoke(args[0]); }
                    case "bind" -> { return ctxBindMethod.invoke(args[0], args[1], args[2]); }
                    case "connect" -> { return ctxConnectMethod.invoke(args[0], args[1], args[2], args[3]); }
                    case "disconnect" -> { return ctxDisconnectMethod.invoke(args[0], args[1]); }
                    case "close" -> { return ctxCloseMethod.invoke(args[0], args[1]); }
                    case "deregister" -> { return ctxDeregisterMethod.invoke(args[0], args[1]); }
                    case "exceptionCaught" -> { return ctxFireExcMethod.invoke(args[0], args[1]); }
                    case "handlerAdded", "handlerRemoved" -> { return null; }
                    case "equals" -> { return proxy == args[0]; }
                    case "hashCode" -> { return System.identityHashCode(proxy); }
                    case "toString" -> { return NETTY_HANDLER_NAME; }
                    default -> { return null; }
                }
            });

            Object pipeline = channel.getClass().getMethod("pipeline").invoke(channel);
            Method getM = pipeline.getClass().getMethod("get", String.class);
            if (getM.invoke(pipeline, NETTY_HANDLER_NAME) != null) {
                pipeline.getClass().getMethod("remove", String.class).invoke(pipeline, NETTY_HANDLER_NAME);
            }
            if (getM.invoke(pipeline, "packet_handler") != null) {
                pipeline.getClass()
                        .getMethod("addBefore", String.class, String.class, handlerIface)
                        .invoke(pipeline, "packet_handler", NETTY_HANDLER_NAME, proxyHandler);
            }
        } catch (Throwable ignored) {}
    }

    private void detachNettyChatSilencer(Player player) {
        try {
            Object channel = extractPlayerNettyChannel(player);
            if (channel == null) return;
            Object pipeline = channel.getClass().getMethod("pipeline").invoke(channel);
            Object existing = pipeline.getClass().getMethod("get", String.class).invoke(pipeline, NETTY_HANDLER_NAME);
            if (existing != null) {
                pipeline.getClass().getMethod("remove", String.class).invoke(pipeline, NETTY_HANDLER_NAME);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isOutboundChatBoxPacket(Object pkt) {
        String sn = pkt.getClass().getSimpleName();
        if (sn.equals("ClientboundPlayerChatPacket") || sn.equals("ClientboundDisguisedChatPacket")) {
            return true;
        }
        if (sn.equals("ClientboundSystemChatPacket")) {
            try {
                Object overlay = pkt.getClass().getMethod("overlay").invoke(pkt);
                return Boolean.FALSE.equals(overlay); // Drop chat box lines; allow ActionBar overlay
            } catch (Throwable ignored) {
                return true;
            }
        }
        return false;
    }

    private static Object extractPlayerNettyChannel(Player player) {
        try {
            Method getHandle = player.getClass().getMethod("getHandle");
            Object serverPlayer = getHandle.invoke(player);
            if (serverPlayer == null) return null;

            // Walk ServerPlayer fields -> ServerGamePacketListenerImpl -> Connection -> io.netty.channel.Channel
            Object listener = findFieldBySimpleTypeSubstring(serverPlayer, "PacketListener");
            if (listener == null) return null;
            Object conn = findFieldBySimpleTypeSubstring(listener, "Connection");
            if (conn == null) return null;
            return findFieldByExactTypeName(conn, "io.netty.channel.Channel");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object findFieldBySimpleTypeSubstring(Object obj, String sub) {
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getSimpleName().contains(sub)) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(obj);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Object findFieldByExactTypeName(Object obj, String typeName) {
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getName().equals(typeName)) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(obj);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncChatHideForWaiting(AsyncChatEvent event) {
        if (waitingModeSelection.isEmpty()) return;
        try {
            event.viewers().removeIf(aud ->
                    aud instanceof Player pl && waitingModeSelection.contains(pl.getUniqueId()) && supportsNativeDialogs(pl));
        } catch (Throwable ignored) {}
    }

    // ==========================================================================
    // CLIENT CAPABILITY, DEVICE PREFERENCE & AUTH HELPERS
    // ==========================================================================

    public boolean supportsNativeDialogs(Player player) {
        UUID uuid = player.getUniqueId();
        try {
            Class<?> fgClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Object api = fgClass.getMethod("getInstance").invoke(null);
            Boolean isBedrock = (Boolean) fgClass.getMethod("isFloodgatePlayer", UUID.class).invoke(api, uuid);
            if (Boolean.TRUE.equals(isBedrock)) {
                return false;
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> viaClass = Class.forName("com.viaversion.viaversion.api.Via");
            Object api = viaClass.getMethod("getAPI").invoke(null);
            Method getVer = api.getClass().getMethod("getPlayerVersion", UUID.class);
            int proto = (Integer) getVer.invoke(api, uuid);
            if (proto > 0 && proto < 771) {
                return false;
            }
        } catch (Throwable ignored) {}

        return true;
    }

    public boolean hasRp(Player player) {
        return rpLoaded.contains(player.getUniqueId());
    }

    public boolean isInWaitingLobby(Player player) {
        return waitingModeSelection.contains(player.getUniqueId());
    }

    public String getChosenDeviceMode(Player player) {
        String session = sessionDeviceMode.get(player.getUniqueId());
        if (session != null) return session;
        if (!waitingModeSelection.contains(player.getUniqueId()) && playerData != null) {
            return playerData.getString("device_mode." + player.getUniqueId(), null);
        }
        return null;
    }

    public boolean shouldUsePcBookUi(Player player) {
        return hasRp(player) && DEVICE_PC.equalsIgnoreCase(getChosenDeviceMode(player));
    }

    public void setChosenDeviceMode(Player player, String mode) {
        UUID u = player.getUniqueId();
        sessionDeviceMode.put(u, mode);
        if (playerData != null) {
            playerData.set("device_mode." + u, mode);
            savePlayerData();
        }
    }

    public boolean isPlayerAuthenticated(Player player) {
        if (authMeHook != null && authMeHook.isAvailable()) {
            return authMeHook.isAuthenticated(player);
        }
        return fallbackAuthed.contains(player.getUniqueId());
    }

    public boolean isAccountRegistered(Player player) {
        if (authMeHook != null && authMeHook.isAvailable()) {
            return authMeHook.isRegistered(player.getName());
        }
        return playerData.contains("fallback_auth." + player.getName().toLowerCase(Locale.ROOT));
    }

    private boolean verifyPassword(Player player, String rawPass) {
        if (rawPass == null || rawPass.isEmpty()) return false;
        if (authMeHook != null && authMeHook.isAvailable()) {
            return authMeHook.checkPassword(player.getName(), rawPass);
        }
        String stored = playerData.getString("fallback_auth." + player.getName().toLowerCase(Locale.ROOT), "");
        return !stored.isEmpty() && stored.equals(sha256(rawPass));
    }

    private void performLoginSuccess(Player player) {
        UUID u = player.getUniqueId();
        failedAttempts.remove(u);
        viewingSubAuthDialog.remove(u);
        fallbackAuthed.add(u);
        if (authMeHook != null && authMeHook.isAvailable()) {
            if (!authMeHook.isAuthenticated(player)) {
                authMeHook.forceLogin(player);
            }
        }
        ensureStayInWaitingLobby(player);
        playSoundSafe(player, "entity.player.levelup", 0.85f, 1.35f);
        handleAuthenticatedTransition(player);
    }

    private void performRegisterSuccess(Player player, String rawPass) {
        UUID u = player.getUniqueId();
        failedAttempts.remove(u);
        viewingSubAuthDialog.remove(u);
        fallbackAuthed.add(u);
        if (authMeHook != null && authMeHook.isAvailable()) {
            authMeHook.forceRegisterAndLogin(player, rawPass);
        } else {
            playerData.set("fallback_auth." + player.getName().toLowerCase(Locale.ROOT), sha256(rawPass));
            savePlayerData();
        }
        ensureStayInWaitingLobby(player);
        playSoundSafe(player, "ui.toast.challenge_complete", 0.9f, 1.25f);
        handleAuthenticatedTransition(player);
    }

    private void performPasswordUpdate(Player player, String newPass) {
        if (authMeHook != null && authMeHook.isAvailable()) {
            authMeHook.changePassword(player.getName(), newPass);
        } else {
            playerData.set("fallback_auth." + player.getName().toLowerCase(Locale.ROOT), sha256(newPass));
            savePlayerData();
        }
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("nsmp_salt_" + s).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private ClickCallback.Options callbackOpts(int uses) {
        return ClickCallback.Options.builder()
                .uses(uses)
                .lifetime(Duration.ofHours(6))
                .build();
    }

    private static String readInputText(DialogResponseView view, String key) {
        if (view == null) return "";
        try {
            String val = view.getText(key);
            if (val != null) return val.trim();
        } catch (Throwable ignored) {}
        try {
            BinaryTagHolder holder = view.payload();
            if (holder != null) {
                String raw = holder.toString();
                int idx = raw.indexOf(key + ":");
                if (idx >= 0) {
                    String sub = raw.substring(idx + key.length() + 1).trim();
                    if (sub.startsWith("\"")) {
                        int end = sub.indexOf('"', 1);
                        if (end > 0) return sub.substring(1, end);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static void playSoundSafe(Player p, String sound, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), sound, vol, pitch);
        } catch (Throwable ignored) {}
    }

    // ==========================================================================
    // MULTIVERSE WAITING LOBBY ('spawn'), BLACKOUT CAPSULE & ANTI-STUCK REOPEN
    // ==========================================================================

    private Location getConfiguredWaitingLobbyLocation() {
        String lobbyWorldName = getConfig().getString("waiting-lobby.world", "spawn");
        World w = findWorldFlexible(lobbyWorldName);
        if (w == null) return null;
        double x = getConfig().getDouble("waiting-lobby.x", 0.5);
        double y = getConfig().getDouble("waiting-lobby.y", 121.0);
        double z = getConfig().getDouble("waiting-lobby.z", 0.5);
        float yaw = (float) getConfig().getDouble("waiting-lobby.yaw", 90.4);
        float pitch = (float) getConfig().getDouble("waiting-lobby.pitch", -3.2);
        return new Location(w, x, y, z, yaw, pitch);
    }

    private void enterWaitingLobbyOnJoin(Player p) {
        if (!getConfig().getBoolean("waiting-lobby.enabled", true)) return;
        if (!p.isOp() && p.hasPermission("group.tunhan")) return;

        saveCurrentSurvivalLocIfApplicable(p);

        Location lobbyLoc = getConfiguredWaitingLobbyLocation();
        if (lobbyLoc == null) return;

        UUID u = p.getUniqueId();
        waitingModeSelection.add(u);
        waitingAnchorLoc.put(u, lobbyLoc.clone());

        attachNettyChatSilencer(p);
        suppressWaitingLobbyHud(p);

        if (p.getWorld() == null || !p.getWorld().equals(lobbyLoc.getWorld())
                || p.getLocation().distanceSquared(lobbyLoc) > 4.0) {
            p.teleport(lobbyLoc);
        }

        if (getConfig().getBoolean("waiting-lobby.hide-other-players", true)) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(u)) {
                    try {
                        p.hidePlayer(this, other);
                        other.hidePlayer(this, p);
                    } catch (Throwable ignored) {}
                }
            }
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline() && waitingModeSelection.contains(u)) {
                suppressWaitingLobbyHud(p);
                if (getConfig().getBoolean("waiting-lobby.blackout-box", true)) {
                    sendBlackoutCapsule(p, lobbyLoc, true);
                }
            }
        }, 3L);
    }

    private void ensureStayInWaitingLobby(Player p) {
        UUID u = p.getUniqueId();
        if (!waitingModeSelection.contains(u)) return;
        Location lobbyLoc = waitingAnchorLoc.get(u);
        if (lobbyLoc == null) lobbyLoc = getConfiguredWaitingLobbyLocation();
        if (lobbyLoc == null) return;
        if (p.getWorld() == null || !p.getWorld().equals(lobbyLoc.getWorld())
                || p.getLocation().distanceSquared(lobbyLoc) > 4.0) {
            p.teleport(lobbyLoc);
        }
        suppressWaitingLobbyHud(p);
        if (getConfig().getBoolean("waiting-lobby.blackout-box", true)) {
            sendBlackoutCapsule(p, lobbyLoc, true);
        }
    }

    private void exitWaitingLobbyState(Player p) {
        UUID u = p.getUniqueId();
        boolean wasWaiting = waitingModeSelection.remove(u);
        Location anchor = waitingAnchorLoc.remove(u);
        if (!wasWaiting) {
            detachNettyChatSilencer(p);
            return;
        }

        if (anchor != null && p.isOnline() && p.getWorld() != null && p.getWorld().equals(anchor.getWorld())) {
            sendBlackoutCapsule(p, anchor, false);
        }
        if (p.isOnline()) {
            restoreGameplayHud(p);
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(u)) {
                    try {
                        p.showPlayer(this, other);
                        if (!waitingModeSelection.contains(other.getUniqueId())) {
                            other.showPlayer(this, p);
                        }
                    } catch (Throwable ignored) {}
                }
            }
        } else {
            detachNettyChatSilencer(p);
            suppressedKeyedBossBars.remove(u);
        }
    }

    private void sendBlackoutCapsule(Player p, Location center, boolean applyBlackout) {
        try {
            World w = center.getWorld();
            if (w == null) return;
            BlockData blackData = applyBlackout ? Bukkit.createBlockData(Material.BLACK_CONCRETE) : null;
            int cx = center.getBlockX();
            int cy = center.getBlockY();
            int cz = center.getBlockZ();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 2; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0 && (dy == 0 || dy == 1)) continue;
                        Location bloc = new Location(w, cx + dx, cy + dy, cz + dz);
                        if (applyBlackout && blackData != null) {
                            p.sendBlockChange(bloc, blackData);
                        } else {
                            Block realBlock = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                            p.sendBlockChange(bloc, realBlock.getBlockData());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Reopens the player's current Waiting-Lobby dialog ONLY when gameplay input (tap/arm-swing/camera-look/sneak)
     * proves their GUI screen is closed — NEVER interrupts password typing while DialogScreen is open!
     */
    private void tryReopenWaitingDialogOnDismissedInput(Player p) {
        UUID u = p.getUniqueId();
        if (!waitingModeSelection.contains(u)) return;
        if (!getConfig().getBoolean("waiting-lobby.reopen-selector-if-closed", true)) return;
        if (!supportsNativeDialogs(p)) return;
        // Do not open before ForcePack RP finishes loading!
        if (!hasRp(p) && (rpFallbackTasks.containsKey(u) || rpDebounceTasks.containsKey(u))) return;

        long now = System.currentTimeMillis();
        long lastShown = lastDialogShownMs.getOrDefault(u, 0L);
        if (now - lastShown < 1400L) return;

        openCurrentWaitingStepDialog(p);
    }

    public void openCurrentWaitingStepDialog(Player p) {
        if (!p.isOnline()) return;
        UUID u = p.getUniqueId();
        if (sessionDeviceMode.get(u) == null) {
            openDeviceChoiceDialog(p);
        } else if (!isPlayerAuthenticated(p)) {
            openAuthBookDialog(p, null);
        } else {
            openModeSelectorDialog(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWaitingPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p && waitingModeSelection.contains(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWaitingPlayerMove(PlayerMoveEvent event) {
        Player p = event.getPlayer();
        UUID u = p.getUniqueId();
        if (!waitingModeSelection.contains(u)) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            Location anchor = waitingAnchorLoc.getOrDefault(u, from);
            Location locked = new Location(anchor.getWorld(), anchor.getX(), anchor.getY(), anchor.getZ(), to.getYaw(), to.getPitch());
            event.setTo(locked);
        }
        // Camera rotation > 3.5 deg only occurs when DialogScreen was dismissed (e.g. mobile Back key)!
        float dYaw = Math.abs(from.getYaw() - to.getYaw());
        float dPitch = Math.abs(from.getPitch() - to.getPitch());
        if (dYaw > 3.5f || dPitch > 3.5f) {
            tryReopenWaitingDialogOnDismissedInput(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWaitingPlayerTapSwing(PlayerAnimationEvent event) {
        if (waitingModeSelection.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            tryReopenWaitingDialogOnDismissedInput(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWaitingPlayerInteract(PlayerInteractEvent event) {
        if (waitingModeSelection.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            tryReopenWaitingDialogOnDismissedInput(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWaitingPlayerSneak(PlayerToggleSneakEvent event) {
        if (waitingModeSelection.contains(event.getPlayer().getUniqueId())) {
            tryReopenWaitingDialogOnDismissedInput(event.getPlayer());
        }
    }

    // ==========================================================================
    // STRICT RP-FIRST -> DEVICE CHOICE FIRST -> AUTH (CLEAN MOBILE vs BOOK PC) -> MODES!
    // ==========================================================================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        UUID u = p.getUniqueId();
        rpLoaded.remove(u);
        rpLoadedCount.remove(u);
        cancelRpTimers(u);
        sessionDeviceMode.remove(u);
        lastDialogShownMs.remove(u);
        postLoginHandled.remove(u);
        viewingSubAuthDialog.remove(u);
        failedAttempts.remove(u);

        enterWaitingLobbyOnJoin(p);

        if (!supportsNativeDialogs(p)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!p.isOnline()) return;
                if (isPlayerAuthenticated(p)) {
                    openModeSelectorDialog(p);
                } else {
                    p.sendMessage("§e[Nghiện SMP] §fVui lòng §a/login <mật_khẩu> §fhoặc §a/register <mk> <mk> §fđể chọn chế độ chơi!");
                }
            }, 20L);
            return;
        }

        long fallbackTicks = Math.max(80L, getConfig().getLong("rp-fallback-timeout-ticks", 260L));
        BukkitTask fbTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            rpFallbackTasks.remove(u);
            if (!p.isOnline() || rpLoaded.contains(u)) return;
            triggerPostRpEntryFlow(p);
        }, fallbackTicks);
        rpFallbackTasks.put(u, fbTask);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        Player p = event.getPlayer();
        UUID u = p.getUniqueId();
        PlayerResourcePackStatusEvent.Status st = event.getStatus();

        if (st == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
            rpLoaded.add(u);
            int count = rpLoadedCount.merge(u, 1, Integer::sum);
            int expectedPacks = Math.max(1, getConfig().getInt("expected-resource-packs", 2));
            long baseDelay = Math.max(4L, getConfig().getLong("rp-post-load-delay-ticks", 12L));
            long waitTicks = (count >= expectedPacks) ? baseDelay : (baseDelay + 14L);

            BukkitTask prevDebounce = rpDebounceTasks.remove(u);
            if (prevDebounce != null) prevDebounce.cancel();
            BukkitTask fb = rpFallbackTasks.remove(u);
            if (fb != null) fb.cancel();

            BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
                rpDebounceTasks.remove(u);
                if (!p.isOnline()) return;
                triggerPostRpEntryFlow(p);
            }, waitTicks);
            rpDebounceTasks.put(u, task);
        } else if (st == PlayerResourcePackStatusEvent.Status.DECLINED
                || st == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || st == PlayerResourcePackStatusEvent.Status.FAILED_RELOAD
                || st == PlayerResourcePackStatusEvent.Status.INVALID_URL) {
            if (!rpLoaded.contains(u) && !rpDebounceTasks.containsKey(u)) {
                BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
                    rpDebounceTasks.remove(u);
                    if (p.isOnline() && !rpLoaded.contains(u)) {
                        triggerPostRpEntryFlow(p);
                    }
                }, 20L);
                rpDebounceTasks.put(u, task);
            }
        }
    }

    /**
     * Step 1 right after ForcePack finishes loading:
     *  - Always asks Device Choice (Điện thoại vs Máy tính) FIRST before Login / Register!
     */
    private void triggerPostRpEntryFlow(Player p) {
        if (!p.isOnline()) return;
        ensureStayInWaitingLobby(p);
        if (!supportsNativeDialogs(p)) return;

        UUID u = p.getUniqueId();
        if (sessionDeviceMode.get(u) == null && getConfig().getBoolean("ask-device-before-auth", true)) {
            openDeviceChoiceDialog(p);
            return;
        }
        if (!isPlayerAuthenticated(p)) {
            if (!viewingSubAuthDialog.contains(u)) {
                openAuthBookDialog(p, null);
            }
        } else if (!postLoginHandled.contains(u)) {
            handleAuthenticatedTransition(p);
        }
    }

    public void handleAuthenticatedTransition(Player player) {
        UUID u = player.getUniqueId();
        if (!player.isOnline()) return;
        ensureStayInWaitingLobby(player);

        if (!hasRp(player) && supportsNativeDialogs(player) && rpFallbackTasks.containsKey(u)) {
            return;
        }
        if (rpDebounceTasks.containsKey(u)) {
            return;
        }
        // If AuthMe restored session automatically, still wait until player picks Điện thoại / Máy tính first!
        if (supportsNativeDialogs(player)
                && waitingModeSelection.contains(u)
                && sessionDeviceMode.get(u) == null
                && getConfig().getBoolean("ask-device-before-auth", true)) {
            openDeviceChoiceDialog(player);
            return;
        }

        if (postLoginHandled.add(u)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline()) {
                    openPostLoginScreens(player);
                }
            }, 4L);
        }
    }

    private void openPostLoginScreens(Player player) {
        if (!supportsNativeDialogs(player)) {
            player.sendMessage("§a[Nghiện SMP] §fĐăng nhập thành công! Gõ §e/chedo smp §fđể vào Sinh Tồn hoặc §e/chedo pvp §fđể vào Đấu Trường.");
            return;
        }
        if (getConfig().getBoolean("auto-open-modes-after-login", true)) {
            // Goes straight into Mobile Mode Selector or PC 3D Mode Selector based on pre-login Device Choice!
            openModeSelectorDialog(player);
        }
    }

    private void cancelRpTimers(UUID u) {
        BukkitTask d = rpDebounceTasks.remove(u);
        if (d != null) d.cancel();
        BukkitTask f = rpFallbackTasks.remove(u);
        if (f != null) f.cancel();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        UUID u = p.getUniqueId();
        if (!waitingModeSelection.contains(u)) {
            saveCurrentSurvivalLocIfApplicable(p);
        }
        detachNettyChatSilencer(p);
        cancelRpTimers(u);
        waitingModeSelection.remove(u);
        waitingAnchorLoc.remove(u);
        sessionDeviceMode.remove(u);
        suppressedKeyedBossBars.remove(u);
        lastDialogShownMs.remove(u);
        rpLoaded.remove(u);
        rpLoadedCount.remove(u);
        postLoginHandled.remove(u);
        viewingSubAuthDialog.remove(u);
        fallbackAuthed.remove(u);
        failedAttempts.remove(u);
        lastCombatMs.remove(u);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombatDamage(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player victim && event.getDamager() instanceof Player attacker) {
            if (!victim.getUniqueId().equals(attacker.getUniqueId())) {
                long now = System.currentTimeMillis();
                lastCombatMs.put(victim.getUniqueId(), now);
                lastCombatMs.put(attacker.getUniqueId(), now);
            }
        }
    }

    // ==========================================================================
    // UI SPRITE & CLIENT-FONT-RESPECTING TEXT COMPONENT BUILDERS
    // ==========================================================================

    private static Component uiSprite(String glyph) {
        return Component.text(glyph)
                .font(UI_FONT)
                .color(COL_WHITE)
                .shadowColor(NO_SHADOW)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, false);
    }

    private static Component btnText(String text, int hexColor) {
        return Component.text(text)
                .color(TextColor.color(hexColor))
                .decoration(TextDecoration.BOLD, false)
                .decoration(TextDecoration.ITALIC, false);
    }

    private static Component bookInk(String text, int hexColor, boolean bold) {
        return Component.text(text)
                .color(TextColor.color(hexColor))
                .shadowColor(NO_SHADOW)
                .decoration(TextDecoration.BOLD, bold)
                .decoration(TextDecoration.ITALIC, false);
    }

    private static Component styledText(String text, int hexColor, boolean bold) {
        return Component.text(text)
                .color(TextColor.color(hexColor))
                .decoration(TextDecoration.BOLD, bold)
                .decoration(TextDecoration.ITALIC, false);
    }

    private static Component uiSpaces(int px) {
        if (px <= 0) return Component.empty();
        StringBuilder sb = new StringBuilder();
        int rem = px;
        int[] vals = {128, 64, 32, 16, 8, 4, 2, 1};
        char[] chs = {'\uF82C', '\uF82B', '\uF82A', '\uF829', '\uF828', '\uF824', '\uF822', '\uF821'};
        for (int i = 0; i < vals.length; i++) {
            while (rem >= vals[i]) {
                sb.append(chs[i]);
                rem -= vals[i];
            }
        }
        return Component.text(sb.toString()).font(UI_FONT).shadowColor(NO_SHADOW);
    }

    private Component buildOnlineAndPingStatusLine(Player player) {
        int totalOnline = Math.max(1, Bukkit.getOnlinePlayers().size());
        int ping = 0;
        try {
            ping = Math.max(0, player.getPing());
        } catch (Throwable ignored) {}
        int pingCol = (ping <= 80) ? 0x4ade80 : (ping <= 160) ? 0xfbbf24 : 0xf87171;

        return btnText("Trực tuyến: ", 0x9ca3af)
                .append(btnText(totalOnline + " người", 0x4ade80))
                .append(btnText("  •  Ping: ", 0x9ca3af))
                .append(btnText(ping + "ms", pingCol));
    }

    public static int measureMcPixels(String s, boolean bold) {
        int w = 0;
        int extra = bold ? 1 : 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int cw;
            if (c == 'i' || c == '!' || c == '.' || c == ':' || c == ';' || c == '|' || c == '\''
                    || c == 'ì' || c == 'í' || c == 'ỉ' || c == 'ĩ' || c == 'ị') {
                cw = 2;
            } else if (c == 'l' || c == '`') {
                cw = 3;
            } else if (c == ' ' || c == 't' || c == 'I' || c == '[' || c == ']') {
                cw = 4;
            } else if (c == 'f' || c == 'k' || c == '(' || c == ')' || c == '<' || c == '>') {
                cw = 5;
            } else {
                cw = 6;
            }
            w += cw + extra;
        }
        return w;
    }

    // ==========================================================================
    // SCREEN 0 (PRE-LOGIN): DEVICE SELECTOR (ĐIỆN THOẠI vs MÁY TÍNH)
    // ==========================================================================

    /**
     * Shown FIRST right after Resource Pack loads (before Login / Register)!
     *  - Điện thoại -> Opens Clean Frameless Login/Register (NO book image!) -> Simple Button Mode Menu.
     *  - Máy tính   -> Opens Royal Book Login/Register (\uE200 / \uE202) -> Hoplite 3D Mode Menu.
     */
    public void openDeviceChoiceDialog(Player player) {
        if (!supportsNativeDialogs(player)) {
            if (isPlayerAuthenticated(player)) openModeSelectorDialog(player);
            return;
        }

        boolean inWaitingLobby = waitingModeSelection.contains(player.getUniqueId());
        boolean authed = isPlayerAuthenticated(player);

        Component body = styledText("Chào " + player.getName() + "! Bạn đang chơi trên thiết bị nào?", 0xe5e7eb, false)
                .append(Component.newline())
                .append(styledText("Chọn thiết bị để mở giao diện " + (authed ? "chế độ chơi" : "đăng nhập & chọn chế độ") + " phù hợp nhất:", 0x9ca3af, false));

        ActionButton btnMobile = ActionButton.builder(btnText("Điện thoại  •  Giao diện gọn nhẹ, mượt", 0x4ade80))
                .width(240)
                .tooltip(btnText("Khung đăng nhập & chọn chế độ dạng nút bấm gọn sạch, không có hình sách, không lỗi cảm ứng", 0x86efac))
                .action(DialogAction.customClick((v, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> {
                            setChosenDeviceMode(p, DEVICE_MOBILE);
                            proceedAfterDeviceSelected(p);
                        });
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton btnPc = ActionButton.builder(btnText("Máy tính  •  Giao diện Sách & Khung 3D", 0x7dd3fc))
                .width(240)
                .tooltip(btnText("Hiện đầy đủ Sách Đăng Nhập Hoàng Gia & Khung Chọn Chế Độ ảnh 3D", 0xbae6fd))
                .action(DialogAction.customClick((v, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> {
                            setChosenDeviceMode(p, DEVICE_PC);
                            proceedAfterDeviceSelected(p);
                        });
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton bottomBtn = buildModeSelectorBottomButton(!authed || inWaitingLobby, 150);

        DialogBase base = DialogBase.builder(btnText("Nghiện SMP  •  Chọn thiết bị", 0x4ade80))
                .canCloseWithEscape(authed && !inWaitingLobby)
                .pause(false)
                .afterAction((!authed || inWaitingLobby) ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE)
                .body(List.of(DialogBody.plainMessage(body, 360)))
                .build();

        playSoundSafe(player, "ui.button.click", 0.75f, 1.2f);
        showTrackedDialog(player, Dialog.create(f -> f.empty()
                .base(base)
                .type(DialogType.multiAction(List.of(btnMobile, btnPc), bottomBtn, 1))));
    }

    private void proceedAfterDeviceSelected(Player p) {
        if (!isPlayerAuthenticated(p)) {
            openAuthBookDialog(p, null);
        } else {
            postLoginHandled.add(p.getUniqueId());
            openModeSelectorDialog(p);
        }
    }

    // ==========================================================================
    // SCREEN 1A & 1B: AUTHENTICATION (MOBILE FRAMELESS CLEAN UI vs PC ROYAL BOOK UI)
    // ==========================================================================

    public void openAuthBookDialog(Player player, String errorMsg) {
        if (isAccountRegistered(player)) {
            openLoginBookDialog(player, errorMsg, false);
        } else {
            openRegisterBookDialog(player, errorMsg, false);
        }
    }

    /**
     * LOGIN DIALOG:
     *  - PC (shouldUsePcBookUi == true): Renders Extended Royal Navy Book (\uE200, 164px) + 232px flush input & buttons.
     *  - Mobile (shouldUsePcBookUi == false): Renders clean, frameless native dialog WITHOUT book image (\uE200),
     *    plus a quick button to switch device if tapped by mistake!
     */
    public void openLoginBookDialog(Player player, String errorMsg, boolean previewMode) {
        viewingSubAuthDialog.remove(player.getUniqueId());
        boolean useBook = shouldUsePcBookUi(player);

        Component title = useBook
                ? Component.text(" ")
                : btnText("Nghiện SMP  •  Đăng nhập", 0x4ade80);

        Component bodyComp;
        if (useBook) {
            Component line4 = bookInk("Tài khoản: ", 0x4a332d, false)
                    .append(bookInk(player.getName(), 0x1e3a6e, false));
            Component line5 = (errorMsg != null && !errorMsg.isEmpty())
                    ? bookInk(errorMsg, 0xb91c1c, false)
                    : bookInk("Chào mừng trở lại! Nhập mật khẩu rồi bấm Đăng nhập.", 0x4a332d, false);

            bodyComp = Component.empty()
                    .append(uiSprite("\uE200")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(line4).append(Component.newline())
                    .append(line5);
        } else {
            Component greet = styledText("Tài khoản: ", 0xd1d5db, false)
                    .append(styledText(player.getName(), 0xfef08a, false));
            Component sub = (errorMsg != null && !errorMsg.isEmpty())
                    ? styledText(errorMsg, 0xf87171, false)
                    : styledText("Nhập mật khẩu bên dưới rồi bấm Đăng nhập:", 0x9ca3af, false);
            bodyComp = greet.append(Component.newline()).append(sub);
        }

        Component inputLabel = useBook
                ? bookInk("Mật khẩu", 0xb4691e, false)
                : btnText("Mật khẩu", 0xe5e7eb);

        DialogInput passInput = DialogInput.text("password", 232, inputLabel, true, "", 32, null);

        ActionButton btnLogin = ActionButton.builder(btnText("Đăng nhập", 0x4ade80))
                .width(114)
                .tooltip(btnText("Bấm để xác nhận mật khẩu đăng nhập", 0x86efac))
                .action(DialogAction.customClick((view, aud) -> {
                    if (!(aud instanceof Player p) || !p.isOnline()) return;
                    Bukkit.getScheduler().runTask(this, () -> {
                        if (previewMode && isPlayerAuthenticated(p)) {
                            p.closeDialog();
                            openModeSelectorDialog(p);
                            return;
                        }
                        String typed = readInputText(view, "password");
                        if (typed.isEmpty()) {
                            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                            openLoginBookDialog(p, "Vui lòng nhập mật khẩu trước khi bấm Đăng nhập!", previewMode);
                            return;
                        }
                        if (verifyPassword(p, typed)) {
                            p.closeDialog();
                            performLoginSuccess(p);
                        } else {
                            int tries = failedAttempts.merge(p.getUniqueId(), 1, Integer::sum);
                            playSoundSafe(p, "entity.villager.no", 1.0f, 0.85f);
                            if (tries >= 5) {
                                p.kick(btnText("Bạn đã nhập sai mật khẩu quá 5 lần! Vui lòng thử lại.", 0xf87171));
                            } else {
                                openLoginBookDialog(p, "Sai mật khẩu (" + tries + "/5)! Vui lòng kiểm tra lại.", previewMode);
                            }
                        }
                    });
                }, callbackOpts(1)))
                .build();

        ActionButton btnForgot = ActionButton.builder(btnText("Quên MK?", 0xfef08a))
                .width(114)
                .tooltip(btnText("Xem hướng dẫn lấy lại mật khẩu qua Discord / Admin", 0xfde68a))
                .action(DialogAction.customClick((view, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> openForgotPassDialog(p, previewMode));
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton btnChange = ActionButton.builder(btnText("Đổi MK", 0x7dd3fc))
                .width(114)
                .tooltip(btnText("Đổi sang mật khẩu mới", 0xbae6fd))
                .action(DialogAction.customClick((view, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> openChangePassBookDialog(p, null, previewMode));
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton btnQuit = ActionButton.builder(btnText(previewMode ? "Đóng" : "Thoát", 0xfca5a5))
                .width(114)
                .action(DialogAction.customClick((view, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> {
                            if (previewMode && isPlayerAuthenticated(p)) {
                                p.closeDialog();
                            } else {
                                p.kick(btnText("Hẹn gặp lại bạn tại Nghiện SMP!", 0xfef08a));
                            }
                        });
                    }
                }, callbackOpts(1)))
                .build();

        List<ActionButton> buttons = new ArrayList<>(List.of(btnLogin, btnForgot, btnChange, btnQuit));
        if (!useBook && hasRp(player)) {
            // On Mobile clean login, allow switching back to PC Book UI if tapped Mobile by mistake
            ActionButton btnSwitchPc = ActionButton.builder(btnText("Đổi sang giao diện Máy tính (Sách)", 0xd1d5db))
                    .width(232)
                    .action(DialogAction.customClick((view, aud) -> {
                        if (aud instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () -> {
                                setChosenDeviceMode(p, DEVICE_PC);
                                openLoginBookDialog(p, null, previewMode);
                            });
                        }
                    }, callbackOpts(1)))
                    .build();
            buttons.add(btnSwitchPc);
        }

        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(previewMode)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(bodyComp, useBook ? 520 : 340)))
                .inputs(List.of(passInput))
                .build();

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.multiAction(buttons, null, 2)));

        showTrackedDialog(player, dialog);
    }

    /**
     * REGISTER DIALOG:
     *  - PC (shouldUsePcBookUi == true): Renders Extended Emerald-Jade Royal Book (\uE202, 180px).
     *  - Mobile (shouldUsePcBookUi == false): Renders clean, frameless native dialog WITHOUT book image (\uE202)!
     */
    public void openRegisterBookDialog(Player player, String errorMsg) {
        openRegisterBookDialog(player, errorMsg, false);
    }

    public void openRegisterBookDialog(Player player, String errorMsg, boolean previewMode) {
        viewingSubAuthDialog.remove(player.getUniqueId());
        boolean useBook = shouldUsePcBookUi(player);

        Component title = useBook ? Component.text(" ") : btnText("Nghiện SMP  •  Đăng ký tài khoản", 0x4ade80);
        Component bodyComp;
        if (useBook) {
            Component line4 = bookInk("Tân thủ: ", 0x3b2f26, false)
                    .append(bookInk(player.getName(), 0x15803d, false))
                    .append(bookInk("  •  Đăng ký tài khoản", 0xb46914, false));
            Component line5 = (errorMsg != null && !errorMsg.isEmpty())
                    ? bookInk(errorMsg, 0xb91c1c, false)
                    : bookInk("Tạo mật khẩu 5-24 ký tự, nhập 2 ô giống nhau để vào chơi!", 0x3b2f26, false);
            bodyComp = Component.empty()
                    .append(uiSprite("\uE202")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(line4).append(Component.newline())
                    .append(line5);
        } else {
            bodyComp = styledText("Tân thủ: ", 0xd1d5db, false)
                    .append(styledText(player.getName(), 0x4ade80, false))
                    .append(Component.newline())
                    .append(styledText(errorMsg != null ? errorMsg : "Tạo mật khẩu 5-24 ký tự, nhập 2 ô giống nhau:",
                            errorMsg != null ? 0xf87171 : 0x9ca3af, false));
        }

        Component lbl1 = useBook ? bookInk("Mật khẩu mới", 0x15803d, false) : btnText("Mật khẩu mới (5-24 ký tự)", 0xe5e7eb);
        Component lbl2 = useBook ? bookInk("Nhập lại mật khẩu", 0xb46914, false) : btnText("Nhập lại mật khẩu", 0xe5e7eb);

        DialogInput in1 = DialogInput.text("pass1", 232, lbl1, true, "", 24, null);
        DialogInput in2 = DialogInput.text("pass2", 232, lbl2, true, "", 24, null);

        ActionButton btnReg = ActionButton.builder(btnText("Tạo tài khoản", 0x4ade80))
                .width(132)
                .tooltip(btnText("Đăng ký tài khoản và tiếp tục chọn chế độ chơi", 0x86efac))
                .action(DialogAction.customClick((view, aud) -> {
                    if (!(aud instanceof Player p) || !p.isOnline()) return;
                    Bukkit.getScheduler().runTask(this, () -> {
                        if (previewMode && isPlayerAuthenticated(p)) {
                            p.closeDialog();
                            openModeSelectorDialog(p);
                            return;
                        }
                        String p1 = readInputText(view, "pass1");
                        String p2 = readInputText(view, "pass2");
                        if (p1.length() < 5 || p1.length() > 24 || p1.contains(" ")) {
                            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                            openRegisterBookDialog(p, "Mật khẩu phải từ 5-24 ký tự và không có dấu cách!", previewMode);
                            return;
                        }
                        if (!p1.equals(p2)) {
                            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                            openRegisterBookDialog(p, "Hai ô mật khẩu chưa khớp nhau! Hãy nhập lại.", previewMode);
                            return;
                        }
                        p.closeDialog();
                        performRegisterSuccess(p, p1);
                    });
                }, callbackOpts(1)))
                .build();

        ActionButton btnQuit = ActionButton.builder(btnText(previewMode ? "Đóng" : "Thoát", 0xfca5a5))
                .width(96)
                .action(DialogAction.customClick((view, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> {
                            if (previewMode && isPlayerAuthenticated(p)) {
                                p.closeDialog();
                            } else {
                                p.kick(btnText("Hẹn gặp lại tại Nghiện SMP!", 0xfef08a));
                            }
                        });
                    }
                }, callbackOpts(1)))
                .build();

        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(previewMode)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(bodyComp, useBook ? 520 : 340)))
                .inputs(List.of(in1, in2))
                .build();

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.multiAction(List.of(btnReg, btnQuit), null, 2)));
        showTrackedDialog(player, dialog);
    }

    public void openChangePassBookDialog(Player player, String statusMsg, boolean fromPreview) {
        viewingSubAuthDialog.add(player.getUniqueId());
        boolean useBook = shouldUsePcBookUi(player);
        boolean authed = isPlayerAuthenticated(player) && !fromPreview;

        Component title = useBook ? Component.text(" ") : btnText("Nghiện SMP  •  Đổi mật khẩu", 0x38bdf8);
        Component bodyComp;
        if (useBook) {
            Component l4 = bookInk("Đổi mật khẩu: ", 0x4a332d, false)
                    .append(bookInk(player.getName(), 0x1e3a6e, false));
            Component l5 = bookInk(statusMsg != null ? statusMsg : "Nhập mật khẩu hiện tại và mật khẩu mới (5-24 ký tự).",
                    statusMsg != null ? 0xb91c1c : 0x4a332d, false);
            bodyComp = Component.empty()
                    .append(uiSprite("\uE201")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(Component.text(" ")).append(Component.newline())
                    .append(l4).append(Component.newline())
                    .append(l5);
        } else {
            bodyComp = styledText("Tài khoản: " + player.getName(), 0x7dd3fc, false)
                    .append(Component.newline())
                    .append(styledText(statusMsg != null ? statusMsg : "Nhập mật khẩu cũ và mật khẩu mới (5-24 ký tự):",
                            statusMsg != null ? 0xf87171 : 0xd1d5db, false));
        }

        Component lblOld = useBook ? bookInk("Mật khẩu hiện tại", 0xb4691e, false) : btnText("Mật khẩu hiện tại", 0xe5e7eb);
        Component lblNew = useBook ? bookInk("Mật khẩu mới (5-24 ký tự)", 0xb4691e, false) : btnText("Mật khẩu mới (5-24 ký tự)", 0xe5e7eb);

        DialogInput inOld = DialogInput.text("old_pass", 232, lblOld, true, "", 32, null);
        DialogInput inNew = DialogInput.text("new_pass", 232, lblNew, true, "", 24, null);

        ActionButton btnSave = ActionButton.builder(btnText("Lưu mật khẩu", 0x4ade80))
                .width(120)
                .action(DialogAction.customClick((view, aud) -> {
                    if (!(aud instanceof Player p) || !p.isOnline()) return;
                    Bukkit.getScheduler().runTask(this, () -> {
                        String oldP = readInputText(view, "old_pass");
                        String newP = readInputText(view, "new_pass");
                        if (!verifyPassword(p, oldP)) {
                            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                            openChangePassBookDialog(p, "Mật khẩu hiện tại không đúng!", fromPreview);
                            return;
                        }
                        if (newP.length() < 5 || newP.length() > 24 || newP.contains(" ")) {
                            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                            openChangePassBookDialog(p, "Mật khẩu mới phải từ 5-24 ký tự (không dấu cách)!", fromPreview);
                            return;
                        }
                        performPasswordUpdate(p, newP);
                        playSoundSafe(p, "entity.player.levelup", 0.9f, 1.4f);
                        viewingSubAuthDialog.remove(p.getUniqueId());
                        if (isPlayerAuthenticated(p) && !fromPreview) {
                            if (waitingModeSelection.contains(p.getUniqueId())) {
                                openModeSelectorDialog(p);
                            } else {
                                p.closeDialog();
                            }
                            p.sendMessage("§a[Nghiện SMP] §fĐã đổi mật khẩu mới thành công!");
                        } else {
                            openLoginBookDialog(p, "Đã đổi MK thành công! Hãy đăng nhập bằng MK mới.", fromPreview);
                        }
                    });
                }, callbackOpts(1)))
                .build();

        ActionButton btnBack = ActionButton.builder(btnText("Quay lại", 0xfef08a))
                .width(108)
                .action(DialogAction.customClick((view, aud) -> {
                    if (!(aud instanceof Player p) || !p.isOnline()) return;
                    Bukkit.getScheduler().runTask(this, () -> {
                        viewingSubAuthDialog.remove(p.getUniqueId());
                        if (authed) {
                            openModeSelectorDialog(p);
                        } else {
                            openLoginBookDialog(p, null, fromPreview);
                        }
                    });
                }, callbackOpts(1)))
                .build();

        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(authed && !waitingModeSelection.contains(player.getUniqueId()))
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(bodyComp, useBook ? 520 : 340)))
                .inputs(List.of(inOld, inNew))
                .build();

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.multiAction(List.of(btnSave, btnBack), null, 2)));
        showTrackedDialog(player, dialog);
    }

    public void openForgotPassDialog(Player player, boolean fromPreview) {
        viewingSubAuthDialog.add(player.getUniqueId());
        String support = getConfig().getString("discord-support", "discord.gg/nghiensmp (hoặc liên hệ Admin HoangHaoHanx)");
        Component body = styledText("Hỗ trợ lấy lại mật khẩu", 0xfbbf24, false)
                .append(Component.newline()).append(Component.newline())
                .append(styledText("Tài khoản: ", 0xd1d5db, false)).append(styledText(player.getName(), 0x38bdf8, false))
                .append(Component.newline())
                .append(styledText("Liên hệ hỗ trợ cấp lại MK tại: ", 0xd1d5db, false))
                .append(Component.newline())
                .append(styledText(support, 0x4ade80, false));

        ActionButton btnBack = ActionButton.builder(btnText("« Quay lại đăng nhập", 0xfef08a))
                .width(180)
                .action(DialogAction.customClick((view, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> openLoginBookDialog(p, null, fromPreview));
                    }
                }, callbackOpts(1)))
                .build();

        DialogBase base = DialogBase.builder(btnText("Quên mật khẩu", 0xfbbf24))
                .canCloseWithEscape(false)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(body, 360)))
                .build();

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.notice(btnBack)));
        showTrackedDialog(player, dialog);
    }

    // ==========================================================================
    // SCREEN 2A & 2B: MODE SELECTOR (MOBILE SIMPLE BUTTONS vs PC 3D HOPLITE)
    // ==========================================================================

    public void openModeSelectorDialog(Player player) {
        if (!isPlayerAuthenticated(player)) {
            if (getChosenDeviceMode(player) == null && getConfig().getBoolean("ask-device-before-auth", true)) {
                openDeviceChoiceDialog(player);
            } else {
                openAuthBookDialog(player, null);
            }
            return;
        }
        if (!supportsNativeDialogs(player)) {
            player.sendMessage("§6§l=== CHỌN CHẾ ĐỘ NGHIỆN SMP ===");
            player.sendMessage("§a1. Sinh Tồn SMP §7- Gõ §e/chedo smp");
            player.sendMessage("§62. Đấu Trường PvP §7- Gõ §e/chedo pvp");
            player.sendMessage("§b3. Bắn Súng 3D §7- Gõ §e/chedo fps");
            return;
        }

        String dev = getChosenDeviceMode(player);
        if (dev == null) {
            openDeviceChoiceDialog(player);
            return;
        }
        if (DEVICE_MOBILE.equalsIgnoreCase(dev)) {
            openMobileModeSelectorDialog(player);
        } else {
            openPcHopliteModeSelectorDialog(player);
        }
    }

    /**
     * MOBILE MODE SELECTOR:
     *  - Live Online + Ping (ms) status bar
     *  - Simple, fast native ActionButtons in player's own pixel font (zero ClickEvent bitmap glitches!)
     *  - Quick 'Đổi mật khẩu' button when opened mid-game via /menu or /chedo!
     */
    public void openMobileModeSelectorDialog(Player player) {
        if (!isPlayerAuthenticated(player)) {
            openAuthBookDialog(player, null);
            return;
        }

        boolean inWaitingLobby = waitingModeSelection.contains(player.getUniqueId());
        int smpCount = countSmpPlayers();
        int pvpCount = countWorldPlayers(getConfig().getString("modes.pvp.world", "arena"));
        boolean fpsSoon = getConfig().getBoolean("modes.fps.coming-soon", true);
        int fpsCount = countWorldPlayers(getConfig().getString("modes.fps.world", "fps"));

        ActionButton b1 = ActionButton.builder(
                        btnText("Sinh Tồn SMP", 0x4ade80)
                                .append(btnText("  •  " + smpCount + " đang chơi", 0xfef08a)))
                .width(240)
                .tooltip(btnText("Khám phá thế giới, Cướp Ngân Hàng & 367 Vũ Khí", 0x86efac))
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> joinModeSmp(p));
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton b2 = ActionButton.builder(
                        btnText("Đấu Trường PvP", 0xfbbf24)
                                .append(btnText("  •  " + pvpCount + " đang chơi", 0x86efac)))
                .width(240)
                .tooltip(btnText("Solo 1v1 & Chiến đấu tự do", 0xfde68a))
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> joinModePvp(p));
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton b3 = ActionButton.builder(
                        btnText("Bắn Súng 3D", 0x7dd3fc)
                                .append(btnText("  •  " + (fpsSoon ? "Sắp ra mắt" : (fpsCount + " đang chơi")),
                                        fpsSoon ? 0xd1d5db : 0x4ade80)))
                .width(240)
                .tooltip(btnText("Đấu trường súng chiến thuật 3D", 0xbae6fd))
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> joinModeFps(p));
                    }
                }, callbackOpts(1)))
                .build();

        ActionButton btnSwitchPc = ActionButton.builder(btnText("Đổi sang giao diện Máy tính", 0xd1d5db))
                .width(240)
                .tooltip(btnText("Chuyển sang khung chọn chế độ ảnh 3D dành cho máy tính", 0xe5e7eb))
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> {
                            setChosenDeviceMode(p, DEVICE_PC);
                            openPcHopliteModeSelectorDialog(p);
                        });
                    }
                }, callbackOpts(1)))
                .build();

        List<ActionButton> actions = new ArrayList<>(List.of(b1, b2, b3));
        if (!inWaitingLobby) {
            // Quick Change-Password shortcut when player opens /menu or /chedo mid-game!
            ActionButton btnQuickPass = ActionButton.builder(btnText("Đổi mật khẩu tài khoản", 0x93c5fd))
                    .width(240)
                    .tooltip(btnText("Mở nhanh bảng đổi mật khẩu tài khoản", 0xbae6fd))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () -> openChangePassBookDialog(p, null, false));
                        }
                    }, callbackOpts(1)))
                    .build();
            actions.add(btnQuickPass);
        }
        actions.add(btnSwitchPc);

        ActionButton bottomBtn = buildModeSelectorBottomButton(inWaitingLobby, 150);

        Component body = buildOnlineAndPingStatusLine(player)
                .append(Component.newline())
                .append(styledText("Chọn chế độ bạn muốn vào chơi:", 0xe5e7eb, false));

        DialogBase base = DialogBase.builder(btnText("Nghiện SMP  •  Chọn chế độ", 0x4ade80))
                .canCloseWithEscape(!inWaitingLobby)
                .pause(false)
                .afterAction(inWaitingLobby ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE)
                .body(List.of(DialogBody.plainMessage(body, 340)))
                .build();

        playSoundSafe(player, "ui.button.click", 0.75f, 1.2f);
        showTrackedDialog(player, Dialog.create(f -> f.empty()
                .base(base)
                .type(DialogType.multiAction(actions, bottomBtn, 1))));
    }

    /**
     * PC MODE SELECTOR: Full Hoplite 3D Mode Selector (\uE210 Contraband Vial Backdrop + \uE211..\uE213 3D Cards)
     *  - Line 16 (inside bottom 9px obsidian footer bar of \uE210) displays live 'Trực tuyến: X người • Ping: Yms'
     *  - Mid-game '/menu' displays 3 flush bottom buttons (110+4+110+4+110 = 338px): [ Đổi mật khẩu ] [ Giao diện ĐT ] [ Đóng ]!
     */
    public void openPcHopliteModeSelectorDialog(Player player) {
        if (!isPlayerAuthenticated(player)) {
            openAuthBookDialog(player, null);
            return;
        }
        if (!hasRp(player)) {
            openMobileModeSelectorDialog(player);
            return;
        }

        boolean inWaitingLobby = waitingModeSelection.contains(player.getUniqueId());
        int smpCount = countSmpPlayers();
        int pvpCount = countWorldPlayers(getConfig().getString("modes.pvp.world", "arena"));
        boolean fpsSoon = getConfig().getBoolean("modes.fps.coming-soon", true);
        int fpsCount = countWorldPlayers(getConfig().getString("modes.fps.world", "fps"));

        Component headerBlock = Component.empty()
                .append(uiSprite("\uE210")).append(Component.newline())
                .append(Component.text(" ")).append(Component.newline())
                .append(Component.text(" "));

        Component card1Block = buildHopliteCardLines(
                "\uE211",
                smpCount + " đang chơi!", 0x4ade80, true,
                btnText("» Bấm để vào Sinh Tồn SMP (Khám phá, Cướp Bank & 367 Vũ Khí)", 0x4ade80),
                this::joinModeSmp
        );

        Component card2Block = buildHopliteCardLines(
                "\uE212",
                pvpCount + " đang chơi!", 0x4ade80, true,
                btnText("» Bấm để vào Đấu Trường PvP (Chiến đấu & Solo tự do)", 0xfbbf24),
                this::joinModePvp
        );

        Component card3Block = buildHopliteCardLines(
                "\uE213",
                fpsSoon ? null : (fpsCount + " đang chơi!"),
                0x4ade80,
                !fpsSoon,
                btnText(fpsSoon ? "» Xem thông tin Chế độ Bắn Súng Chiến Thuật 3D sắp khai mở!" : "» Bấm để vào Đấu Trường Bắn Súng 3D", 0x38bdf8),
                this::joinModeFps
        );

        // Line 16 sits at y = 135..144 GUI px right inside the lower obsidian bar of \uE210 (height 144px)!
        Component fullSelectorComp = Component.empty()
                .append(headerBlock).append(Component.newline())
                .append(card1Block).append(Component.newline())
                .append(card2Block).append(Component.newline())
                .append(card3Block).append(Component.newline())
                .append(buildOnlineAndPingStatusLine(player));

        List<ActionButton> bottomActions = new ArrayList<>();
        int cols;
        if (inWaitingLobby) {
            cols = 2;
            ActionButton btnSwitchMobile = ActionButton.builder(btnText("Giao diện Điện thoại", 0x86efac))
                    .width(140)
                    .tooltip(btnText("Chuyển sang nút bấm đơn giản dành cho điện thoại", 0xbbf7d0))
                    .action(DialogAction.customClick((v, aud) -> {
                        if (aud instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () -> {
                                setChosenDeviceMode(p, DEVICE_MOBILE);
                                openMobileModeSelectorDialog(p);
                            });
                        }
                    }, callbackOpts(1)))
                    .build();
            bottomActions.add(btnSwitchMobile);
            bottomActions.add(buildModeSelectorBottomButton(true, 140));
        } else {
            // Mid-game /menu: 3 flush buttons (110 + 4 + 110 + 4 + 110 = 338px, matching 340px cards!)
            cols = 3;
            ActionButton btnQuickPass = ActionButton.builder(btnText("Đổi mật khẩu", 0x93c5fd))
                    .width(110)
                    .tooltip(btnText("Mở nhanh Sách Đổi Mật Khẩu", 0xbae6fd))
                    .action(DialogAction.customClick((v, aud) -> {
                        if (aud instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () -> openChangePassBookDialog(p, null, false));
                        }
                    }, callbackOpts(1)))
                    .build();
            ActionButton btnSwitchMobile = ActionButton.builder(btnText("Giao diện ĐT", 0x86efac))
                    .width(110)
                    .tooltip(btnText("Chuyển sang giao diện nút bấm Điện thoại", 0xbbf7d0))
                    .action(DialogAction.customClick((v, aud) -> {
                        if (aud instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () -> {
                                setChosenDeviceMode(p, DEVICE_MOBILE);
                                openMobileModeSelectorDialog(p);
                            });
                        }
                    }, callbackOpts(1)))
                    .build();
            bottomActions.add(btnQuickPass);
            bottomActions.add(btnSwitchMobile);
            bottomActions.add(buildModeSelectorBottomButton(false, 110));
        }

        DialogBase base = DialogBase.builder(Component.text(" "))
                .canCloseWithEscape(!inWaitingLobby)
                .pause(false)
                .afterAction(inWaitingLobby ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE)
                .body(List.of(DialogBody.plainMessage(fullSelectorComp, 620)))
                .build();

        final int finalCols = cols;
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.multiAction(bottomActions, null, finalCols)));

        playSoundSafe(player, "ui.button.click", 0.75f, 1.2f);
        showTrackedDialog(player, dialog);
    }

    private ActionButton buildModeSelectorBottomButton(boolean inWaitingLobby, int width) {
        if (inWaitingLobby) {
            return ActionButton.builder(btnText("Ngắt kết nối", 0xfca5a5))
                    .width(width)
                    .tooltip(btnText("Rời khỏi máy chủ Nghiện SMP", 0xfecaca))
                    .action(DialogAction.customClick((v, aud) -> {
                        if (aud instanceof Player p && p.isOnline()) {
                            Bukkit.getScheduler().runTask(this, () ->
                                    p.kick(btnText("Hẹn gặp lại bạn tại Nghiện SMP!", 0xfef08a)));
                        }
                    }, callbackOpts(1)))
                    .build();
        }
        return ActionButton.builder(btnText("Đóng", 0xFFFFFF))
                .width(width)
                .action(DialogAction.customClick((v, aud) -> {
                    if (aud instanceof Player p && p.isOnline()) {
                        Bukkit.getScheduler().runTask(this, p::closeDialog);
                    }
                }, callbackOpts(1)))
                .build();
    }

    private Component buildHopliteCardLines(
            String cardGlyph, String dynamicStatus, int statusHex, boolean hasDynamicStatus,
            Component hoverTip, Consumer<Player> onSelect) {

        ClickEvent<?> click = ClickEvent.callback(aud -> {
            if (aud instanceof Player p && p.isOnline()) {
                Bukkit.getScheduler().runTask(this, () -> onSelect.accept(p));
            }
        }, callbackOpts(ClickCallback.UNLIMITED_USES));

        Component row2;
        if (hasDynamicStatus && dynamicStatus != null) {
            int textW = measureMcPixels(dynamicStatus, false);
            int leftPad = Math.max(180, Math.min(334 - textW, 286 - textW / 2));
            int rightPad = Math.max(2, 340 - leftPad - textW);
            row2 = Component.empty()
                    .append(uiSpaces(leftPad))
                    .append(btnText(dynamicStatus, statusHex))
                    .append(uiSpaces(rightPad));
        } else {
            row2 = uiSprite("\uE21F");
        }

        return Component.empty()
                .append(uiSprite(cardGlyph)).append(Component.newline())
                .append(row2).append(Component.newline())
                .append(uiSprite("\uE21F")).append(Component.newline())
                .append(uiSprite("\uE21F"))
                .clickEvent(click)
                .hoverEvent(hoverTip);
    }

    // ==========================================================================
    // MODE TELEPORTATION & WAITING LOBBY EXIT (RESTORES CHAT, SCOREBOARD & BOSSBAR!)
    // ==========================================================================

    private boolean canPlayerTeleportMode(Player p) {
        if (!p.isOp() && p.hasPermission("group.tunhan")) {
            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
            p.sendMessage("§c[Nhà Tù] §fBạn đang thụ án cải tạo, không thể chuyển chế độ lúc này!");
            return false;
        }
        if (!waitingModeSelection.contains(p.getUniqueId())) {
            Long lastHit = lastCombatMs.get(p.getUniqueId());
            if (lastHit != null && (System.currentTimeMillis() - lastHit) < 15000L) {
                long left = 15L - (System.currentTimeMillis() - lastHit) / 1000L;
                playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
                p.sendMessage("§c[PvP] §fĐang trong giao chiến! Chờ §e" + Math.max(1L, left) + "s §fnữa mới được chuyển chế độ.");
                return false;
            }
        }
        return true;
    }

    private boolean isSurvivalWorldName(String wn) {
        if (wn == null) return false;
        String clean = wn.toLowerCase(Locale.ROOT).replace("minecraft:", "");
        return clean.equals("world") || clean.equals("overworld")
                || clean.equals("world_nether") || clean.equals("the_nether")
                || clean.equals("world_the_end") || clean.equals("the_end");
    }

    private World findMainSurvivalWorld() {
        for (String cand : new String[]{"world", "overworld", "minecraft:overworld"}) {
            World w = Bukkit.getWorld(cand);
            if (w != null) return w;
        }
        for (World w : Bukkit.getWorlds()) {
            String n = w.getName().toLowerCase(Locale.ROOT);
            if (!n.contains("spawn") && !n.contains("arena") && !n.contains("nether") && !n.contains("end")) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    private World findWorldFlexible(String rawName) {
        if (rawName == null || rawName.isEmpty()) return null;
        World w = Bukkit.getWorld(rawName);
        if (w != null) return w;
        w = Bukkit.getWorld("minecraft:" + rawName);
        if (w != null) return w;
        for (World cand : Bukkit.getWorlds()) {
            String cn = cand.getName().toLowerCase(Locale.ROOT).replace("minecraft:", "");
            if (cn.equals(rawName.toLowerCase(Locale.ROOT))) return cand;
        }
        return null;
    }

    private void saveCurrentSurvivalLocIfApplicable(Player p) {
        World w = p.getWorld();
        if (w != null && isSurvivalWorldName(w.getName())) {
            Location loc = p.getLocation();
            String base = "last_smp." + p.getUniqueId();
            playerData.set(base + ".world", w.getName());
            playerData.set(base + ".x", loc.getX());
            playerData.set(base + ".y", loc.getY());
            playerData.set(base + ".z", loc.getZ());
            playerData.set(base + ".yaw", (double) loc.getYaw());
            playerData.set(base + ".pitch", (double) loc.getPitch());
            savePlayerData();
        }
    }

    private Location getSavedSurvivalLoc(UUID u) {
        String base = "last_smp." + u;
        String wn = playerData.getString(base + ".world", null);
        if (wn == null) return null;
        World w = findWorldFlexible(wn);
        if (w == null) return null;
        return new Location(
                w,
                playerData.getDouble(base + ".x"),
                playerData.getDouble(base + ".y"),
                playerData.getDouble(base + ".z"),
                (float) playerData.getDouble(base + ".yaw"),
                (float) playerData.getDouble(base + ".pitch")
        );
    }

    private void joinModeSmp(Player p) {
        if (!canPlayerTeleportMode(p)) return;
        boolean wasInWaitingLobby = waitingModeSelection.contains(p.getUniqueId());
        p.closeDialog();

        if (!wasInWaitingLobby && p.getWorld() != null && isSurvivalWorldName(p.getWorld().getName())) {
            playSoundSafe(p, "ui.button.click", 0.9f, 1.25f);
            if (getConfig().getBoolean("modes.smp.open-rtp-when-already-in-smp", true)) {
                p.performCommand("rtp");
            } else {
                p.sendMessage("§a[Nghiện SMP] §fBạn đang ở thế giới §eSinh Tồn SMP§f! Gõ §a/rtp §fđể dịch chuyển ngẫu nhiên hoặc §6/cuop §fđể Cướp Ngân Hàng.");
            }
            return;
        }

        Location saved = getSavedSurvivalLoc(p.getUniqueId());
        if (saved != null) {
            exitWaitingLobbyState(p);
            p.teleport(saved);
            restoreGameplayHud(p);
            playSoundSafe(p, "entity.enderman.teleport", 0.9f, 1.15f);
            p.sendActionBar(btnText("✔ Đã vào chế độ Sinh Tồn SMP! (Gõ /rtp để bay ngẫu nhiên • /menu để đổi chế độ)", 0x4ade80));
            return;
        }

        World smpW = findMainSurvivalWorld();
        if (smpW != null) {
            exitWaitingLobbyState(p);
            p.teleport(smpW.getSpawnLocation());
            restoreGameplayHud(p);
            playSoundSafe(p, "entity.enderman.teleport", 0.9f, 1.15f);
            p.sendMessage("§a[Nghiện SMP] §fChào mừng đến với §a§lSINH TỒN SMP§f! Gõ §e/rtp §fđể khám phá thế giới, §6/cuop §fđể Cướp Ngân Hàng, §b/shopvukhi §fđể sắm 367 Thần Khí!");
        }
    }

    private void joinModePvp(Player p) {
        if (!canPlayerTeleportMode(p)) return;

        String arenaName = getConfig().getString("modes.pvp.world", "arena");
        World arenaW = findWorldFlexible(arenaName);
        if (arenaW == null) {
            playSoundSafe(p, "entity.villager.no", 1.0f, 1.0f);
            p.sendMessage("§c[Đấu Trường] §fKhông tìm thấy thế giới Đấu Trường (" + arenaName + ")!");
            return;
        }

        if (!waitingModeSelection.contains(p.getUniqueId())) {
            saveCurrentSurvivalLocIfApplicable(p);
        }
        p.closeDialog();
        exitWaitingLobbyState(p);

        double ax = getConfig().getDouble("modes.pvp.x", 0.39);
        double ay = getConfig().getDouble("modes.pvp.y", 62.0);
        double az = getConfig().getDouble("modes.pvp.z", 0.49);
        float ayaw = (float) getConfig().getDouble("modes.pvp.yaw", -88.34);
        float apitch = (float) getConfig().getDouble("modes.pvp.pitch", -4.99);
        Location arenaDest = getConfig().contains("modes.pvp.y")
                ? new Location(arenaW, ax, ay, az, ayaw, apitch)
                : arenaW.getSpawnLocation();

        p.teleport(arenaDest);
        restoreGameplayHud(p);
        playSoundSafe(p, "entity.enderman.teleport", 0.95f, 1.1f);
        p.sendActionBar(btnText("⚔ Đấu Trường PvP — Chiến đấu tự do! (Gõ /menu hoặc /chedo để chuyển sang Sinh Tồn)", 0xfbbf24));
    }

    private void joinModeFps(Player p) {
        boolean soon = getConfig().getBoolean("modes.fps.coming-soon", true);
        if (!soon) {
            if (!canPlayerTeleportMode(p)) return;
            if (!waitingModeSelection.contains(p.getUniqueId())) {
                saveCurrentSurvivalLocIfApplicable(p);
            }
            p.closeDialog();
            exitWaitingLobbyState(p);

            String cmd = getConfig().getString("modes.fps.command", "");
            if (cmd != null && !cmd.isEmpty()) {
                p.performCommand(cmd);
                restoreGameplayHud(p);
                return;
            }
            World fpsW = findWorldFlexible(getConfig().getString("modes.fps.world", "fps"));
            if (fpsW != null) {
                p.teleport(fpsW.getSpawnLocation());
                restoreGameplayHud(p);
                playSoundSafe(p, "entity.enderman.teleport", 0.95f, 1.15f);
            }
            return;
        }

        playSoundSafe(p, "block.note_block.pling", 0.9f, 1.5f);
        String msg = getConfig().getString("modes.fps.preview-message",
                "Chế độ Đấu Trường Bắn Súng Chiến Thuật 3D đang được hoàn thiện và sẽ sớm khai mở!");

        Component body = styledText("Đấu Trường Bắn Súng 3D — Sắp ra mắt!", 0xfbbf24, false)
                .append(Component.newline()).append(Component.newline())
                .append(styledText(msg, 0xe5e7eb, false))
                .append(Component.newline()).append(Component.newline())
                .append(styledText("Trong lúc chờ đợi, bạn có thể trải nghiệm trước 80 Súng 3D ngay trong /shopvukhi ở chế độ Sinh Tồn!", 0x4ade80, false));

        ActionButton btnBack = ActionButton.builder(btnText("« Quay lại khung chọn", 0xfef08a))
                .width(190)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player pl && pl.isOnline()) {
                        Bukkit.getScheduler().runTask(this, () -> openModeSelectorDialog(pl));
                    }
                }, callbackOpts(1)))
                .build();

        boolean inWaiting = waitingModeSelection.contains(p.getUniqueId());
        DialogBase base = DialogBase.builder(btnText("Bắn Súng Chiến Thuật 3D", 0x34d399))
                .canCloseWithEscape(!inWaiting)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(body, 340)))
                .build();

        showTrackedDialog(p, Dialog.create(f -> f.empty().base(base).type(DialogType.notice(btnBack))));
    }

    private int countSmpPlayers() {
        int c = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!waitingModeSelection.contains(p.getUniqueId())
                    && p.getWorld() != null
                    && isSurvivalWorldName(p.getWorld().getName())) {
                c++;
            }
        }
        return c;
    }

    private int countWorldPlayers(String worldName) {
        World w = findWorldFlexible(worldName);
        if (w == null) return 0;
        int c = 0;
        for (Player p : w.getPlayers()) {
            if (!waitingModeSelection.contains(p.getUniqueId())) {
                c++;
            }
        }
        return c;
    }

    // ==========================================================================
    // COMMAND HANDLER (/CHEDO, /MENU, /DOIMK, /DANGNHAPUI)
    // ==========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);

        if (cmd.equals("dangnhapui")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                if (!sender.isOp() && !sender.getName().equalsIgnoreCase("HoangHaoHanx")) {
                    sender.sendMessage("§cChỉ Admin mới được reload cấu hình!");
                    return true;
                }
                reloadConfig();
                loadPlayerData();
                sender.sendMessage("§a[Nghiện SMP] §fĐã tải lại cấu hình NghienSMPDialogs v2.3.0 thành công!");
                return true;
            }
            if (sender instanceof Player p) {
                if (args.length > 0 && (args[0].equalsIgnoreCase("reg") || args[0].equalsIgnoreCase("dangky"))) {
                    openRegisterBookDialog(p, null, true);
                } else if (args.length > 0 && (args[0].equalsIgnoreCase("dt") || args[0].equalsIgnoreCase("mobile"))) {
                    setChosenDeviceMode(p, DEVICE_MOBILE);
                    openLoginBookDialog(p, null, true);
                } else if (args.length > 0 && (args[0].equalsIgnoreCase("pc") || args[0].equalsIgnoreCase("maytinh"))) {
                    setChosenDeviceMode(p, DEVICE_PC);
                    openLoginBookDialog(p, null, true);
                } else {
                    openLoginBookDialog(p, null, true);
                }
            }
            return true;
        }

        if (!(sender instanceof Player p)) {
            sender.sendMessage("Lenh nay chi dung cho nguoi choi trong game!");
            return true;
        }

        if (!isPlayerAuthenticated(p)) {
            openCurrentWaitingStepDialog(p);
            return true;
        }

        if (cmd.equals("chedo")) {
            if (args.length > 0) {
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("smp") || sub.equals("sinhton")) {
                    joinModeSmp(p);
                    return true;
                }
                if (sub.equals("pvp") || sub.equals("arena") || sub.equals("dautruong")) {
                    joinModePvp(p);
                    return true;
                }
                if (sub.equals("fps") || sub.equals("sung")) {
                    joinModeFps(p);
                    return true;
                }
                if (sub.equals("dt") || sub.equals("mobile") || sub.equals("dienthoai")) {
                    setChosenDeviceMode(p, DEVICE_MOBILE);
                    openMobileModeSelectorDialog(p);
                    return true;
                }
                if (sub.equals("pc") || sub.equals("maytinh")) {
                    setChosenDeviceMode(p, DEVICE_PC);
                    openPcHopliteModeSelectorDialog(p);
                    return true;
                }
                if (sub.equals("thietbi") || sub.equals("device")) {
                    openDeviceChoiceDialog(p);
                    return true;
                }
            }
            openModeSelectorDialog(p);
            return true;
        }

        if (cmd.equals("doimk")) {
            openChangePassBookDialog(p, null, false);
            return true;
        }

        return true;
    }
}
