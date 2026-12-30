package vn.nghiensmp.phone;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Streamlined Persistent Storage for NghienPhone v3.0:
 *  - Player Phone Numbers (09xx-xxx-xxx) with instant lookup by EITHER Username OR Phone Number!
 *  - Wallpaper theme, Map ID, DND status
 *  - In-game SMS messages with unread badges & conversation threads (ZERO chat spam)
 *  - Latest Death GPS Point per player
 */
public final class PhoneDataStore {

    public static final class SmsMessage {
        public final String id;
        public final String fromName;
        public final String toName;
        public final String text;
        public final String time;
        public final long epochMs;

        public SmsMessage(String id, String fromName, String toName, String text, String time, long epochMs) {
            this.id = id;
            this.fromName = fromName;
            this.toName = toName;
            this.text = text;
            this.time = time;
            this.epochMs = epochMs;
        }
    }

    public record ConversationSummary(String peerName, String lastPreview, String lastTime, int unreadCount) {}
    public record DeathPoint(String worldName, int x, int y, int z, String time) {}

    private final JavaPlugin plugin;
    private File dataFile;
    private FileConfiguration cfg;
    private final List<SmsMessage> smsList = new CopyOnWriteArrayList<>();
    private final Map<UUID, DeathPoint> deathPoints = new ConcurrentHashMap<>();
    /** Map<viewerNameLower, Map<peerNameLower, lastReadEpochMs>> */
    private final Map<String, Map<String, Long>> smsReadCursor = new ConcurrentHashMap<>();
    /** Digits-only phone number -> latest known playerName */
    private final Map<String, String> numberToName = new ConcurrentHashMap<>();
    /** Player name lower -> formatted phone number */
    private final Map<String, String> nameToNumber = new ConcurrentHashMap<>();

    public PhoneDataStore(JavaPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    private String nowText() {
        return new SimpleDateFormat("HH:mm dd/MM").format(new Date());
    }

    public static String digitsOnly(String s) {
        if (s == null) return "";
        return s.replaceAll("[^0-9]", "");
    }

    public void load() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        dataFile = new File(plugin.getDataFolder(), "phone_data.yml");
        if (!dataFile.exists()) {
            try { dataFile.createNewFile(); } catch (Exception ignored) {}
        }
        cfg = YamlConfiguration.loadConfiguration(dataFile);
        smsList.clear();
        deathPoints.clear();
        smsReadCursor.clear();
        numberToName.clear();
        nameToNumber.clear();

        ConfigurationSection pSec = cfg.getConfigurationSection("players");
        if (pSec != null) {
            for (String uid : pSec.getKeys(false)) {
                String num = pSec.getString(uid + ".number", "");
                String pname = pSec.getString(uid + ".name", "");
                if (!num.isBlank() && !pname.isBlank()) {
                    numberToName.put(digitsOnly(num), pname);
                    nameToNumber.put(pname.toLowerCase(Locale.ROOT), num);
                }
            }
        }

        ConfigurationSection smsSec = cfg.getConfigurationSection("sms");
        if (smsSec != null) {
            for (String key : smsSec.getKeys(false)) {
                smsList.add(new SmsMessage(
                        key,
                        smsSec.getString(key + ".from", "?"),
                        smsSec.getString(key + ".to", "?"),
                        smsSec.getString(key + ".text", ""),
                        smsSec.getString(key + ".time", ""),
                        smsSec.getLong(key + ".epoch", 0L)
                ));
            }
        }

        ConfigurationSection curSec = cfg.getConfigurationSection("sms-read");
        if (curSec != null) {
            for (String viewer : curSec.getKeys(false)) {
                ConfigurationSection sub = curSec.getConfigurationSection(viewer);
                if (sub != null) {
                    Map<String, Long> map = new ConcurrentHashMap<>();
                    for (String peer : sub.getKeys(false)) {
                        map.put(peer.toLowerCase(Locale.ROOT), sub.getLong(peer, 0L));
                    }
                    smsReadCursor.put(viewer.toLowerCase(Locale.ROOT), map);
                }
            }
        }

        ConfigurationSection deathSec = cfg.getConfigurationSection("deaths");
        if (deathSec != null) {
            for (String uuidStr : deathSec.getKeys(false)) {
                try {
                    UUID u = UUID.fromString(uuidStr);
                    deathPoints.put(u, new DeathPoint(
                            deathSec.getString(uuidStr + ".world", "world"),
                            deathSec.getInt(uuidStr + ".x", 0),
                            deathSec.getInt(uuidStr + ".y", 64),
                            deathSec.getInt(uuidStr + ".z", 0),
                            deathSec.getString(uuidStr + ".time", "")
                    ));
                } catch (Exception ignored) {}
            }
        }
    }

    public synchronized void save() {
        cfg.set("sms", null);
        for (SmsMessage m : smsList) {
            String p = "sms." + m.id;
            cfg.set(p + ".from", m.fromName);
            cfg.set(p + ".to", m.toName);
            cfg.set(p + ".text", m.text);
            cfg.set(p + ".time", m.time);
            cfg.set(p + ".epoch", m.epochMs);
        }

        cfg.set("sms-read", null);
        for (Map.Entry<String, Map<String, Long>> e : smsReadCursor.entrySet()) {
            for (Map.Entry<String, Long> sub : e.getValue().entrySet()) {
                cfg.set("sms-read." + e.getKey() + "." + sub.getKey(), sub.getValue());
            }
        }

        cfg.set("deaths", null);
        for (Map.Entry<UUID, DeathPoint> e : deathPoints.entrySet()) {
            DeathPoint dp = e.getValue();
            String p = "deaths." + e.getKey();
            cfg.set(p + ".world", dp.worldName());
            cfg.set(p + ".x", dp.x());
            cfg.set(p + ".y", dp.y());
            cfg.set(p + ".z", dp.z());
            cfg.set(p + ".time", dp.time());
        }

        try {
            cfg.save(dataFile);
        } catch (Exception e) {
            plugin.getLogger().warning("Could not save phone_data.yml: " + e.getMessage());
        }
    }

    // ==================== PHONE NUMBER, LOOKUP, WALLPAPER, MAP ID, DND ====================

    public String getOrCreatePhoneNumber(UUID uuid, String playerName) {
        String key = "players." + uuid + ".number";
        String num = cfg.getString(key);
        boolean dirty = false;
        if (num == null || num.isBlank()) {
            int hash = Math.abs((uuid.toString() + playerName).hashCode());
            int mid = 100 + (hash % 900);
            int end = 100 + ((hash / 900) % 900);
            int pref = 90 + (Math.abs(uuid.hashCode()) % 10);
            num = String.format("0%d%d-%03d-%03d", pref, (hash / 810000) % 10, mid, end);
            cfg.set(key, num);
            dirty = true;
        }
        String storedName = cfg.getString("players." + uuid + ".name", "");
        if (!playerName.equals(storedName)) {
            cfg.set("players." + uuid + ".name", playerName);
            dirty = true;
        }
        numberToName.put(digitsOnly(num), playerName);
        nameToNumber.put(playerName.toLowerCase(Locale.ROOT), num);
        if (dirty) save();
        return num;
    }

    public String getPhoneNumberByName(String playerName) {
        if (playerName == null) return "";
        return nameToNumber.getOrDefault(playerName.toLowerCase(Locale.ROOT), "");
    }

    /**
     * Resolves an input string that can be EITHER a Player Name OR a Phone Number (with or without dashes)!
     * Examples: "HoangHaoHanx", "0956-078-654", "0956078654", "#ALL".
     */
    public String resolvePeerName(String nameOrNumber) {
        if (nameOrNumber == null || nameOrNumber.isBlank()) return "";
        String trimmed = nameOrNumber.trim();
        if (trimmed.equalsIgnoreCase("#ALL")) return "#ALL";

        // 1) Check phone number digits lookup first (e.g. 0956-078-654 or 0956078654)
        String digits = digitsOnly(trimmed);
        if (digits.length() >= 8) {
            String found = numberToName.get(digits);
            if (found != null) return found;
            // Suffix match (last 6 digits) for convenience
            for (Map.Entry<String, String> e : numberToName.entrySet()) {
                if (e.getKey().endsWith(digits)) return e.getValue();
            }
        }

        // 2) Check online player case-insensitively
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (op.getName().equalsIgnoreCase(trimmed)) return op.getName();
        }
        // 3) Check known players in phonebook
        for (String known : numberToName.values()) {
            if (known.equalsIgnoreCase(trimmed)) return known;
        }
        return trimmed;
    }

    public String getWallpaper(UUID uuid) {
        return cfg.getString("players." + uuid + ".wallpaper", "NIGHT");
    }

    public void setWallpaper(UUID uuid, String theme) {
        cfg.set("players." + uuid + ".wallpaper", theme);
        save();
    }

    public int getSavedMapId(UUID uuid) {
        return cfg.getInt("players." + uuid + ".map-id", -1);
    }

    public void setSavedMapId(UUID uuid, int mapId) {
        cfg.set("players." + uuid + ".map-id", mapId);
        save();
    }

    public boolean isDnd(UUID uuid) {
        return cfg.getBoolean("players." + uuid + ".dnd", false);
    }

    public boolean toggleDnd(UUID uuid) {
        boolean next = !isDnd(uuid);
        cfg.set("players." + uuid + ".dnd", next);
        save();
        return next;
    }

    // ==================== IN-GAME SMS MESSENGER ====================

    public SmsMessage addSms(String fromName, String toName, String text, int maxHistory) {
        long now = System.currentTimeMillis();
        String id = "m" + now + "_" + (int) (Math.random() * 999);
        SmsMessage msg = new SmsMessage(id, fromName, toName, text, nowText(), now);
        smsList.add(msg);
        while (smsList.size() > maxHistory) {
            smsList.remove(0);
        }
        String peerForSender = toName.equalsIgnoreCase("#ALL") ? "#all" : toName.toLowerCase(Locale.ROOT);
        markRead(fromName, peerForSender);
        save();
        return msg;
    }

    public void markRead(String viewerName, String peerName) {
        if (viewerName == null || peerName == null) return;
        smsReadCursor.computeIfAbsent(viewerName.toLowerCase(Locale.ROOT), k -> new ConcurrentHashMap<>())
                .put(peerName.toLowerCase(Locale.ROOT), System.currentTimeMillis());
    }

    public void markAllRead(String viewerName) {
        if (viewerName == null) return;
        long now = System.currentTimeMillis();
        Map<String, Long> map = smsReadCursor.computeIfAbsent(viewerName.toLowerCase(Locale.ROOT), k -> new ConcurrentHashMap<>());
        map.put("#all", now);
        for (SmsMessage m : smsList) {
            if (m.toName.equalsIgnoreCase(viewerName)) {
                map.put(m.fromName.toLowerCase(Locale.ROOT), now);
            }
        }
        save();
    }

    public int getUnreadCount(String viewerName, String peerName) {
        if (viewerName == null || peerName == null) return 0;
        String vLow = viewerName.toLowerCase(Locale.ROOT);
        String pLow = peerName.toLowerCase(Locale.ROOT);
        long lastRead = smsReadCursor.getOrDefault(vLow, Collections.emptyMap()).getOrDefault(pLow, 0L);
        int count = 0;
        for (SmsMessage m : smsList) {
            if (m.epochMs <= lastRead) continue;
            if (pLow.equals("#all")) {
                if (m.toName.equalsIgnoreCase("#ALL") && !m.fromName.equalsIgnoreCase(viewerName)) count++;
            } else {
                if (m.fromName.equalsIgnoreCase(peerName) && m.toName.equalsIgnoreCase(viewerName)) count++;
            }
        }
        return count;
    }

    public int getTotalUnread(String viewerName) {
        if (viewerName == null) return 0;
        int total = getUnreadCount(viewerName, "#ALL");
        Set<String> peers = new LinkedHashSet<>();
        for (SmsMessage m : smsList) {
            if (m.toName.equalsIgnoreCase(viewerName) && !m.fromName.equalsIgnoreCase(viewerName)) {
                peers.add(m.fromName.toLowerCase(Locale.ROOT));
            }
        }
        for (String p : peers) {
            total += getUnreadCount(viewerName, p);
        }
        return total;
    }

    public List<ConversationSummary> getConversations(String viewerName) {
        Map<String, SmsMessage> latestByPeerKey = new LinkedHashMap<>();
        Map<String, String> displayPeer = new LinkedHashMap<>();
        for (int i = smsList.size() - 1; i >= 0; i--) {
            SmsMessage m = smsList.get(i);
            String peerDisplay = null;
            if (m.toName.equalsIgnoreCase("#ALL")) {
                peerDisplay = "#ALL";
            } else if (m.fromName.equalsIgnoreCase(viewerName)) {
                peerDisplay = m.toName;
            } else if (m.toName.equalsIgnoreCase(viewerName)) {
                peerDisplay = m.fromName;
            }
            if (peerDisplay == null) continue;
            String key = peerDisplay.toLowerCase(Locale.ROOT);
            if (!latestByPeerKey.containsKey(key)) {
                latestByPeerKey.put(key, m);
                displayPeer.put(key, peerDisplay);
            }
        }
        List<ConversationSummary> out = new ArrayList<>();
        for (Map.Entry<String, SmsMessage> e : latestByPeerKey.entrySet()) {
            String peer = displayPeer.get(e.getKey());
            SmsMessage m = e.getValue();
            String preview = (m.fromName.equalsIgnoreCase(viewerName) ? "Bạn: " : m.fromName + ": ") + m.text;
            if (preview.length() > 34) preview = preview.substring(0, 31) + "...";
            out.add(new ConversationSummary(peer, preview, m.time, getUnreadCount(viewerName, peer)));
        }
        return out;
    }

    public List<SmsMessage> getThreadMessages(String viewerName, String peerName, int limit) {
        List<SmsMessage> all = new ArrayList<>();
        boolean isAll = peerName.equalsIgnoreCase("#ALL");
        for (SmsMessage m : smsList) {
            if (isAll) {
                if (m.toName.equalsIgnoreCase("#ALL")) all.add(m);
            } else {
                boolean match = (m.fromName.equalsIgnoreCase(viewerName) && m.toName.equalsIgnoreCase(peerName))
                        || (m.fromName.equalsIgnoreCase(peerName) && m.toName.equalsIgnoreCase(viewerName));
                if (match) all.add(m);
            }
        }
        if (all.size() <= limit) return all;
        return new ArrayList<>(all.subList(all.size() - limit, all.size()));
    }

    // ==================== DEATH GPS ====================

    public void setDeathPoint(UUID uuid, String worldName, int x, int y, int z) {
        deathPoints.put(uuid, new DeathPoint(worldName, x, y, z, nowText()));
        save();
    }

    public DeathPoint getDeathPoint(UUID uuid) {
        return deathPoints.get(uuid);
    }
}
