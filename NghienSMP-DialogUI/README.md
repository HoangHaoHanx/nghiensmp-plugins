# NghienSMP-DialogUI (`v2.3.0`)

A native **Paper 26.3 Dialog API** Authentication & Game-Mode Selector plugin designed for cross-platform servers with custom Resource Packs — delivering a clean, distraction-free onboarding flow for both **Mobile** (Zalith / Horizon / Pojav) and **PC** players.

> **Project Owner:** [HoangHaoHanx](https://github.com/HoangHaoHanx) · **Co-developed with:** Google Antigravity

---

## Features

- **Pre-Login Device Mode Picker (`ask-device-before-auth: true`)**:
  - Prompts players to choose **Mobile** or **PC** right after Resource Pack loading completes (with smart debounce & network timeout fallback).
  - **Mobile Mode**: Clean, lightweight login/register forms (no heavy book frame overlay) followed by simple, touch-friendly mode buttons.
  - **PC Mode**: Full Royal Book Login/Register UI with custom resource-pack logo framing and 3D Hoplite-style Mode Selector cards.
- **AuthMe Integration (`AuthMeHook.java`)**:
  - Hooks into AuthMe to verify passwords, register new accounts, log players in seamlessly, and change passwords via `/doimk` directly inside Paper 26.3 Native Dialogs.
- **Clean Waiting Lobby HUD Silencing**:
  - Automatically hides public chat, Scoreboard (TAB), and BossBars while players are still in the waiting lobby / pre-login phase, then restores everything smoothly the moment they enter a game mode.
  - Includes optional blackout box, player hiding, and automatic dialog re-open protection if a mobile player accidentally taps the hardware Back button.
- **Client Pixel-Font Safe**:
  - Preserves each player's custom pixel font resource pack without forcing `minecraft:default` or bold distortion on dialog buttons.

---

## Commands

| Command | Aliases | Description |
| :--- | :--- | :--- |
| `/chedo` | `/menu`, `/chonchedo`, `/modes`, `/gamemenu`, `/play` | Open the Game Mode Selector (Mobile button view or PC 3D card view) |
| `/doimk` | `/doimatkhau`, `/changepassui` | Open the native Password Change Dialog |
| `/dangnhapui` | `/authui`, `/nsmpui` | Preview or reload the Login & Mode Selector UI configuration |

---

## Soft Dependencies

- **AuthMe** (password login/register/change-password integration)
- **ForcePack** (resource-pack load tracking before opening dialogs)
- **TAB** (lobby scoreboard silencing & restoration)
- **Multiverse-Core** (waiting lobby & multi-world mode routing)
- **ViaVersion** / **Floodgate** (protocol & Bedrock detection)

---

## Building from Source

Requires **JDK 21+** and the **Paper 26.3 API** + **AuthMe API** JARs:

```bash
mkdir -p build dist
javac --release 21 -encoding UTF-8 -cp "/path/to/paper-26.3-libs/*:/path/to/AuthMe.jar" -d build src/vn/nghiensmp/dialogs/*.java
cp -r resources/* build/
jar cf dist/NghienSMP-DialogUI.jar -C build .
```
