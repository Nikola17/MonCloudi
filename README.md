<div align="center">

<img src="icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Votre lecteur multimédia tout-en-un pour Films, Séries, Animés et TV en direct**  
*Disponible sur Windows, macOS, Linux, Android TV / Google TV / Fire TV et Samsung Smart TV (TizenOS) — interface identique au PC sur tous vos écrans*

[![Dernière version](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Derni%C3%A8re%20version)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Licence](https://img.shields.io/badge/Licence-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/blob/main/LICENSE)
[![Plateformes](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Télécharger la dernière version](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Langues / Languages**  
**🇫🇷 Français** · [🇬🇧 English](docs/README.en.md) · [🇪🇸 Español](docs/README.es.md) · [🇨🇳 中文](docs/README.zh.md) · [🇮🇳 हिन्दी](docs/README.hi.md) · [🇸🇦 العربية](docs/README.ar.md) · [🇵🇹 Português](docs/README.pt.md) · [🇷🇺 Русский](docs/README.ru.md) · [🇩🇪 Deutsch](docs/README.de.md) · [🇯🇵 日本語](docs/README.ja.md)

</div>

---

## ✨ Aperçu

<div align="center">
  <img src="docs/screenshots/home.jpg" alt="Accueil MonCloudi" width="49%" />
  <img src="docs/screenshots/details.jpg" alt="Fiche film / série" width="49%" />
  <img src="docs/screenshots/tvguide.jpg" alt="Guide TV IPTV" width="49%" />
  <img src="docs/screenshots/profiles.jpg" alt="Profils et 32 avatars" width="49%" />
  <br />
  <sub>Captures réalisées avec les films libres <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) et des chaînes/exemples fictifs.</sub>
</div>

### Ce que propose MonCloudi
- **Profils style Netflix (32 avatars illustrés)** : chaque membre de la famille a son profil, ses favoris, son historique, sa reprise de lecture et son contrôle parental (profil enfant + code PIN).
- **Lecteur vidéo intégré tout format** : `mpv` sur PC, **ExoPlayer (Media3)** sur Android TV et **Samsung AVPlay 4K** sur Samsung TizenOS (MKV, MP4, HLS, MPEG-TS, pistes audio multiples, sous-titres SRT/VTT/ASS personnalisables, reprise automatique).
- **Synchronisation compte Stremio (QR Code ou E-mail)** : connectez votre compte Stremio sur PC, Android TV et Samsung TV pour importer et synchroniser automatiquement tous vos addons en 10 secondes.
- **Fiches riches & Acteurs** : photos des acteurs et filmographie récente cliquable **sans aucune configuration** (aucune clé API requise).
- **Compatibilité multi-sources** : extensions **CloudStream** (`.cs3` sur PC & Android TV), addons **Stremio** et abonnements **IPTV** (Xtream Codes + playlists M3U + Guide TV EPG) dans la même interface moderne façon Netflix / HBO / Prime.
- **100 % gratuit, sans pub et sans compte obligatoire** : toutes vos données restent sur votre appareil.

---

## 📦 Quel fichier télécharger ?

| Appareil | Fichier ou méthode | Lien rapide |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Code **Downloader** : **`6457919`** | [Télécharger l'APK TV](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | Paquet `.wgt` + Mode Développeur | [Télécharger `.wgt`](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Guide complet](docs/SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` *(ou `.zip` portable)* | [Page Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS (Apple Silicon & Intel)** | `MonCloudi-x.y.z-macos-arm64.dmg` ou `-x64.dmg` | [Page Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64 bits)** | `.deb`, `.rpm`, `.AppImage` ou `.tar.xz` | [Page Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Guide d'installation facile (étape par étape)

### 📺 Android TV / Google TV / Fire TV (le plus simple : avec un code)

Vous n'avez rien à copier sur clé USB : un simple code suffit grâce à l'application gratuite **Downloader**.

1. Sur votre TV, ouvrez le **Google Play Store** (ou l'**Amazon Appstore** sur Fire TV) et installez **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)**.
2. **Autorisez l'installation d'applis inconnues pour Downloader** *(à faire une seule fois)* :
   - **Android TV / Google TV** : *Paramètres → Applications → Accès spécial aux applications → Installer des applis inconnues → Downloader → **Activer***.
   - **Amazon Fire TV** : *Paramètres → Mon Fire TV → Options pour les développeurs → Installer des applis inconnues → Downloader → **Activer*** *(si « Options pour les développeurs » n'apparaît pas, allez dans « À propos » et cliquez 7 fois sur le nom de votre Fire TV)*.
3. Ouvrez **Downloader**, tapez simplement ce code dans la barre d'adresse puis cliquez sur **Go** :

```text
6457919
```
*(Ou l'adresse courte `aftv.news/6457919`)*

4. Le téléchargement démarre tout seul → cliquez sur **Installer** → **Ouvrir**.

> [!TIP]
> Le code **`6457919`** est **permanent** : il téléchargera toujours automatiquement la toute dernière version de MonCloudi TV.

---

### 📺 Samsung Smart TV (TizenOS 4.0+ / modèles 2018–2026)

Interface **100 % identique à la version PC**, lecteur matériel **Samsung AVPlay 4K**, synchronisation de compte Stremio en 1 scan QR code, IPTV et Guide TV EPG.

1. Sur votre TV Samsung, ouvrez **Apps**, tapez **`12345`** avec la télécommande, activez le **Mode Développeur**, saisissez l'**IP de votre PC**, puis redémarrez la TV.
2. Téléchargez **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** et poussez-le sur la TV via **Tizen Studio** ou nos scripts 1-clic (`tizen-tv/scripts/install-samsung-tv.ps1` / `.sh`).
3. 👉 **[Suivre le tutoriel complet pas-à-pas pour Samsung TV (débutants)](docs/SAMSUNG_TIZEN.md)**

---



### 💻 Windows 10 & 11

1. Ouvrez la page **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)** et téléchargez **`MonCloudi-x.y.z-setup.exe`**. *(Une version sans installation `.zip` portable est aussi disponible.)*
2. Double-cliquez sur le fichier téléchargé.
3. **Écran bleu « Windows a protégé votre ordinateur » (SmartScreen)** :
   - C'est normal pour un logiciel gratuit open-source sans certificat payant Microsoft.
   - Cliquez sur **Informations complémentaires** puis sur **Exécuter quand même**.
4. Tout est déjà inclus (lecteur vidéo `mpv` + Java) : rien d'autre à installer ! Les mises à jour suivantes se proposent directement dans l'application.

---

### 🍎 macOS & 🐧 Linux

<details>
<summary><b>Voir les étapes pour macOS (Apple Silicon M1/M2/M3/M4 & Intel)</b></summary>

1. Téléchargez **`MonCloudi-x.y.z-macos-arm64.dmg`** (Mac récent puce Apple M) ou **`MonCloudi-x.y.z-macos-x64.dmg`** (Mac Intel) depuis [Releases](https://github.com/Nikola17/MonCloudi/releases/latest).
2. Ouvrez le `.dmg` et glissez **MonCloudi** dans **Applications**.
3. Installez le lecteur `mpv` : `brew install mpv` (ou téléchargez `mpv` depuis [mpv.io](https://mpv.io)).
4. **Au premier lancement uniquement** : faites un **clic droit** sur MonCloudi → **Ouvrir** (l'app n'étant pas notariée par Apple).

</details>

<details>
<summary><b>Voir les étapes pour Linux (Ubuntu, Debian, Fedora, Arch…)</b></summary>

1. Installez le lecteur `mpv` : `sudo apt install mpv` (Debian/Ubuntu/Mint) ou `sudo dnf install mpv` (Fedora).
2. Téléchargez le format de votre distribution sur [Releases](https://github.com/Nikola17/MonCloudi/releases/latest) :
   - **Ubuntu / Debian / Mint** : `sudo apt install ./MonCloudi-x.y.z-amd64.deb`
   - **Fedora / openSUSE** : `sudo dnf install ./MonCloudi-x.y.z-x86_64.rpm`
   - **Toutes distributions (AppImage)** : `chmod +x MonCloudi-x.y.z-x86_64.AppImage` puis lancez le fichier.

</details>

---

## 🧩 Comment installer des extensions et des sources ?

> [!WARNING]
> **AVERTISSEMENT IMPORTANT — LIENS EXTERNES ET INDÉPENDANTS**  
> **MonCloudi est un lecteur vide** : il n'héberge, ne fournit et ne préinstalle aucun film, série, chaîne TV ni extension.  
> **Les sites web listés ci-dessous NE FONT PAS PARTIE de MonCloudi.** Ce sont des sites communautaires **100 % externes et indépendants**, non affiliés, non hébergés et non contrôlés par le développeur de MonCloudi. Chaque utilisateur est seul responsable des extensions et sources qu'il choisit d'ajouter dans son application.

### Étape 1 — Choisir un annuaire externe selon votre langue

| Langue | Type de source | Site communautaire *(externe à MonCloudi)* | Appareils compatibles |
|---|---|---|---|
| 🇫🇷 **Français** | Addons **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | PC, Android TV, Samsung TV |
| 🇫🇷 **Français** & 🌍 **Multi** | Dépôts **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **International / Toutes langues** | Liste wiki **CloudStream** classée par langue | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **International / Toutes langues** | Catalogue **Stremio** mondial | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV, Samsung TV |

### Étape 2 — Les ajouter dans MonCloudi (30 secondes)

- **Compte Stremio — synchronisation automatique (PC, Android TV & Samsung TV)** *(le plus rapide)* :
  1. Ouvrez **Addons → Stremio**.
  2. Cliquez sur **Connexion rapide (QR / Code)** *(scannez le QR code avec votre téléphone)* ou **Connexion par e-mail**.
  3. Tous vos addons Stremio se synchronisent automatiquement sur l'appareil et se mettent à jour à chaque ouverture !
- **Pour une extension CloudStream (PC & Android TV)** :
  1. Ouvrez l'onglet **Addons** → section **CloudStream**.
  2. Cliquez sur **Ajouter un dépôt**.
  3. Collez le lien du dépôt (`repo.json`, `cloudstreamrepo://…` ou son **code court**) puis validez.
  4. Cliquez sur **Installer** en face des extensions qui vous intéressent.
- **Pour un addon Stremio manuel (PC, Android TV & Samsung TV)** :
  1. Sur un site externe Stremio, copiez le lien de l'addon se terminant par **`manifest.json`** (ou `stremio://…`).
  2. Dans MonCloudi, ouvrez **Addons → Stremio → Ajouter un addon**.
  3. Collez le lien et validez : les catalogues et sources apparaissent immédiatement.
- **Pour un compte IPTV (PC, Android TV & Samsung TV)** :
  1. Ouvrez **Addons → IPTV → Ajouter un compte**.
  2. Choisissez **Xtream Codes** (serveur + identifiant + mot de passe) ou **Playlist M3U** (lien `.m3u`) et enregistrez.

<p align="center">
  <img src="docs/screenshots/extensions.jpg" alt="Hub Addons unifié MonCloudi" width="85%" />
</p>

---

## 🛠️ Informations techniques & Licence

- **Développeurs, compilation, raccourcis clavier, signature et architecture** : voir [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
- **Licence** : [GPL-3.0](LICENSE) — logiciel libre et open-source.
- **Mention légale** : MonCloudi est un simple client/lecteur multimédia qui affiche uniquement les sources que vous configurez vous-même.
