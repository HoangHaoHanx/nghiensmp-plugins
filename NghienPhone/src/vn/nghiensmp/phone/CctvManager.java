package vn.nghiensmp.phone;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;

/**
 * SecurityCraft-Style Full-HD 60FPS Live CCTV Security Camera & Intruder Alarm System!
 *  - Place up to N cameras at your base/storage room (/cctv place <name>)
 *  - Watch live at native 60FPS right from the camera lens (position-locked SPECTATOR — rotate head 360° freely,
 *    ZERO noclip/movement exploit, press SHIFT or /cctv off to return instantly to your exact original spot!)
 *  - Automatic Intruder Alarm (note-block siren + ActionBar + WebSocket Mic-tab alert) when any untrusted
 *    player walks within alert-radius!
 */
public final class CctvManager implements Listener {

    public static final class Camera {
        public final String id;
        public final UUID ownerUuid;
        public final String ownerName;
        public volatile String label;
        public final String worldName;
        public final double x;
        public final double y;
        public final double z;
        public volatile float yaw;
        public volatile float pitch;
        public final List<String> trustedNames = new CopyOnWriteArrayList<>();
        public volatile long lastAlertMs = 0L;
        public volatile String lastIntruderName = null;
        public volatile long lastIntruderTimeMs = 0L;

        public Camera(String id, UUID ownerUuid, String ownerName, String label,
                      String worldName, double x, double y, double z, float yaw, float pitch) {
            this.id = id;
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.label = label;
            this.worldName = worldName;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }

        public Location toLocation() {
            World w = Bukkit.getWorld(worldName);
            if (w == null) return null;
            return new Location(w, x, y, z, yaw, pitch);
        }

        public boolean isTrusted(Player p) {
            if (p.getUniqueId().equals(ownerUuid)) return true;
            for (String t : trustedNames) {
                if (t.equalsIgnoreCase(p.getName())) return true;
            }
            return false;
        }
    }

    public record ViewSession(String cameraId, String cameraLabel, Location cameraLoc,
                              Location returnLoc, GameMode returnMode) {}

    private final NghienPhonePlugin plugin;
    private final Map<String, Camera> cameras = new ConcurrentHashMap<>();
    private final Map<UUID, ViewSession> activeViewers = new ConcurrentHashMap<>();
    private final Set<UUID> internalTeleportBypass = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastDamagedMs = new ConcurrentHashMap<>();
    private final Map<UUID, String> recentAlerts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> recentAlertExpireMs = new ConcurrentHashMap<>();
    private File cctvFile;

    public CctvManager(NghienPhonePlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void shutdown() {
        for (UUID uid : new ArrayList<>(activeViewers.keySet())) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null) stopWatching(p, false);
        }
        activeViewers.clear();
        save();
    }

    // ==========================================================================
    // CAMERA CRUD & LIVE 60FPS LOCKED VIEWING
    // ==========================================================================

    public Camera placeCamera(Player owner, String rawLabel) {
        int maxCams = plugin.getConfig().getInt("cctv.max-cameras-per-player", 3);
        if (!owner.hasPermission("nghienphone.admin") && getCamerasFor(owner.getUniqueId()).size() >= maxCams) {
            owner.sendActionBar(PhoneDialogUI.txt("Bạn đã lắp tối đa " + maxCams + " Camera CCTV! Hãy gỡ bớt trước.", 0xfca5a5));
            return null;
        }
        Location eye = owner.getEyeLocation();
        if (eye.getWorld() == null) return null;
        String label = (rawLabel == null || rawLabel.isBlank())
                ? ("Cam #" + (getCamerasFor(owner.getUniqueId()).size() + 1))
                : rawLabel.trim();
        if (label.length() > 20) label = label.substring(0, 20);

        String id = "cam_" + (System.currentTimeMillis() % 100000) + "_" + (int) (Math.random() * 900 + 100);
        Camera cam = new Camera(
                id, owner.getUniqueId(), owner.getName(), label,
                eye.getWorld().getName(), eye.getX(), eye.getY(), eye.getZ(), eye.getYaw(), eye.getPitch()
        );
        cameras.put(id, cam);
        save();
        owner.playSound(eye, Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.6f);
        owner.sendActionBar(PhoneDialogUI.txt("✓ Đã lắp Camera CCTV [" + label + "] tại vị trí hiện tại!", 0x4ade80));
        return cam;
    }

    public boolean startWatching(Player player, Camera cam) {
        if (cam == null) return false;
        if (isWatching(player.getUniqueId())) {
            stopWatching(player, false);
        }
        // Anti-exploit checks: block while in combat, falling, or on fire!
        long now = System.currentTimeMillis();
        if ((now - lastDamagedMs.getOrDefault(player.getUniqueId(), 0L)) < 8000L) {
            player.sendActionBar(PhoneDialogUI.txt("Không thể xem CCTV khi vừa bị tấn công (đợi 8 giây)!", 0xfca5a5));
            return false;
        }
        if (player.getFallDistance() > 2.0f || player.getFireTicks() > 0) {
            player.sendActionBar(PhoneDialogUI.txt("Hãy đứng yên ở nơi an toàn trước khi mở xem CCTV!", 0xfca5a5));
            return false;
        }
        Location camLoc = cam.toLocation();
        if (camLoc == null || camLoc.getWorld() == null) {
            player.sendActionBar(PhoneDialogUI.txt("Thế giới của Camera này hiện không khả dụng!", 0xfca5a5));
            return false;
        }

        Location returnLoc = player.getLocation().clone();
        GameMode returnMode = player.getGameMode();
        Location eyeMount = camLoc.clone().subtract(0, 1.62, 0); // Align spectator eyes to exact camera lens height
        ViewSession vs = new ViewSession(cam.id, cam.label, eyeMount, returnLoc, returnMode);
        activeViewers.put(player.getUniqueId(), vs);

        internalTeleportBypass.add(player.getUniqueId());
        try {
            player.setGameMode(GameMode.SPECTATOR);
            player.teleport(eyeMount);
        } finally {
            internalTeleportBypass.remove(player.getUniqueId());
        }
        player.playSound(eyeMount, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.4f);
        player.sendActionBar(PhoneDialogUI.txt("● REC [" + cam.label + "] • Xoay góc nhìn tự do • Nhấn SHIFT để thoát!", 0x4ade80));
        return true;
    }

    public boolean stopWatching(Player player, boolean notify) {
        ViewSession vs = activeViewers.remove(player.getUniqueId());
        if (vs == null) return false;
        internalTeleportBypass.add(player.getUniqueId());
        try {
            player.teleport(vs.returnLoc());
            player.setGameMode(vs.returnMode());
        } finally {
            internalTeleportBypass.remove(player.getUniqueId());
        }
        if (notify) {
            player.playSound(vs.returnLoc(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 1.2f);
            player.sendActionBar(PhoneDialogUI.txt("Đã thoát chế độ xem Camera [" + vs.cameraLabel() + "].", 0x94a3b8));
        }
        return true;
    }

    public boolean isWatching(UUID uid) {
        return activeViewers.containsKey(uid);
    }

    public boolean removeCamera(String camId, Player requester) {
        Camera cam = cameras.get(camId);
        if (cam == null) return false;
        if (requester != null && !cam.ownerUuid.equals(requester.getUniqueId()) && !requester.hasPermission("nghienphone.admin")) {
            requester.sendActionBar(PhoneDialogUI.txt("Bạn không phải chủ Camera này!", 0xfca5a5));
            return false;
        }
        for (Map.Entry<UUID, ViewSession> e : activeViewers.entrySet()) {
            if (e.getValue().cameraId().equals(camId)) {
                Player vp = Bukkit.getPlayer(e.getKey());
                if (vp != null) stopWatching(vp, true);
            }
        }
        cameras.remove(camId);
        save();
        return true;
    }

    public void addTrusted(Camera cam, String friendName) {
        if (cam == null || friendName == null || friendName.isBlank()) return;
        String clean = plugin.getDataStore().resolvePeerName(friendName);
        if (clean.isEmpty()) return;
        for (String existing : cam.trustedNames) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        cam.trustedNames.add(clean);
        save();
    }

    public void clearTrusted(Camera cam) {
        if (cam == null) return;
        cam.trustedNames.clear();
        save();
    }

    public Camera getCamera(String id) { return cameras.get(id); }

    public List<Camera> getCamerasFor(UUID ownerUuid) {
        List<Camera> out = new ArrayList<>();
        for (Camera c : cameras.values()) {
            if (c.ownerUuid.equals(ownerUuid)) out.add(c);
        }
        return out;
    }

    public String getActiveAlertFor(UUID ownerUuid) {
        Long exp = recentAlertExpireMs.get(ownerUuid);
        if (exp == null || System.currentTimeMillis() > exp) {
            recentAlerts.remove(ownerUuid);
            recentAlertExpireMs.remove(ownerUuid);
            return null;
        }
        return recentAlerts.get(ownerUuid);
    }

    // ==========================================================================
    // SECURITY GUARDS WHILE WATCHING CCTV (ZERO NOCLIP / ZERO TELEPORT EXPLOIT!)
    // ==========================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        ViewSession vs = activeViewers.get(event.getPlayer().getUniqueId());
        if (vs == null) return;
        Location to = event.getTo();
        if (to == null) return;
        // Allow free 360-degree camera head rotation, but lock X/Y/Z strictly to the camera mount!
        if (to.getX() != vs.cameraLoc().getX()
                || to.getY() != vs.cameraLoc().getY()
                || to.getZ() != vs.cameraLoc().getZ()) {
            Location locked = vs.cameraLoc().clone();
            locked.setYaw(to.getYaw());
            locked.setPitch(to.getPitch());
            event.setTo(locked);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        UUID uid = event.getPlayer().getUniqueId();
        if (activeViewers.containsKey(uid) && !internalTeleportBypass.contains(uid)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onSneakExit(PlayerToggleSneakEvent event) {
        if (event.isSneaking() && activeViewers.containsKey(event.getPlayer().getUniqueId())) {
            Bukkit.getScheduler().runTask(plugin, () -> stopWatching(event.getPlayer(), true));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommandWhileViewing(PlayerCommandPreprocessEvent event) {
        if (!activeViewers.containsKey(event.getPlayer().getUniqueId())) return;
        String msg = event.getMessage().toLowerCase(Locale.ROOT).trim();
        if (!msg.startsWith("/cctv") && !msg.startsWith("/cam")) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(PhoneDialogUI.txt("Nhấn SHIFT hoặc /cctv off để thoát Camera trước khi dùng lệnh khác!", 0xfbbf24));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p) {
            lastDamagedMs.put(p.getUniqueId(), System.currentTimeMillis());
            if (activeViewers.containsKey(p.getUniqueId())) {
                stopWatching(p, true);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stopWatching(event.getPlayer(), false);
        lastDamagedMs.remove(event.getPlayer().getUniqueId());
    }

    // ==========================================================================
    // INTRUDER ALARM & REC ACTIONBAR TICK (CALLED EVERY 2s)
    // ==========================================================================

    public void tickIntruderScan() {
        double radius = plugin.getConfig().getDouble("cctv.alert-radius", 12.0);
        double radSq = radius * radius;
        long cooldownMs = plugin.getConfig().getLong("cctv.alert-cooldown-seconds", 15L) * 1000L;
        long now = System.currentTimeMillis();

        // Keep REC indicator crisp for active CCTV viewers
        for (Map.Entry<UUID, ViewSession> e : activeViewers.entrySet()) {
            Player vp = Bukkit.getPlayer(e.getKey());
            if (vp != null && vp.isOnline()) {
                vp.sendActionBar(PhoneDialogUI.txt("● REC [" + e.getValue().cameraLabel()
                        + "] • Xoay để quan sát • Nhấn SHIFT hoặc /cctv off để thoát!", 0x4ade80));
            }
        }

        for (Camera cam : cameras.values()) {
            Location loc = cam.toLocation();
            if (loc == null || loc.getWorld() == null) continue;
            if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) continue;

            loc.getWorld().spawnParticle(Particle.END_ROD, loc, 1, 0, 0, 0, 0);

            Player intruder = null;
            double closestSq = radSq;
            for (Player p : loc.getWorld().getPlayers()) {
                if (p.getGameMode() == GameMode.SPECTATOR || cam.isTrusted(p)) continue;
                double d2 = p.getLocation().distanceSquared(loc);
                if (d2 <= closestSq) {
                    closestSq = d2;
                    intruder = p;
                }
            }

            if (intruder != null) {
                cam.lastIntruderName = intruder.getName();
                cam.lastIntruderTimeMs = now;
                if ((now - cam.lastAlertMs) >= cooldownMs) {
                    cam.lastAlertMs = now;
                    int dist = (int) Math.round(Math.sqrt(closestSq));
                    recentAlerts.put(cam.ownerUuid, "Kẻ lạ: " + intruder.getName() + " (" + dist + "m)");
                    recentAlertExpireMs.put(cam.ownerUuid, now + 30_000L);

                    Player owner = Bukkit.getPlayer(cam.ownerUuid);
                    if (owner != null && owner.isOnline() && !plugin.getDataStore().isDnd(cam.ownerUuid)) {
                        owner.playSound(owner.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.9f, 1.8f);
                        owner.playSound(owner.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.9f, 1.2f);
                        owner.sendActionBar(PhoneDialogUI.txt("⚠ [CCTV " + cam.label + "] Phát hiện kẻ lạ: "
                                + intruder.getName() + " (cách " + dist + "m)! Gõ /cctv để xem ngay!", 0xef4444));
                        plugin.pushCctvAlertToWeb(cam.ownerUuid, cam.label, intruder.getName(), dist);
                    }
                }
            }
        }
    }

    // ==========================================================================
    // PERSISTENCE (cctv.yml)
    // ==========================================================================

    private void load() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        cctvFile = new File(plugin.getDataFolder(), "cctv.yml");
        if (!cctvFile.exists()) return;
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(cctvFile);
        ConfigurationSection sec = cfg.getConfigurationSection("cameras");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            try {
                UUID owner = UUID.fromString(sec.getString(id + ".owner-uuid", ""));
                Camera cam = new Camera(
                        id, owner,
                        sec.getString(id + ".owner-name", "?"),
                        sec.getString(id + ".label", "Cam"),
                        sec.getString(id + ".world", "world"),
                        sec.getDouble(id + ".x"),
                        sec.getDouble(id + ".y"),
                        sec.getDouble(id + ".z"),
                        (float) sec.getDouble(id + ".yaw"),
                        (float) sec.getDouble(id + ".pitch")
                );
                cam.trustedNames.addAll(sec.getStringList(id + ".trusted"));
                cameras.put(id, cam);
            } catch (Throwable ignored) {}
        }
    }

    private synchronized void save() {
        if (cctvFile == null) cctvFile = new File(plugin.getDataFolder(), "cctv.yml");
        FileConfiguration cfg = new YamlConfiguration();
        for (Camera c : cameras.values()) {
            String p = "cameras." + c.id;
            cfg.set(p + ".owner-uuid", c.ownerUuid.toString());
            cfg.set(p + ".owner-name", c.ownerName);
            cfg.set(p + ".label", c.label);
            cfg.set(p + ".world", c.worldName);
            cfg.set(p + ".x", c.x);
            cfg.set(p + ".y", c.y);
            cfg.set(p + ".z", c.z);
            cfg.set(p + ".yaw", c.yaw);
            cfg.set(p + ".pitch", c.pitch);
            cfg.set(p + ".trusted", new ArrayList<>(c.trustedNames));
        }
        try { cfg.save(cctvFile); } catch (Throwable ignored) {}
    }
}
