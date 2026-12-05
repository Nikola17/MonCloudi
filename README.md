<div align="center">

<img src="icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Votre lecteur multimédia tout-en-un pour Films, Séries, Animés et TV en direct**  
*Disponible sur Windows, macOS, Linux, Android, Android TV / Fire TV et iPhone / iPad*

[![Dernière version](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Derni%C3%A8re%20version)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Licence](https://img.shields.io/badge/Licence-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/blob/main/LICENSE)
[![Plateformes](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20%7C%20TV%20%7C%20iOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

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
- **Lecteur vidéo intégré tout format** : `mpv` sur PC, **ExoPlayer** sur Android / Android TV et **MobileVLCKit** sur iOS (MKV, MP4, HLS, MPEG-TS, pistes audio multiples, sous-titres SRT/VTT/ASS, reprise automatique).
- **Fiches riches & Acteurs** : photos des acteurs et filmographie récente cliquable **sans aucune configuration** (aucune clé API requise).
- **Compatibilité multi-sources** : extensions **CloudStream** (`.cs3` sur PC & Android/TV), addons **Stremio** et abonnements **IPTV** (Xtream Codes + playlists M3U + Guide TV).
- **100 % gratuit, sans pub et sans compte obligatoire** : toutes vos données restent sur votre appareil.

---

## 📦 Quel fichier télécharger ?

| Appareil | Fichier ou méthode | Lien rapide |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Code **Downloader** : **`6457919`** | [Télécharger l'APK TV](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📱 Smartphone & Tablette Android** | `MonCloudi-x.y.z-android.apk` | [Page Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍏 iPhone & iPad (iOS 16+)** | `MonCloudi-x.y.z-ios.ipa` *(sideload)* | [Page Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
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

### 📱 Smartphone & Tablette Android (installer un fichier APK)

1. Depuis votre téléphone, ouvrez la page **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)** et téléchargez **`MonCloudi-x.y.z-android.apk`**.
2. Ouvrez le fichier téléchargé (dans votre barre de notifications ou dans l'application *Mes fichiers / Téléchargements*).
3. **Si Android bloque l'installation (Sources inconnues)** :
   - Un message affiche *« Pour votre sécurité, votre téléphone n'est pas autorisé à installer des applis inconnues »*.
   - Appuyez sur **Paramètres**.
   - Activez l'interrupteur **Autoriser depuis cette source**.
   - Revenez en arrière et appuyez sur **Installer**.
4. Lancez **MonCloudi** !

---

### 🍏 iPhone & iPad (installer le fichier `.ipa` par Sideload)

MonCloudi n'est pas sur l'App Store d'Apple : il s'installe facilement via un fichier **`.ipa`** (une opération appelée *sideloading*, totalement sûre et gratuite).  
Téléchargez d'abord **`MonCloudi-x.y.z-ios.ipa`** sur la page **[Releases](https://github.com/Nikola17/MonCloudi/releases/latest)**, puis choisissez **une** des méthodes ci-dessous :

<details open>
<summary><b>Méthode 1 — Sideloadly (la plus simple, avec un PC Windows ou Mac)</b></summary>

1. Installez **[Sideloadly](https://sideloadly.io/)** sur votre ordinateur (Windows ou macOS). *(Sur Windows, installez aussi iTunes et iCloud depuis le site d'Apple, pas le Microsoft Store.)*
2. Branchez votre iPhone ou iPad en USB et déverrouillez-le (*Faire confiance à cet ordinateur*).
3. Ouvrez **Sideloadly**, glissez-déposez le fichier **`MonCloudi-x.y.z-ios.ipa`** dans la fenêtre.
4. Entrez votre **identifiant Apple** (compte Apple gratuit) et cliquez sur **Start**.
5. Une fois terminé, sur votre iPhone/iPad :
   - Allez dans **Réglages → Général → VPN et gestion de l'appareil** → appuyez sur votre adresse Apple → **Faire confiance**.
   - Si iOS demande le Mode Développeur : **Réglages → Confidentialité et sécurité → Mode développeur → Activer** (l'iPhone redémarre).
6. Ouvrez **MonCloudi** ! *(Avec un compte Apple gratuit, pensez à re-cliquer « Start » dans Sideloadly une fois tous les 7 jours, ou utilisez AltStore/SideStore pour le faire automatiquement.)*

</details>

<details>
<summary><b>Méthode 2 — AltStore ou SideStore (renouvellement automatique en Wi-Fi)</b></summary>

1. Installez **[AltStore](https://altstore.io/)** ou **[SideStore](https://sidestore.io/)** sur votre iPhone/iPad.
2. Téléchargez **`MonCloudi-x.y.z-ios.ipa`** dans Safari sur votre iPhone.
3. Ouvrez AltStore / SideStore → onglet **My Apps** → bouton **`+`** en haut à gauche → sélectionnez le fichier `.ipa`.
4. L'application s'installe et peut se rafraîchir automatiquement avant les 7 jours.

</details>

<details>
<summary><b>Méthode 3 — TrollStore (installation permanente sur iOS compatible)</b></summary>

Si votre iPhone/iPad dispose de **TrollStore**, téléchargez simplement `MonCloudi-x.y.z-ios.ipa`, touchez **Partager → TrollStore** : l'application est installée de façon permanente sans jamais expirer.

</details>

> [!NOTE]
> **À savoir sur iOS :** la version iPhone/iPad embarque le lecteur universel **MobileVLCKit** (lit MKV, MP4, HLS, MPEG-TS, sous-titres ASS/SRT) ainsi qu'un mode **AVPlayer** (AirPlay & Picture-in-Picture). En raison des règles techniques d'Apple qui interdisent le bytecode Android sur iOS, les extensions `.cs3` ne fonctionnent que sur PC et Android — sur iOS, utilisez les **addons Stremio** et l'**IPTV**.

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
| 🇫🇷 **Français** | Addons **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | PC, Android, Android TV, iOS |
| 🇫🇷 **Français** & 🌍 **Multi** | Dépôts **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android, Android TV |
| 🌍 **International / Toutes langues** | Liste wiki **CloudStream** classée par langue | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android, Android TV |
| 🌍 **International / Toutes langues** | Catalogue **Stremio** mondial | [stremio-addons.net](https://stremio-addons.net/) | PC, Android, Android TV, iOS |

### Étape 2 — Les ajouter dans MonCloudi (30 secondes)

- **Pour une extension CloudStream (PC, Android & Android TV)** :
  1. Ouvrez l'onglet **Addons** → section **CloudStream**.
  2. Cliquez sur **Ajouter un dépôt**.
  3. Collez le lien du dépôt (`repo.json`, `cloudstreamrepo://…` ou son **code court**) puis validez.
  4. Cliquez sur **Installer** en face des extensions qui vous intéressent.
- **Pour un addon Stremio (PC, Android, Android TV & iOS)** :
  1. Sur un site externe Stremio, copiez le lien de l'addon se terminant par **`manifest.json`** (ou `stremio://…`).
  2. Dans MonCloudi, ouvrez **Addons → Stremio → Ajouter un addon**.
  3. Collez le lien et validez : les catalogues et sources apparaissent immédiatement.
- **Pour un compte IPTV (PC, Android, Android TV & iOS)** :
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
