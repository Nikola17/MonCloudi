<div dir="rtl">

<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**مشغّل الوسائط الشامل للأفلام والمسلسلات والأنمي والبث التلفزيوني المباشر**  
*متوفر على Windows و macOS و Linux و Android و Android TV / Fire TV و iPhone / iPad*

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
- **مشغّل مدمج يدعم كل الصيغ**: `mpv` على الكمبيوتر، و **ExoPlayer** على Android / TV، و **MobileVLCKit** الكامل على iOS (MKV و MP4 و HLS و MPEG-TS وترجمة SRT/VTT/ASS).
- **صور الممثلين وأعمالهم**: تعمل تلقائياً بدون الحاجة لأي مفتاح API.
- **مصادر متعددة**: إضافات **CloudStream** (`.cs3` على الكمبيوتر و Android/TV)، وإضافات **Stremio**، واشتراكات **IPTV** (Xtream Codes + M3U + دليل البرامج EPG).

---

## 📦 أي ملف يجب تحميله؟

| الجهاز | الملف أو الطريقة | رابط سريع |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | كود تطبيق **Downloader**: **`6457919`** | [تحميل APK للتلفاز](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📱 هواتف وأجهزة Android اللوحية** | `MonCloudi-x.y.z-android.apk` | [صفحة الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍏 iPhone و iPad (iOS 16+)** | `MonCloudi-x.y.z-ios.ipa` *(تثبيت جانبي)* | [صفحة الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest) |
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

### 📱 هواتف وأجهزة Android (تثبيت ملف APK)

1. افتح صفحة **[الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest)** على هاتفك وحمّل **`MonCloudi-x.y.z-android.apk`**.
2. افتح الملف من *التنزيلات / ملفاتي*.
3. **عند ظهور تنبيه المصادر غير المعروفة**: اضغط **الإعدادات** ← فعّل **السماح من هذا المصدر** ← ارجع واضغط **تثبيت**.

---

### 🍏 iPhone و iPad (تثبيت ملف `.ipa` عبر Sideload)

حمّل أولاً **`MonCloudi-x.y.z-ios.ipa`** من **[الإصدارات](https://github.com/Nikola17/MonCloudi/releases/latest)** ثم اختر إحدى الطرق المجانية:

- **Sideloadly (الأسهل عبر كمبيوتر Windows أو Mac)**: ثبّت [Sideloadly](https://sideloadly.io/)، وصل الآيفون بكابل USB، اسحب ملف `.ipa` إلى البرنامج، أدخل حساب Apple ID المجاني واضغط **Start**. بعد الانتهاء، على الآيفون اذهب إلى *الإعدادات ← عام ← VPN وإدارة الجهاز ← الوثوق* (وفعّل *الخصوصية والأمن ← نمط المطور* إذا طُلب).
- **AltStore / SideStore**: ثبّت [AltStore](https://altstore.io/) أو [SideStore](https://sidestore.io/) واضغط **`+`** لاختيار ملف `.ipa` (تحديث تلقائي كل 7 أيام عبر Wi-Fi).
- **TrollStore**: شارك ملف `.ipa` مع TrollStore لتثبيت دائم بدون انتهاء صلاحية.

> [!NOTE]
> تتضمن نسخة iOS مشغّل **MobileVLCKit** الشامل (MKV/MP4/HLS/MPEG-TS وترجمة ASS/SRT) مع خيار **AVPlayer** (لـ AirPlay و Picture-in-Picture). بسبب قيود Apple لا تعمل إضافات أندرويد `.cs3` على iOS، لذا استخدم إضافات **Stremio** و **IPTV**.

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
| 🇫🇷 **الفرنسية** | إضافات **Stremio** الفرنسية | [stremiofr.me](https://stremiofr.me/) | الكمبيوتر، Android، TV، iOS |
| 🇫🇷 **الفرنسية** و 🌍 **متعدد اللغات** | مستودعات **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | الكمبيوتر، Android، TV |
| 🌍 **دولي / جميع اللغات** | قائمة ويكي **CloudStream** حسب اللغة | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | الكمبيوتر، Android، TV |
| 🌍 **دولي / جميع اللغات** | دليل إضافات **Stremio** العالمي | [stremio-addons.net](https://stremio-addons.net/) | الكمبيوتر، Android، TV، iOS |

- **إضافات CloudStream (الكمبيوتر و Android/TV)**: افتح *Addons ← CloudStream ← إضافة مستودع* ← الصق رابط `repo.json` أو `cloudstreamrepo://` أو الكود المختصر ← **تثبيت**.
- **إضافات Stremio (جميع الأجهزة بما فيها iOS)**: انسخ رابط **`manifest.json`** ← افتح *Addons ← Stremio ← إضافة* والصق الرابط.
- **حسابات IPTV (جميع الأجهزة بما فيها iOS)**: *Addons ← IPTV ← إضافة حساب* ← اختر **Xtream Codes** أو قائمة **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="مركز إضافات MonCloudi الموحّد" width="85%" />
</p>

---

## 🛠️ التوثيق التقني والترخيص

- **للمطورين وبناء التطبيق**: [DEVELOPMENT.md](DEVELOPMENT.md) · **الترخيص**: GPL-3.0.

</div>
