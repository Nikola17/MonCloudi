# 📺 Installer MonCloudi sur Samsung Smart TV (TizenOS)

MonCloudi pour **Samsung Smart TV (TizenOS)** reprend **trait pour trait l'interface de la version PC** (polices Outfit & Inter, 6 thèmes, 10 couleurs d'accent, barre latérale 88 px, bannière Hero, Top 10, profils 32 avatars, 7 langues dont Arabe RTL, Guide TV EPG XMLTV) avec le lecteur natif **Samsung AVPlay** (4K matériel, HLS, MKV, MPEG-TS, audio & sous-titres) et la **synchronisation directe de votre compte Stremio par QR code**.

> [!NOTE]
> **Compatibilité & limites techniques de TizenOS :**
> - ✅ **Compatible** : TV Samsung sous **TizenOS 4.0 à 9.0** (modèles 2018 à 2026).
> - ✅ **Inclus en natif sur la TV** : **Compte Stremio (synchro auto par QR code ou e-mail)**, addons Stremio (HTTP / HTTPS / Debrid), **IPTV (Xtream Codes & M3U)** + **Guide TV EPG XMLTV**, profils 32 avatars + PIN parental.
> - ℹ️ **Note TizenOS** : contrairement à Android TV, TizenOS ne peut pas exécuter les extensions Android CloudStream (`.cs3`) ni les torrents P2P bruts directement dans la TV. Pour vos addons Stremio, utilisez des flux HTTP/HTTPS ou un service Debrid configuré sur votre compte Stremio. *(Pour avoir aussi `.cs3` en natif, préférez une clé Android TV / Fire TV avec le code Downloader `6457919`.)*

---

## Prérequis (5 minutes, à faire une seule fois)

1. Votre **TV Samsung** et votre **ordinateur (Windows, Mac ou Linux)** doivent être connectés au **même réseau Wi-Fi / box Internet**.
2. Connaître l'adresse **IP locale** de votre ordinateur :
   - **Windows** : ouvrez le menu Démarrer → tapez `cmd` → tapez `ipconfig` → notez **Adresse IPv4** (ex. `192.168.1.25`).
   - **macOS** : *Réglages Système → Wi-Fi → Détails* → notez **Adresse IP**.
   - **Linux** : `hostname -I`.
3. Connaître l'adresse **IP locale** de votre **TV Samsung** :
   - Sur la TV : *Paramètres → Général / Connexion → Réseau → État du réseau → Paramètres IP* (ex. `192.168.1.42`).

---

## Étape 1 — Activer le Mode Développeur sur la TV Samsung

1. Allumez votre TV Samsung et ouvrez le menu **Apps** (la boutique d'applications Samsung).
2. Avec la télécommande, tapez le code **`12345`** (sur les petites télécommandes sans pavé numérique, appuyez sur le bouton **`123`** pour afficher les chiffres à l'écran, puis sélectionnez `1`, `2`, `3`, `4`, `5`).
3. Une fenêtre **Developer Mode** s'ouvre :
   - Passez **Developer Mode** sur **ON**.
   - Dans **Host PC IP**, saisissez l'**adresse IP de votre ordinateur** (ex. `192.168.1.25`).
   - Validez sur **OK**.
4. **Redémarrez complètement la TV** : maintenez le bouton **Power** de la télécommande appuyé 3–5 secondes jusqu'au logo Samsung (ou débranchez/rebranchez la prise 10 secondes).
5. Rouvrez **Apps** : un bandeau rouge **DEVELOPER MODE** apparaît en haut — c'est prêt !

---

## Étape 2 — Installer MonCloudi sur la TV Samsung

Samsung impose que chaque paquet `.wgt` installé en Mode Développeur soit signé avec un certificat gratuit lié à votre TV. Deux méthodes simples s'offrent à vous :

### Méthode A (Recommandée) — Avec Tizen Studio + notre script automatique

1. Téléchargez et installez **[Tizen Studio with IDE](https://developer.tizen.org/development/tizen-studio/download)** (gratuit, officiel Samsung).
2. Dans **Package Manager** (qui s'ouvre à la fin de l'installation), installez ces **2 composants** dans l'onglet *Extension SDK* :
   - **Samsung Certificate Extension**
   - **TV Extensions-x.x** *(la version la plus récente)*
3. Ouvrez **Tizen Studio → Tools → Device Manager** :
   - Cliquez sur l'icône **Remote Device Manager** (en haut à droite) → **`+`** → saisissez un nom (`Ma TV`) et l'**IP de votre TV Samsung** (`192.168.1.42`) → cliquez sur **ON** pour connecter la TV.
4. Ouvrez **Tools → Certificate Manager** *(à faire une seule fois)* :
   - Cliquez sur **`+` → Samsung** → choisissez **TV** → créez un profil (ex. `MonProfil`).
   - Connectez-vous avec votre compte Samsung gratuit : Tizen Studio détecte automatiquement l'identifiant (DUID) de votre TV connectée et génère le certificat !
5. **Installez MonCloudi en 1 commande** :
   - Téléchargez **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** (ou utilisez directement le script qui le télécharge tout seul) :

   **Sur Windows (PowerShell) :**
   ```powershell
   .\tizen-tv\scripts\install-samsung-tv.ps1 -TvIp 192.168.1.42
   ```
   **Sur macOS / Linux :**
   ```bash
   chmod +x ./tizen-tv/scripts/install-samsung-tv.sh
   ./tizen-tv/scripts/install-samsung-tv.sh 192.168.1.42
   ```

6. Ouvrez **Apps** sur votre TV Samsung → **MonCloudi** apparaît dans vos applications ! *(Vous pouvez l'épingler sur votre barre d'accueil TV avec Flèche Bas → Ajouter à l'écran d'accueil.)*

> [!TIP]
> **Contrairement à Apple / iOS, l'application installée sur Samsung TizenOS n'expire pas au bout de 7 jours** : elle reste installée tant que le Mode Développeur n'est pas désactivé.

---

### Méthode B — Sans script (via Tizen Studio en graphique)

Si vous préférez ne taper aucune commande :
1. Clonez ou téléchargez le dépôt GitHub, puis dans **Tizen Studio** cliquez sur **File → Open Projects from File System** et sélectionnez le dossier `tizen-tv`.
2. Assurez-vous que votre TV est connectée dans **Device Manager** (étape 3 ci-dessus).
3. Faites un **clic droit sur le projet `MonCloudi` → Run As → Tizen Web Application** : Tizen Studio signe et installe l'app directement sur votre TV en quelques secondes !

---

## Étape 3 — Connecter votre compte Stremio en 10 secondes (QR Code)

Pas besoin de taper vos liens d'addons à la télécommande :

1. Lancez **MonCloudi** sur votre TV Samsung.
2. Dans la barre latérale à gauche, ouvrez l'onglet **Addons** *(icône puzzle)*.
3. Cliquez sur **📱 Connexion rapide (QR / Code)** dans la carte **Compte Stremio**.
4. **Scannez le QR code avec votre téléphone** (ou ouvrez l'adresse courte `link.stremio.com/XXXX` affichée à l'écran) puis validez avec votre compte Stremio.
5. **C'est tout !** Tous vos addons Stremio sont synchronisés automatiquement sur la TV Samsung, et restent synchronisés à chaque démarrage.

*(Vous pouvez aussi vous connecter par **e-mail + mot de passe Stremio**, ajouter des addons manuellement via `manifest.json`, ou ajouter vos comptes **IPTV Xtream Codes / M3U** avec **Guide TV EPG**.)*

---

## 🔧 Dépannage rapide

| Problème | Solution |
|---|---|
| `failed to connect to <IP>:26101` | Vérifiez que le PC et la TV sont sur le même Wi-Fi, que **Host PC IP** sur la TV correspond bien à l'IP actuelle de votre PC, puis redémarrez la TV (maintien Power 5 s). |
| Erreur `Check certificate error : -12` | Le certificat dans **Certificate Manager** doit être de type **Samsung** (pas Tizen) et contenir le **DUID** de votre TV connectée. Recréez un profil Samsung pendant que la TV est connectée dans Device Manager. |
| Mettre à jour vers une nouvelle version | Relancez simplement le script `install-samsung-tv.ps1` / `.sh` : vos profils, favoris, compte Stremio et réglages sont conservés ! |
| Un flux Stremio affiche *« Torrent P2P (Debrid requis) »* | TizenOS ne peut pas télécharger de torrents P2P directement : utilisez un addon configuré avec un flux HTTPS direct ou un service Debrid sur votre compte Stremio. |
