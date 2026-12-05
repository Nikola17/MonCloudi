<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Tu reproductor multimedia todo en uno para Películas, Series, Anime y TV en vivo**  
*Disponible en Windows, macOS, Linux, Android, Android TV / Fire TV y iPhone / iPad*

[![Última versión](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%C3%9Altima%20versi%C3%B3n)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Licencia](https://img.shields.io/badge/Licencia-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Plataformas](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20%7C%20TV%20%7C%20iOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Descargar la última versión](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Idiomas / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · **🇪🇸 Español** · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ Vista previa

<div align="center">
  <img src="screenshots/home.jpg" alt="Inicio MonCloudi" width="49%" />
  <img src="screenshots/details.jpg" alt="Detalles" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="Guía TV IPTV" width="49%" />
  <img src="screenshots/profiles.jpg" alt="Perfiles y 32 avatares" width="49%" />
  <br />
  <sub>Capturas realizadas con películas libres <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) y canales de demostración ficticios.</sub>
</div>

### Características principales
- **Perfiles estilo Netflix (32 avatares ilustrados)**: cada persona tiene sus favoritos, historial, progreso y control parental (perfil infantil + PIN).
- **Reproductor integrado multiformato**: `mpv` en PC, **ExoPlayer** en Android / Android TV y **MobileVLCKit** en iOS (MKV, MP4, HLS, MPEG-TS, audio múltiple, subtítulos SRT/VTT/ASS).
- **Actores y filmografía sin configuración**: fotos de los actores y sus últimas películas/series al instante (sin clave API).
- **Multifuente**: extensiones **CloudStream** (`.cs3` en PC y Android/TV), addons de **Stremio** y cuentas **IPTV** (Xtream Codes + M3U + Guía EPG).

---

## 📦 ¿Qué archivo descargar?

| Dispositivo | Archivo o método | Enlace rápido |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Código **Downloader**: **`6457919`** | [Descargar APK TV](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📱 Teléfono y Tablet Android** | `MonCloudi-x.y.z-android.apk` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍏 iPhone y iPad (iOS 16+)** | `MonCloudi-x.y.z-ios.ipa` *(sideload)* | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` *(o `.zip` portable)* | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS (Apple Silicon e Intel)** | `MonCloudi-x.y.z-macos-arm64.dmg` o `-x64.dmg` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64 bits)** | `.deb`, `.rpm`, `.AppImage` o `.tar.xz` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Instalación fácil paso a paso

### 📺 Android TV / Google TV / Fire TV (lo más fácil: con código)

1. Instala la aplicación gratuita **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** desde Google Play Store o Amazon Appstore.
2. **Activa orígenes desconocidos para Downloader** *(solo una vez)*:
   - **Android TV / Google TV**: *Ajustes → Aplicaciones → Acceso especial → Instalar aplicaciones desconocidas → Downloader → **Activar***.
   - **Fire TV**: *Configuración → Mi Fire TV → Opciones para desarrolladores → Instalar apps desconocidas → Downloader → **Activar*** *(si no aparece, ve a «Acerca de» y pulsa 7 veces el nombre de tu Fire TV)*.
3. Abre **Downloader**, escribe este código y pulsa **Go**:

```text
6457919
```
*(O el enlace corto `aftv.news/6457919`)*

4. Se descargará automáticamente → pulsa **Instalar** → **Abrir**.

> [!TIP]
> El código **`6457919`** es **permanente**: siempre descargará automáticamente la última versión de MonCloudi TV.

---

### 📱 Teléfono y Tablet Android (instalar APK)

1. Abre **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)** desde tu móvil y descarga **`MonCloudi-x.y.z-android.apk`**.
2. Abre el archivo desde *Descargas*.
3. **Si Android pide permiso de Orígenes desconocidos**: toca **Ajustes** → activa **Confiar en esta fuente / Permitir desde esta fuente** → vuelve atrás y toca **Instalar**.

---

### 🍏 iPhone y iPad (instalar `.ipa` por Sideload)

Descarga **`MonCloudi-x.y.z-ios.ipa`** desde **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)** y elige un método gratuito:

- **Sideloadly (PC Windows o Mac — el más sencillo)**: instala [Sideloadly](https://sideloadly.io/), conecta tu iPhone por USB, arrastra el `.ipa`, introduce tu Apple ID gratuito y pulsa **Start**. En el iPhone ve a *Ajustes → General → VPN y gestión de dispositivos → Confiar* (y activa *Privacidad y seguridad → Modo desarrollador* si lo solicita).
- **AltStore / SideStore**: instala [AltStore](https://altstore.io/) o [SideStore](https://sidestore.io/) y añade el `.ipa` con el botón **`+`** (renovación automática por Wi-Fi cada 7 días).
- **TrollStore**: comparte el `.ipa` hacia TrollStore para una instalación permanente.

> [!NOTE]
> En iOS se incluye el reproductor universal **MobileVLCKit** (MKV, MP4, HLS, MPEG-TS, ASS/SRT) + modo **AVPlayer** (AirPlay/PiP). Por las reglas de Apple, las extensiones `.cs3` de Android solo funcionan en PC y Android; en iOS usa **Stremio** e **IPTV**.

---

### 💻 Windows, 🍎 macOS y 🐧 Linux

- **Windows**: descarga y ejecuta `MonCloudi-x.y.z-setup.exe` (todo incluido: `mpv` + Java). Si aparece la pantalla azul de Windows (*SmartScreen*), pulsa **Más información → Ejecutar de todas formas**.
- **macOS**: abre el `.dmg` (`arm64` para Mac M1–M4, `x64` para Intel), arrastra a *Aplicaciones*, instala `brew install mpv` y en el primer inicio haz **clic derecho → Abrir**.
- **Linux**: instala `mpv` (`sudo apt install mpv` / `sudo dnf install mpv`) e instala el archivo `.deb`, `.rpm` o `.AppImage`.

---

## 🧩 Cómo instalar extensiones y fuentes (Addons)

> [!WARNING]
> **AVISO IMPORTANTE — ENLACES EXTERNOS E INDEPENDIENTES**  
> **MonCloudi es un reproductor vacío**: no aloja, proporciona ni preinstala películas, series, canales ni extensiones.  
> **Los sitios web listados a continuación NO FORMAN PARTE de MonCloudi.** Son sitios comunitarios **100 % externos e independientes**, no afiliados ni controlados por el desarrollador de MonCloudi. Cada usuario es responsable de las fuentes que decide añadir.

### Paso 1 — Directorios comunitarios externos por idioma

| Idioma | Tipo | Sitio comunitario *(externo a MonCloudi)* | Dispositivos |
|---|---|---|---|
| 🇫🇷 **Francés** | Addons **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | PC, Android, Android TV, iOS |
| 🇫🇷 **Francés** y 🌍 **Multi** | Repositorios **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android, Android TV |
| 🌍 **Internacional / Todos los idiomas** | Wiki **CloudStream** por idioma | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android, Android TV |
| 🌍 **Internacional / Todos los idiomas** | Catálogo mundial **Stremio** | [stremio-addons.net](https://stremio-addons.net/) | PC, Android, Android TV, iOS |

### Paso 2 — Añadirlos en MonCloudi

- **CloudStream (PC y Android/TV)**: *Addons → CloudStream → Añadir repositorio* → pega el enlace (`repo.json`, `cloudstreamrepo://` o código corto) → **Instalar**.
- **Stremio (PC, Android/TV e iOS)**: copia el enlace terminado en **`manifest.json`** → *Addons → Stremio → Añadir addon* → pega y guarda.
- **IPTV (PC, Android/TV e iOS)**: *Addons → IPTV → Añadir cuenta* → **Xtream Codes** o playlist **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="Centro unificado de Addons MonCloudi" width="85%" />
</p>

---

## 🛠️ Documentación técnica y Licencia

- **Desarrolladores y compilación**: [DEVELOPMENT.md](DEVELOPMENT.md) · **Licencia**: GPL-3.0.
