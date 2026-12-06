<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Универсальный медиаплеер для фильмов, сериалов, аниме и прямого ТВ**  
*Доступно для Windows, macOS, Linux и Android TV / Google TV / Fire TV — единый интерфейс на ПК и ТВ*

[![Последняя версия](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%D0%92%D0%B5%D1%80%D1%81%D0%B8%D1%8F)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Лицензия](https://img.shields.io/badge/%D0%9B%D0%B8%D1%86%D0%B5%D0%BD%D0%B7%D0%B8%D1%8F-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Платформы](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Скачать последнюю версию](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Языки / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · **🇷🇺 Русский** · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ Обзор

<div align="center">
  <img src="screenshots/home.jpg" alt="Главный экран" width="49%" />
  <img src="screenshots/details.jpg" alt="Страница фильма" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="Телегид IPTV" width="49%" />
  <img src="screenshots/profiles.jpg" alt="Профили и 32 аватара" width="49%" />
  <br />
  <sub>Скриншоты сделаны со свободными фильмами <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) и вымышленными демо-каналами.</sub>
</div>

### Основные возможности
- **Профили в стиле Netflix (32 аватара)**: отдельное избранное, история, продолжение просмотра и детский режим с PIN-кодом для каждого члена семьи.
- **Встроенный всеформатный плеер**: `mpv` на ПК и **ExoPlayer (Media3)** на Android TV (MKV, MP4, HLS, MPEG-TS, несколько аудиодорожек, субтитры SRT/VTT/ASS).
- **Актёры и фильмография без настройки**: фотографии актёров и список их фильмов работают сразу без API-ключей.
- **Поддержка разных источников**: расширения **CloudStream** (`.cs3`), аддоны **Stremio** и **IPTV** (Xtream Codes + M3U + телепрограмма EPG).

---

## 📦 Какой файл скачать?

| Устройство | Файл или способ | Быстрая ссылка |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Код **Downloader**: **`6457919`** | [Скачать APK для ТВ](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | Пакет .wgt + Режим разработчика | [Скачать .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Инструкция](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [Страница Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` или `-x64.dmg` | [Страница Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-bit)** | `.deb`, `.rpm`, `.AppImage` или `.tar.xz` | [Страница Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Простая пошаговая установка

### 📺 Android TV / Google TV / Fire TV (самый простой способ — по коду)

1. Установите бесплатное приложение **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** из магазина приложений ТВ.
2. **Разрешите установку из неизвестных источников для Downloader** *(один раз)*:
   - **Android TV / Google TV**: *Настройки → Приложения → Специальный доступ → Установка неизвестных приложений → Downloader → **Включить***.
   - **Fire TV**: *Настройки → Мой Fire TV → Для разработчиков → Неизвестные приложения → Downloader → **Включить*** *(если пункта нет, зайдите в «О устройстве» и нажмите 7 раз на название Fire TV)*.
3. Откройте **Downloader**, введите этот код и нажмите **Go**:

```text
6457919
```
*(Или короткую ссылку `aftv.news/6457919`)*

4. Файл скачается сам → нажмите **Установить** → **Открыть**. *(Код **`6457919`** постоянный и всегда загружает новейшую версию.)*

---



### 📺 Samsung Smart TV (TizenOS 4.0+)

Интерфейс 1:1 как на ПК, встроенный плеер **Samsung AVPlay 4K**, **синхронизация аккаунта Stremio по QR-коду**, IPTV и телегид EPG.

1. Откройте **Apps** на ТВ Samsung, введите **12345**, включите режим разработчика, укажите IP компьютера и перезагрузите ТВ.
2. Скачайте **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** и установите через Tizen Studio или скрипт ([Подробная инструкция](SAMSUNG_TIZEN.md)).

---

### 💻 Windows, 🍎 macOS и 🐧 Linux

- **Windows**: запустите `MonCloudi-x.y.z-setup.exe` (`mpv` и Java уже внутри). При появлении синего окна *SmartScreen* нажмите **Подробнее → Выполнить в любом случае**.
- **macOS**: перетащите приложение из `.dmg` в *Программы*, выполните `brew install mpv`, при первом запуске — **ПКМ → Открыть**.
- **Linux**: установите `mpv` и установите пакет `.deb`, `.rpm` или запустите `.AppImage`.

---

## 🧩 Как добавить расширения и источники (Addons)

> [!WARNING]
> **ВАЖНОЕ ПРЕДУПРЕЖДЕНИЕ — ВНЕШНИЕ И НЕЗАВИСИМЫЕ ССЫЛКИ**  
> **MonCloudi — это пустой медиаплеер**: он не хранит и не предустанавливает фильмы, сериалы, каналы или расширения.  
> **Сайты ниже НЕ ЯВЛЯЮТСЯ ЧАСТЬЮ MonCloudi.** Это полностью **внешние независимые сайты сообщества**, никак не связанные с разработчиком MonCloudi. Пользователь сам несёт ответственность за добавляемые источники.

| Язык | Тип | Внешний сайт сообщества *(не связан с MonCloudi)* | Устройства |
|---|---|---|---|
| 🇫🇷 **Французский** | Аддоны **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | ПК, Android TV |
| 🇫🇷 **Французский** и 🌍 **Мульти** | Репозитории **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | ПК, Android TV |
| 🌍 **Международный / Все языки** | Вики-список **CloudStream** по языкам | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | ПК, Android TV |
| 🌍 **Международный / Все языки** | Мировой каталог **Stremio** | [stremio-addons.net](https://stremio-addons.net/) | ПК, Android TV |

- **CloudStream (ПК и Android TV)**: *Addons → CloudStream → Добавить репозиторий* → вставьте ссылку (`repo.json`, `cloudstreamrepo://` или короткий код) → **Установить**.
- **Stremio (ПК и Android TV)**: скопируйте ссылку на **`manifest.json`** → *Addons → Stremio → Добавить аддон*.
- **IPTV (ПК и Android TV)**: *Addons → IPTV → Добавить аккаунт* → **Xtream Codes** или **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="Единый центр расширений MonCloudi" width="85%" />
</p>

---

## 🛠️ Для разработчиков и лицензия

- **Сборка и документация**: [DEVELOPMENT.md](DEVELOPMENT.md) · **Лицензия**: GPL-3.0.
