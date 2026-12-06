<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**一体化影视与直播播放器：电影、剧集、动漫与 IPTV 电视直播**  
*支持 Windows、macOS、Linux 以及 Android TV / Google TV / Fire TV —— 电视端与电脑端完全一致*

[![最新版本](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![开源协议](https://img.shields.io/badge/%E5%8D%8F%E8%AE%AE-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![全平台](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ 下载最新版本](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 语言 / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · **🇨🇳 中文** · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ 界面预览

<div align="center">
  <img src="screenshots/home.jpg" alt="MonCloudi 首页" width="49%" />
  <img src="screenshots/details.jpg" alt="影片详情" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="IPTV 节目单" width="49%" />
  <img src="screenshots/profiles.jpg" alt="多用户档案与 32 款头像" width="49%" />
  <br />
  <sub>截图演示使用开源免费电影 <a href="https://studio.blender.org/films/">Blender Open Movies</a>（<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>）及虚拟演示频道。</sub>
</div>

### 核心亮点
- **Netflix 风格多用户档案（32 款精美头像）**：每位家庭成员拥有独立的收藏、观看记录、断点续播和儿童模式（支持 PIN 密码）。
- **内置全格式播放器**：电脑端内置 `mpv`，Android TV 内置 **ExoPlayer (Media3)**（支持 MKV、MP4、HLS、MPEG-TS、多音轨及自定义 SRT/VTT/ASS 字幕）。
- **Stremio 账号同步（二维码 / 邮箱）**：在 PC、Android TV 和三星电视上登录 Stremio 账号，即可自动同步全部插件。
- **演员头像与作品集**：无需填写任何 API 密钥即可查看演员照片和最新参演作品。
- **多源支持**：兼容 **CloudStream** 插件（`.cs3`）、**Stremio** 插件及 **IPTV**（Xtream Codes / M3U / 节目单 EPG）。

---

## 📦 各设备下载一览

| 设备 | 下载方式 / 文件名 | 快捷入口 |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | **Downloader** 短码：**`6457919`** | [直接下载 TV APK](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 三星智能电视 (TizenOS)** | .wgt 安装包 + 开发者模式 | [下载 .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [安装教程](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` *(或绿色便携 `.zip`)* | [Releases 页面](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` 或 `-x64.dmg` | [Releases 页面](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64位)** | `.deb`、`.rpm`、`.AppImage` 或 `.tar.xz` | [Releases 页面](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 新手安装指南（一步一步操作）

### 📺 Android TV / Google TV / Fire TV（最简单：输入短码）

1. 在电视应用商店安装免费应用 **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)**。
2. **允许 Downloader 安装未知来源应用** *(仅需设置一次)*：
   - **Android TV / Google TV**：*设置 → 应用 → 特殊应用权限 → 安装未知应用 → Downloader → **开启***。
   - **Fire TV**：*设置 → 我的 Fire TV → 开发者选项 → 安装未知应用 → Downloader → **开启*** *(若看不到开发者选项，进入“关于”连续点击设备名 7 次)*。
3. 打开 **Downloader**，在输入框输入以下代码并点击 **Go**：

```text
6457919
```
*(或输入短链 `aftv.news/6457919`)*

4. 下载完成后点击 **安装** → **打开**。

> [!TIP]
> 短码 **`6457919`** 永久有效，始终自动下载最新版 MonCloudi TV。

---



### 📺 三星智能电视 (TizenOS 4.0+)

1:1 复刻 PC 界面、原生 **Samsung AVPlay 4K** 播放器、**二维码一键同步 Stremio 账号插件**、IPTV 与 XMLTV 节目单。

1. 在三星电视打开 **Apps**，用遥控器输入 **12345** 开启开发者模式，输入电脑 IP 后重启电视。
2. 下载 **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)**，通过 **Tizen Studio** 或一键脚本安装。
3. 👉 **[查看三星电视完整教程](SAMSUNG_TIZEN.md)**

---

### 💻 Windows / 🍎 macOS / 🐧 Linux

- **Windows**：下载并双击 `MonCloudi-x.y.z-setup.exe`（已内置 `mpv` 与 Java）。若出现蓝色 SmartScreen 提示，点击 **更多信息 → 仍要运行** 即可。
- **macOS**：打开 `.dmg` 拖入应用程序，运行 `brew install mpv`，首次打开请 **右键 → 打开**。
- **Linux**：安装 `mpv` 后直接安装 `.deb`、`.rpm` 或运行 `.AppImage`。

---

## 🧩 如何安装扩展与视频源（Addons）

> [!WARNING]
> **重要声明 — 外部独立链接**  
> **MonCloudi 是一个纯净空壳播放器**，本身不托管、不内置任何影片、直播频道或扩展插件。  
> **以下网站均不属于 MonCloudi 应用**，均为 **100% 外部独立社区网站**，与 MonCloudi 开发者无任何隶属、托管或控制关系。请自行决定并承担所添加内容源的责任。

### 第一步 — 按语言选择外部社区目录

| 语言 | 类型 | 外部社区网站 *(非 MonCloudi 官方)* | 支持设备 |
|---|---|---|---|
| 🇫🇷 **法语** | **Stremio** 法语插件 | [stremiofr.me](https://stremiofr.me/) | 电脑、Android TV |
| 🇫🇷 **法语** / 🌍 **多语言** | **CloudStream** 仓库 (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | 电脑、Android TV |
| 🌍 **全球 / 多语言分类** | **CloudStream** 社区 Wiki 列表 | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | 电脑、Android TV |
| 🌍 **全球 / 多语言** | **Stremio** 国际插件库 | [stremio-addons.net](https://stremio-addons.net/) | 电脑、Android TV |

### 第二步 — 在 MonCloudi 中添加

- **CloudStream 插件（电脑 / Android / TV）**：进入 **Addons → CloudStream → 添加仓库**，粘贴 `repo.json`、`cloudstreamrepo://` 或短码，点击 **安装**。
- **Stremio 插件（电脑与 Android TV）**：复制以 **`manifest.json`** 结尾的插件链接 → **Addons → Stremio → 添加插件** 粘贴保存。
- **IPTV 账号（电脑与 Android TV）**：**Addons → IPTV → 添加账号** → 填写 **Xtream Codes** 或 **.m3u** 订阅链接。

<p align="center">
  <img src="screenshots/extensions.jpg" alt="MonCloudi 统一插件中心" width="85%" />
</p>

---

## 🛠️ 开发者文档与开源协议

- **编译与技术文档**：[DEVELOPMENT.md](DEVELOPMENT.md) · **协议**：GPL-3.0。
