package vn.nghiensmp.phone;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * NghienPhone v5.0 — Ultra-Clean Lightweight Smartphone OS (Recovery Compass)!
 * ONLY 5 essential SMP apps:
 *  1) Mic 3D & Gọi Điện (Auto-HTTPS Pinggy/Cloudflare)
 *  2) Hộp Thư SMS 100% trong game (Tên / SĐT, 0 rác khung chat)
 *  3) Camera An Ninh CCTV 60FPS + Báo Động Kẻ Lạ
 *  4) GPS & Vị Trí Chết (ActionBar mũi tên + số mét)
 *  5) Chế độ Không Làm Phiền (DND)
 * Client-font-safe: NEVER forces minecraft:default and NEVER uses bold=true!
 */
public final class PhoneDialogUI implements Listener {

    private final NghienPhonePlugin plugin;

    public PhoneDialogUI(NghienPhonePlugin plugin) {
        this.plugin = plugin;
    }

    public static Component txt(String s, int hex) {
        return Component.text(s)
                .color(TextColor.color(hex))
                .decoration(TextDecoration.BOLD, false)
                .decoration(TextDecoration.ITALIC, false);
    }

    private static ClickCallback.Options opts(int uses) {
        return ClickCallback.Options.builder()
                .uses(uses)
                .lifetime(Duration.ofHours(2))
                .build();
    }

    private static String readInput(DialogResponseView view, String key) {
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

    private ActionButton backHomeBtn() {
        return ActionButton.builder(txt("← Màn Hình Chính", 0xd1d5db))
                .width(120)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openMainPhone(p));
                }, opts(1))).build();
    }

    // ==========================================================================
    // 1. HOME HUB (5 CLEAN APPS)
    // ==========================================================================

    public void openMainPhone(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            openChestPhoneFallback(player);
            return;
        }
        openNativePhoneHub(player);
    }

    public void openNativePhoneHub(Player player) {
        String number = plugin.getDataStore().getOrCreatePhoneNumber(player.getUniqueId(), player.getName());
        boolean micConnected = plugin.isWebConnected(player.getUniqueId());
        boolean dnd = plugin.getDataStore().isDnd(player.getUniqueId());
        int unread = plugin.getDataStore().getTotalUnread(player.getName());
        String callStatus = plugin.getActiveCallSummary(player.getUniqueId());
        String cctvAlert = plugin.getCctvManager().getActiveAlertFor(player.getUniqueId());

        Component body = txt("SĐT của bạn: ", 0x9ca3af).append(txt(number, 0xfef08a))
                .append(txt("  •  Mic 3D: ", 0x9ca3af).append(txt(micConnected ? "Đang bật" : "Chưa bật", micConnected ? 0x4ade80 : 0xfca5a5)))
                .append(Component.newline())
                .append(txt("SMS chưa đọc: ", 0x9ca3af).append(txt(String.valueOf(unread), unread > 0 ? 0xfbbf24 : 0xd1d5db)))
                .append(txt("  •  Không làm phiền: ", 0x9ca3af).append(txt(dnd ? "Bật" : "Tắt", dnd ? 0xfbbf24 : 0xd1d5db)));
        if (cctvAlert != null) {
            body = body.append(Component.newline()).append(txt("⚠ CẢNH BÁO CCTV: " + cctvAlert, 0xef4444));
        }
        if (callStatus != null) {
            body = body.append(Component.newline()).append(txt("☎ Cuộc gọi: " + callStatus, 0x4ade80));
        }

        String smsLabel = unread > 0 ? ("Hộp Thư SMS (" + unread + " mới)") : "Hộp Thư SMS";
        String cctvLabel = cctvAlert != null ? "⚠ Camera CCTV (KẺ LẠ!)" : "Camera An Ninh CCTV";
        int activeParties = plugin.getActiveParties().size();
        String partyLabel = activeParties > 0 ? ("Kèo Party (" + activeParties + " mở)") : "Kèo Party Nhanh";

        List<ActionButton> apps = List.of(
                ActionButton.builder(txt(micConnected ? "Mic 3D & Gọi (Đang bật)" : "Mic 3D & Gọi Điện", micConnected ? 0x4ade80 : 0x86efac))
                        .width(126)
                        .tooltip(txt("Bật Mic 3D, Voice Changer & Soundboard Meme + Gọi 1-1/Nhóm", 0x86efac))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openCallAndMicDialog(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt(smsLabel, unread > 0 ? 0xfbbf24 : 0x60a5fa))
                        .width(126)
                        .tooltip(txt("Nhắn tin trong game theo Tên hoặc SĐT (tắt hẳn SMS ngoài khung chat!)", 0xbae6fd))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsInbox(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt(cctvLabel, cctvAlert != null ? 0xef4444 : 0xf97316))
                        .width(126)
                        .tooltip(txt("Lắp Camera ở nhà/kho, xem trực tiếp 60FPS & báo động kẻ lạ đột nhập!", 0xfed7aa))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openCctvHubDialog(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt("AirDrop / Gửi Đồ", 0x38bdf8))
                        .width(126)
                        .tooltip(txt("Ship nhanh vật phẩm đang cầm trên tay cho bạn bè ở mọi nơi!", 0xbae6fd))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openAirDropDialog(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt(partyLabel, activeParties > 0 ? 0xfacc15 : 0xc084fc))
                        .width(126)
                        .tooltip(txt("Tạo kèo Săn Boss/PvP -> tự gộp Phòng Thoại Nhóm + GPS tập kết!", 0xe9d5ff))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openPartyDialog(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt("GPS & Vị Trí Chết", 0x2dd4bf))
                        .width(126)
                        .tooltip(txt("Dẫn đường ActionBar về chỗ chết gần nhất & chia sẻ tọa độ cho bạn", 0x99f6e4))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openGpsDialog(p));
                        }, opts(1))).build(),

                ActionButton.builder(txt(dnd ? "Tắt Không Làm Phiền" : "Bật Không Làm Phiền", dnd ? 0xfbbf24 : 0x94a3b8))
                        .width(126)
                        .tooltip(txt("Chặn chuông gọi, báo động, AirDrop & tiếng ting SMS khi đang bận", 0xe5e7eb))
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                                boolean next = plugin.getDataStore().toggleDnd(p.getUniqueId());
                                p.sendActionBar(txt("Chế độ Không Làm Phiền: " + (next ? "BẬT" : "TẮT"), next ? 0xfbbf24 : 0x4ade80));
                                openNativePhoneHub(p);
                            });
                        }, opts(1))).build(),

                ActionButton.builder(txt("Đóng Điện Thoại", 0xfca5a5))
                        .width(126)
                        .build()
        );

        final Component finalBody = body;
        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("NghiệnPhone — " + plugin.getServerDisplayName(), 0x38bdf8))
                        .body(List.of(DialogBody.plainMessage(finalBody, 290)))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(apps, null, 2)));
        player.showDialog(dialog);
    }

    // ==========================================================================
    // 2. MIC 3D (AUTO-HTTPS) & VOICE CALLS (BY NAME OR PHONE NUMBER)
    // ==========================================================================

    public void openCallAndMicDialog(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            plugin.sendMicLinkToChat(player);
            return;
        }
        String url = plugin.buildPersonalWebUrl(player);
        boolean https = url.startsWith("https://");
        String status = plugin.getActiveCallSummary(player.getUniqueId());
        String tunnelInfo = plugin.getHttpsTunnelManager().getStatusMessage();

        Component body = txt("Mic 3D Chạy Ngầm (0 cần Mod) + Gọi 1-1 / Nhóm Xuyên Thế Giới", 0x4ade80)
                .append(Component.newline())
                .append(txt("Link Mic: ", 0x9ca3af).append(txt(https ? "HTTPS Đã Xác Thực 200 OK!" : "Đang khởi tạo / HTTP dự phòng", https ? 0x4ade80 : 0xfbbf24)))
                .append(Component.newline())
                .append(txt("Tunnel: " + tunnelInfo, 0x94a3b8))
                .append(Component.newline())
                .append(txt("Cuộc gọi: ", 0x9ca3af).append(txt(status == null ? "Chưa gọi" : status, status == null ? 0xd1d5db : 0x38bdf8)));

        List<ActionButton> btns = new ArrayList<>();
        btns.add(ActionButton.builder(txt("Bật Mic 3D Chạy Ngầm", 0x4ade80))
                .width(126)
                .tooltip(txt("Bấm mở 1 lần để bật Micro 3D rồi quay lại chơi game!", 0x86efac))
                .action(DialogAction.staticAction(ClickEvent.openUrl(url)))
                .build());

        btns.add(ActionButton.builder(txt("Gửi Link Mic Vào Chat", 0x38bdf8))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.sendMicLinkToChat(p));
                }, opts(1))).build());

        btns.add(ActionButton.builder(txt("Gọi 1-1 (Tên / SĐT)", 0x86efac))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String target = readInput(v, "call_target");
                        Bukkit.getScheduler().runTask(plugin, () -> plugin.initiateDirectCall(p, target));
                    }
                }, opts(1))).build());

        btns.add(ActionButton.builder(txt("Vào Phòng Nhóm", 0x60a5fa))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String room = readInput(v, "call_target");
                        Bukkit.getScheduler().runTask(plugin, () -> plugin.joinGroupCall(p, room.isEmpty() ? "Chung" : room));
                    }
                }, opts(1))).build());

        if (status != null) {
            btns.add(ActionButton.builder(txt("Cúp Máy / Rời Phòng", 0xef4444))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.endCall(p);
                            openCallAndMicDialog(p);
                        });
                    }, opts(1))).build());
        }

        if (player.hasPermission("nghienphone.admin")) {
            btns.add(ActionButton.builder(txt("Đổi Tunnel HTTPS (Admin)", 0xfbbf24))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.getHttpsTunnelManager().switchToNextProvider();
                            p.sendActionBar(txt("Đang chuyển sang đường hầm HTTPS kế tiếp...", 0xfbbf24));
                        });
                    }, opts(1))).build());
        }

        int added = 0;
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (op.getUniqueId().equals(player.getUniqueId())) continue;
            String pname = op.getName();
            String pnum = plugin.getDataStore().getOrCreatePhoneNumber(op.getUniqueId(), pname);
            btns.add(ActionButton.builder(txt("Gọi: " + pname, 0xfef08a))
                    .width(126)
                    .tooltip(txt("SĐT: " + pnum, 0xfef08a))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.initiateDirectCall(p, pname));
                    }, opts(1))).build());
            if (++added >= 4) break;
        }

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Mic 3D & Gọi Điện", 0x4ade80))
                        .body(List.of(DialogBody.plainMessage(body, 295)))
                        .inputs(List.of(
                                DialogInput.text("call_target", txt("Tên / SĐT (gọi 1-1) hoặc Tên phòng (gọi nhóm)", 0xbae6fd))
                                        .width(250).maxLength(32).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    public void openIncomingCallDialog(Player callee, Player caller) {
        if (!plugin.supportsNativeDialogs(callee)) {
            callee.sendActionBar(txt("☎ " + caller.getName() + " đang gọi! /call accept hoặc /call decline", 0x4ade80));
            return;
        }
        String num = plugin.getDataStore().getOrCreatePhoneNumber(caller.getUniqueId(), caller.getName());
        Component body = txt(caller.getName() + " (" + num + ") đang gọi thoại cho bạn!", 0xfef08a)
                .append(Component.newline())
                .append(txt("Bấm Nghe Máy để nói chuyện xuyên thế giới!", 0xbae6fd));

        ActionButton accept = ActionButton.builder(txt("Nghe Máy", 0x4ade80))
                .width(120)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.acceptCall(p));
                }, opts(1))).build();

        ActionButton decline = ActionButton.builder(txt("Từ Chối", 0xf87171))
                .width(120)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.declineCall(p));
                }, opts(1))).build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Cuộc Gọi Đến...", 0x4ade80))
                        .body(List.of(DialogBody.plainMessage(body, 260)))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.confirmation(accept, decline)));
        callee.showDialog(dialog);
    }

    // ==========================================================================
    // 3. 100% IN-GAME SMS MESSENGER (BY NAME OR PHONE NUMBER — ZERO CHAT SPAM!)
    // ==========================================================================

    public void openSmsInbox(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendMessage(txt("[NghiệnPhone] Gõ /sms <tên hoặc SĐT> <nội dung> để nhắn tin trong game!", 0x60a5fa));
            return;
        }
        List<PhoneDataStore.ConversationSummary> convs = plugin.getDataStore().getConversations(player.getName());
        int totalUnread = plugin.getDataStore().getTotalUnread(player.getName());
        String myNum = plugin.getDataStore().getOrCreatePhoneNumber(player.getUniqueId(), player.getName());

        Component body = txt("Hộp Thư SMS Nội Bộ • SĐT của bạn: " + myNum, 0x60a5fa)
                .append(Component.newline())
                .append(txt("Chưa đọc: " + totalUnread + " tin • Nhập TÊN người chơi hoặc SĐT (VD: 0956-078-654):", 0x9ca3af));

        List<ActionButton> btns = new ArrayList<>();
        int allUnread = plugin.getDataStore().getUnreadCount(player.getName(), "#ALL");
        btns.add(ActionButton.builder(txt(allUnread > 0 ? "#ALL Nhóm (" + allUnread + " mới)" : "#ALL Nhóm Server", allUnread > 0 ? 0xfbbf24 : 0x38bdf8))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsConversation(p, "#ALL"));
                }, opts(1))).build());

        btns.add(ActionButton.builder(txt("Mở Chat Theo Tên / SĐT", 0x4ade80))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String raw = readInput(v, "new_peer");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            String resolved = plugin.getDataStore().resolvePeerName(raw);
                            if (resolved.isEmpty()) {
                                p.sendActionBar(txt("Hãy nhập tên người chơi hoặc số điện thoại!", 0xfca5a5));
                                openSmsInbox(p);
                            } else {
                                openSmsConversation(p, resolved);
                            }
                        });
                    }
                }, opts(1))).build());

        int added = 0;
        for (PhoneDataStore.ConversationSummary cs : convs) {
            if (cs.peerName().equalsIgnoreCase("#ALL")) continue;
            if (added >= 6) break;
            String peer = cs.peerName();
            String peerNum = plugin.getDataStore().getPhoneNumberByName(peer);
            String label = cs.unreadCount() > 0 ? (peer + " (" + cs.unreadCount() + " mới)") : peer;
            String tip = (peerNum.isEmpty() ? "" : ("SĐT: " + peerNum + " • ")) + "[" + cs.lastTime() + "] " + cs.lastPreview();
            btns.add(ActionButton.builder(txt(label, cs.unreadCount() > 0 ? 0xfbbf24 : 0xe2e8f0))
                    .width(126)
                    .tooltip(txt(tip, 0xd1d5db))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsConversation(p, peer));
                    }, opts(1))).build());
            added++;
        }

        if (totalUnread > 0) {
            btns.add(ActionButton.builder(txt("Đánh Dấu Đã Đọc Hết", 0x94a3b8))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.getDataStore().markAllRead(p.getName());
                            openSmsInbox(p);
                        });
                    }, opts(1))).build());
        }

        int quick = 0;
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (op.getUniqueId().equals(player.getUniqueId())) continue;
            boolean exists = convs.stream().anyMatch(c -> c.peerName().equalsIgnoreCase(op.getName()));
            if (exists) continue;
            String pname = op.getName();
            String pnum = plugin.getDataStore().getOrCreatePhoneNumber(op.getUniqueId(), pname);
            btns.add(ActionButton.builder(txt("+ " + pname, 0x86efac))
                    .width(126)
                    .tooltip(txt("Online • SĐT: " + pnum + " • Bấm để nhắn tin", 0x86efac))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsConversation(p, pname));
                    }, opts(1))).build());
            if (++quick >= 4) break;
        }

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Hộp Thư SMS Messenger", 0x60a5fa))
                        .body(List.of(DialogBody.plainMessage(body, 290)))
                        .inputs(List.of(
                                DialogInput.text("new_peer", txt("Nhập Tên người chơi hoặc SĐT (09xx-xxx-xxx)", 0xbae6fd))
                                        .width(250).maxLength(32).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    public void openSmsConversation(Player player, String rawPeer) {
        String peerName = plugin.getDataStore().resolvePeerName(rawPeer);
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendActionBar(txt("Gõ /sms " + peerName + " <nội dung> để nhắn!", 0x60a5fa));
            return;
        }
        plugin.getDataStore().markRead(player.getName(), peerName);
        List<PhoneDataStore.SmsMessage> thread = plugin.getDataStore().getThreadMessages(player.getName(), peerName, 10);
        String peerNum = peerName.equalsIgnoreCase("#ALL") ? "" : plugin.getDataStore().getPhoneNumberByName(peerName);

        Component body = Component.empty();
        if (thread.isEmpty()) {
            body = txt("Bắt đầu cuộc trò chuyện với " + peerName + (peerNum.isEmpty() ? "" : (" (" + peerNum + ")")) + ".", 0x9ca3af);
        } else {
            for (int i = 0; i < thread.size(); i++) {
                PhoneDataStore.SmsMessage m = thread.get(i);
                if (i > 0) body = body.append(Component.newline());
                boolean mine = m.fromName.equalsIgnoreCase(player.getName());
                body = body.append(txt("[" + m.time + "] ", 0x64748b))
                        .append(txt((mine ? "Bạn" : m.fromName) + ": ", mine ? 0x4ade80 : 0x38bdf8))
                        .append(txt(m.text, 0xf1f5f9));
            }
        }

        List<ActionButton> btns = new ArrayList<>();
        btns.add(ActionButton.builder(txt("Gửi Tin Nhắn", 0x4ade80))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String text = readInput(v, "sms_msg");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!text.isEmpty()) plugin.sendSms(p, peerName, text);
                            openSmsConversation(p, peerName);
                        });
                    }
                }, opts(1))).build());

        btns.add(ActionButton.builder(txt("Làm Mới Tin", 0x38bdf8))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsConversation(p, peerName));
                }, opts(1))).build());

        if (!peerName.equalsIgnoreCase("#ALL")) {
            btns.add(ActionButton.builder(txt("Gọi " + peerName, 0x86efac))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.initiateDirectCall(p, peerName));
                    }, opts(1))).build());

            btns.add(ActionButton.builder(txt("Gửi Tọa Độ GPS", 0x2dd4bf))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.shareGpsWith(p, peerName);
                            openSmsConversation(p, peerName);
                        });
                    }, opts(1))).build());
        }

        ActionButton backInbox = ActionButton.builder(txt("← Hộp Thư SMS", 0xd1d5db))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openSmsInbox(p));
                }, opts(1))).build();

        final Component finalBody = body;
        String header = peerName.equalsIgnoreCase("#ALL")
                ? "SMS • #ALL Nhóm Server"
                : ("SMS • " + peerName + (peerNum.isEmpty() ? "" : (" (" + peerNum + ")")));
        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt(header, 0x60a5fa))
                        .body(List.of(DialogBody.plainMessage(finalBody, 300)))
                        .inputs(List.of(
                                DialogInput.text("sms_msg", txt("Nhập tin nhắn gửi tới " + peerName, 0xbae6fd))
                                        .width(260).maxLength(220).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backInbox, 2)));
        player.showDialog(dialog);
    }

    // ==========================================================================
    // 4. CAMERA AN NINH CCTV 60FPS + BÁO ĐỘNG KẺ LẠ
    // ==========================================================================

    public void openCctvHubDialog(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendMessage(txt("[NghiệnPhone] Dùng /cctv place <tên> để lắp Camera, /cctv watch để xem trực tiếp 60FPS!", 0xf97316));
            return;
        }
        List<CctvManager.Camera> cams = plugin.getCctvManager().getCamerasFor(player.getUniqueId());
        String alert = plugin.getCctvManager().getActiveAlertFor(player.getUniqueId());

        Component body = txt("Camera An Ninh CCTV Trực Tiếp 60FPS — Xem Nhà Từ Xa Siêu Nét!", 0xf97316)
                .append(Component.newline())
                .append(txt("• Đứng tại nhà/kho, nhập tên rồi bấm Lắp Camera Tại Đây.", 0xe5e7eb))
                .append(Component.newline())
                .append(txt("• Khi có kẻ lạ vào bán kính " + (int) plugin.getConfig().getDouble("cctv.alert-radius", 12.0)
                        + "m, ĐT tự hú còi báo động! Khi đang xem, nhấn SHIFT để thoát về vị trí cũ.", 0x9ca3af))
                .append(Component.newline())
                .append(txt("Số Camera đã lắp: " + cams.size() + "/" + plugin.getConfig().getInt("cctv.max-cameras-per-player", 3), 0xfef08a));
        if (alert != null) {
            body = body.append(Component.newline()).append(txt("⚠ Báo động gần nhất: " + alert, 0xef4444));
        }

        List<ActionButton> btns = new ArrayList<>();
        btns.add(ActionButton.builder(txt("Lắp Camera Tại Đây", 0x4ade80))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String name = readInput(v, "cam_name");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            CctvManager.Camera placed = plugin.getCctvManager().placeCamera(p, name);
                            if (placed != null) openCctvControlDialog(p, placed);
                            else openCctvHubDialog(p);
                        });
                    }
                }, opts(1))).build());

        if (plugin.getCctvManager().isWatching(player.getUniqueId())) {
            btns.add(ActionButton.builder(txt("Thoát Xem Camera", 0xef4444))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.getCctvManager().stopWatching(p, true));
                    }, opts(1))).build());
        }

        for (CctvManager.Camera c : cams) {
            boolean recentIntruder = c.lastIntruderName != null && (System.currentTimeMillis() - c.lastIntruderTimeMs) < 60_000L;
            String lbl = (recentIntruder ? "⚠ " : "Cam: ") + c.label;
            String tip = "Tọa độ: " + (int) c.x + ", " + (int) c.y + ", " + (int) c.z + " (" + c.worldName + ")"
                    + (recentIntruder ? (" • Kẻ lạ: " + c.lastIntruderName) : "");
            btns.add(ActionButton.builder(txt(lbl, recentIntruder ? 0xef4444 : 0x38bdf8))
                    .width(126)
                    .tooltip(txt(tip, 0xbae6fd))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openCctvControlDialog(p, c));
                    }, opts(1))).build());
        }

        final Component finalBody = body;
        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Camera An Ninh CCTV", 0xf97316))
                        .body(List.of(DialogBody.plainMessage(finalBody, 300)))
                        .inputs(List.of(
                                DialogInput.text("cam_name", txt("Tên Camera mới (VD: Kho Do, Cong Nha)", 0xfed7aa))
                                        .width(250).maxLength(20).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    public void openCctvControlDialog(Player player, CctvManager.Camera cam) {
        if (!plugin.supportsNativeDialogs(player)) return;
        String trustedList = cam.trustedNames.isEmpty() ? "Chưa có ai" : String.join(", ", cam.trustedNames);
        Component body = txt("Camera [" + cam.label + "] • " + (int) cam.x + ", " + (int) cam.y + ", " + (int) cam.z + " (" + cam.worldName + ")", 0xfef08a)
                .append(Component.newline())
                .append(txt("Bạn bè tin cậy (không báo động): " + trustedList, 0xbae6fd))
                .append(Component.newline())
                .append(txt("Bấm Xem Trực Tiếp 60FPS để quan sát xoay 360° ngay từ ống kính Camera (nhấn SHIFT để quay về)!", 0x9ca3af));

        List<ActionButton> btns = List.of(
                ActionButton.builder(txt("▶ Xem Trực Tiếp 60FPS", 0x4ade80))
                        .width(126)
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.getCctvManager().startWatching(p, cam));
                        }, opts(1))).build(),

                ActionButton.builder(txt("Thêm Bạn Tin Cậy", 0x38bdf8))
                        .width(126)
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) {
                                String friend = readInput(v, "trust_friend");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!friend.isEmpty()) plugin.getCctvManager().addTrusted(cam, friend);
                                    openCctvControlDialog(p, cam);
                                });
                            }
                        }, opts(1))).build(),

                ActionButton.builder(txt("Xóa Bạn Tin Cậy", 0xfbbf24))
                        .width(126)
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                                plugin.getCctvManager().clearTrusted(cam);
                                openCctvControlDialog(p, cam);
                            });
                        }, opts(1))).build(),

                ActionButton.builder(txt("Gỡ Bỏ Camera Này", 0xef4444))
                        .width(126)
                        .action(DialogAction.customClick((v, a) -> {
                            if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                                plugin.getCctvManager().removeCamera(cam.id, p);
                                openCctvHubDialog(p);
                            });
                        }, opts(1))).build()
        );

        ActionButton backCctv = ActionButton.builder(txt("← Danh Sách Camera", 0xd1d5db))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> openCctvHubDialog(p));
                }, opts(1))).build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Quản Lý CCTV: " + cam.label, 0xf97316))
                        .body(List.of(DialogBody.plainMessage(body, 300)))
                        .inputs(List.of(
                                DialogInput.text("trust_friend", txt("Thêm bạn tin cậy (Tên hoặc SĐT)", 0xbae6fd))
                                        .width(250).maxLength(32).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backCctv, 2)));
        player.showDialog(dialog);
    }

    // ==========================================================================
    // 5. AIRDROP / SHIPPER ĐIỆN THOẠI & TẠO KÈO PARTY NHANH
    // ==========================================================================

    public void openAirDropDialog(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendMessage(txt("[NghiệnPhone] Cầm đồ trên tay chính rồi gõ /airdrop <tên hoặc SĐT>!", 0x38bdf8));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        String itemDesc = (hand == null || hand.getType().isAir())
                ? "Tay chính đang trống (hãy cầm món đồ cần gửi!)"
                : (hand.getAmount() + "x " + NghienPhonePlugin.describeItem(hand));

        Component body = txt("AirDrop / Shipper Điện Thoại — Gửi Đồ Từ Xa Kiểu iPhone!", 0x38bdf8)
                .append(Component.newline())
                .append(txt("Đang cầm trên tay chính: ", 0x9ca3af).append(txt(itemDesc, 0xfef08a)))
                .append(Component.newline())
                .append(txt("Lưu ý: Nếu người nhận từ chối hoặc quá 60s không nhận, đồ tự hoàn lại túi bạn!", 0x94a3b8));

        List<ActionButton> btns = new ArrayList<>();
        btns.add(ActionButton.builder(txt("Gửi AirDrop Cho Tên / SĐT", 0x4ade80))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String target = readInput(v, "airdrop_to");
                        Bukkit.getScheduler().runTask(plugin, () -> plugin.sendAirDrop(p, target));
                    }
                }, opts(1))).build());

        int quick = 0;
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (op.getUniqueId().equals(player.getUniqueId())) continue;
            String pname = op.getName();
            btns.add(ActionButton.builder(txt("Ship -> " + pname, 0x38bdf8))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.sendAirDrop(p, pname));
                    }, opts(1))).build());
            if (++quick >= 5) break;
        }

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("AirDrop / Gửi Đồ Qua ĐT", 0x38bdf8))
                        .body(List.of(DialogBody.plainMessage(body, 295)))
                        .inputs(List.of(
                                DialogInput.text("airdrop_to", txt("Nhập Tên hoặc SĐT người nhận", 0xbae6fd))
                                        .width(250).maxLength(32).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    public void openIncomingAirDropDialog(Player recipient, String senderName, String itemDesc) {
        if (!plugin.supportsNativeDialogs(recipient)) {
            recipient.sendActionBar(txt("📦 " + senderName + " gửi AirDrop: " + itemDesc + " • /airdrop accept hoặc decline", 0x38bdf8));
            return;
        }
        Component body = txt(senderName + " muốn AirDrop gửi đồ cho bạn!", 0x38bdf8)
                .append(Component.newline())
                .append(txt("Vật phẩm: ", 0x9ca3af).append(txt(itemDesc, 0xfef08a)))
                .append(Component.newline())
                .append(txt("Bấm Nhận Ngay để đưa thẳng vào túi đồ của bạn!", 0x86efac));

        ActionButton accept = ActionButton.builder(txt("Nhận Ngay", 0x4ade80))
                .width(120)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.acceptAirDrop(p));
                }, opts(1))).build();

        ActionButton decline = ActionButton.builder(txt("Từ Chối", 0xf87171))
                .width(120)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.declineAirDrop(p));
                }, opts(1))).build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("AirDrop Đến!", 0x38bdf8))
                        .body(List.of(DialogBody.plainMessage(body, 260)))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.confirmation(accept, decline)));
        recipient.showDialog(dialog);
    }

    public void openPartyDialog(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendMessage(txt("[NghiệnPhone] Dùng /party create <tên kèo>, /party join <chủ kèo> hoặc /party leave!", 0xc084fc));
            return;
        }
        List<NghienPhonePlugin.PartyEvent> parties = plugin.getActiveParties();
        NghienPhonePlugin.PartyEvent own = plugin.getHostedParty(player.getUniqueId());

        Component body = txt("Kèo Party Nhanh — Tự Gộp Phòng Thoại Nhóm + Bật GPS Tập Kết!", 0xc084fc)
                .append(Component.newline())
                .append(txt("Đang mở: " + parties.size() + " kèo trên server.", 0xfef08a));

        List<ActionButton> btns = new ArrayList<>();
        btns.add(ActionButton.builder(txt(own == null ? "Tạo Kèo Tại Vị Trí Này" : "Cập Nhật Kèo Của Bạn", 0x4ade80))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String title = readInput(v, "party_title");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.createOrUpdateParty(p, title.isEmpty() ? "Săn Boss / Đi End!" : title);
                            openPartyDialog(p);
                        });
                    }
                }, opts(1))).build());

        if (own != null) {
            btns.add(ActionButton.builder(txt("Giải Tán Kèo Của Bạn", 0xef4444))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.disbandParty(p);
                            openPartyDialog(p);
                        });
                    }, opts(1))).build());
        } else {
            btns.add(ActionButton.builder(txt("Rời Kèo / Tắt GPS", 0x94a3b8))
                    .width(126)
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.leaveParty(p);
                            openPartyDialog(p);
                        });
                    }, opts(1))).build());
        }

        for (NghienPhonePlugin.PartyEvent pe : parties) {
            String host = pe.hostName();
            String lbl = "Vào: " + pe.title() + " (" + host + ")";
            if (lbl.length() > 28) lbl = lbl.substring(0, 25) + "...";
            String tip = "Chủ kèo: " + host + " • Tập kết: " + pe.x() + ", " + pe.y() + ", " + pe.z() + " (" + pe.worldName() + ")";
            btns.add(ActionButton.builder(txt(lbl, 0xfacc15))
                    .width(126)
                    .tooltip(txt(tip, 0xfef08a))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.joinParty(p, host));
                    }, opts(1))).build());
        }

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("Kèo Party Nhanh", 0xc084fc))
                        .body(List.of(DialogBody.plainMessage(body, 295)))
                        .inputs(List.of(
                                DialogInput.text("party_title", txt("Tên kèo (VD: Danh Rong End, PvP Spawn)", 0xe9d5ff))
                                        .width(250).maxLength(40).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    // ==========================================================================
    // 6. GPS & DEATH GPS (ACTIONBAR DIRECTION ARROW + METERS)
    // ==========================================================================

    public void openGpsDialog(Player player) {
        if (!plugin.supportsNativeDialogs(player)) {
            player.sendMessage(txt("[NghiệnPhone] Dùng /gps death (về chỗ chết), /gps <tên/SĐT> (gửi GPS), /gps off!", 0x2dd4bf));
            return;
        }
        var loc = player.getLocation();
        PhoneDataStore.DeathPoint dp = plugin.getDataStore().getDeathPoint(player.getUniqueId());
        Component body = txt("Vị trí hiện tại: " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ()
                + " (" + loc.getWorld().getName() + ")", 0x99f6e4)
                .append(Component.newline())
                .append(dp == null
                        ? txt("Vị trí chết gần nhất: Chưa ghi nhận.", 0x9ca3af)
                        : txt("Chỗ chết gần nhất: " + dp.x() + ", " + dp.y() + ", " + dp.z()
                                + " (" + dp.worldName() + " • " + dp.time() + ")", 0xfca5a5));

        List<ActionButton> btns = new ArrayList<>();
        if (dp != null) {
            btns.add(ActionButton.builder(txt("Dẫn Đường Về Chỗ Chết", 0xf87171))
                    .width(126)
                    .tooltip(txt("Bật mũi tên chỉ hướng & số mét trên ActionBar về chỗ chết!", 0xfecaca))
                    .action(DialogAction.customClick((v, a) -> {
                        if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.trackDeathPoint(p));
                    }, opts(1))).build());
        }

        btns.add(ActionButton.builder(txt("Gửi Tọa Độ Cho Bạn", 0x2dd4bf))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) {
                        String to = readInput(v, "gps_to");
                        Bukkit.getScheduler().runTask(plugin, () -> plugin.shareGpsWith(p, to));
                    }
                }, opts(1))).build());

        btns.add(ActionButton.builder(txt("Tắt Dẫn Đường GPS", 0x94a3b8))
                .width(126)
                .action(DialogAction.customClick((v, a) -> {
                    if (a instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> plugin.clearGpsTracker(p));
                }, opts(1))).build());

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(txt("GPS & Vị Trí Chết (Death GPS)", 0x2dd4bf))
                        .body(List.of(DialogBody.plainMessage(body, 290)))
                        .inputs(List.of(
                                DialogInput.text("gps_to", txt("Tên hoặc SĐT bạn bè muốn gửi GPS (hoặc #ALL)", 0x99f6e4))
                                        .width(250).maxLength(32).build()
                        ))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(btns, backHomeBtn(), 2)));
        player.showDialog(dialog);
    }

    // ==========================================================================
    // 6. BEDROCK / GEYSER / LEGACY CHEST GUI FALLBACK
    // ==========================================================================

    private static final class PhoneChestHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() { return null; }
    }

    public void openChestPhoneFallback(Player player) {
        Inventory inv = Bukkit.createInventory(new PhoneChestHolder(), 27, txt("NghiệnPhone", 0x38bdf8));
        ItemStack glass = icon(Material.BLACK_STAINED_GLASS_PANE, " ", 0x334155);
        for (int i = 0; i < 27; i++) inv.setItem(i, glass);

        int unread = plugin.getDataStore().getTotalUnread(player.getName());
        inv.setItem(10, icon(Material.SCULK_SENSOR, "Mic 3D, Voice FX & Soundboard", 0x4ade80, "Bấm lấy link Mic Auto-HTTPS"));
        inv.setItem(11, icon(Material.PAPER, "Hộp Thư SMS (" + unread + " mới)", 0x60a5fa, "Gõ /sms <tên hoặc SĐT> <tin>"));
        inv.setItem(12, icon(Material.OBSERVER, "Camera An Ninh CCTV", 0xf97316, "Gõ /cctv place <tên> hoặc /cctv watch"));
        inv.setItem(13, icon(Material.ENDER_PEARL, "AirDrop / Gửi Đồ", 0x38bdf8, "Cầm đồ gõ /airdrop <tên hoặc SĐT>"));
        inv.setItem(14, icon(Material.FIREWORK_ROCKET, "Kèo Party Nhanh", 0xc084fc, "Gõ /party create <tên> hoặc /party join"));
        inv.setItem(15, icon(Material.COMPASS, "GPS & Vị Trí Chết", 0x2dd4bf, "Bấm dẫn đường về chỗ chết"));
        inv.setItem(16, icon(Material.BELL, "Không Làm Phiền (DND)", 0xfbbf24, "Bấm bật/tắt DND"));
        player.openInventory(inv);
    }

    private static ItemStack icon(Material mat, String name, int hex, String... loreLines) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(txt(name, hex));
            if (loreLines.length > 0) {
                List<Component> lore = new ArrayList<>();
                for (String l : loreLines) lore.add(txt(l, 0x9ca3af));
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    @EventHandler
    public void onChestClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof PhoneChestHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        switch (event.getRawSlot()) {
            case 10 -> { p.closeInventory(); plugin.sendMicLinkToChat(p); }
            case 11 -> { p.closeInventory(); p.sendMessage(txt("[NghiệnPhone] Gõ /sms <tên hoặc SĐT> <nội dung>!", 0x60a5fa)); }
            case 12 -> { p.closeInventory(); p.sendMessage(txt("[NghiệnPhone] Gõ /cctv place <tên> hoặc /cctv watch!", 0xf97316)); }
            case 13 -> { p.closeInventory(); p.sendMessage(txt("[NghiệnPhone] Cầm đồ trên tay rồi gõ /airdrop <tên hoặc SĐT>!", 0x38bdf8)); }
            case 14 -> { p.closeInventory(); p.sendMessage(txt("[NghiệnPhone] Gõ /party create <tên kèo> hoặc /party join <chủ kèo>!", 0xc084fc)); }
            case 15 -> { p.closeInventory(); plugin.trackDeathPoint(p); }
            case 16 -> {
                boolean next = plugin.getDataStore().toggleDnd(p.getUniqueId());
                p.sendActionBar(txt("Chế độ Không Làm Phiền: " + (next ? "BẬT" : "TẮT"), next ? 0xfbbf24 : 0x4ade80));
                p.closeInventory();
            }
            default -> {}
        }
    }
}
