# NghienPhone (`v5.1.0`)

A lightweight, **zero-client-mod** Smartphone & 3D Proximity Voice plugin for **Paper 26.3** inspired by *Migzu's HandyPhone* and *Simple Voice Chat* — running on Java PC, Android mobile launchers, and Bedrock/Geyser clients.

> **Project Owner:** [HoangHaoHanx](https://github.com/HoangHaoHanx) · **Co-developed with:** Google Antigravity

---

## Features

### 1. Modless 3D Proximity Voice & Cross-World Calls (WebRTC + Web Audio HRTF)
- Embedded **HTTP/1.1 + RFC 6455 WebSocket + WebRTC Signaling** server built straight into the `.jar` (zero extra plugins or external servers required).
- Real-time **3D spatial audio** (`PannerNode` HRTF + linear distance attenuation across 32 blocks), plus **1-on-1 Calls** (dial by username or phone number) and **Group Voice Rooms** across Overworld, Nether, and End.
- **Built-in Real-Time Voice Changer** (6 live DSP modes routed through Web Audio into WebRTC): Normal, Robot, Chipmunk, Demon, Cave Echo, and Walkie-Talkie Radio + **Mic Echo Self-Test**.
- **6-Button Synthesized 3D Meme Soundboard** (100% pure Web Audio synthesis, zero external MP3 links): Vine Boom, Creeper Fuse Hiss, Police Siren, Airhorn, Bruh Fail, and Doorbell — heard in 3D by nearby players.

### 2. Built-in Multi-Provider Auto-HTTPS Tunnel (For Shared Minecraft Hosting)
Modern browsers require `HTTPS` (or `localhost`) for `getUserMedia` microphone access. `NghienPhone` includes an automatic, single-generation locked tunnel manager (`HttpsTunnelManager.java`) with live `/health` `200 OK` verification:
- **Permanent Free Static Domain (Recommended)**: Supports **Ngrok Free Static Domain** (`ngrok-token` + `ngrok-domain`, configurable live in-game with `/phone setngrok <token> <domain>`). Automatically downloads and extracts the official `ngrok` Linux binary using pure Java GZIP+TAR (no `tar` or `ssh` required on Pterodactyl hosts).
- **Permanent Custom Domain**: Supports **Cloudflare Named Tunnel** (`cloudflare-token`).
- **Zero-Signup Fallback**: Automatically downloads the standalone **Pinggy** Linux binary (no `ssh` required, works cleanly in regions where `*.trycloudflare.com` is DNS-filtered), locked to 1 stable link for the full 60-minute session, with fallback to `localhost.run` and `cloudflared`.

### 3. 100% In-Game SMS Messenger (Zero Public Chat Spam)
- Every player receives a unique persistent phone number (`09xx-xxx-xxx`).
- Start 1-on-1 threads by **Username OR Phone Number** (with or without dashes) or chat in the `#ALL` server group channel.
- Public chat stays completely clean (`sms.show-in-chat: false` by default) — incoming messages trigger a subtle note-block chime, ActionBar badge, and unread thread counters inside the native Paper 26.3 Dialog inbox.

### 4. SecurityCraft-Style Live 60FPS CCTV & Intruder Alarm
- Mount up to 3 persistent security cameras at your base or storage room (`/cctv place <name>`).
- Watch live at native 60FPS directly from the camera lens (position-locked spectator with full 360° head rotation, strict anti-noclip/anti-teleport/anti-combat-log guards, press **Shift** or `/cctv off` to return instantly to your exact spot).
- **Automatic Intruder Alarm**: Alerts the owner (note-block siren + ActionBar + live red banner on the Web Mic tab) whenever an untrusted player enters the configurable `12`-block alert radius. Supports a per-camera **Trusted Friends** whitelist.

### 5. AirDrop Item Delivery, Quick Party Rally, Death GPS & DND
- **AirDrop (`/airdrop`)**: Send your held item to any online player anywhere on the server with an Accept/Decline confirmation dialog. Fully anti-dupe & anti-loss (auto-refunds on decline, full inventory, disconnect, 60-second expiry, or server shutdown).
- **Quick Party (`/party`)**: Create a rally event (e.g. Ender Dragon, PvP) — players who click **Join** are automatically placed into the same cross-world Voice Group Room and receive a live ActionBar GPS arrow pointing to the rally coordinates.
- **Death GPS (`/gps death`)**: Automatically saves your latest death coordinates (`PlayerDeathEvent`) and guides you back with a live directional arrow (`↑ ↗ → ↘ ↓ ↙ ← ↖`) and distance meter on the ActionBar.
- **Do Not Disturb (`/dnd`)**: Silences incoming call rings, CCTV alarms, AirDrop prompts, and SMS chimes.

---

## Commands

| Command | Aliases | Description |
| :--- | :--- | :--- |
| `/phone` | `/dienthoai`, `/sp`, `/handyphone` | Open the Recovery-Compass Smartphone UI (`/phone give`, `/phone setngrok <token> <domain>`, `/phone seturl <url>`, `/phone tunnel`, `/phone reload`) |
| `/mic` | `/voice`, `/mic3d` | Get your personal tokenized HTTPS link for 3D Mic, Voice Changer & Soundboard |
| `/call <target>` | `/goi` | Call a player by username or phone number, join a group room (`/call group <name>`), or `accept` / `decline` / `end` |
| `/sms [target] [msg]` | `/nhantin`, `/msgphone` | Open the in-game SMS Inbox/Thread or send an SMS by username or phone number |
| `/cctv` | `/camera`, `/cam`, `/anninh` | Open CCTV manager (`/cctv place <name>`, `/cctv watch`, `/cctv off`) |
| `/airdrop` | `/ship`, `/guido` | Send your held item to another player (`/airdrop <name/number>`, `accept`, `decline`) |
| `/party` | `/keo`, `/tapket` | Create or join a Quick Party (`/party create <title>`, `/party join <host>`, `leave`, `disband`) |
| `/gps` | `/toado`, `/deathgps` | Track your latest Death Point (`/gps death`), share coordinates (`/gps <name/number>`), or `/gps off` |
| `/dnd` | `/khonglamphien` | Toggle Do Not Disturb mode |

---

## Permanent Free HTTPS Setup (Ngrok Static Domain)

1. Sign up for a free account at [dashboard.ngrok.com](https://dashboard.ngrok.com) (no credit card required).
2. Copy your **Authtoken** and claim your **Free Static Domain** (e.g., `your-server.ngrok-free.dev`).
3. Run one command in-game as an admin (or paste into `plugins/NghienPhone/config.yml`):
   ```text
   /phone setngrok <YOUR_AUTHTOKEN> <your-server.ngrok-free.dev>
   ```
4. Done! Players always receive one permanent, trusted HTTPS link that works on Chrome/Safari mobile and desktop.

---

## Building from Source

Requires **JDK 21+** and the **Paper 26.3 API** JARs:

```bash
mkdir -p build dist
javac --release 21 -encoding UTF-8 -cp "/path/to/paper-26.3-libs/*" -d build src/vn/nghiensmp/phone/*.java
cp -r resources/* build/
jar cf dist/NghienPhone.jar -C build .
```

Run the included integration test (`test/PhoneIntegrationTest.java`) to verify JSON serialization, client-font Dialog safety, pure-Java `.tgz` extraction, and live HTTP/WebSocket + WebRTC signaling relay.
