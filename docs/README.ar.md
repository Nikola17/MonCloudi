<div dir="rtl">

<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**مشغّل الوسائط الشامل للأفلام والمسلسلات والأنمي والبث التلفزيوني المباشر**  
*متوفر على Windows و macOS و Linux و Android TV / Google TV / Fire TV — نفس الواجهة والميزات تماماً على الحاسوب والتلفاز*

[![أحدث إصدار](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=Latest%20Release)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![الترخيص](https://img.shields.io/badge/License-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)

### [⬇️ تحميل أحدث إصدار](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 اللغات / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · **🇸🇦 العربية** · [🇵🇹 Português](README.pt.md) · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ نظرة سريعة

<div align="center">
  <img src="screenshots/home.jpg" alt="الصفحة الرئيسية" width="49%" />
  <img src="screenshots/details.jpg" alt="صفحة التفاصيل" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="دليل القنوات" width="49%" />
  <img src="screenshots/profiles.jpg" alt="الملفات الشخصية و32 صورة رمزية" width="49%" />
  <br />
  <sub>لقطات الشاشة تستخدم أفلام <a href="https://studio.blender.org/films/">Blender Open Movies</a> الحرة (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) وقنوات تجريبية افتراضية.</sub>
</div>

### أبرز المميزات
- **ملفات شخصية بأسلوب Netflix (32 صورة رمزية مرسومة)**: لكل فرد من العائلة مفضلته وسجله واستئناف المشاهدة مع وضع الأطفال ورمز PIN.
- **مشغّل مدمج يدعم كل الصيغ**: `mpv` على الكمبيوتر، و **ExoPlayer (Media3)** على Android TV (MKV و MP4 و HLS و MPEG-TS وترجمة SRT/VTT/ASS).
- **صور الممثلين وأعمالهم**: تعمل تلقائياً بدون الحاجة لأي مفتاح API.
- **مصادر متعددة**: إضافات **CloudStream** (`.cs3`)، وإضافات **Stremio**، واشتراكات **IPTV** (Xtream Codes + M3U + دليل البرامج EPG).

---

## 📦 أي ملف يجب تحميله؟

| الجهاز | الملف أو الطريقة | رابط سريع |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | كود تطبيق **Downloader**: **`6457919`** | [تحميل APK للتلفاز](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 تلفاز Samsung Smart TV (TizenOS)** | حزمة .wgt + وضع المطور | [تحميل .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [الدليل](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [صفحة الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` أو `-x64.dmg` | [صفحة الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64-bit)** | `.deb` أو `.rpm` أو `.AppImage` | [صفحة الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 دليل التثبيت السهل خطوة بخطوة

### 📺 Android TV / Google TV / Fire TV (الأسهل: عبر كود مباشر)

1. ثبّت التطبيق المجاني **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** من متجر التلفاز.
2. **فعّل تثبيت التطبيقات من مصادر غير معروفة لتطبيق Downloader** *(مرة واحدة فقط)*:
   - **Android TV / Google TV**: *الإعدادات ← التطبيقات ← وصول خاص للتطبيقات ← تثبيت التطبيقات غير المعروفة ← Downloader ← **تفعيل***.
   - **Fire TV**: *الإعدادات ← My Fire TV ← خيارات المطورين ← تثبيت تطبيقات غير معروفة ← Downloader ← **تفعيل*** *(إذا كانت خيارات المطورين مخفية، ادخل إلى «حول» واضغط 7 مرات على اسم الجهاز)*.
3. افتح **Downloader** واكتب الكود التالي ثم اضغط **Go**:

```text
6457919
```
*(أو الرابط المختصر `aftv.news/6457919`)*

4. سيبدأ التحميل تلقائياً ← اضغط **تثبيت** ← **فتح**. *(الكود **`6457919`** دائم ويحمّل دائماً أحدث إصدار تلقائياً.)*

---



### 📺 تلفاز Samsung Smart TV (TizenOS 4.0+)

واجهة مطابقة تماماً للكمبيوتر، مشغل **Samsung AVPlay 4K** الأصلي، **مزامنة حساب Stremio عبر رمز QR**، وIPTV مع دليل البرامج EPG.

1. افتح **Apps** على تلفاز سامسونج واكتب **12345** بالريموت، فعّل وضع المطور وأدخل IP الكمبيوتر ثم أعد تشغيل التلفاز.
2. حمّل **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** وثبّته عبر Tizen Studio أو السكربت التلقائي ([الدليل الكامل](SAMSUNG_TIZEN.md)).

---

### 💻 Windows و 🍎 macOS و 🐧 Linux

- **Windows**: حمّل وشغّل `MonCloudi-x.y.z-setup.exe` (يتضمن `mpv` و Java). إذا ظهرت شاشة Windows SmartScreen الزرقاء اضغط **معلومات إضافية ← التشغيل على أي حال**.
- **macOS**: افتح ملف `.dmg` واسحبه إلى *التطبيقات*، ثبّت `brew install mpv`، وفي التشغيل الأول اضغط **زر الفأرة الأيمن ← فتح**.
- **Linux**: ثبّت `mpv` ثم ثبّت حزمة `.deb` أو `.rpm` أو `.AppImage`.

---

## 🧩 كيفية إضافة الإضافات والمصادر (Addons)

> [!WARNING]
> **تنبيه هام — روابط خارجية ومستقلة**  
> **تطبيق MonCloudi مشغّل فارغ**: لا يستضيف ولا يوفر ولا يثبّت مسبقاً أي أفلام أو مسلسلات أو قنوات أو إضافات.  
> **المواقع المذكورة أدناه ليست جزءاً من تطبيق MonCloudi.** هي مواقع مجتمعية **خارجية ومستقلة تماماً** لا تتبع مطوّر MonCloudi ولا تخضع لإدارته أو استضافته. كل مستخدم مسؤول بمفرده عن المصادر التي يضيفها.

| اللغة | النوع | موقع مجتمعي خارجي *(غير تابع لـ MonCloudi)* | الأجهزة المدعومة |
|---|---|---|---|
| 🇫🇷 **الفرنسية** | إضافات **Stremio** الفرنسية | [stremiofr.me](https://stremiofr.me/) | الكمبيوتر، Android TV |
| 🇫🇷 **الفرنسية** و 🌍 **متعدد اللغات** | مستودعات **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | الكمبيوتر، Android TV |
| 🌍 **دولي / جميع اللغات** | قائمة ويكي **CloudStream** حسب اللغة | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | الكمبيوتر، Android TV |
| 🌍 **دولي / جميع اللغات** | دليل إضافات **Stremio** العالمي | [stremio-addons.net](https://stremio-addons.net/) | الكمبيوتر، Android TV |

- **إضافات CloudStream (الكمبيوتر و Android TV)**: افتح *Addons ← CloudStream ← إضافة مستودع* ← الصق رابط `repo.json` أو `cloudstreamrepo://` أو الكود المختصر ← **تثبيت**.
- **إضافات Stremio (الكمبيوتر و Android TV)**: انسخ رابط **`manifest.json`** ← افتح *Addons ← Stremio ← إضافة* والصق الرابط.
- **حسابات IPTV (الكمبيوتر و Android TV)**: *Addons ← IPTV ← إضافة حساب* ← اختر **Xtream Codes** أو قائمة **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="مركز إضافات MonCloudi الموحّد" width="85%" />
</p>

---

## 🛠️ التوثيق التقني والترخيص

- **للمطورين وبناء التطبيق**: [DEVELOPMENT.md](DEVELOPMENT.md) · **الترخيص**: GPL-3.0.

</div>
