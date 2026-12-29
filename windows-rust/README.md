# MonCloudi — Windows Rust Edition (Tauri v2)

Réécriture ultra-légère et rapide de l'application Windows **MonCloudi** en **Rust + Tauri v2** (WebView2 natif Windows), avec parité UI 1:1 au pixel près par rapport à la version Desktop.

## Points forts
- **Démarrage quasi instantané** (< 350 ms) et **faible empreinte RAM** (~40–70 Mo vs JVM/Skia).
- **100 % compatible avec tes données existantes** : lit/écrit directement `%APPDATA%\MonCloudi\settings.json` et les profils existants.
- **Compte Stremio unifié** : tous les catalogues de tous tes addons Stremio sur la même page sous `Compte Stremio (<nom>)`.
- **Acteurs & Recommandations sans clé API** (IMDb Suggestion + Cinemeta en Rust asynchrone).
- **Lecteur vidéo intégré (auto-masquage 5 s façon Netflix/myCANAL) + `mpv` natif via IPC Windows Named Pipe**.
- **Pont `.cs3` CloudStream léger à la demande** : aucune JVM n'est lancée au démarrage tant que tu n'utilises pas une extension `.cs3`.

## Compiler et lancer localement

Prérequis : **Rust (MSVC)** + **WebView2** (intégré à Windows 10/11).

```powershell
cd windows-rust\src-tauri
cargo test
cargo build --release
.\target\release\moncloudi.exe
```
