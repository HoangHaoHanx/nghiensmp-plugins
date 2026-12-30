# NghienSMP Custom Plugins (Paper 26.3)

A collection of lightweight, zero-bloat **Paper 26.3** Minecraft server plugins designed and built by **HoangHaoHanx** with **Google Antigravity** for modern Survival Multiplayer (SMP) servers — supporting **Java PC, Android mobile launchers (Zalith / Horizon / Pojav), and Bedrock/Geyser** clients with **zero client mods required**.

> **Downloads:** Grab pre-built production `.jar` binaries directly from [GitHub Releases](https://github.com/HoangHaoHanx/nghiensmp-plugins/releases).

---

## Included Plugins

| Plugin | Version | Target API | Summary | Documentation |
| :--- | :---: | :---: | :--- | :--- |
| **NghienPhone** | `5.1.0` | Paper `26.3` | Modless 3D Proximity Voice (WebRTC + Web Audio HRTF), Real-Time Voice Changer & 3D Meme Soundboard, Auto-HTTPS Tunnel (Ngrok Permanent Domain / Pinggy / Cloudflare), In-Game SMS Messenger (by Name or Phone Number, zero chat spam), Live 60FPS Security CCTV + Intruder Alarm, AirDrop Item Delivery, Quick Party Rally & Death GPS | [NghienPhone/README.md](./NghienPhone/README.md) |
| **NghienSMP-DialogUI** | `2.3.0` | Paper `26.3` | Native Paper 26.3 Dialog Authentication & Game Mode Selector with AuthMe hook, Pre-Login Mobile vs. PC Mode Picker, Client Pixel-Font Safety, Waiting Lobby HUD Silencing (Chat/Scoreboard/BossBar) & 3D Mode Frames | [NghienSMP-DialogUI/README.md](./NghienSMP-DialogUI/README.md) |

---

## Key Engineering Highlights

- **Pure Paper 26.3 Native Dialog API**: Uses Paper's native Dialog UI (`io.papermc.paper.dialog.*`) with automatic **27-slot Chest GUI fallback** for Bedrock/Geyser and pre-1.21.6 clients.
- **Client Pixel-Font Safe**: Never forces `minecraft:default` or `bold=true` on UI components so custom resource-pack pixel fonts stay sharp.
- **Zero External Maven Fat-JAR Dependencies**: Both plugins compile cleanly with standard JDK 21+ against Paper 26.3 API alone — tiny JAR footprint (`~104 KB` for `NghienPhone`, `~38 KB` for `NghienSMP-DialogUI`).
- **Bytecode Verified**: Verified against unmodified official **Paper 26.3 Build #277** (0 unresolved symbols, 0 opcode mismatches) plus live HTTP/WebSocket/WebRTC integration tests.

---

## Quick Start

1. Download the `.jar` files from [Releases](https://github.com/HoangHaoHanx/nghiensmp-plugins/releases).
2. Drop them into your Paper `26.3` server's `plugins/` folder.
3. Start the server once to generate default `config.yml` files, then customize according to each plugin's README.

---

## Credits & License

- **Project Owner & Lead Designer**: [HoangHaoHanx](https://github.com/HoangHaoHanx)
- **Co-developed with**: Google Antigravity
- **License**: [MIT License](./LICENSE)
