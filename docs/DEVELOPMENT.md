# Documentation technique & Développeurs — MonCloudi

Cette page regroupe les informations avancées (compilation, architecture, signature de code, paquets winget/Scoop/Flatpak) afin de garder la [page d'accueil](../README.md) simple pour les utilisateurs.

---

## Architecture du dépôt

| Dossier | Plateforme | Technologies |
|---|---|---|
| `/` (`src/`) | Windows, macOS, Linux | Kotlin 2.4, Compose Desktop 1.12, JVM 21, `mpv` embarqué, `dex2jar`, `CloudStream library-jvm` |
| `android-tv/` | Android & Android TV | Kotlin 2.4, Jetpack Compose + TV Material, Media3 ExoPlayer, `PathClassLoader` natif (`.cs3`), `CloudStream library-jvm` |
| `ios/` | iOS (iPhone & iPad) | Swift 5.9, SwiftUI (iOS 16+), XcodeGen (`project.yml`), `MobileVLCKit` 3.7.3 (SPM) + `AVPlayer` |

---

## Compiler soi-même

### Desktop (Windows / macOS / Linux)
Prérequis : **JDK 21**.

```bash
./gradlew run                                         # lancer l'application Desktop
./gradlew test                                        # suite de tests (IPTV, EPG, HLS, mpv, Stremio, profils…)
./gradlew test -Dtest.network=true -Dtest.search=true # tests réseau réels
./gradlew createReleaseDistributable                  # bundle release optimisé ProGuard
./gradlew packageExe packageMsi                       # installateurs Windows
./gradlew packageDeb packageRpm                       # paquets Linux (fakeroot et rpm requis)
./gradlew packageDmg                                  # image macOS (à lancer sous macOS)
```

### Android / Android TV
Prérequis : **JDK 21** + **Android SDK (API 35)**.

```bash
cd android-tv
./gradlew testDebugUnitTest assembleRelease
# Sortie : android-tv/app/build/outputs/apk/release/app-release.apk
```

### iOS (macOS + Xcode 16 + XcodeGen)

```bash
brew install xcodegen
cd ios
xcodegen generate
xcodebuild -project MonCloudi.xcodeproj -scheme MonCloudi -configuration Release -sdk iphoneos \
  ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build
```

---

## Emplacement des données & journaux

- **Windows** : `%APPDATA%\MonCloudi` (téléchargements : `Vidéos\MonCloudi`)
- **macOS** : `~/Library/Application Support/MonCloudi` (téléchargements : `Films`)
- **Linux** : `~/.local/share/MonCloudi`
- **Android / Android TV** : stockage interne privé de l'application (`filesDir/moncloudi`)
- **iOS** : `Application Support/MonCloudi`

---

## Raccourcis clavier & manette (Desktop)

- **Navigation** : flèches, `Entrée` pour ouvrir, `Échap` / `Alt+←` pour revenir en arrière.
- **Lecteur mpv** : `Espace` pause, `F` ou double-clic plein écran, `Ctrl+P` Picture-in-Picture, `←`/`→` ±5 s, `↑`/`↓` ±1 min, `J` sous-titres, `#` piste audio, `N` épisode suivant, `C` liste des chaînes en direct, `Q` quitter.
- **Manette (Xbox / PlayStation)** : croix/stick pour naviguer, `A` ouvrir, `B` retour, `X` pause, `Y` plein écran, gâchettes pour avancer/reculer.

---

## Signature, notarisation & gestionnaires de paquets

- **Windows Authenticode** : secrets GitHub `AZURE_KEY_VAULT_URI`, `AZURE_CLIENT_ID`, `AZURE_CLIENT_SECRET`, `AZURE_TENANT_ID`, `AZURE_CERT_NAME` (ou `WINDOWS_CERTIFICATE_PFX` + `WINDOWS_CERTIFICATE_PASSWORD`).
- **macOS Notarisation** : secrets `MACOS_CERTIFICATE`, `MACOS_CERTIFICATE_PASSWORD`, `APPLE_ID`, `APPLE_TEAM_ID`, `APPLE_APP_PASSWORD`.
- **Android Release Keystore** : secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` (sinon signature automatique par clé debug pour que l'APK reste installable).
- **winget / Scoop** : manifestes générés dans `MonCloudi-x.y.z-manifests.zip` à chaque release.
- **Flatpak** : manifeste dans `packaging/flatpak/io.github.nikola17.MonCloudi.yml`.
- **Empreintes** : chaque release publie `SHA256SUMS.txt` vérifié automatiquement par le module de mise à jour intégré.

---

## Composants open-source inclus

[mpv](https://mpv.io) (GPL), [uosc](https://github.com/tomasklaen/uosc) (LGPL-2.1), [MobileVLCKit](https://code.videolan.org/videolan/VLCKit) (LGPL-2.1), [Media3 ExoPlayer](https://github.com/androidx/media) (Apache-2.0), [CloudStream library](https://github.com/recloudstream/cloudstream) (GPL-3.0), [dex2jar](https://github.com/ThexXTURBOXx/dex2jar) (Apache-2.0), [yt-dlp](https://github.com/yt-dlp/yt-dlp) (Unlicense), [TorrServer](https://github.com/YouROK/TorrServer) (GPL-3.0), [JmDNS](https://github.com/jmdns/jmdns) (Apache-2.0), [Jamepad](https://github.com/libgdx/Jamepad) (Apache-2.0), [QR Code generator](https://www.nayuki.io/page/qr-code-generator-library) (MIT), polices Outfit & Inter (SIL OFL).
