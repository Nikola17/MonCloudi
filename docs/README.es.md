<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Tu reproductor multimedia todo en uno para Películas, Series, Anime y TV en vivo**  
*Disponible en Windows, macOS, Linux y Android TV / Google TV / Fire TV — misma interfaz en todas tus pantallas*

[![Última versión](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%C3%9Altima%20versi%C3%B3n)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Licencia](https://img.shields.io/badge/Licencia-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Plataformas](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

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
- **Reproductor integrado multiformato**: `mpv` en PC y **ExoPlayer (Media3)** en Android TV (MKV, MP4, HLS, MPEG-TS, audio múltiple, subtítulos SRT/VTT/ASS).
- **Actores y filmografía sin configuración**: fotos de los actores y sus últimas películas/series al instante (sin clave API).
- **Multifuente**: extensiones **CloudStream** (`.cs3`), addons de **Stremio** y cuentas **IPTV** (Xtream Codes + M3U + Guía EPG) con interfaz VOD moderna.

---

## 📦 ¿Qué archivo descargar?

| Dispositivo | Archivo o método | Enlace rápido |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Código **Downloader**: **`6457919`** | [Descargar APK TV](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | Paquete .wgt + Modo Desarrollador | [Descargar .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Guía](SAMSUNG_TIZEN.md) |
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



### 📺 Samsung Smart TV (TizenOS 4.0+)

Interfaz idéntica al PC, reproductor nativo **Samsung AVPlay 4K**, **sincronización de cuenta Stremio por código QR**, IPTV y Guía TV EPG.

1. Abre **Apps** en tu TV Samsung, escribe **12345**, activa el **Modo Desarrollador**, introduce la IP de tu PC y reinicia la TV.
2. Descarga **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** e instálalo con **Tizen Studio** o nuestros scripts (	izen-tv/scripts/install-samsung-tv.ps1 / .sh).
3. 👉 **[Guía paso a paso para Samsung TV](SAMSUNG_TIZEN.md)**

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
| 🇫🇷 **Francés** | Addons **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | PC, Android TV |
| 🇫🇷 **Francés** y 🌍 **Multi** | Repositorios **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **Internacional / Todos los idiomas** | Wiki **CloudStream** por idioma | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **Internacional / Todos los idiomas** | Catálogo mundial **Stremio** | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV |

### Paso 2 — Añadirlos en MonCloudi

- **CloudStream (PC y Android TV)**: *Addons → CloudStream → Añadir repositorio* → pega el enlace (`repo.json`, `cloudstreamrepo://` o código corto) → **Instalar**.
- **Stremio (PC y Android TV)**: copia el enlace terminado en **`manifest.json`** → *Addons → Stremio → Añadir addon* → pega y guarda.
- **IPTV (PC y Android TV)**: *Addons → IPTV → Añadir cuenta* → **Xtream Codes** o playlist **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="Centro unificado de Addons MonCloudi" width="85%" />
</p>

---

## 🛠️ Documentación técnica y Licencia

- **Desarrolladores y compilación**: [DEVELOPMENT.md](DEVELOPMENT.md) · **Licencia**: GPL-3.0.
