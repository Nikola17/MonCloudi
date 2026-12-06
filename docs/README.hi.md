<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**फ़िल्मों, वेब सीरीज़, एनीमे और लाइव टीवी के लिए आपका ऑल-इन-वन मीडिया प्लेयर**  
*Windows, macOS, Linux और Android TV / Google TV / Fire TV पर उपलब्ध — हर स्क्रीन पर एक जैसा PC अनुभव*

[![नवीनतम संस्करण](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Latest%20Release)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![लाइसेंस](https://img.shields.io/badge/License-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)

### [⬇️ नवीनतम संस्करण डाउनलोड करें](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 भाषाएँ / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · **🇮🇳 हिन्दी** · [🇸🇦 العربية](README.ar.md) · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ झलक

<div align="center">
  <img src="screenshots/home.jpg" alt="MonCloudi होम" width="49%" />
  <img src="screenshots/details.jpg" alt="विवरण" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="टीवी गाइड" width="49%" />
  <img src="screenshots/profiles.jpg" alt="प्रोफ़ाइल और 32 अवतार" width="49%" />
  <br />
  <sub>स्क्रीनशॉट में ओपन-लाइसेंस <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) और काल्पनिक डेमो चैनल दिखाए गए हैं।</sub>
</div>

### मुख्य विशेषताएँ
- **Netflix जैसी प्रोफ़ाइल (32 सुंदर अवतार)**: परिवार के हर सदस्य के लिए अलग पसंदीदा सूची, इतिहास, रिज्यूम और किड्स मोड (PIN लॉक)।
- **बिल्ट-इन यूनिवर्सल प्लेयर**: PC पर `mpv` और Android TV पर **ExoPlayer (Media3)** (MKV, MP4, HLS, MPEG-TS, मल्टी-ऑडियो, SRT/VTT/ASS सबटाइटल्स)।
- **कलाकारों की फ़ोटो और फ़िल्मोग्राफ़ी**: बिना किसी API कुंजी के अपने-आप दिखती है।
- **सभी स्रोत एक जगह**: **CloudStream** एक्सटेंशन (`.cs3`), **Stremio** ऐड-ऑन और **IPTV** (Xtream Codes + M3U + EPG)।

---

## 📦 कौन-सी फ़ाइल डाउनलोड करें?

| डिवाइस | फ़ाइल या तरीका | सीधा लिंक |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | **Downloader** कोड: **`6457919`** | [TV APK डाउनलोड](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | .wgt पैकेज + Developer Mode | [.wgt डाउनलोड](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [गाइड](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [Releases पेज](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` / `-x64.dmg` | [Releases पेज](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-bit)** | `.deb`, `.rpm`, `.AppImage` | [Releases पेज](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 आसान इंस्टॉलेशन गाइड

### 📺 Android TV / Google TV / Fire TV (कोड से 1 मिनट में)

1. अपने टीवी पर मुफ़्त ऐप **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** इंस्टॉल करें।
2. **Downloader के लिए Unknown Sources चालू करें** *(केवल एक बार)*:
   - **Android TV / Google TV**: *Settings → Apps → Special app access → Install unknown apps → Downloader → **चालू करें***।
   - **Fire TV**: *Settings → My Fire TV → Developer Options → Install unknown apps → Downloader → **चालू करें*** *(यदि विकल्प न दिखे तो About में जाकर Fire TV के नाम पर 7 बार क्लिक करें)*।
3. **Downloader** खोलें, नीचे दिया कोड लिखें और **Go** दबाएँ:

```text
6457919
```
*(या शॉर्ट लिंक `aftv.news/6457919`)*

4. डाउनलोड पूरा होने पर **Install** → **Open** दबाएँ। *(कोड **`6457919`** हमेशा अपने-आप नया संस्करण डाउनलोड करता है।)*

---



### 📺 Samsung Smart TV (TizenOS 4.0+)

1:1 PC जैसा इंटरफ़ेस, नेटिव **Samsung AVPlay 4K** प्लेयर, **QR कोड Stremio अकाउंट सिंक**, IPTV और EPG टीवी गाइड।

1. Samsung TV पर **Apps** खोलें, रिमोट से **12345** टाइप करें, Developer Mode ऑन करें, PC का IP डालें और TV रीस्टार्ट करें।
2. **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** डाउनलोड करें और Tizen Studio / स्क्रिप्ट से इंस्टॉल करें ([गाइड](SAMSUNG_TIZEN.md))।

---

### 💻 Windows, 🍎 macOS और 🐧 Linux

- **Windows**: `MonCloudi-x.y.z-setup.exe` चलाएँ (`mpv` और Java पहले से शामिल हैं)। SmartScreen आने पर **More info → Run anyway** चुनें।
- **macOS**: `.dmg` खोलें, *Applications* में कॉपी करें, `brew install mpv` चलाएँ और पहली बार **Right-click → Open** करें।
- **Linux**: `mpv` इंस्टॉल करें और `.deb`, `.rpm` या `.AppImage` चलाएँ।

---

## 🧩 एक्सटेंशन और स्रोत (Addons) कैसे जोड़ें?

> [!WARNING]
> **महत्वपूर्ण सूचना — बाहरी और स्वतंत्र लिंक**  
> **MonCloudi एक खाली मीडिया प्लेयर है**: इसमें कोई फ़िल्म, सीरीज़, टीवी चैनल या एक्सटेंशन पहले से शामिल नहीं होता।  
> **नीचे दिए गए सभी लिंक MonCloudi का हिस्सा नहीं हैं।** ये पूरी तरह से **बाहरी और स्वतंत्र कम्युनिटी वेबसाइट्स** हैं जिनका MonCloudi के डेवलपर से कोई संबंध नहीं है। आप जो भी स्रोत जोड़ते हैं, उसकी ज़िम्मेदारी आपकी स्वयं की है।

| भाषा | प्रकार | बाहरी कम्युनिटी साइट *(MonCloudi से स्वतंत्र)* | समर्थित डिवाइस |
|---|---|---|---|
| 🇫🇷 **फ़्रेंच** | **Stremio** FR ऐड-ऑन | [stremiofr.me](https://stremiofr.me/) | PC, Android TV |
| 🇫🇷 **फ़्रेंच** व 🌍 **बहुभाषी** | **CloudStream** रिपॉजिटरी (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **अंतरराष्ट्रीय / सभी भाषाएँ** | **CloudStream** विकी सूची | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **अंतरराष्ट्रीय / सभी भाषाएँ** | **Stremio** विश्वव्यापी कैटलॉग | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV |

- **CloudStream (PC व Android/TV)**: *Addons → CloudStream → Add repository* → लिंक (`repo.json`, `cloudstreamrepo://` या शॉर्ट कोड) पेस्ट करें → **Install**।
- **Stremio (PC और Android TV)**: **`manifest.json`** लिंक कॉपी करें → *Addons → Stremio → Add addon* में पेस्ट करें।
- **IPTV (PC और Android TV)**: *Addons → IPTV → Add account* → **Xtream Codes** या **.m3u** लिंक जोड़ें।

<p align="center">
  <img src="screenshots/extensions.jpg" alt="MonCloudi एकीकृत ऐड-ऑन सेंटर" width="85%" />
</p>

---

## 🛠️ तकनीकी जानकारी और लाइसेंस

- **डेवलपर्स**: [DEVELOPMENT.md](DEVELOPMENT.md) · **लाइसेंस**: GPL-3.0।
