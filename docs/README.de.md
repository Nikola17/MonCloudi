<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Dein All-in-One-Mediaplayer für Filme, Serien, Anime & Live-TV**  
*Verfügbar für Windows, macOS, Linux sowie Android TV / Google TV / Fire TV — identische PC-Oberfläche auf dem Fernseher*

[![Neueste Version](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Version)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Lizenz](https://img.shields.io/badge/Lizenz-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Plattformen](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Neueste Version herunterladen](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Sprachen / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · **🇩🇪 Deutsch** · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ Vorschau

<div align="center">
  <img src="screenshots/home.jpg" alt="Startseite" width="49%" />
  <img src="screenshots/details.jpg" alt="Details" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="IPTV TV-Guide" width="49%" />
  <img src="screenshots/profiles.jpg" alt="Profile & 32 Avatare" width="49%" />
  <br />
  <sub>Screenshots zeigen frei lizenzierte <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) und fiktive Demo-Kanäle.</sub>
</div>

### Highlights
- **Profile wie bei Netflix (32 illustrierte Avatare)**: getrennte Favoriten, Verlauf, Fortsetzen-Positionen und Kinderschutz (Kinderprofil + PIN).
- **Integrierter Universal-Player**: `mpv` am PC und **ExoPlayer (Media3)** auf Android TV (MKV, MP4, HLS, MPEG-TS, mehrere Tonspuren, SRT/VTT/ASS-Untertitel).
- **Schauspieler-Fotos & Filmografie**: funktioniert sofort ohne API-Schlüssel.
- **Multi-Source**: **CloudStream**-Erweiterungen (`.cs3`), **Stremio**-Addons und **IPTV** (Xtream Codes + M3U + EPG).

---

## 📦 Welche Datei herunterladen?

| Gerät | Datei oder Methode | Direktlink |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | **Downloader**-Code: **`6457919`** | [TV-APK herunterladen](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | .wgt-Paket + Entwicklermodus | [.wgt laden](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Anleitung](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [Releases-Seite](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` oder `-x64.dmg` | [Releases-Seite](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-Bit)** | `.deb`, `.rpm`, `.AppImage` oder `.tar.xz` | [Releases-Seite](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Einfache Schritt-für-Schritt-Installation

### 📺 Android TV / Google TV / Fire TV (am einfachsten per Code)

1. Installiere die kostenlose App **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** aus dem Store deines Fernsehers.
2. **Unbekannte Quellen für Downloader erlauben** *(nur einmal nötig)*:
   - **Android TV / Google TV**: *Einstellungen → Apps → Spezieller App-Zugriff → Unbekannte Apps installieren → Downloader → **Aktivieren***.
   - **Fire TV**: *Einstellungen → Mein Fire TV → Entwickleroptionen → Unbekannte Apps installieren → Downloader → **Aktivieren*** *(falls ausgeblendet: unter „Info“ 7-mal auf den Gerätenamen klicken)*.
3. Öffne **Downloader**, gib diesen Code ein und klicke auf **Go**:

```text
6457919
```
*(Oder Kurzlink `aftv.news/6457919`)*

4. Der Download startet automatisch → **Installieren** → **Öffnen**. *(Der Code **`6457919`** ist dauerhaft und lädt immer die neueste Version.)*

---



### 📺 Samsung Smart TV (TizenOS 4.0+)

1:1 PC-Oberfläche, nativer **Samsung AVPlay 4K**-Player, **Stremio-Konto-Sync per QR-Code**, IPTV & XMLTV-EPG.

1. Öffne **Apps** auf dem Samsung-TV, tippe **12345**, aktiviere den **Entwicklermodus**, gib die PC-IP ein und starte den TV neu.
2. Lade **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** herunter und installiere es über Tizen Studio oder unser Skript ([Anleitung](SAMSUNG_TIZEN.md)).

---

### 💻 Windows, 🍎 macOS & 🐧 Linux

- **Windows**: `MonCloudi-x.y.z-setup.exe` starten (`mpv` + Java enthalten). Bei der blauen SmartScreen-Meldung: **Weitere Informationen → Trotzdem ausführen**.
- **macOS**: `.dmg` öffnen, in *Programme* ziehen, `brew install mpv` ausführen, beim ersten Start **Rechtsklick → Öffnen**.
- **Linux**: `mpv` installieren und `.deb`, `.rpm` oder `.AppImage` verwenden.

---

## 🧩 Erweiterungen & Quellen (Addons) installieren

> [!WARNING]
> **WICHTIGER HINWEIS — EXTERNE & UNABHÄNGIGE LINKS**  
> **MonCloudi ist ein leerer Mediaplayer**: Es werden keine Filme, Serien, TV-Sender oder Erweiterungen gehostet oder vorinstalliert.  
> **Die unten genannten Websites sind KEIN TEIL von MonCloudi.** Es handelt sich um **100 % externe, unabhängige Community-Seiten**, die weder vom Entwickler betrieben noch kontrolliert werden. Jeder Nutzer ist selbst für die hinzugefügten Quellen verantwortlich.

| Sprache | Typ | Externe Community-Seite *(nicht Teil von MonCloudi)* | Geräte |
|---|---|---|---|
| 🇫🇷 **Französisch** | **Stremio**-Addons FR | [stremiofr.me](https://stremiofr.me/) | PC, Android TV |
| 🇫🇷 **Französisch** & 🌍 **Multi** | **CloudStream**-Repos (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **International / Alle Sprachen** | **CloudStream**-Wiki nach Sprache | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **International / Alle Sprachen** | Weltweiter **Stremio**-Katalog | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV |

- **CloudStream (PC & Android TV)**: *Addons → CloudStream → Repository hinzufügen* → Link (`repo.json`, `cloudstreamrepo://` oder Kurzcode) einfügen → **Installieren**.
- **Stremio (PC & Android TV)**: Link mit **`manifest.json`** kopieren → *Addons → Stremio → Addon hinzufügen*.
- **IPTV (PC & Android TV)**: *Addons → IPTV → Konto hinzufügen* → **Xtream Codes** oder **.m3u**-Playlist.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="MonCloudi Addon-Zentrale" width="85%" />
</p>

---

## 🛠️ Entwicklerinfos & Lizenz

- **Technik & Kompilieren**: [DEVELOPMENT.md](DEVELOPMENT.md) · **Lizenz**: GPL-3.0.
