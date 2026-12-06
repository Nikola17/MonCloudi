<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**映画・ドラマ・アニメ・ライブTVのためのオールインワン・メディアプレーヤー**  
*Windows・macOS・Linux・Android TV / Google TV / Fire TV 対応 — PC版と完全同一のUI＆機能*

[![最新リリース](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%E6%9C%80%E6%96%B0%E7%89%88)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![ライセンス](https://img.shields.io/badge/%E3%83%A9%E3%82%A4%E3%82%BB%E3%83%B3%E3%82%B9-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![対応機種](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ 最新バージョンをダウンロード](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 言語 / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · **🇯🇵 日本語**

</div>

---

## ✨ プレビュー

<div align="center">
  <img src="screenshots/home.jpg" alt="ホーム画面" width="49%" />
  <img src="screenshots/details.jpg" alt="作品詳細" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="TVガイド" width="49%" />
  <img src="screenshots/profiles.jpg" alt="プロフィールと32種類のアバター" width="49%" />
  <br />
  <sub>スクリーンショットにはオープンライセンス作品 <a href="https://studio.blender.org/films/">Blender Open Movies</a>（<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>）および架空のデモチャンネルを使用しています。</sub>
</div>

### 主な特徴
- **Netflix風プロフィール（32種類のイラストアバター）**：家族ごとにお気に入り・視聴履歴・レジューム再生・キッズ制限（PINロック）を分離。
- **全形式対応の内蔵プレーヤー**：PCは `mpv`、Android TVは **ExoPlayer (Media3)** を内蔵（MKV・MP4・HLS・MPEG-TS・マルチ音声・SRT/VTT/ASS字幕対応）。
- **俳優の顔写真＆出演作一覧**：APIキー不要ですぐに利用可能。
- **マルチソース対応**：**CloudStream** 拡張機能（`.cs3`）、**Stremio** アドオン、**IPTV**（Xtream Codes / M3U / 番組表EPG）。

---

## 📦 ダウンロードするファイル

| デバイス | ファイル / 方法 | クイックリンク |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | **Downloader** コード：**`6457919`** | [TV用APKを直接取得](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | .wgt パッケージ + 開発者モード | [.wgt を取得](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [ガイド](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [Releases ページ](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` / `-x64.dmg` | [Releases ページ](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-bit)** | `.deb` / `.rpm` / `.AppImage` | [Releases ページ](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 初心者向けかんたんインストール手順

### 📺 Android TV / Google TV / Fire TV（コード入力だけで完了）

1. テレビのストアから無料アプリ **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** をインストールします。
2. **Downloader の「提供元不明のアプリ」を許可** *(初回のみ)*：
   - **Android TV / Google TV**：*設定 → アプリ → 特別なアプリアクセス → 不明なアプリのインストール → Downloader → **オン***。
   - **Fire TV**：*設定 → マイ Fire TV → 開発者オプション → 不明ソースからのアプリ → Downloader → **オン*** *(開発者オプションがない場合は「バージョン情報」でデバイス名を7回クリック)*。
3. **Downloader** を開き、下のコードを入力して **Go** を押します：

```text
6457919
```
*(短縮URL：`aftv.news/6457919`)*

4. 自動でダウンロードされます → **インストール** → **開く**。*(コード **`6457919`** は永久に最新版へ自動接続されます。)*

---



### 📺 Samsung Smart TV (TizenOS 4.0+)

PC版と1:1のUI、ネイティブ **Samsung AVPlay 4K** プレーヤー、**QRコードでのStremioアカウント同期**、IPTV・EPG番組表に対応。

1. Samsung TVで **Apps** を開き、リモコンで **12345** を入力して開発者モードを有効にし、PCのIPを入力してTVを再起動します。
2. **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** をダウンロードし、Tizen Studio または付属スクリプトでインストールします（[詳細ガイド](SAMSUNG_TIZEN.md)）。

---

### 💻 Windows / 🍎 macOS / 🐧 Linux

- **Windows**：`MonCloudi-x.y.z-setup.exe` を実行（`mpv` と Java 同梱）。青い SmartScreen 警告が出たら **詳細情報 → 実行** をクリック。
- **macOS**：`.dmg` から *アプリケーション* へコピーし、`brew install mpv` を実行。初回は **右クリック → 開く**。
- **Linux**：`mpv` を入れて `.deb` / `.rpm` / `.AppImage` を使用してください。

---

## 🧩 拡張機能・ソース（Addons）の追加方法

> [!WARNING]
> **重要な免責事項 — 外部・独立リンクについて**  
> **MonCloudi は空のメディアプレーヤーです**：映画・ドラマ・テレビ番組・拡張機能を一切ホスト・プリインストールしていません。  
> **下記のウェブサイトは MonCloudi の一部ではありません。** これらは **100% 外部の独立したコミュニティサイト** であり、MonCloudi 開発者とは一切提携・管理・ホスティング関係がありません。追加するソースの選択はすべてご自身の責任で行ってください。

| 言語 | 種類 | 外部コミュニティサイト *(MonCloudiとは無関係)* | 対応機種 |
|---|---|---|---|
| 🇫🇷 **フランス語** | **Stremio** FR アドオン | [stremiofr.me](https://stremiofr.me/) | PC, Android TV |
| 🇫🇷 **フランス語**・🌍 **多言語** | **CloudStream** リポジトリ (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **国際 / 言語別一覧** | **CloudStream** コミュニティ Wiki | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **国際 / 全言語** | **Stremio** 総合カタログ | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV |

- **CloudStream（PC・Android TV）**：*Addons → CloudStream → リポジトリを追加* に URL（`repo.json`、`cloudstreamrepo://` または短縮コード）を貼り付けて **インストール**。
- **Stremio（PC・Android TV）**：**`manifest.json`** のURLをコピー → *Addons → Stremio → アドオンを追加* に貼り付け。
- **IPTV（PC・Android TV）**：*Addons → IPTV → アカウントを追加* → **Xtream Codes** または **.m3u** を登録。

<p align="center">
  <img src="screenshots/extensions.jpg" alt="MonCloudi 統合アドオン管理" width="85%" />
</p>

---

## 🛠️ 開発者向け情報・ライセンス

- **ビルド方法・技術情報**：[DEVELOPMENT.md](DEVELOPMENT.md) · **ライセンス**：GPL-3.0
