<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Your all-in-one media player for Movies, TV Shows, Anime & Live TV**  
*Available on Windows, macOS, Linux, and Android TV / Google TV / Fire TV — identical PC experience on every screen*

[![Latest Release](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Latest%20Release)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![License](https://img.shields.io/badge/License-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Platforms](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Download Latest Release](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Languages**  
[🇫🇷 Français](../README.md) · **🇬🇧 English** · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ Preview

<div align="center">
  <img src="screenshots/home.jpg" alt="MonCloudi Home" width="49%" />
  <img src="screenshots/details.jpg" alt="Movie & Series Details" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="IPTV TV Guide" width="49%" />
  <img src="screenshots/profiles.jpg" alt="Profiles & 32 Avatars" width="49%" />
  <br />
  <sub>Screenshots feature open-licensed <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) and fictional demo channels/entries.</sub>
</div>

### Key Features
- **Netflix-style Profiles (32 illustrated avatars)**: every family member gets their own favorites, watch history, resume positions, and parental controls (Kids profile + PIN lock).
- **All-format built-in player**: `mpv` on Desktop and **ExoPlayer (Media3)** on Android TV (MKV, MP4, HLS, MPEG-TS, multi-audio, customizable SRT/VTT/ASS subtitles, auto-resume).
- **Rich Details & Cast Photos**: actor portraits and clickable latest filmography **out of the box** (no API key required).
- **Multi-source support**: **CloudStream** extensions (`.cs3`), **Stremio** addons, and **IPTV** accounts (Xtream Codes + M3U + EPG TV Guide) in one modern Netflix / HBO / Prime-style VOD UI.
- **100% free, ad-free, no account needed**: your data stays locally on your device.

---

## 📦 Which file should I download?

| Device | File or method | Quick link |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | **Downloader** code: **`6457919`** | [Download TV APK](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | .wgt package + Developer Mode | [Download .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Full Guide](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` *(or portable `.zip`)* | [Releases Page](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS (Apple Silicon & Intel)** | `MonCloudi-x.y.z-macos-arm64.dmg` or `-x64.dmg` | [Releases Page](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-bit)** | `.deb`, `.rpm`, `.AppImage` or `.tar.xz` | [Releases Page](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Easy Step-by-Step Installation

### 📺 Android TV / Google TV / Fire TV (easiest: using a short code)

No USB drive required — just enter a single code in the free **Downloader** app.

1. On your TV, open **Google Play Store** (or **Amazon Appstore** on Fire TV) and install **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)**.
2. **Allow installing unknown apps for Downloader** *(one-time setup)*:
   - **Android TV / Google TV**: *Settings → Apps → Special app access → Install unknown apps → Downloader → **Enable***.
   - **Amazon Fire TV**: *Settings → My Fire TV → Developer Options → Install unknown apps → Downloader → **Enable*** *(if Developer Options is hidden, open About and click your Fire TV device name 7 times)*.
3. Open **Downloader**, type this code in the address bar and press **Go**:

```text
6457919
```
*(Or short URL `aftv.news/6457919`)*

4. The APK downloads automatically → click **Install** → **Open**.

> [!TIP]
> Code **`6457919`** is **permanent** — it will always download the latest version of MonCloudi TV automatically.

---



### 📺 Samsung Smart TV (TizenOS 4.0+ / 2018–2026 models)

Identical 1:1 PC UI, native **Samsung AVPlay 4K** player, **1-scan QR Stremio account sync**, IPTV & XMLTV EPG TV Guide.

1. Open **Apps** on your Samsung TV, type **12345** on the remote, turn **Developer Mode** ON, enter your PC IP, and reboot the TV.
2. Download **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** and push it via **Tizen Studio** or our 1-click installer (	izen-tv/scripts/install-samsung-tv.ps1 / .sh).
3. 👉 **[Step-by-step Samsung TV tutorial](SAMSUNG_TIZEN.md)**

---

### 💻 Windows 10 & 11

1. Download **`MonCloudi-x.y.z-setup.exe`** from **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)** *(a portable `.zip` with no install is also available)*.
2. Double-click the installer.
3. **Blue "Windows protected your PC" (SmartScreen) screen**:
   - This is normal for free open-source apps without a paid Microsoft certificate.
   - Click **More info** → **Run anyway**.
4. Everything (`mpv` player + Java) is bundled — nothing else to install! Future updates happen right inside the app.

---

### 🍎 macOS & 🐧 Linux

<details>
<summary><b>macOS steps (Apple Silicon M1–M4 & Intel)</b></summary>

1. Download **`MonCloudi-x.y.z-macos-arm64.dmg`** (Apple Silicon) or **`MonCloudi-x.y.z-macos-x64.dmg`** (Intel) from [Releases](https://github.com/Nikola17/MonCloudi/releases/latest).
2. Drag **MonCloudi** into **Applications** and install `mpv` (`brew install mpv`).
3. **First launch only**: right-click MonCloudi → **Open**.

</details>

<details>
<summary><b>Linux steps (Ubuntu, Debian, Fedora, Arch…)</b></summary>

1. Install `mpv`: `sudo apt install mpv` (Debian/Ubuntu/Mint) or `sudo dnf install mpv` (Fedora).
2. Install your package from [Releases](https://github.com/Nikola17/MonCloudi/releases/latest): `.deb`, `.rpm`, or `.AppImage` (`chmod +x` and run).

</details>

---

## 🧩 How to install extensions & sources (Addons)

> [!WARNING]
> **IMPORTANT DISCLAIMER — EXTERNAL & INDEPENDENT LINKS**  
> **MonCloudi is an empty media player**: it does not host, provide, or pre-install any movies, shows, TV channels, or extensions.  
> **The websites listed below ARE NOT PART OF MonCloudi.** They are **100% external, independent community websites**, neither affiliated with, hosted by, nor controlled by the developer of MonCloudi. You are solely responsible for the sources you choose to add.

### Step 1 — Browse an external community directory by language

| Language | Source type | External community site *(not affiliated with MonCloudi)* | Supported devices |
|---|---|---|---|
| 🇫🇷 **French** | French **Stremio** addons | [stremiofr.me](https://stremiofr.me/) | Desktop, Android TV |
| 🇫🇷 **French** & 🌍 **Multi** | **CloudStream** repositories (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | Desktop, Android TV |
| 🌍 **International / All languages** | **CloudStream** Wiki list sorted by language | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | Desktop, Android TV |
| 🌍 **International / All languages** | Worldwide **Stremio** addon catalog | [stremio-addons.net](https://stremio-addons.net/) | Desktop, Android TV |

### Step 2 — Add them in MonCloudi (30 seconds)

- **CloudStream extensions (Desktop & Android TV)**:
  1. Open **Addons → CloudStream → Add repository**.
  2. Paste a repository link (`repo.json`, `cloudstreamrepo://…`, or its **short code**) and confirm.
  3. Click **Install** next to the extensions you want.
- **Stremio addons (Desktop & Android TV)**:
  1. Copy the addon's **`manifest.json`** URL (or `stremio://…` link) from an external Stremio directory.
  2. In MonCloudi, open **Addons → Stremio → Add addon**, paste the link, and save.
- **IPTV accounts (Desktop & Android TV)**:
  1. Open **Addons → IPTV → Add account**.
  2. Choose **Xtream Codes** (server + username + password) or **M3U Playlist** (`.m3u` URL) and save.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="MonCloudi Unified Addons Hub" width="85%" />
</p>

---

## 🛠️ Technical Docs & License

- **Developers, building from source, keyboard shortcuts & architecture**: see [DEVELOPMENT.md](DEVELOPMENT.md).
- **License**: GPL-3.0 (free & open-source).
