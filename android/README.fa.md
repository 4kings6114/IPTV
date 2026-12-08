# 4Kings TV — اپلیکیشن اختصاصی اندروید (موبایل، تبلت و Android TV)

اپلیکیشن نیتیو اندروید ساخته‌شده با **Kotlin + Jetpack Compose + Media3 ExoPlayer + MediaSession + دکودر صوتی Jellyfin FFmpeg**، متصل به‌صورت اختصاصی و بدون نیاز به لاگین به خروجی‌های زندهٔ ریپازیتوری **`4kings6114/IPTV`**.

## قابلیت‌های جدید (نسخه `0.5.0` — طراحی True OLED، پخش در بالای لیست، تنظیم فونت و بهینه‌سازی باتری)
- **طراحی تاریک خالص True OLED (`#000000`):** پس‌زمینه تمام‌مشکی واقعی برای صرفه‌جویی در انرژی نمایشگرهای AMOLED، تفکیک نرم با سطوح `#080A10` / `#0E121C` و حذف شلوغی‌های اضافی.
- **پخش زنده درون‌صفحه‌ای (`InlineLivePlayerCard` + `OledChannelListItem`):** پخش‌کننده چسبان ۱۶:۹ در بالای تب **پخش زنده** با لمس اول (پخش فوری) و لمس دوم یا آیکون تمام‌صفحه (ورود به `PlayerActivity` روی همان میرور)، هدر تک‌خطی خلوت (پلی‌لیست‌ها + منابع دلخواه M3U، جستجوی بازشو + صوتی، فیلتر/چندتصویر، راهنما و تنظیمات)، یک ردیف قرصی دسته‌بندی و کارت گرادیانی آبی-نیلی برای شبکه در حال پخش (قابل خاموش/روشن کردن در تنظیمات و با آزادسازی خودکار هنگام خروج از تب).
- **تغییر اندازه فونت خود برنامه (`AppFontScale`):** ۴ سطح **کوچک (۸۸٪)، عادی (۱۰۰٪)، بزرگ (۱۱۲٪) و خیلی بزرگ (۱۲۴٪)** با پیش‌نمایش زنده و اعمال سراسری در تمام صفحات و پلیرها (با سقف ایمن `0.78×..1.65×` در کنار مقیاس فونت سیستم).
- **تنظیمات دسته‌بندی‌شده با جستجوی فوری (`SettingsOverview`):** خلاصه‌سازی ۱۳ کارت طولانی به یک نوار وضعیت فشرده ریپازیتوری + جستجوی دوزبانه فارسی/انگلیسی + ۶ گروه با زیرصفحه اختصاصی و پشتیبانی کامل `BackHandler` بدون حذف هیچ قابلیتی.
- **صفحه خانه خلوت‌تر و نوار پایین ۴‌تب:** ۴ تب در موبایل (**خانه، پخش زنده، علاقه‌مندی، تنظیمات**؛ راهنمای EPG با یک لمس در دسترس و روی تبلت/TV همچنان در نوار کناری).
- **بهینه‌سازی جامع مصرف باتری + «حالت صرفه‌جویی باتری»:** توقف ticker پس‌زمینه EPG در `onStop`، مدیریت پویا برای `FLAG_KEEP_SCREEN_ON` در تمام پلیرها (از جمله حالت فقط‌صدا و پنجره شناور)، قید `setRequiresBatteryNotLow(true)` و `flexInterval` در `SyncWorker`، خاموش شدن پیش‌فرض `wifiPerfLock`، توقف انیمیشن `LivePulseDot` در حالت Battery Saver، کاهش اندازه استخر OkHttp و کش Coil (`RGB_565`)، و محدودیت خودکار ۷۲۰p / اولویت دکودر سخت‌افزاری / بافر بهینه در `ExoPlayerFactory` هنگام فعال بودن ذخیره باتری درون‌برنامه‌ای یا سیستمی.

## قابلیت‌های نسخه `0.4.5` — نسخه خالص FOSS، منابع دلخواه کاربر، بهبود پخش و صفر خطای Lint
- **دو نسخه مجزای `standard` و `foss` (سازگار کامل با GPL-3.0):** جداسازی `play-services-cast-framework` و `mediarouter` صرفاً در flavor `standard` (`4kings-tv-0.4.5-*.apk`). نسخه `foss` (`4kings-tv-0.4.5-foss-*.apk`) بدون هیچ کتابخانه اختصاصی گوگل ساخته می‌شود، دارای DLNA و پخش‌کننده خارجی است، و در CI پاکی کامل فایل‌های DEX آن بررسی می‌شود. آپدیتر درون‌برنامه‌ای (`BuildSummaryParser.isFossApk`) به‌طور خودکار فقط فایل هم‌flavor را انتخاب می‌کند.
- **منابع دلخواه M3U / XMLTV کاربر (`CustomSourceStore`):** افزودن تا ۱۲ پلی‌لیست شخصی با لینک عمومی `http(s)` یا ایمپورت فایل محلی `.m3u/.m3u8` (با سقف امن ۱۶ مگابایت) + راهنمای XMLTV اختیاری در بخش تنظیمات. منابع لینکی در بکاپ JSON (**schema v5**، سازگار با v1–v4) ذخیره و بازیابی می‌شوند.
- **اولویت جهانی زبان صدا و زیرنویس + تأخیر زیرنویس:** انتخاب زبان پیش‌فرض صوت و زیرنویس در تنظیمات موتور پخش (`ExoPlayerFactory`) و تنظیم تأخیر همگام‌سازی زیرنویس (`0..+4000ms`) روی پخش زنده با `SubtitleDelayListener`.
- **پیش‌نمایش شناور Mini-EPG حین تعویض شبکه (`PlayerMiniEpgBar`):** نمایش ۴ ثانیه‌ای شماره/نام شبکه، برنامه اکنون + نوار پیشرفت، برنامه بعدی، شماره میرور و کیفیت تصویر هنگام جابه‌جایی شبکه در Android TV و موبایل.
- **اتصال مجدد سریع‌تر HLS:** کاهش تأخیر بازتلاش اولیه در `SmartStreamLoadErrorPolicy` (`250ms → 700ms → 1400ms → 2600ms`).
- **پشتیبانی Obtainium و Fastlane:** فایل‌های آماده `android/obtainium-standard.json` و `android/obtainium-foss.json` (قابل ایمپورت مستقیم در Obtainium) + متادیتای دو‌زبانه `fastlane/metadata/android/{fa-IR,en-US}/`.
- **صفر خطای Android Lint و بازساخت ماژولار:** رفع خطای `UnspecifiedRegisterReceiverFlag` در `PlayerActivity.registerPipReceiver()` با `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)`، حذف `DefaultLocale`، کاهش چشمگیر هشدارهای `UseKtx` (`edit {}` / `toUri()`) و استخراج `LocalDatabaseSchema.kt`، `BackupJsonCodec.kt`، `CustomSourcesSection.kt` و `PlayerMiniEpgBar.kt`.

## قابلیت‌های نسخه `0.4.4` — ارتقای کامل زنجیره بیلد، تأیید امضای آپدیتر و امکانات پخش
- **اولین ارتقای مستقیم بدون Uninstall با امضای دائمی (`owner-release`):** `versionCode = 404`، امضاشده با کلید دائمی مخزن؛ کاربران `v0.4.3` رسمی بدون حذف اپ و بدون از دست دادن اطلاعات مستقیماً آپدیت می‌شوند.
- **تأیید امضای دیجیتال و شناسه بسته در `ApkUpdater`:** پس از تأیید اجباری `SHA256SUMS.txt`، گواهی امضای SHA-256 (با پشتیبانی از چرخش کلید v3) و `applicationId` فایل APK دانلودشده با نسخه نصب‌شده مقایسه می‌شود. برای کاربرانی که هنوز روی نسخه قدیمی `-ci` هستند، پیام واضح فارسی جهت تهیه بکاپ JSON پیش از نصب یک‌باره نمایش داده می‌شود.
- **اولویت‌دهی خودکار به APK رسمی و پیش‌نمایش تغییرات در صفحه آپدیت:** `BuildSummaryParser` همیشه فایل‌های دائمی را به `-ci.apk` ترجیح می‌دهد، کارت آپدیت در `HubSettingsScreen` نشان امضای رسمی دائمی و خلاصه تغییرات نسخه جدید را نمایش می‌دهد و CI هنگام انتشار `owner-release` فایل‌های قدیمی `*-ci.apk` همان تگ را خودکار حذف می‌کند.
- **تنظیمات ظاهر زیرنویس (`CaptionStyleCompat`):** انتخاب اندازه فونت (`کوچک / عادی / بزرگ / خیلی بزرگ`) و سبک/رنگ (`کلاسیک تیره / شفاف با سایه / زرد سینمایی / کنتراست بالا`) در تنظیمات موتور پخش با اعمال فوری روی `PlayerView.subtitleView`.
- **تطبیق خودکار نرخ فریم (Auto Frame Rate — AFR):** فعال‌سازی استراتژی بدون وقفه (`VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS`) روی Android 11+ / Android TV (قابل روشن/خاموش در تنظیمات) برای پخش روان‌تر ورزش و فیلم‌های ۲۵/۵۰/۶۰ فریم.
- **تقویت قفل لمسی پلیر (Touch Lock):** باز کردن قفل صفحه از لمس تکی تصادفی به **دوبار لمس یا نگه‌داشتن** با برچسب راهنمای دو‌زبانه و محافظت دکمه `Back` در حالت قفل ارتقا یافت.
- **پاک‌سازی هشدارهای Android Lint و تست‌های واحد جدید:** رفع هشدارهای `NewApi` (`@RequiresApi(O)` روی `buildPipParams`) و `FullBackupContent` (قوانین allowlist تمیز برای `fourkings_prefs.xml` بدون تغییر در استثنای `fourkings_secrets.xml`)، اصلاح شمارشگر واقعی سطوح SARIF در CI و افزودن مجموعه تست `SecurityAndUpdaterTest.kt`.
- **ارتقای یکپارچه Toolchain اندروید:** **Gradle `9.9.3`** (با `distributionSha256Sum` رسمی)، **AGP `9.5.3`** با **built-in Kotlin**، **Kotlin Compose Plugin `2.5.0`**، `compileSdk 37.2` (`targetSdk 36`)، `compose-bom:2026.12.00`، `work-runtime-ktx:2.12.0`، `mediarouter:1.9.0` و `play-services-cast-framework:23.0.0`.
- **گسترش نگاشت‌های تأییدشده EPG فارسی (`epg_aliases.json`):** افزودن ۲۰ نگاشت دقیق و مستند برای شبکه‌های IRIB (بر اساس slug رسمی Telewebion در `kgkaku/IRIB-Live-Channels-Playlist` از جمله `QuranTV.ir`، `KhozestanTV.ir`، `NoorTV.ir`، `Tamasha.ir` و شبکه‌های استانی)، `PressTV.ir` و `PersianaTravel.fr`.

## قابلیت‌های نسخه `0.4.3` — بسته ۲: سخت‌سازی زنجیرهٔ تأمین، CI و محافظت‌های تکمیلی
- **جداسازی امن رفرش ویجت (`WidgetRefreshReceiver`):** حذف اکشن سفارشی `io.github.fourkings6114.iptv.WIDGET_REFRESH` از `PinnedChannelsWidgetProvider` (اکسپورت‌شده) و انتقال به `WidgetRefreshReceiver` (`android:exported="false"`) با محدودیت نرخ ۲ ثانیه‌ای.
- **لایهٔ دفاعی تکمیلی قفل والدین:** بررسی مستقل قفل والدین درون `PlayerActivity` هنگام جابه‌جایی شبکه (`zapRelative`، انتخاب شبکه و ورودی عددی) و همگام‌سازی فوری ویجت خانه و ردیف Android TV در `setParentalPin()`، `clearParentalPin()` و `lockParentalNow()`.
- **هم‌ترازی قطعی `versionCode` با SemVer:** محاسبهٔ یکسان `major * 10000 + minor * 100 + patch` (نسخه `0.4.3` ← `403`، اکیداً بزرگ‌تر از `32` در `v0.4.2`) در هر دو فایل `android/app/build.gradle.kts` و `.github/workflows/android-apk.yml`.
- **سخت‌سازی بیلد و زنجیرهٔ تأمین:** پین‌کردن `distributionSha256Sum` رسمی Gradle 8.13، افزودن **Android Lint** (گزارش SARIF/HTML و مسدودسازی خطاهای بحرانی امنیتی) و بررسی تراز **16 KiB ELF** کتابخانه‌های `.so` (اندروید ۱۵/۱۶) در CI، افزودن **Dependabot** برای `gradle` و `npm`، **CodeQL** و **Ruff** در CI، و قفل‌کردن هش `pillow==13.0.0` و `jsdom@26.1.0`.
- **شفاف‌سازی حریم خصوصی ریدایرکت FAST (`jmp2.uk`):** برای شبکه‌های عمومی FAST (مانند Pluto TV) که توکن `jwt` ایستای آن‌ها منقضی می‌شود، اپ ممکن است درخواست بازیابی مستقیم به ریدایرکتور عمومی `jmp2.uk` ارسال کند؛ در این حالت اپراتور `jmp2.uk` فقط IP دستگاه، User-Agent و شناسهٔ عمومی کانال درخواستی را می‌بیند و هیچ اطلاعات کاربری یا بکاپی ارسال نمی‌شود (جزئیات بیشتر در `SECURITY.md`).

## قابلیت‌های نسخه `0.4.2` — سخت‌سازی امنیتی و رفع کرش‌های اولویت بالا
- **رمزنگاری رمز WebDAV (`SecureCredentialStore`):** نگهداری `webdav_pass` با **Android Keystore (`AES/GCM/NoPadding` 256-bit)** در فایل جداگانهٔ `fourkings_secrets.xml` (مستثنی در `backup_rules.xml` و `data_extraction_rules.xml`) با مهاجرت خودکار از مقدار متن‌سادهٔ نسخه‌های قبلی.
- **آپدیتر Fail-Closed (`ApkUpdater` & `BuildSummaryParser`):** محدودسازی لینک‌های آپدیت و **تمام hopهای ریدایرکت** به HTTPS رسمی GitHub (`github.com/4kings6114/IPTV/releases/download/...` و `*.githubusercontent.com`)، سقف حجم دانلود (`80 MiB` APK / `64 KiB` چک‌سام)، کنترل `canonicalFile` و **تأیید اجباری SHA-256** پیش از نصب.
- **بستن مسیرهای دورزدن قفل والدین و تقویت PIN:**
  - ارتقای هش جدید به **PBKDF2-HMAC-SHA256 (`120,000` دور)** با سازگاری و ارتقای خودکار هش‌های قدیمی SHA-256 + قفل موقت تصاعدی در `PinLockDialog` پس از ۵ تلاش اشتباه (`15s → 30s → 60s`).
  - الزام PIN در `MainActivity` برای `MultiView`، پنجره شناور، `Cast`، ضبط DVR، پخش‌کننده خارجی، تغییر قفل شبکه/دسته و بازیابی بکاپ محلی/WebDAV.
  - فیلتر شبکه‌های قفل‌شده و حالت کودک در صف پخش (`PlayerActivity`), نمای چندشبکه‌ای (`MultiViewActivity`), سرویس `FourKingsTvInputService` (پاسخ `notifyContentBlocked`), `TvHomeChannelPublisher` و ویجت خانه (`PinnedChannelsWidgetProvider`).
- **سخت‌سازی DLNA، WebDAV، XMLTV و `logo_mirror.py`:**
  - `DlnaCastEngine`: بستن ریدایرکت‌ها، محدودسازی کشف به ۲۴ دستگاه، خواندن محدود `256 KiB` و بررسی `isPrivateLanHttp` روی `avTransportUrl` / `renderingControlUrl` / `sendSoap` (رد loopback و `169.254.169.254`).
  - محدودسازی جریان خواندن در RAM برای `XmltvStreamParser` (سقف `128 MiB` بازشده ضد GZIP bomb و سقف `50,000` کانال)، `WebDavSyncClient` (بستن ریدایرکت + سقف `2 MiB` روی chunked)، `StreamRecorderService` (سقف مانیفست/سگمنت/کلید + بررسی طول ۱۶ بایتی کلید AES-128 + سقف LRU برای `keyCache`) و ایمپورت JSON محلی (`2 MiB`).
  - `iptv_builder/logo_mirror.py`: عدم میزبانی `.svg` خام روی دامنهٔ داشبورد Pages (حذف ریسک XSS هم‌دامنه)، بررسی SSRF و حذف هدرهای حساس روی هر hop ریدایرکت (`_SafeRedirectHandler`) و چک ابعاد تصویر پیش از `img.load()`.
  - اعتبارسنجی scheme لینک‌های خارجی (`http`/`https`/`rtsp`) پیش از `Intent.ACTION_VIEW`.
- **رفع کرش‌های Foreground Service، جلوگیری از حذف فایل DVR و بهبود تایم‌شیفت:**
  - تضمین `startForeground()` پیش از خروج زودهنگام در `StreamRecorderService` و `FloatingPlayerService` (جلوگیری از `ForegroundServiceDidNotStartInTimeException`).
  - پیاده‌سازی `onTimeout(startId, fgsType)` و سقف `330` دقیقه (۵٫۵ ساعت) برای سازگاری کامل با محدودیت ۶ ساعته `dataSync` در Android 15/16 + نگهداری `WifiLock` حین ضبط.
  - رفع باگ `exportToMediaStoreIfSupported` (حذف نشدن `rawFile` در صورت `null`/خطا و پاک‌سازی رکورد ناقص `MediaStore`).
  - فالبک نوتیفیکیشن در `RecordingReceiver` اگر سیستم شروع FGS در پس‌زمینه را مسدود کند.
  - رفرش فوری `keywordAlerts` و `profiles` در `MainViewModel.importFavoritesJson()`.
  - افزودن `@Volatile`، قفل تک‌نویسنده (برای HLS demuxed) و هم‌ترازی `188` بایتی هنگام چرخش فایل در `TimeshiftBufferEngine`.

## قابلیت‌های نسخه `0.4.1` — ۷ بهینه‌سازی استاندارد شبکه و پخش بدون لگ
- **۱. برچسب‌گذاری اولویت ویدیو (DSCP / WMM `AC_VI`):** تنظیم `Socket.trafficClass = 0x88` (AF41) روی سوکت‌های استریم (`VideoPrioritySocketFactory`) برای اولویت‌دهی در روترهای Wi-Fi دارای WMM/QoS (قابل روشن/خاموش در تنظیمات).
- **۲. قفل کارایی Wi-Fi حین پخش (`WifiLock`):** نگه‌داشتن قفل `WIFI_MODE_FULL_LOW_LATENCY` (اندروید ۱۰+) / `HIGH_PERF` (اندروید ۷–۹) فقط در زمان پخش فعال (`PlayerActivity`, `MultiViewActivity`, `FloatingPlayerService`) با شمارندهٔ مرجع و آزادسازی تضمینی در `onStop`/`onDestroy`.
- **۳. توقف/محدودسازی دانلودهای داخلی حین پخش (`StreamingTrafficGuard`):** کاهش هم‌زمانی دانلود لوگوها (`48/6 ← 4/2`) و تعویق خودکار `SyncWorker` هنگام تماشای پخش زنده.
- **۴. بهینه‌سازی سوکت، اتصال و DNS:** افزایش بافر دریافت TCP (`SO_RCVBUF = 512 KiB`)، `TCP_NODELAY`، `SO_KEEPALIVE`، `ConnectionPool(12, 3m)` برای سگمنت‌های HLS، سیاست retry سریع ExoPlayer (توقف فوری روی `401/403/404/410/451` برای Failover آنی)، و گزینهٔ **ترجیح IPv4 در DNS** با فالبک خودکار IPv6 (`SmartIpv4FirstDns`).
- **۵. بافر فوق‌پایدار + ABR هوشمند + Live Offset:** افزودن حالت **`ULTRA_STABLE` (۳۰ تا ۹۰ ثانیه، تا ۹۶MB RAM)**، انتخاب حداکثر کیفیت/بیت‌ریت (`Auto`, `1080p`, `720p`, `480p`, `360p`) و حاشیهٔ امن فاصله از لبهٔ زنده (`LiveConfiguration`) روی حالت‌های پایدار/فوق‌پایدار + محدودیت هوشمند `720p` در نمای چندشبکه‌ای (Multi-View).
- **۶. انتخاب خودکار سریع‌ترین میرور با آمار `host_qos` (`MirrorQosRanker`):** مرتب‌سازی خودکار لینک‌های شبکه بر اساس درصد موفقیت، زمان بازشدن (`TTFF`) و خطاهای دائمی با هموارسازی Laplace و انقضای ۷ روزه.
- **۷. حذف کامل مصرف دوبرابر پهنای باند در تایم‌شیفت دیسکی:** بازنویسی `TimeshiftBufferEngine` به‌صورت **Local Tee تک‌استریم** روی `DataSource` خود ExoPlayer همراه با بافر چرخشی ۲فایله (همیشه تازه‌ترین پنجرهٔ پخش حفظ می‌شود) و تشخیص خودکار sync byte `0x47` برای MPEG-TS.

## قابلیت‌های نسخه `0.4.0` (فاز ۴: ۵ ستون کامل)
1. **میرور اختصاصی و خودکار لوگوها روی GitHub Pages (`logos/manifest.json`):**
   - اسکریپت `iptv_builder/logo_mirror.py` در workflow اصلی به‌صورت افزایشی لوگوها را (با تبدیل WebP تا `160px` و محافظ SSRF/magic-byte/SVG) در فضای استیجینگ GitHub Pages قرار می‌دهد (**بدون commit فایل‌های سنگین در تاریخچهٔ Git**).
   - اپ با `LogoUrlHelper.resolvePreferredLogoUrl()` ابتدا از `4kings6114.github.io/IPTV/logos/<sha16>.<ext>` بارگذاری می‌کند و در صورت نبود/خطا به‌صورت هوشمند به URL اصلی و فالبک (Imgur/Wikimedia) برمی‌گردد.
2. **تایم‌شیفت دیسکی، Catch-up، بازیابی پس از ریستارت (`BOOT_COMPLETED`) و انتخاب پوشه DVR:**
   - موتور `TimeshiftBufferEngine` برای بافرکردن استریم زنده (HLS/AES-128 و MPEG-TS) در `cacheDir/timeshift/` با حالت‌های RAM / دیسک ۱۵ و ۳۰ دقیقه و سقف حجم قابل تنظیم (`256 MB` تا `2 GB`) + بازگشت فوری به زنده (`LIVE`).
   - پشتیبانی از ویژگی‌های استاندارد M3U (`catchup`, `catchup-source`, `catchup-days`, `tvg-rec`) با دکمهٔ **«بازپخش (Catch-up)»** روی برنامه‌های گذشتهٔ جدول EPG (`default`, `append`, `shift`, `flussonic`).
   - `BootRescheduleReceiver` برای ثبت مجدد خودکار ضبط‌های زمان‌بندی‌شده، یادآورهای EPG، همگام‌سازی دوره‌ای و ویجت پس از ریستارت دستگاه، آپدیت اپ یا تغییر ساعت/منطقهٔ زمانی.
   - انتخاب پوشه ذخیره MediaStore ضبط‌های DVR (`Movies/4KingsTV`, `Movies/4KingsTV-DVR`, `Download/4KingsTV`).
3. **ارتقای کامل Android TV / Google TV:**
   - **جستجوی صوتی (Voice Search)** در صفحهٔ شبکه‌ها و جدول EPG از طریق `RecognizerIntent` (فارسی و انگلیسی).
   - **ردیف شبکه‌های زنده روی صفحهٔ خانه Android TV** (`TvHomeChannelPublisher` با `TvContract` نیتیو بدون وابستگی اضافه) و deep-link اختصاصی `fourkingstv://play?key=...&pack=...`.
   - **یکپارچگی با Live Channels (TIF)** از طریق `FourKingsTvInputService`.
   - ناوبری سریع‌تر جدول EPG با ریموت TV (`FastForward`/`PageDown` +۲h، `Rewind`/`PageUp` -۲h، کلید `0` بازگشت به الان) و حلقه فوکوس (`tvFocusRing`) روی دکمه‌های پلیر.
4. **تقویت EPG فارسی، یادآور هوشمند کلیدواژه و عیب‌یابی شبکه / QoS:**
   - افزودن منبع فعال `kgkaku/IRIB-Live-Channels-Playlist` (به‌روزرسانی هر ۶ ساعت از Telewebion) همراه با ۶۲ نگاشت دقیق و محدود به همان منبع (`SOURCE_CHANNEL_ALIASES`) — بدون حدس‌زدن نام یا ادغام `@Regional`.
   - **هشدار هوشمند کلیدواژه (`KeywordAlertMatcher`):** تعریف کلمات فارسی/انگلیسی (با نرمال‌سازی `ي→ی`، `ك→ک`، اعراب و نیم‌فاصله) در تب ذخیره‌شده → یادآورها، نمایش برنامه‌های منطبق آینده و زمان‌بندی خودکار یادآور در `SyncWorker`.
   - **پنل عیب‌یابی شبکه و QoS (`DiagnosticsSheet`):** تست زنده DNS/TLS/CDN/IPv4/IPv6/VPN و آمار زمان بازشدن (TTFF) و نرخ موفقیت هر هاست (`host_qos`).
5. **سخت‌سازی مهندسی، پروفایل‌های چندکاربره و بکاپ WebDAV:**
   - ماژولارسازی ویجت‌های پلیر در `ui/player/PlayerWidgets.kt`.
   - **پروفایل‌های چندکاربره** (مهاجرت غیرمخرب SQLite v4) با علاقه‌مندی‌ها، پین‌ها و حالت کودک مجزا + محافظ رمز PIN هنگام خروج از پروفایل کودک.
   - **همگام‌سازی اختیاری بکاپ با WebDAV** (فقط HTTPS، بدون سرور مرکزی، سازگار با Nextcloud/ownCloud/Synology/Koofr) با نسخهٔ بکاپ JSON `schema: 4` (سازگار با نسخه‌های v1 تا v3).

## قابلیت‌های نسخه `0.3.1` (رفع کامل نمایش لوگو/آیکون‌ها و بهینه‌سازی فنی)
- **رفع کامل مشکل نمایش لوگوها و آیکون‌های شبکه (`LogoUrlHelper` + Coil اختصاصی):**
  - تفکیک `logoHttpClient` از دانلودهای سنگین M3U/EPG با تایم‌اوت سریع (`7s/9s/14s`)، صف اختصاصی (`48` کل / `6` به ازای هر هاست)، کش دیسک `160 MB` و کش حافظه `24%`.
  - ارسال `User-Agent` سازگار با Wikimedia (`FourKingsTV/0.3.1 ...`) و مرورگر استاندارد برای `i.imgur.com` و سایر CDNها همراه با **حذف کامل `Referer`/`Origin`** (رفع خطاهای `403`/`429`) و تلاش مجدد خودکار روی `HTTP 429`.
  - نرمال‌سازی تامبنیل‌های Wikimedia (`60px`/`512px` → `250px` برای رفع `HTTP 400` و کاهش ~۱۲ برابری حجم دانلود تامبنیل‌های `960–3840px`)، حذف `#fragment` (`#676x536`)، و لینک جایگزین خودکار (Imgur `m` / Wikimedia اصلی) + کول‌داون ۱۰ دقیقه‌ای لینک‌های خراب.
  - افزودن دکودرهای **`coil-svg` (۹۸ لوگوی SVG)** و **`coil-gif` (۱۲ لوگوی GIF)** + قوانین **`proguard-rules.pro`** برای جلوگیری از حذف `ImageLoaderFactory` و `AndroidSVG` توسط R8.
  - نمایش فوری مونوگرام رنگی حین بارگذاری (به‌جای کادر خالی)، پس‌زمینهٔ خنثی با کنتراست بالا برای نمایش خوانای لوگوهای شفاف تیره و سفید، دکمهٔ **«پاکسازی کش و بارگذاری مجدد لوگوها»** در تنظیمات (بسیار مفید بعد از روشن/خاموش‌کردن VPN)، و رفع آیکون نوتیفیکیشن `FloatingPlayerService` (`ic_launcher_monochrome`).
- **بهینه‌سازی‌های فنی و رفع گلوگاه‌ها:**
  - پارسر بدون تخصیص حافظه (`daysFromCivil`) در `XmltvStreamParser.parseXmltvTimeMs` (حذف صدها هزار `Calendar` + `Regex` در هر سینک EPG — حدود ۱۰ تا ۱۵ برابر سریع‌تر).
  - خواندن استریمی M3U در `IptvRepository` به‌جای نگه‌داشتن کل فایل چندمگابایتی در RAM.
  - کش‌کردن `Channel.epgLookupKeys()` و `qualityRank` + افزودن `@Immutable` روی `Channel` و `ThreadLocal<SimpleDateFormat>` در `Formatters`.
  - لغو و `debounce` روی جست‌وجوی شبکه‌ها (`90ms`) و EPG (`140ms`) در `MainViewModel` (رفع Race Condition).
  - حذف انیمیشن بی‌نهایت `LivePulseDot` از ردیف‌های اسکرول‌شونده (کاهش بیدارشدن مداوم GPU و مصرف باتری).
  - فعال‌سازی `PRAGMA cache_size=-8192` و `mmap_size=32MB` در SQLite + ظرفیت اولیهٔ دقیق `ArrayList(c.count)`.
  - حذف نسخهٔ موقت `.ts` پس از خروجی موفق به `MediaStore` در DVR (**کاهش ۵۰٪ مصرف فضا در اندروید ۱۰+**) + `scope.cancel()` در `onDestroy()`.
  - بافر برگشتی تطبیقی در `ExoPlayerFactory` (`60s / 24MB` برای دستگاه‌های کم‌رم / Android TV و `120s / 64MB` برای استاندارد) جهت جلوگیری از OOM در استریم‌های 4K.
  - به‌روزرسانی `MediaMetadata` روی `MediaItem` هنگام تعویض شبکه برای نمایش عنوان و لوگوی زنده در لاک‌اسکرین/بلوتوث + انتقال `cleanupOldApks()` از ترد اصلی UI.

## قابلیت‌های نسخه `0.3.0` (فاز ۳)
- **پشتیبانی کامل از Android TV و Google TV (یک APK یکپارچه):** لانچر رسمی تلویزیون (`LEANBACK_LAUNCHER`)، بنر ۳۲۰×۱۸۰ OLED (`tv_banner`)، حلقهٔ فوکوس D-Pad روی کارت‌ها/منوها/ناوبری، تعویض شبکه با **`CH+ / CH-` و `Page Up/Down`**، **ورود مستقیم شماره شبکه با کلیدهای `0–9`** همراه با نمایشگر OSD (`CH 101_`) و باز/بسته‌شدن Info Bar با `INFO/MENU`.
- **ضبط زنده (DVR) + ضبط زمان‌بندی‌شده از EPG + تایم‌شیفت (Timeshift):**
  - دکمهٔ **`REC`** در پلیر و منوی هر شبکه (سرویس پس‌زمینه `StreamRecorderService` با پشتیبانی از HLS عادی، **AES-128 CBC** و MPEG-TS مستقیم → ذخیره در **`Movies/4KingsTV`** از طریق `MediaStore`) با نمایشگر زندهٔ زمان و حجم و سقف قابل تنظیم مدت/حجم در تنظیمات.
  - **ضبط خودکار برنامه‌های آینده (Schedule REC)** از جدول زمانی EPG (۱۵ ثانیه پیش‌ضبط + ۲ دقیقه حاشیه انتها با `AlarmManager`).
  - تب چهارم **«ضبط / DVR»** در کتابخانه: نوار ضبط فعال، فهرست ضبط‌های زمان‌بندی‌شده و پخش آفلاین، اشتراک‌گذاری (`FileProvider`) و حذف فایل‌ها.
  - **تایم‌شیفت زنده:** بافر برگشتی ۲ دقیقه‌ای (`120s`) + دکمه‌های **`-15s`** و بازگشت سریع به **`LIVE`** (و کلیدهای Rewind/FF ریموت).
- **حافظهٔ هوشمند Geo-block / سلامت + تنظیمات اختصاصی هر شبکه + حالت رادیو + تقویت صدا + فیلتر زندهٔ EPG:**
  - ذخیرهٔ خودکار وضعیت سلامت شبکه‌ها (`OK`، `VPN / Geo` برای 401/403/451، `Offline` برای 404/410) روی کارت‌ها و **فیلتر تک‌لمسی «حذف Geo»**.
  - **حالت رادیو (فقط صدا / Audio-Only)** با توقف دکود ویدیو برای صرفه‌جویی در باتری و اینترنت.
  - **تقویت صدا (Audio Boost)** از `100%` تا **`200%`** (`LoudnessEnhancer`) با ذخیرهٔ خودکار به ازای هر شبکه.
  - ذخیرهٔ خودکار **نسبت تصویر (Aspect)**، **زبان صوت** و **زبان زیرنویس** برای هر شبکه به‌صورت جداگانه.
  - **فیلتر موضوعی زنده روی EPG (~۴٬۸۰۰ شبکه):** چیپ‌های ورزش، فیلم/سریال، خبر، موسیقی، کودک و مستند.
- **کنترل والدین (رمز ۴ رقمی PIN) و شخصی‌سازی عمیق کتابخانه:**
  - رمز ۴ رقمی با هش ایمن **SHA-256 نمک‌دار (×۲۰۴۸)** و کیپد OLED لمسی + سازگار با D-Pad تلویزیون.
  - قفل‌کردن **دسته‌ها، پوشه‌های علاقه‌مندی و تک‌شبکه‌ها** + **حالت کودک (Kids Mode)**.
  - **تغییر نام دلخواه شبکه**، **مخفی‌کردن تک‌شبکه** (قابل بازگشت از تنظیمات)، **مرتب‌سازی دستی (بالا/پایین)** در شبکه‌های پین‌شده و پوشه‌ها، و پشتیبان‌گیری/بازیابی JSON **نسخه ۳** (کاملاً سازگار با فایل‌های v1 و v2).
- **یکپارچه‌سازی عمیق اندروید:**
  - **`MediaSession` (Media3):** کنترل Play/Pause و تعویض شبکه (`Next/Prev`) از روی لاک‌اسکرین، نوتیفیکیشن، هندزفری بلوتوث و ساعت هوشمند.
  - **ویجت صفحهٔ اصلی (Home Screen Widget):** نمایش شبکه‌های پین‌شده به‌همراه برنامهٔ زندهٔ EPG و پخش تک‌لمسی + دکمهٔ بروزرسانی.
  - **بررسی خودکار آپدیت در پس‌زمینه (هر ۲۴ ساعت):** اعلان نوتیفیکیشن و نشانگر قرمز (Badge) روی تب تنظیمات.

## قابلیت‌های نسخه `0.2.0` (فاز ۲)
- **پخش چندتصویری هم‌زمان (Multi-View 2× / 4×):** تماشای هم‌زمان ۲ یا ۴ شبکهٔ زنده در کنار هم (ایده‌آل برای ورزش و تبلت) با انتخاب شبکه برای هر پنجره، فوکوس تک‌صدا روی پنجرهٔ انتخاب‌شده، جابه‌جایی (Swap)، باز کردن تمام‌صفحه و ذخیرهٔ خودکار آخرین چیدمان.
- **تست سرعت و سلامت لینک‌های پشتیبان (Mirror Health Check):** دکمهٔ «تست همه (Ping All)» و «سوئیچ به سریع‌ترین» داخل منوی سرورهای پلیر و منوی هر شبکه (`⋮` / نگه‌داشتن طولانی) با نمایش کد HTTP و تأخیر (ms).
- **ارسال به تلویزیون (Chromecast / Google Cast + DLNA) و پلیر شناور (Floating Overlay):**
  - پشتیبانی دوگانه از **Google Cast (Chromecast)** با شناسهٔ رسمی `CC1AD845` (و تشخیص خودکار در دسترس بودن Play Services) و **DLNA / UPnP** روی شبکهٔ محلی Wi-Fi + باز کردن در اپ‌های Cast خارجی.
  - **پلیر شناور روی سایر برنامه‌ها** (در کنار PiP استاندارد اندروید) با ۳ اندازه (کوچک/متوسط/بزرگ)، کشیدن آزاد و چسبیدن به لبهٔ صفحه و Failover خودکار.
- **پوشه‌های سفارشی علاقه‌مندی‌ها و شبکه‌های پین‌شده در خانه:** ساخت، تغییرنام، انتخاب رنگ و حذف پوشه‌های دلخواه در تب «کتابخانه»، افزودن سریع شبکه به پوشه، **پین کردن شبکه‌های پرکاربرد در صفحهٔ خانه** و پشتیبان‌گیری/بازیابی JSON نسخه ۲ (سازگار با فایل‌های v1).
- **به‌روزرسانی و نصب خودکار درون‌برنامه‌ای (In-App APK Updater):** دانلود مستقیم APK متناسب با معماری دستگاه از GitHub Releases، بررسی خودکار اصالت **`SHA256SUMS.txt`** و باز کردن نصب‌کنندهٔ اندروید از طریق `FileProvider` (سازگار با امضای دائمی `ANDROID_KEYSTORE_*` + راهنمای مجوز *Install unknown apps*).
- **بهبود پایداری استریم و رفع خطای `ERROR_CODE_IO_BAD_HTTP_STATUS` (Pluto TV / FAST):**
  - نرمال‌سازی خودکار `deviceId`/`advertisingId`/`rdid` و تولید `sid` (UUID) اختصاصی برای لینک‌های Pluto TV، پشتیبانی از `CookieJar` محدود در حافظه، بازیابی لینک‌های `ipv4.pluto.tv` دارای `jwt` منقضی به `jmp2.uk/plu-<id>.m3u8`، تلاش مجدد با User-Agent جایگزین و نمایش تشخیص دقیق کد HTTP (مثلاً 403/451 محدودیت جغرافیایی یا 401/410 انقضای توکن) با نمایش صحیح در RTL.
  - پشتیبانی از `#KODIPROP:inputstream.adaptive.stream_headers` و `manifest_headers`.
- **تمامی قابلیت‌های نسخه `0.1.0`:** اتصال مستقیم به `playlist.m3u`، هر ۱۱ پروفایل هوشمند، ۷ پک سریع و پکیج هند، Auto Failover از Pages به Raw، دکودر صوتی Jellyfin FFmpeg (AC-3/E-AC-3/DTS/TrueHD/FLAC/MP2/AAC)، جدول زمانی افقی EPG با یادآور نوتیفیکیشن، تم مشکی خالص OLED با فونت وزیرمتن (Vazirmatn)، دوزبانه (فارسی RTL / انگلیسی LTR)، ژست‌های لمسی پلیر، Pinch-to-Zoom، قفل صفحه، PiP، تایمر خواب و Stats HUD.

## دریافت APK از گیت‌هاب
1. از بخش **Releases** ریپازیتوری (یا از تب **Actions → Build Android APK → Artifacts**):
   - برای ۹۹٪ گوشی‌ها و تبلت‌های جدید: **`4kings-tv-...-arm64-v8a.apk`** (کم‌حجم‌تر)
   - برای هر دستگاه اندرویدی (Android 7.0+): **`4kings-tv-...-universal.apk`**
2. صحت فایل را در صورت تمایل با `SHA256SUMS.txt` بررسی کنید (در نصب خودکار درون‌برنامه‌ای این بررسی به‌طور خودکار انجام می‌شود).
3. در اندروید گزینهٔ *Install unknown apps* را برای اپ/مرورگر فعال و فایل را نصب کنید.

## تنظیم امضای دائمی Release (برای آپدیت خودکار بدون حذف نسخه قبلی)
اگر این ۴ Secret در تنظیمات ریپازیتوری (`Settings → Secrets and variables → Actions`) تنظیم نشوند، GitHub Actions یک کلید تست موقت می‌سازد (فایل‌های `-ci.apk`) تا APK بلافاصله قابل نصب باشد؛ در آن حالت برای نصب نسخهٔ جدیدتر باید نسخهٔ قبلی را حذف کنید.

برای امضای دائمی و آپدیت مستقیم درون‌برنامه‌ای:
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
