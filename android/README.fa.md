# 4Kings TV — اپلیکیشن اختصاصی اندروید (موبایل و تبلت)

اپلیکیشن نیتیو اندروید ساخته‌شده با **Kotlin + Jetpack Compose + Media3 ExoPlayer + دکودر صوتی Jellyfin FFmpeg**، متصل به‌صورت اختصاصی و بدون نیاز به لاگین به خروجی‌های زندهٔ ریپازیتوری **`4kings6114/IPTV`**.

## قابلیت‌های کلیدی (نسخه `0.1.0`)
- **اتصال مستقیم و خودکار:** پلی‌لیست کامل (`playlist.m3u`)، هر **۱۱ پروفایل هوشمند** (`persian-hd`، `persian-clean`، `fa-en`، `4k-fhd`، `sports-hd`، `cinema-hd`، `gaming-poker`، `music-pack`، `https-hls`، `low-bandwidth`، `smart-tv`)، **۷ پک دسته‌بندی سریع** و **پکیج فیلم و موزیک هند** با Failover خودکار از GitHub Pages به Raw.
- **تعویض خودکار لینک پشتیبان (Auto Failover):** ادغام خودکار `playlist-alternatives.m3u` و `playlist-backup.m3u`؛ در صورت قطع لینک اصلی، پلیر به‌طور خودکار سراغ لینک جایگزین بعدی می‌رود و منوی انتخاب دستی سرور هم داخل پلیر فعال است.
- **موتور پخش Media3 + FFmpeg:** پشتیبانی از HLS / DASH / SmoothStreaming / RTSP / MPEG-TS / HEVC + دکودر نرم‌افزاری **AC-3 / E-AC-3 / DTS / TrueHD / MLP / FLAC / MP2 / AAC** (با تنظیم `Auto / Prefer FFmpeg / Hardware Only`) + پشتیبانی از هدرهای `#EXTVLCOPT` (`User-Agent` / `Referer` / `Origin`) + باز کردن در VLC/MX Player.
- **راهنمای پخش زنده (EPG Timeline):** جدول زمانی افقی دوبعدی شبیه TiviMate با خط قرمز زنده (`NOW`)، جزئیات کامل برنامه و **یادآور نوتیفیکیشن** برای برنامه‌های آینده.
- **طراحی OLED سینمایی + دوزبانه:** تم مشکی خالص OLED با فونت **وزیرمتن (Vazirmatn)**، ۵ رنگ تاکیدی، تغییر آنی زبان **فارسی (RTL) / انگلیسی (LTR)**، چیدمان دوپنلی مخصوص تبلت، سه حالت نمایش (لیست / کارت / فشرده)، علاقه‌مندی‌ها + خروجی/بازیابی JSON، تاریخچه تماشا و داشبورد تغییرات آخرین بیلد (`build_summary.json`).
- **پلیر لمسی حرفه‌ای:** ژست نور (سمت چپ) و صدا (سمت راست)، Pinch-to-Zoom تا `2.5×`، دوضربه برای تغییر نسبت تصویر، قفل صفحه، **تصویر در تصویر (PiP)** با دکمه‌های کنترل، تایمر خواب، نمایش زنده کدک/FPS/بیت‌ریت (Stats HUD)، انتخاب کیفیت/صدا/زیرنویس و کشوی شبکه‌ها روی ویدیو.

## دریافت APK از گیت‌هاب
1. از بخش **Releases** ریپازیتوری (یا از تب **Actions → Build Android APK → Artifacts**):
   - برای ۹۹٪ گوشی‌ها و تبلت‌های جدید: **`4kings-tv-...-arm64-v8a.apk`** (کم‌حجم‌تر)
   - برای هر دستگاه اندرویدی (Android 7.0+): **`4kings-tv-...-universal.apk`**
2. صحت فایل را در صورت تمایل با `SHA256SUMS.txt` بررسی کنید.
3. در اندروید گزینهٔ *Install unknown apps* را برای مرورگر/فایل‌منیجر فعال و فایل را نصب کنید.

## تنظیم امضای دائمی Release (اختیاری — برای آپدیت بدون حذف نسخه قبلی)
اگر این ۴ Secret در تنظیمات ریپازیتوری (`Settings → Secrets and variables → Actions`) تنظیم نشوند، GitHub Actions یک کلید تست موقت می‌سازد تا APK بلافاصله قابل نصب باشد (در آن حالت برای نصب نسخهٔ جدیدتر باید نسخهٔ قبلی را حذف کنید).

برای امضای دائمی و رسمی:
1. روی سیستم شخصی خود (هرگز فایل `.jks` را داخل گیت commit نکنید!) یک کلید بسازید:
   ```bash
   keytool -genkeypair -v -keystore fourkings-release.jks -storetype PKCS12 \
     -keyalg RSA -keysize 4096 -validity 10000 -alias fourkings
   ```
2. فایل را به Base64 تبدیل کنید (`base64 -w 0 fourkings-release.jks`) و این ۴ مقدار را در GitHub Secrets ذخیره کنید:
   - `ANDROID_KEYSTORE_B64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`
