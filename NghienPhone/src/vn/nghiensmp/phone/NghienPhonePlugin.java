package vn.nghiensmp.phone;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * NghienPhone v5.0.0 — Lightweight Recovery-Compass Smartphone for Paper 26.3!
 *  - Recovery Compass item (right-click -> crisp Paper 26.3 Native Dialog / Bedrock Chest GUI)
 *  - Pure Modless 3D Proximity Voice & 1-1/Group Calls (Auto-HTTPS Pinggy binary / Cloudflare)
 *  - 100% In-Game SMS Messenger by Username OR Phone Number (ZERO chat spam)
 *  - Full-HD 60FPS Live Security CCTV + Intruder Alarm
 *  - Death GPS & Friend Coordinate Sharing on ActionBar + Do Not Disturb
 */
public final class NghienPhonePlugin extends JavaPlugin implements Listener {

    public record GpsPin(String label, String worldName, int x, int y, int z, boolean isDeathPoint) {}
    public record PendingAirDrop(UUID senderUuid, String senderName, ItemStack item, String itemDesc, long expiresAtMs) {}
    public record PartyEvent(UUID hostUuid, String hostName, String title, String worldName, int x, int y, int z, String voiceRoom) {}

    private NamespacedKey phoneItemKey;
    private PhoneDataStore dataStore;
    private CctvManager cctvManager;
    private PhoneDialogUI dialogUI;
    private HttpsTunnelManager httpsTunnelManager;
    private PhoneWebServer webServer;

    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, PhoneWebServer.TokenIdentity> activeTokens = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerTokens = new ConcurrentHashMap<>();

    private final Map<UUID, UUID> pendingCalls = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> activeDirectCalls = new ConcurrentHashMap<>();
    private final Map<UUID, String> activeGroupCalls = new ConcurrentHashMap<>();
    private final Map<UUID, GpsPin> activeGpsPins = new ConcurrentHashMap<>();
    /** Pending AirDrops keyed by recipient UUID (anti-dupe, auto-refunds on timeout/quit/shutdown!) */
    private final Map<UUID, PendingAirDrop> pendingAirDrops = new ConcurrentHashMap<>();
    /** Active Quick Party Events keyed by host UUID */
    private final Map<UUID, PartyEvent> activeParties = new ConcurrentHashMap<>();

    private BukkitTask spatialSyncTask;
    private BukkitTask ringAndGpsTask;
    private BukkitTask cctvAlertTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        phoneItemKey = new NamespacedKey(this, "smartphone");
        dataStore = new PhoneDataStore(this);
        cctvManager = new CctvManager(this);
        dialogUI = new PhoneDialogUI(this);
        httpsTunnelManager = new HttpsTunnelManager(getDataFolder(), getLogger());

        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(dialogUI, this);
        Bukkit.getPluginManager().registerEvents(cctvManager, this);

        for (String c : new String[]{"phone", "mic", "call", "sms", "cctv", "airdrop", "party", "gps", "dnd"}) {
            PluginCommand cmd = getCommand(c);
            if (cmd != null) cmd.setExecutor(this);
        }

        startEmbeddedWebServerAndHttps();

        spatialSyncTask = Bukkit.getScheduler().runTaskTimer(this, this::tickSpatialVoice, 4L, 4L);
        ringAndGpsTask = Bukkit.getScheduler().runTaskTimer(this, this::tickRingtoneGpsAndAirDrop, 20L, 20L);
        cctvAlertTask = Bukkit.getScheduler().runTaskTimer(this, cctvManager::tickIntruderScan, 40L, 40L);

        getLogger().info("NghienPhone v5.1.0 enabled! Permanent Ngrok/Pinggy + Voice FX/Soundboard + AirDrop + Party + CCTV!");
    }

    @Override
    public void onDisable() {
        refundAllPendingAirDrops();
        if (spatialSyncTask != null) spatialSyncTask.cancel();
        if (ringAndGpsTask != null) ringAndGpsTask.cancel();
        if (cctvAlertTask != null) cctvAlertTask.cancel();
        if (httpsTunnelManager != null) httpsTunnelManager.stop();
        if (webServer != null) webServer.stop();
        if (cctvManager != null) cctvManager.shutdown();
        if (dataStore != null) dataStore.save();
    }

    private void startEmbeddedWebServerAndHttps() {
        if (!getConfig().getBoolean("web-server.enabled", true)) return;
        byte[] htmlBytes = loadWebAppHtml();
        String bindHost = getConfig().getString("web-server.bind-host", "0.0.0.0");
        int port = getConfig().getInt("web-server.port", 25070);

        webServer = new PhoneWebServer(
                bindHost, port, htmlBytes, getLogger(),
                activeTokens::get, this::onWebConnected, this::onWebMessage, this::onWebDisconnected
        );
        try {
            webServer.start();
            getLogger().info("Embedded Mic 3D WebSocket Server bound to " + bindHost + ":" + webServer.getBoundPort());
            startHttpsTunnelFromConfig();
        } catch (Exception e) {
            getLogger().severe("Could not bind NghienPhone WebServer on port " + port + ": " + e.getMessage());
        }
    }

    private void startHttpsTunnelFromConfig() {
        if (webServer == null) return;
        List<String> providers = getConfig().getStringList("web-server.auto-https.providers");
        String cfToken = getConfig().getString("web-server.auto-https.cloudflare-token", "");
        String ngToken = getConfig().getString("web-server.auto-https.ngrok-token", "");
        String ngDomain = getConfig().getString("web-server.auto-https.ngrok-domain", "");
        httpsTunnelManager.start(
                webServer.getBoundPort(),
                getConfig().getBoolean("web-server.auto-https.enabled", true),
                getConfig().getBoolean("web-server.auto-https.auto-download", true),
                getConfig().getString("web-server.public-url", ""),
                providers,
                cfToken,
                ngToken,
                ngDomain
        );
    }

    private byte[] loadWebAppHtml() {
        try (InputStream is = getResource("web/index.html")) {
            if (is != null) return is.readAllBytes();
        } catch (Exception ignored) {}
        return "<html><body><h2>NghienPhone Mic 3D</h2></body></html>".getBytes(StandardCharsets.UTF_8);
    }

    // ==========================================================================
    // ACCESSORS & SMARTPHONE ITEM (RECOVERY COMPASS)
    // ==========================================================================

    public PhoneDataStore getDataStore() { return dataStore; }
    public CctvManager getCctvManager() { return cctvManager; }
    public PhoneDialogUI getDialogUI() { return dialogUI; }
    public HttpsTunnelManager getHttpsTunnelManager() { return httpsTunnelManager; }
    public String getServerDisplayName() { return getConfig().getString("server-name", "Nghiện SMP"); }
    public boolean isWebConnected(UUID uuid) { return webServer != null && webServer.isConnected(uuid); }
    public List<PartyEvent> getActiveParties() { return new ArrayList<>(activeParties.values()); }
    public PartyEvent getHostedParty(UUID hostUuid) { return activeParties.get(hostUuid); }

    public static String describeItem(ItemStack item) {
        if (item == null || item.getType().isAir()) return "Không có";
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            Component dn = meta.displayName();
            if (dn != null) {
                String plain = extractPlainText(dn).trim();
                if (!plain.isEmpty()) return plain;
            }
        }
        String mat = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(mat.charAt(0)) + mat.substring(1);
    }

    private static String extractPlainText(Component comp) {
        if (comp == null) return "";
        StringBuilder sb = new StringBuilder();
        if (comp instanceof TextComponent tc) sb.append(tc.content());
        for (Component child : comp.children()) sb.append(extractPlainText(child));
        return sb.toString();
    }

    public String getPublicBaseUrl() {
        int port = (webServer != null && webServer.isRunning())
                ? webServer.getBoundPort()
                : getConfig().getInt("web-server.port", 25070);
        return httpsTunnelManager.resolvePublicUrl(getConfig().getString("web-server.public-url", ""), port);
    }

    public void pushCctvAlertToWeb(UUID ownerUuid, String camLabel, String intruderName, int dist) {
        if (webServer == null || !webServer.isConnected(ownerUuid)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "cctv_alert");
        m.put("cam", camLabel);
        m.put("intruder", intruderName);
        m.put("dist", dist);
        webServer.sendTo(ownerUuid, m);
    }

    public boolean supportsNativeDialogs(Player player) {
        if (player == null) return false;
        String name = player.getName();
        if (name.startsWith(".") || name.startsWith("*")) return false;
        try {
            Class<?> floodgate = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Object inst = floodgate.getMethod("getInstance").invoke(null);
            Method isFg = floodgate.getMethod("isFloodgatePlayer", UUID.class);
            if (Boolean.TRUE.equals(isFg.invoke(inst, player.getUniqueId()))) return false;
        } catch (Throwable ignored) {}
        try {
            Method m = player.getClass().getMethod("getProtocolVersion");
            Object pv = m.invoke(player);
            if (pv instanceof Integer ver && ver > 0 && ver < 771) return false;
        } catch (Throwable ignored) {}
        return true;
    }

    public ItemStack createSmartphoneItem() {
        String matName = getConfig().getString("phone-item.material", "RECOVERY_COMPASS");
        Material mat = Material.matchMaterial(matName);
        if (mat == null) mat = Material.RECOVERY_COMPASS;
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(PhoneDialogUI.txt(getConfig().getString("phone-item.display-name", "Điện Thoại Thông Minh"), 0x38bdf8));
            meta.lore(List.of(
                    PhoneDialogUI.txt("Chuột phải để mở Điện Thoại NghiệnPhone", 0xe5e7eb),
                    PhoneDialogUI.txt("Mic 3D • SMS (Tên/SĐT) • CCTV 60FPS • Death GPS", 0x9ca3af)
            ));
            meta.getPersistentDataContainer().set(phoneItemKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public boolean isSmartphoneItem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(phoneItemKey, PersistentDataType.BYTE);
    }

    public boolean hasSmartphone(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isSmartphoneItem(item)) return true;
        }
        return false;
    }

    // ==========================================================================
    // PLAYER LIFECYCLE & INTERACT EVENTS
    // ==========================================================================

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        dataStore.getOrCreatePhoneNumber(p.getUniqueId(), p.getName());
        if (getConfig().getBoolean("phone-item.give-on-first-join", true) && !hasSmartphone(p)) {
            p.getInventory().addItem(createSmartphoneItem());
        }
        int unread = dataStore.getTotalUnread(p.getName());
        if (unread > 0) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (p.isOnline()) {
                    p.sendActionBar(PhoneDialogUI.txt("✉ Bạn có " + unread + " tin nhắn SMS chưa đọc! Mở /sms để xem.", 0xfbbf24));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.35f);
                }
            }, 40L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uid = event.getPlayer().getUniqueId();
        endCallInternal(uid, true);
        activeGpsPins.remove(uid);
        activeParties.remove(uid);
        // Refund any AirDrop awaiting this player if they disconnect
        PendingAirDrop pending = pendingAirDrops.remove(uid);
        if (pending != null) refundAirDrop(pending, "Người nhận đã thoát server — hoàn lại đồ AirDrop!");
        String oldTok = playerTokens.remove(uid);
        if (oldTok != null) activeTokens.remove(oldTok);
        if (webServer != null) {
            PhoneWebServer.WsSession s = webServer.getSession(uid);
            if (s != null) s.closeQuietly();
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        Location loc = p.getLocation();
        if (loc.getWorld() == null) return;
        dataStore.setDeathPoint(p.getUniqueId(), loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) {
                p.sendActionBar(PhoneDialogUI.txt("☠ Đã lưu Vị Trí Chết vào Điện Thoại! Gõ /gps death để dẫn đường về.", 0xfca5a5));
            }
        }, 30L);
    }

    @EventHandler
    public void onRightClickPhone(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action act = event.getAction();
        if (act != Action.RIGHT_CLICK_AIR && act != Action.RIGHT_CLICK_BLOCK) return;
        if (!isSmartphoneItem(event.getItem())) return;
        event.setCancelled(true);
        dialogUI.openMainPhone(event.getPlayer());
    }

    // ==========================================================================
    // AUTO-HTTPS MIC 3D LINK & WEBRTC SIGNALING
    // ==========================================================================

    public String getOrCreateToken(Player player) {
        String existing = playerTokens.get(player.getUniqueId());
        if (existing != null && activeTokens.containsKey(existing)) return existing;
        byte[] raw = new byte[18];
        secureRandom.nextBytes(raw);
        String tok = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        activeTokens.put(tok, new PhoneWebServer.TokenIdentity(player.getUniqueId(), player.getName()));
        playerTokens.put(player.getUniqueId(), tok);
        return tok;
    }

    public String buildPersonalWebUrl(Player player) {
        return getPublicBaseUrl() + "/?token=" + getOrCreateToken(player);
    }

    public void sendMicLinkToChat(Player player) {
        String url = buildPersonalWebUrl(player);
        boolean https = url.startsWith("https://");
        Component msg = PhoneDialogUI.txt("[NghiệnPhone] ", 0x38bdf8)
                .append(PhoneDialogUI.txt(https ? "Link Mic 3D (HTTPS đã xác thực): " : "Link Mic 3D (đang khởi tạo HTTPS): ", https ? 0x4ade80 : 0xfbbf24))
                .append(PhoneDialogUI.txt(url, 0xfef08a).clickEvent(ClickEvent.openUrl(url)));
        player.sendMessage(msg);
    }

    private void onWebConnected(PhoneWebServer.WsSession session) {
        Bukkit.getScheduler().runTask(this, () -> {
            Player p = Bukkit.getPlayer(session.playerUuid);
            String num = dataStore.getOrCreatePhoneNumber(session.playerUuid, session.playerName);
            Map<String, Object> init = new LinkedHashMap<>();
            init.put("type", "init");
            init.put("uuid", session.playerUuid.toString());
            init.put("name", session.playerName);
            init.put("serverName", getServerDisplayName());
            init.put("phoneNumber", num);
            init.put("maxDistance", getConfig().getDouble("voice.max-distance", 32.0));
            init.put("refDistance", getConfig().getDouble("voice.ref-distance", 5.0));
            init.put("iceServers", getConfig().getStringList("voice.ice-servers"));
            session.sendText(JsonUtil.toJson(init));

            if (p != null && p.isOnline()) {
                p.sendActionBar(PhoneDialogUI.txt("Mic 3D chạy ngầm đã kết nối!", 0x4ade80));
            }
        });
    }

    private void onWebDisconnected(PhoneWebServer.WsSession session) {
        Bukkit.getScheduler().runTask(this, () -> {
            Player p = Bukkit.getPlayer(session.playerUuid);
            if (p != null && p.isOnline()) {
                p.sendActionBar(PhoneDialogUI.txt("Đã ngắt Mic 3D chạy ngầm.", 0xfca5a5));
            }
        });
    }

    private void onWebMessage(PhoneWebServer.WsSession session, Map<String, Object> msg) {
        String type = JsonUtil.str(msg, "type", "");
        switch (type) {
            case "rtc_offer", "rtc_answer", "rtc_ice" -> {
                String toStr = JsonUtil.str(msg, "to", "");
                try {
                    UUID targetUuid = UUID.fromString(toStr);
                    Map<String, Object> relay = new LinkedHashMap<>(msg);
                    relay.put("from", session.playerUuid.toString());
                    relay.put("fromName", session.playerName);
                    webServer.sendTo(targetUuid, relay);
                } catch (Exception ignored) {}
            }
            case "voice_state" -> {
                session.muted = JsonUtil.bool(msg, "muted", session.muted);
                session.deafened = JsonUtil.bool(msg, "deafened", session.deafened);
            }
            default -> {}
        }
    }

    // ==========================================================================
    // 200ms 3D SPATIAL VOICE TICK & 1s RINGTONE/GPS TICK
    // ==========================================================================

    private void tickSpatialVoice() {
        if (webServer == null || !webServer.isRunning()) return;
        List<Player> connected = new ArrayList<>();
        for (UUID uid : webServer.getConnectedUuids()) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null && p.isOnline() && webServer.isConnected(uid)) connected.add(p);
        }
        if (connected.isEmpty()) return;

        double maxDist = getConfig().getDouble("voice.max-distance", 32.0);
        double maxDistSq = maxDist * maxDist;

        for (Player listener : connected) {
            UUID lUid = listener.getUniqueId();
            Location lLoc = listener.getEyeLocation();
            double yawRad = Math.toRadians(lLoc.getYaw());
            double rightX = -Math.cos(yawRad), rightZ = -Math.sin(yawRad);
            double fwdX = -Math.sin(yawRad), fwdZ = Math.cos(yawRad);

            List<Map<String, Object>> peers = new ArrayList<>();
            UUID directPeer = activeDirectCalls.get(lUid);
            String myGroup = activeGroupCalls.get(lUid);

            for (Player other : connected) {
                UUID oUid = other.getUniqueId();
                if (lUid.equals(oUid)) continue;

                String mode = null;
                double dist = 0.0, relX = 0.0, relY = 0.0, relZ = 0.0;
                if (oUid.equals(directPeer)) {
                    mode = "call";
                } else if (myGroup != null && myGroup.equalsIgnoreCase(activeGroupCalls.get(oUid))) {
                    mode = "group";
                } else if (lLoc.getWorld() != null && lLoc.getWorld().equals(other.getWorld())) {
                    Location oLoc = other.getEyeLocation();
                    double d2 = lLoc.distanceSquared(oLoc);
                    if (d2 <= maxDistSq) {
                        mode = "proximity";
                        dist = Math.sqrt(d2);
                        double wx = oLoc.getX() - lLoc.getX();
                        double wy = oLoc.getY() - lLoc.getY();
                        double wz = oLoc.getZ() - lLoc.getZ();
                        relX = wx * rightX + wz * rightZ;
                        relY = wy;
                        relZ = -(wx * fwdX + wz * fwdZ);
                    }
                }

                if (mode != null) {
                    PhoneWebServer.WsSession os = webServer.getSession(oUid);
                    Map<String, Object> pm = new LinkedHashMap<>();
                    pm.put("uuid", oUid.toString());
                    pm.put("name", other.getName());
                    pm.put("mode", mode);
                    pm.put("dist", Math.round(dist * 10.0) / 10.0);
                    pm.put("dx", Math.round(relX * 100.0) / 100.0);
                    pm.put("dy", Math.round(relY * 100.0) / 100.0);
                    pm.put("dz", Math.round(relZ * 100.0) / 100.0);
                    pm.put("muted", os != null && os.muted);
                    peers.add(pm);
                }
            }

            Map<String, Object> packet = new LinkedHashMap<>();
            packet.put("type", "spatial");
            packet.put("peers", peers);
            String callSum = getActiveCallSummary(lUid);
            if (callSum != null) packet.put("callSummary", callSum);
            webServer.sendTo(lUid, packet);
        }
    }

    private void tickRingtoneGpsAndAirDrop() {
        long now = System.currentTimeMillis();
        // Auto-expire unanswered AirDrops after 60 seconds and refund safely!
        for (Map.Entry<UUID, PendingAirDrop> e : pendingAirDrops.entrySet()) {
            if (now > e.getValue().expiresAtMs()) {
                PendingAirDrop expired = pendingAirDrops.remove(e.getKey());
                if (expired != null) refundAirDrop(expired, "AirDrop hết hạn 60s — đã hoàn đồ về túi bạn!");
            }
        }

        for (Map.Entry<UUID, UUID> e : pendingCalls.entrySet()) {
            Player callee = Bukkit.getPlayer(e.getKey());
            Player caller = Bukkit.getPlayer(e.getValue());
            if (callee == null || !callee.isOnline() || caller == null || !caller.isOnline()) {
                pendingCalls.remove(e.getKey());
                continue;
            }
            if (!dataStore.isDnd(callee.getUniqueId())) {
                callee.playSound(callee.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.5f);
                callee.sendActionBar(PhoneDialogUI.txt("☎ Cuộc gọi đến từ " + caller.getName() + " • /call accept hoặc /call decline", 0x4ade80));
            }
        }

        for (Map.Entry<UUID, GpsPin> e : activeGpsPins.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.isOnline()) {
                activeGpsPins.remove(e.getKey());
                continue;
            }
            if (cctvManager.isWatching(p.getUniqueId())) continue;
            GpsPin pin = e.getValue();
            if (!p.getWorld().getName().equals(pin.worldName())) {
                p.sendActionBar(PhoneDialogUI.txt("GPS [" + pin.label() + "]: Khác thế giới (" + pin.worldName() + ")", 0xfbbf24));
                continue;
            }
            Location target = new Location(p.getWorld(), pin.x() + 0.5, pin.y(), pin.z() + 0.5);
            double dist = p.getLocation().distance(target);
            if (dist <= 5.0) {
                activeGpsPins.remove(e.getKey());
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                p.sendActionBar(PhoneDialogUI.txt("Đã tới điểm GPS: " + pin.label() + "!", 0x4ade80));
            } else {
                String arrow = directionArrow(p.getLocation(), target);
                int col = pin.isDeathPoint() ? 0xfca5a5 : 0x2dd4bf;
                p.sendActionBar(PhoneDialogUI.txt(arrow + " " + pin.label() + ": " + pin.x() + ", " + pin.y() + ", " + pin.z()
                        + " (còn " + Math.round(dist) + "m)", col));
            }
        }
    }

    private static String directionArrow(Location from, Location to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double targetAngle = Math.toDegrees(Math.atan2(-dx, dz));
        double diff = ((targetAngle - from.getYaw()) % 360 + 540) % 360 - 180;
        if (diff >= -22.5 && diff < 22.5) return "↑";
        if (diff >= 22.5 && diff < 67.5) return "↗";
        if (diff >= 67.5 && diff < 112.5) return "→";
        if (diff >= 112.5 && diff < 157.5) return "↘";
        if (diff >= -67.5 && diff < -22.5) return "↖";
        if (diff >= -112.5 && diff < -67.5) return "←";
        if (diff >= -157.5 && diff < -112.5) return "↙";
        return "↓";
    }

    // ==========================================================================
    // CALLS, ZERO-CHAT SMS & GPS ACTIONS
    // ==========================================================================

    public String getActiveCallSummary(UUID uid) {
        UUID peer = activeDirectCalls.get(uid);
        if (peer != null) {
            Player op = Bukkit.getPlayer(peer);
            return "Gọi 1-1: " + (op != null ? op.getName() : "...");
        }
        String grp = activeGroupCalls.get(uid);
        if (grp != null) return "Nhóm #" + grp;
        return null;
    }

    public void initiateDirectCall(Player caller, String rawTarget) {
        String resolved = dataStore.resolvePeerName(rawTarget);
        if (resolved.isEmpty()) {
            caller.sendActionBar(PhoneDialogUI.txt("Hãy nhập tên hoặc SĐT người cần gọi!", 0xfca5a5));
            return;
        }
        Player target = Bukkit.getPlayerExact(resolved);
        if (target == null || !target.isOnline()) {
            caller.sendActionBar(PhoneDialogUI.txt("Không tìm thấy người chơi online: " + rawTarget, 0xfca5a5));
            return;
        }
        if (target.getUniqueId().equals(caller.getUniqueId())) {
            caller.sendActionBar(PhoneDialogUI.txt("Bạn không thể tự gọi cho chính mình!", 0xfca5a5));
            return;
        }
        if (dataStore.isDnd(target.getUniqueId())) {
            caller.sendActionBar(PhoneDialogUI.txt(target.getName() + " đang bật Không Làm Phiền!", 0xfbbf24));
            return;
        }
        endCallInternal(caller.getUniqueId(), false);
        pendingCalls.put(target.getUniqueId(), caller.getUniqueId());
        caller.sendActionBar(PhoneDialogUI.txt("☎ Đang đổ chuông tới " + target.getName() + "...", 0x4ade80));
        dialogUI.openIncomingCallDialog(target, caller);
    }

    public void acceptCall(Player callee) {
        UUID callerUid = pendingCalls.remove(callee.getUniqueId());
        if (callerUid == null) {
            callee.sendActionBar(PhoneDialogUI.txt("Không có cuộc gọi đến nào đang chờ.", 0xfca5a5));
            return;
        }
        Player caller = Bukkit.getPlayer(callerUid);
        if (caller == null || !caller.isOnline()) {
            callee.sendActionBar(PhoneDialogUI.txt("Người gọi đã thoát server.", 0xfca5a5));
            return;
        }
        endCallInternal(callee.getUniqueId(), false);
        endCallInternal(callerUid, false);
        activeDirectCalls.put(callee.getUniqueId(), callerUid);
        activeDirectCalls.put(callerUid, callee.getUniqueId());
        callee.sendActionBar(PhoneDialogUI.txt("☎ Đang nối máy với " + caller.getName() + "!", 0x4ade80));
        caller.sendActionBar(PhoneDialogUI.txt("☎ " + callee.getName() + " đã nghe máy!", 0x4ade80));
    }

    public void declineCall(Player callee) {
        UUID callerUid = pendingCalls.remove(callee.getUniqueId());
        if (callerUid != null) {
            Player caller = Bukkit.getPlayer(callerUid);
            if (caller != null) caller.sendActionBar(PhoneDialogUI.txt(callee.getName() + " đã từ chối cuộc gọi.", 0xfca5a5));
            callee.sendActionBar(PhoneDialogUI.txt("Đã từ chối cuộc gọi.", 0xfca5a5));
        }
    }

    public void joinGroupCall(Player player, String roomName) {
        String clean = roomName.trim().replaceAll("[^a-zA-Z0-9_-]", "");
        if (clean.isEmpty()) clean = "Chung";
        endCallInternal(player.getUniqueId(), false);
        activeGroupCalls.put(player.getUniqueId(), clean);
        player.sendActionBar(PhoneDialogUI.txt("Đã vào phòng thoại nhóm #" + clean + "!", 0x38bdf8));
    }

    public void endCall(Player player) {
        if (endCallInternal(player.getUniqueId(), true)) {
            player.sendActionBar(PhoneDialogUI.txt("Đã kết thúc cuộc gọi.", 0xfca5a5));
        }
    }

    private boolean endCallInternal(UUID uid, boolean notifyPeer) {
        boolean had = false;
        UUID peer = activeDirectCalls.remove(uid);
        if (peer != null) {
            activeDirectCalls.remove(peer);
            had = true;
            if (notifyPeer) {
                Player op = Bukkit.getPlayer(peer);
                if (op != null) op.sendActionBar(PhoneDialogUI.txt("Cuộc gọi đã kết thúc.", 0xfca5a5));
            }
        }
        if (activeGroupCalls.remove(uid) != null) had = true;
        if (pendingCalls.remove(uid) != null) had = true;
        return had;
    }

    public void sendSms(Player sender, String rawTarget, String text) {
        if (text == null || text.isBlank()) return;
        String resolved = dataStore.resolvePeerName(rawTarget);
        if (resolved.isEmpty()) resolved = "#ALL";
        String cleanText = text.trim();
        if (cleanText.length() > 220) cleanText = cleanText.substring(0, 220);

        int maxHist = getConfig().getInt("sms.max-history", 200);
        boolean showInChat = getConfig().getBoolean("sms.show-in-chat", false);

        if (resolved.equalsIgnoreCase("#ALL")) {
            dataStore.addSms(sender.getName(), "#ALL", cleanText, maxHist);
            sender.sendActionBar(PhoneDialogUI.txt("✓ Đã gửi tin vào #ALL (Hộp Thư ĐT)", 0x4ade80));
            for (Player op : Bukkit.getOnlinePlayers()) {
                if (op.getUniqueId().equals(sender.getUniqueId())) continue;
                if (dataStore.isDnd(op.getUniqueId())) continue;
                op.playSound(op.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.55f, 1.45f);
                op.sendActionBar(PhoneDialogUI.txt("✉ [#ALL] Tin mới từ " + sender.getName() + " • Mở /sms!", 0x60a5fa));
                if (showInChat) op.sendMessage(PhoneDialogUI.txt("[SMS #ALL] " + sender.getName() + ": " + cleanText, 0x60a5fa));
            }
            return;
        }

        Player target = Bukkit.getPlayerExact(resolved);
        String finalTarget = target != null ? target.getName() : resolved;
        dataStore.addSms(sender.getName(), finalTarget, cleanText, maxHist);
        sender.sendActionBar(PhoneDialogUI.txt("✓ Đã gửi SMS cho " + finalTarget, 0x4ade80));

        if (target != null && target.isOnline() && !dataStore.isDnd(target.getUniqueId())) {
            int unread = dataStore.getTotalUnread(target.getName());
            target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.75f, 1.5f);
            target.sendActionBar(PhoneDialogUI.txt("✉ Tin mới từ " + sender.getName()
                    + " (" + unread + " chưa đọc) • Mở /sms để xem!", 0xfbbf24));
            if (showInChat) target.sendMessage(PhoneDialogUI.txt("[SMS từ " + sender.getName() + "] " + cleanText, 0x60a5fa));
        }
    }

    public void trackDeathPoint(Player player) {
        PhoneDataStore.DeathPoint dp = dataStore.getDeathPoint(player.getUniqueId());
        if (dp == null) {
            player.sendActionBar(PhoneDialogUI.txt("Chưa ghi nhận vị trí chết nào của bạn!", 0xfca5a5));
            return;
        }
        activeGpsPins.put(player.getUniqueId(), new GpsPin("Chỗ Chết", dp.worldName(), dp.x(), dp.y(), dp.z(), true));
        player.sendActionBar(PhoneDialogUI.txt("☠ Đã bật dẫn đường về chỗ chết: " + dp.x() + ", " + dp.y() + ", " + dp.z(), 0xfca5a5));
    }

    public void shareGpsWith(Player sender, String rawTarget) {
        Location l = sender.getLocation();
        if (l.getWorld() == null) return;
        GpsPin pin = new GpsPin(sender.getName(), l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), false);
        String resolved = dataStore.resolvePeerName(rawTarget);
        if (resolved.isEmpty() || resolved.equalsIgnoreCase("#ALL")) {
            for (Player op : Bukkit.getOnlinePlayers()) {
                if (op.getUniqueId().equals(sender.getUniqueId())) continue;
                if (!dataStore.isDnd(op.getUniqueId())) activeGpsPins.put(op.getUniqueId(), pin);
            }
            sender.sendActionBar(PhoneDialogUI.txt("✓ Đã chia sẻ GPS cho mọi người!", 0x2dd4bf));
            return;
        }
        Player target = Bukkit.getPlayerExact(resolved);
        if (target == null || !target.isOnline()) {
            sender.sendActionBar(PhoneDialogUI.txt("Không tìm thấy người chơi: " + rawTarget, 0xfca5a5));
            return;
        }
        activeGpsPins.put(target.getUniqueId(), pin);
        sender.sendActionBar(PhoneDialogUI.txt("✓ Đã gửi GPS cho " + target.getName() + "!", 0x2dd4bf));
        target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.4f);
        target.sendActionBar(PhoneDialogUI.txt("GPS từ " + sender.getName() + ": " + pin.x() + ", " + pin.y() + ", " + pin.z(), 0x2dd4bf));
    }

    public void clearGpsTracker(Player player) {
        activeGpsPins.remove(player.getUniqueId());
        player.sendActionBar(PhoneDialogUI.txt("Đã tắt dẫn đường GPS.", 0x94a3b8));
    }

    // ==========================================================================
    // AIRDROP / SHIPPER ĐIỆN THOẠI (ANTI-DUPE & ANTI-LOSS!)
    // ==========================================================================

    public void sendAirDrop(Player sender, String rawTarget) {
        String resolved = dataStore.resolvePeerName(rawTarget);
        if (resolved.isEmpty()) {
            sender.sendActionBar(PhoneDialogUI.txt("Hãy nhập Tên hoặc SĐT người nhận AirDrop!", 0xfca5a5));
            return;
        }
        Player target = Bukkit.getPlayerExact(resolved);
        if (target == null || !target.isOnline()) {
            sender.sendActionBar(PhoneDialogUI.txt("Không tìm thấy người chơi online: " + rawTarget, 0xfca5a5));
            return;
        }
        if (target.getUniqueId().equals(sender.getUniqueId())) {
            sender.sendActionBar(PhoneDialogUI.txt("Không thể tự AirDrop cho chính mình!", 0xfca5a5));
            return;
        }
        if (dataStore.isDnd(target.getUniqueId())) {
            sender.sendActionBar(PhoneDialogUI.txt(target.getName() + " đang bật Không Làm Phiền!", 0xfbbf24));
            return;
        }
        if (pendingAirDrops.containsKey(target.getUniqueId())) {
            sender.sendActionBar(PhoneDialogUI.txt(target.getName() + " đang có 1 AirDrop khác chờ nhận!", 0xfbbf24));
            return;
        }
        ItemStack hand = sender.getInventory().getItemInMainHand();
        if (hand == null || hand.getType().isAir()) {
            sender.sendActionBar(PhoneDialogUI.txt("Hãy cầm món đồ cần gửi trên tay chính!", 0xfca5a5));
            return;
        }
        if (isSmartphoneItem(hand)) {
            sender.sendActionBar(PhoneDialogUI.txt("Không thể AirDrop chính chiếc Điện Thoại!", 0xfca5a5));
            return;
        }

        ItemStack payload = hand.clone();
        String desc = payload.getAmount() + "x " + describeItem(payload);
        sender.getInventory().setItemInMainHand(null);

        PendingAirDrop drop = new PendingAirDrop(sender.getUniqueId(), sender.getName(), payload, desc, System.currentTimeMillis() + 60_000L);
        pendingAirDrops.put(target.getUniqueId(), drop);

        sender.playSound(sender.getLocation(), Sound.ENTITY_ENDER_PEARL_THROW, 0.7f, 1.3f);
        sender.sendActionBar(PhoneDialogUI.txt("📦 Đã gửi AirDrop (" + desc + ") tới " + target.getName() + " (chờ xác nhận 60s)...", 0x38bdf8));

        target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.9f, 1.4f);
        dialogUI.openIncomingAirDropDialog(target, sender.getName(), desc);
    }

    public void acceptAirDrop(Player recipient) {
        PendingAirDrop drop = pendingAirDrops.get(recipient.getUniqueId());
        if (drop == null) {
            recipient.sendActionBar(PhoneDialogUI.txt("Không có gói AirDrop nào đang chờ nhận.", 0xfca5a5));
            return;
        }
        if (recipient.getInventory().firstEmpty() == -1) {
            recipient.sendActionBar(PhoneDialogUI.txt("Túi đồ đang đầy! Hãy chừa 1 ô trống rồi gõ /airdrop accept.", 0xfca5a5));
            return;
        }
        PendingAirDrop claimed = pendingAirDrops.remove(recipient.getUniqueId());
        if (claimed == null) return;
        recipient.getInventory().addItem(claimed.item());
        recipient.playSound(recipient.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.5f);
        recipient.sendActionBar(PhoneDialogUI.txt("✓ Đã nhận AirDrop: " + claimed.itemDesc() + " từ " + claimed.senderName() + "!", 0x4ade80));

        Player sender = Bukkit.getPlayer(claimed.senderUuid());
        if (sender != null && sender.isOnline()) {
            sender.playSound(sender.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.4f);
            sender.sendActionBar(PhoneDialogUI.txt("✓ " + recipient.getName() + " đã nhận AirDrop (" + claimed.itemDesc() + ")!", 0x4ade80));
        }
    }

    public void declineAirDrop(Player recipient) {
        PendingAirDrop drop = pendingAirDrops.remove(recipient.getUniqueId());
        if (drop == null) return;
        recipient.sendActionBar(PhoneDialogUI.txt("Đã từ chối AirDrop từ " + drop.senderName() + ".", 0x94a3b8));
        refundAirDrop(drop, recipient.getName() + " đã từ chối AirDrop — đã hoàn đồ về túi bạn!");
    }

    private void refundAirDrop(PendingAirDrop drop, String reason) {
        Player sender = Bukkit.getPlayer(drop.senderUuid());
        if (sender != null && sender.isOnline()) {
            Map<Integer, ItemStack> left = sender.getInventory().addItem(drop.item());
            for (ItemStack overflow : left.values()) {
                sender.getWorld().dropItemNaturally(sender.getLocation(), overflow);
            }
            sender.sendActionBar(PhoneDialogUI.txt(reason, 0xfbbf24));
        }
    }

    private void refundAllPendingAirDrops() {
        for (UUID k : new ArrayList<>(pendingAirDrops.keySet())) {
            PendingAirDrop d = pendingAirDrops.remove(k);
            if (d != null) refundAirDrop(d, "Server tắt — hoàn lại đồ AirDrop!");
        }
    }

    // ==========================================================================
    // TẠO KÈO PARTY NHANH (AUTO VOICE ROOM + RALLY GPS!)
    // ==========================================================================

    public void createOrUpdateParty(Player host, String rawTitle) {
        Location l = host.getLocation();
        if (l.getWorld() == null) return;
        String title = rawTitle == null || rawTitle.isBlank() ? "Săn Boss / Đi End!" : rawTitle.trim();
        if (title.length() > 40) title = title.substring(0, 40);
        String voiceRoom = "Party_" + host.getName().replaceAll("[^a-zA-Z0-9_]", "");
        PartyEvent pe = new PartyEvent(host.getUniqueId(), host.getName(), title, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), voiceRoom);
        activeParties.put(host.getUniqueId(), pe);

        // Automatically put host in the Party Voice Room!
        joinGroupCall(host, voiceRoom);
        host.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
        host.sendActionBar(PhoneDialogUI.txt("✓ Đã mở Kèo Party: " + title + " (Phòng thoại #" + voiceRoom + ")!", 0xc084fc));

        for (Player op : Bukkit.getOnlinePlayers()) {
            if (op.getUniqueId().equals(host.getUniqueId())) continue;
            if (dataStore.isDnd(op.getUniqueId())) continue;
            op.playSound(op.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.35f);
            op.sendActionBar(PhoneDialogUI.txt("⚔ " + host.getName() + " mở Kèo Party: " + title + " • Gõ /party join " + host.getName(), 0xfacc15));
        }
    }

    public void joinParty(Player member, String hostName) {
        PartyEvent found = null;
        for (PartyEvent pe : activeParties.values()) {
            if (pe.hostName().equalsIgnoreCase(hostName.trim())) { found = pe; break; }
        }
        if (found == null) {
            member.sendActionBar(PhoneDialogUI.txt("Không tìm thấy Kèo Party của: " + hostName, 0xfca5a5));
            return;
        }
        joinGroupCall(member, found.voiceRoom());
        activeGpsPins.put(member.getUniqueId(), new GpsPin("Kèo: " + found.title(), found.worldName(), found.x(), found.y(), found.z(), false));
        member.playSound(member.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        member.sendActionBar(PhoneDialogUI.txt("⚔ Đã vào Kèo [" + found.title() + "] • Tự nối phòng thoại + GPS tập kết!", 0x4ade80));

        Player host = Bukkit.getPlayer(found.hostUuid());
        if (host != null && host.isOnline() && !host.getUniqueId().equals(member.getUniqueId())) {
            host.sendActionBar(PhoneDialogUI.txt("⚔ " + member.getName() + " vừa tham gia Kèo Party của bạn!", 0xfacc15));
        }
    }

    public void leaveParty(Player member) {
        endCall(member);
        clearGpsTracker(member);
        member.sendActionBar(PhoneDialogUI.txt("Đã rời Kèo Party.", 0x94a3b8));
    }

    public void disbandParty(Player host) {
        PartyEvent removed = activeParties.remove(host.getUniqueId());
        if (removed != null) {
            for (Map.Entry<UUID, String> e : activeGroupCalls.entrySet()) {
                if (removed.voiceRoom().equalsIgnoreCase(e.getValue())) {
                    activeGroupCalls.remove(e.getKey());
                    Player mp = Bukkit.getPlayer(e.getKey());
                    if (mp != null) mp.sendActionBar(PhoneDialogUI.txt("Kèo Party [" + removed.title() + "] đã giải tán.", 0x94a3b8));
                }
            }
        }
    }

    // ==========================================================================
    // COMMANDS
    // ==========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            if (command.getName().equalsIgnoreCase("phone") && args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                sender.sendMessage("NghienPhone config reloaded.");
                return true;
            }
            sender.sendMessage("Lenh nay chi danh cho nguoi choi trong game.");
            return true;
        }

        String cmd = command.getName().toLowerCase(Locale.ROOT);
        switch (cmd) {
            case "phone" -> {
                if (args.length > 0) {
                    String sub = args[0].toLowerCase(Locale.ROOT);
                    if (sub.equals("give")) {
                        p.getInventory().addItem(createSmartphoneItem());
                        p.sendActionBar(PhoneDialogUI.txt("Đã nhận Điện Thoại Thông Minh (La Bàn Hồi Sinh)!", 0x38bdf8));
                        return true;
                    }
                    if (sub.equals("setngrok") && p.hasPermission("nghienphone.admin") && args.length >= 3) {
                        String tok = args[1].trim();
                        String dom = args[2].trim().replaceFirst("^https?://", "").replaceAll("/.*$", "");
                        getConfig().set("web-server.auto-https.ngrok-token", tok);
                        getConfig().set("web-server.auto-https.ngrok-domain", dom);
                        saveConfig();
                        startHttpsTunnelFromConfig();
                        p.sendMessage(PhoneDialogUI.txt("[NghiệnPhone] Đã lưu Ngrok Cố Định Vĩnh Viễn: https://" + dom + " (đang kết nối...)", 0x4ade80));
                        return true;
                    }
                    if (sub.equals("seturl") && p.hasPermission("nghienphone.admin") && args.length >= 2) {
                        String newUrl = args[1].trim();
                        getConfig().set("web-server.public-url", newUrl);
                        saveConfig();
                        p.sendMessage(PhoneDialogUI.txt("[NghiệnPhone] Đã đổi public-url thành: " + newUrl, 0x4ade80));
                        return true;
                    }
                    if (sub.equals("tunnel") && p.hasPermission("nghienphone.admin")) {
                        if (args.length >= 2 && args[1].equalsIgnoreCase("next")) {
                            httpsTunnelManager.switchToNextProvider();
                            p.sendMessage(PhoneDialogUI.txt("[Auto-HTTPS] Đang chuyển sang provider HTTPS kế tiếp...", 0xfbbf24));
                            return true;
                        }
                        if (args.length >= 2 && args[1].equalsIgnoreCase("restart")) {
                            startHttpsTunnelFromConfig();
                            p.sendMessage(PhoneDialogUI.txt("[Auto-HTTPS] Đang khởi động lại đường hầm HTTPS...", 0x4ade80));
                            return true;
                        }
                        p.sendMessage(PhoneDialogUI.txt("[Auto-HTTPS] Provider: " + httpsTunnelManager.getActiveProvider() + " | URL: " + getPublicBaseUrl(), 0x38bdf8));
                        p.sendMessage(PhoneDialogUI.txt("[Auto-HTTPS] Trạng thái: " + httpsTunnelManager.getStatusMessage(), 0xfef08a));
                        return true;
                    }
                    if (sub.equals("reload") && p.hasPermission("nghienphone.admin")) {
                        reloadConfig();
                        p.sendMessage(PhoneDialogUI.txt("[NghiệnPhone] Đã tải lại config.yml!", 0x4ade80));
                        return true;
                    }
                }
                dialogUI.openMainPhone(p);
                return true;
            }
            case "mic" -> {
                dialogUI.openCallAndMicDialog(p);
                sendMicLinkToChat(p);
                return true;
            }
            case "call" -> {
                if (args.length == 0) {
                    dialogUI.openCallAndMicDialog(p);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                switch (sub) {
                    case "accept", "yes" -> acceptCall(p);
                    case "decline", "no" -> declineCall(p);
                    case "end", "stop", "hangup" -> endCall(p);
                    case "group" -> joinGroupCall(p, args.length >= 2 ? args[1] : "Chung");
                    default -> initiateDirectCall(p, args[0]);
                }
                return true;
            }
            case "sms" -> {
                if (args.length == 0) {
                    dialogUI.openSmsInbox(p);
                    return true;
                }
                if (args.length == 1) {
                    dialogUI.openSmsConversation(p, args[0]);
                    return true;
                }
                String text = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length));
                sendSms(p, args[0], text);
                return true;
            }
            case "cctv" -> {
                if (args.length == 0) {
                    dialogUI.openCctvHubDialog(p);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("place") || sub.equals("lap")) {
                    String name = args.length >= 2 ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)) : "";
                    CctvManager.Camera cam = cctvManager.placeCamera(p, name);
                    if (cam != null) dialogUI.openCctvControlDialog(p, cam);
                } else if (sub.equals("watch") || sub.equals("xem")) {
                    List<CctvManager.Camera> list = cctvManager.getCamerasFor(p.getUniqueId());
                    if (list.isEmpty()) {
                        p.sendActionBar(PhoneDialogUI.txt("Bạn chưa lắp Camera nào! Đứng ở nhà rồi gõ /cctv place <tên>.", 0xfca5a5));
                    } else {
                        cctvManager.startWatching(p, list.get(0));
                    }
                } else if (sub.equals("off") || sub.equals("stop") || sub.equals("exit")) {
                    cctvManager.stopWatching(p, true);
                } else {
                    dialogUI.openCctvHubDialog(p);
                }
                return true;
            }
            case "airdrop" -> {
                if (args.length == 0) {
                    dialogUI.openAirDropDialog(p);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("accept") || sub.equals("yes")) acceptAirDrop(p);
                else if (sub.equals("decline") || sub.equals("no")) declineAirDrop(p);
                else sendAirDrop(p, args[0]);
                return true;
            }
            case "party" -> {
                if (args.length == 0) {
                    dialogUI.openPartyDialog(p);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("create") || sub.equals("tao")) {
                    String title = args.length >= 2 ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)) : "Săn Boss!";
                    createOrUpdateParty(p, title);
                } else if ((sub.equals("join") || sub.equals("vao")) && args.length >= 2) {
                    joinParty(p, args[1]);
                } else if (sub.equals("disband") || sub.equals("xoa")) {
                    disbandParty(p);
                } else if (sub.equals("leave") || sub.equals("roi")) {
                    leaveParty(p);
                } else {
                    dialogUI.openPartyDialog(p);
                }
                return true;
            }
            case "gps" -> {
                if (args.length == 0) {
                    dialogUI.openGpsDialog(p);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("off") || sub.equals("stop")) {
                    clearGpsTracker(p);
                } else if (sub.equals("death") || sub.equals("chet")) {
                    trackDeathPoint(p);
                } else {
                    shareGpsWith(p, args[0]);
                }
                return true;
            }
            case "dnd" -> {
                boolean next = dataStore.toggleDnd(p.getUniqueId());
                p.sendActionBar(PhoneDialogUI.txt("Chế độ Không Làm Phiền: " + (next ? "BẬT" : "TẮT"), next ? 0xfbbf24 : 0x4ade80));
                return true;
            }
            default -> {
                dialogUI.openMainPhone(p);
                return true;
            }
        }
    }
}
