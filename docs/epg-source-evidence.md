# بررسی منابع XMLTV افزوده‌شده

این اعداد نمونهٔ اجرای بدون انتشار [46251494050](https://github.com/4kings6114/IPTV/actions/runs/46251494050) در ۲۹ نوامبر ۲۰۲۶ هستند، نه تضمین پوشش روزانه. آزمایش، دو فهرست منتشرشدهٔ main را با همان ساعت و همان نسخه‌های دانلودشدهٔ منابع یک بار با هفت منبع قبلی و یک بار با منابع افزوده بررسی کرد. فقط برنامهٔ دارای شناسهٔ اعلام‌شده و برنامهٔ جاری یا شروع‌شونده در ۲۴ ساعت آینده به‌عنوان پوشش شمرده شد. کانال‌های بدون `tvg-id` به شمار «دارای شناسه» اضافه نشده‌اند.

- اصلی: ۱۵۲۸ به ۱۶۶۵ از ۴۵۲۰ شناسهٔ دارای `tvg-id` (۴۸۳۱ ورودی کل، ۳۱۱ ورودی بدون شناسه).
- هندی: ۴۷ به ۵۳ از ۶۳ شناسه.

منابع زیر با اولویت پایین‌تر از منابع قبلی استفاده می‌شوند. ستون آخر، **تعداد شناسه‌های جدید پس از منابع ردیف‌های قبل** در همان آزمایش است، نه کل محتوای هر منبع؛ هم‌پوشانی زیاد است و نتیجه در اجراهای بعدی تغییر می‌کند.

| منبع | محدودهٔ ادعایی منبع | تطبیق اضافه در نمونه |
|---|---|---:|
| [anclist/tv-guide](https://github.com/anclist/tv-guide) | آمریکا، کانادا، کشورهای منتخب و اخبار/ورزش | ۱۰ |
| [Kaimandura DE](https://github.com/Kaimandura/epg-de) | آلمان | ۱۱ |
| Kaimandura USA | آمریکا | ۲ |
| Kaimandura USA FAST | آمریکا/FAST | ۸ |
| [wizakorhd/iptv](https://github.com/wizakorhd/iptv) | هندی و انگلیسی | ۶۹ |
| [iptvmax-epg India](https://github.com/texassoftwarehub-dev/iptvmax-epg) | هند | ۱ |
| iptvmax-epg UK | بریتانیا | ۱ |
| [tedwin-Main/iptv-live](https://github.com/tedwin-Main/iptv-live) | زبان‌ها/کشورهای منتخب | ۱۷ |
| [andreiyurik/tvbox-iptv EN](https://github.com/andreiyurik/tvbox-iptv) | انگلیسی | ۷ |
| andreiyurik/tvbox-iptv RU | روسی | ۶ |
| [masonkarle/iptv](https://github.com/masonkarle/iptv) | فهرست منتخب | ۱۰ |
| [hadjiboyhmc-bit/my-tv](https://github.com/hadjiboyhmc-bit/my-tv) | فهرست منتخب | ۱ |

کد پروژه تطبیق مبهم نام انجام نمی‌دهد و feed منطقه‌ای را با feed دیگر یکی نمی‌کند؛ اما تولیدکنندگان بالادستی ممکن است خودشان از نگاشت خودکار نام، منابع ثالث یا ساعت محلی استفاده کرده باشند. تطبیق شناسه به‌تنهایی صحت عنوان و ساعت را تضمین نمی‌کند. برنامهٔ ساختگی جایگزین شبکهٔ بدون داده نمی‌شود. منبع iptvmax آمریکا در این نمونه مورد تازه‌ای نداشت و برای کاهش هزینه کنار گذاشته شد. منبعی که صریحاً برنامهٔ ملی را به جای برنامهٔ محلیِ شبکهٔ همکار عرضه می‌کرد نیز به‌علت خطر تطبیق غلط اضافه نشد.

حقوق دادهٔ برنامه‌ها و امکان بازنشر برای تمام منابع تأیید نشده است؛ عمومی بودن URL مجوز حقوقی را ثابت نمی‌کند. README منبع wizakorhd استفاده از فهرست‌های آن را در خدمات پولی مجاز نمی‌داند؛ شرایط منبع و دارندگان حقوق داده باید پیش از بازنشر بررسی شوند.

## ممیزی منابع — ۲۳ دسامبر ۲۰۲۶

ابزار `python -m tools.epg_source_audit --history 3` وضعیت هر منبع را در گزارش‌های منتشرشدهٔ اخیر (سه اجرای مستقل در ۲۲ و ۲۳ دسامبر) بررسی کرد. نتیجه:

| منبع | وضعیت در ۴ اجرای بررسی‌شده | تصمیم |
|---|---|---|
| `epg_ripper_US_LOCALS1` (epgshare01) | ناموفق در هر ۴ اجرا | حذف از `config.json` و `project_epg.py` |
| `sepehr-irib-epg` (Samhouston010) | دانلود موفق ولی صفر کانال پوشش‌دار در هر ۴ اجرا | حذف از `config.json` و `project_epg.py` |
| `kgkaku/IRIB-Live-Channels-Playlist` | صفر در سه اجرا، ۷ کانال پوشش‌دار در یک اجرا | حفظ — کم‌هزینه و تنها منبع جایگزین ایرانی پس از persiana |
| `iranintl.xml` و `MeTV/epg.xml.gz` | هر کدام ۱ کانال پوشش‌دار | حفظ — تنها منبع همان یک کانال |
| `persiana-tv-epg` | ۷۹ کانال پوشش‌دار در همهٔ اجراها | حفظ — منبع اصلی فارسی |

منابع تکراری میزبان‌های مختلف (epg.pw در برابر epgshare01 در برابر epg.lat) عمداً حفظ شدند؛ هم‌پوشانی آن‌ها در برابر قطعی یک میزبان افزونگی ایجاد می‌کند. اگر منبع حذف‌شده‌ای دوباره زنده شد، افزودن همان URL به `epg_urls` فوراً برش می‌گرداند. شمار منابع پیکربندی‌شده از ۶۴ به ۶۲ رسید.

## ریشه‌یابی شکاف EPG فارسی و منابع زندهٔ IRIB — ۲۳ دسامبر ۲۰۲۶

بررسی عمیق نشان داد شکاف پوشش فارسی (۱۱ از ۱۷۴ در اجرای منتشرشدهٔ ۲۳ دسامبر ساعت ۰۹:۴۳) **کمبود alias نیست** — بخش `sources` در `epg_aliases.json` از قبل هر ۶۰ شناسهٔ کوتاه kgkaku را به شناسهٔ دقیق `.ir` نگاشت می‌کند و تست `test_source_scoped_telewebion_aliases_cover_important_persian_channels` پوشش ۱۴ شناسهٔ مهم canonical را تضمین می‌کند. ریشهٔ واقعی **کیفیت دادهٔ بالادستی** است:

- فایل `epg.xml` مخزن kgkaku بین scrapeهای سالم (۶۰ تا ۱۲۷ کیلوبایت، عناوین واقعی فارسی) و خراب (۹ تا ۱۱ کیلوبایت، تقریباً خالی) نوسان می‌کند؛ بازپخش کد واقعی سازنده (`parse_xmltv` + `_coverage`) ثابت کرد فایل خرابِ ۰۵:۰۵ در ساعت ۰۹:۴۳ دقیقاً صفر کانال پوشش‌دار می‌دهد — همان عدد گزارش منتشرشده.
- پنجرهٔ برنامه‌های kgkaku **فقط همان روز** است؛ هر ساخت فقط کانال‌هایی را «جاری» می‌بیند که در لحظهٔ دانلود scrape، برنامه‌شان هنوز تمام نشده باشد.
- راهنمای پروژه (`guide.xml.gz` در Pages) همیشه با تأخیر ~۱۳ ساعته مصرف می‌شود: maintenance ساعت ۰۲/۱۴ می‌سازد، ساخت اصلی ساعت ۰۳/۱۵ مصرفش می‌کند — برای پنجره‌های هم‌روز یعنی صفر.

دو منبع زندهٔ تازه مستقیم در `validate_epg` اضافه شدند (گزینهٔ `epg.live_irib_epg` در `config.json`، فقط در زمان ساخت، بدون کش، هر دو best-effort و محدود):

| منبع زنده | چه می‌دهد | چرا |
|---|---|---|
| `telewebion_epg.py` — `gateway.telewebion.net/kandoo/channel/getChannelEpisodesByDate` | گزارش پخش‌شدهٔ واقعی با عناوین فارسی و ساعت تهران (+۰۳۳۰ صریح؛ با تیترهایی مثل «اخبار ساعت ۲:۰۰» تأیید شد که ساعت API محلی تهران است نه UTC) | API ناشناسی که دو پروژهٔ عمومی در تولید از آن استفاده می‌کنند |
| `sepehr_epg.py` — `sepehrapi.sepehrtv.ir/beta/v0/epg/tvprogram` با OAuth1 HMAC-SHA1 (کلیدهای عمومی جاسازی‌شده در اپ رسمی سپهر) | **برنامهٔ منتشرشدهٔ رو به جلو** برای امروز و دو روز آینده (start به epoch-ms، مدت به دقیقه) برای ~۴۰ شبکهٔ IRIB با شناسه‌های دقیق `.ir` | تنها منبع عمومیِ دارای برنامهٔ آیندهٔ IRIB؛ جدول `slug→channel_id` با پاسخ‌های واقعی API در پروژهٔ Samhouston010/sepehr-irib-epg راستی‌آزمایی شده است |

شبیه‌سازی بدون شبکهٔ کل ۶۲ راهنمای URL (بدترین حالت، فقط دو منبع زنده روی پلی‌لیست واقعی ۴۸۲۰ کاناله): پوشش فارسی **۴۲ از ۱۷۴** (۴ برابرِ ۱۱) و کانال‌های مهم **۱۵ از ۲۴** (در برابر ۳) — هر ۱۵ شبکهٔ مهم IRIB شامل IRIB 1–4، IRINN، نسیم، نمایش، افق، سلامت، تهران، ورزش، مستند، UHD و iFilm. در تولید، راهنماهای URL (شامل persiana) هم فعال‌اند و عدد نهایی بهتر از این شبیه‌سازی است.

اگر هر دو API در دسترس نباشند، منابع زنده صرفاً «failed» ثبت می‌شوند و ساخت بدون تغییر ادامه می‌یابد؛ هیچ شناسه‌ای ساخته نمی‌شود و هیچ راهنمای عمومی جدیدی به `x-tvg-url` اضافه نمی‌شود. منبع شبه‌URL `TELEWEBION_EPG_SOURCE` در `project_epg.py` هم برنامه‌های IRIB را به `guide.xml.gz` پروژه اضافه می‌کند (برای مصرف‌کنندگان بیرونی؛ برای خودِ ساخت اصلی به‌دلیل تأخیر انتشار Pages اثر پوشش ندارد).

در همان بررسی مشخص شد ورودی‌های «Highlights: … (Adel)» در گروه فارسی - تلویزیون، کلیپ‌های VOD یک منبع ایرانی هستند نه شبکهٔ زنده؛ با یک خط `Highlights:` در `exclude.txt` حذف شدند. کانال دستی «00s Replay (Pluto TV)» عمدی است و نباید حذف شود.

### تکمیل همان روز: فرم slug شناسه‌ها — ۴۶ به ۵۹ فارسی

نسخهٔ نخست منابع زنده فقط فرم canonical (`AflakTV.ir`) را می‌پذیرفت، در حالی که پلی‌لیست بسیاری از شبکه‌های استانی IRIB را با **شناسهٔ کوتاهِ kgkaku** (`aflak`، `bushehr`، `hdtest`، `tv1plus`…) نگه می‌دارد — این شناسه‌های کوتاه دقیقاً همان slugهای تلوبیون هستند. حالا هر دو ماژول هر شناسهٔ درخواستی را در هر دو فرم (canonical و slug) می‌پذیرند و برنامه‌ها را دقیقاً زیر همان شناسه‌ای منتشر می‌کنند که پلی‌لیست استفاده کرده است؛ `x-original-tvg-id` هم به مجموعهٔ شناسه‌های درخواستی اضافه شد. چهار channel_id راستی‌آزمایی‌شدهٔ دیگر سپهر هم اضافه شد (sabz، makran، golkhane، labbayk). شبیه‌سازی آفلاین نهایی (بدترین حالت، همهٔ راهنماهای URL قطع، روی پلی‌لیست واقعی): پوشش فارسی **۵۹ از ۱۷۴** و کانال‌های مهم **۱۶ از ۲۴** (با اضافه شدن Tamasha) در برابر ۱۱ و ۳ در اجرای منتشرشده.

### منبع افزونهٔ persiana — ۲۳ دسامبر ۲۰۲۶

مخزن [Nimd809/Persiana_epg](https://github.com/Nimd809/Persiana_epg) (فعال، به‌روزرسانی خودکار از `persianagroup.com/api/v1/home`) بررسی شد: ۲۱ کانال با شناسه‌های دقیق برند persiana (cinema، series، family، comedy، junior، korea، docs، medical، plus و…) و برنامه‌های واقعی فارسی با بازهٔ ۲۲ تا ۲۶ دسامبر (۴ روز رو به فردا، ۷۵ کیلوبایت). نه شناسهٔ مشترک با پلی‌لیست (cinema، comedy، docs، family، junior، korea، medical، plus، series) دقیقاً همان‌هایی هستند که منبع فعلی `Samhouston010/persiana-tv-epg` هم پوشش می‌دهد؛ بنابراین این منبع **افزونگی** است (سازنده و مسیر API متفاوت در برابر قطعی هر کدام) و با همان الگوی مستندشده به `epg_urls` اضافه شد.

## VOA Persian TV / Radio Farda TV (2026-12-23)

Live schedule sources for the diaspora channels, verified from GitHub Actions
runners (the same infrastructure the production build uses):

- **VOA Persian TV** — `https://ir.voanews.com/schedule/tv/86/<Y>/<M>/<D>` returns
  200 with the full daily satellite schedule (8 items). The page states
  «ساعت به وقت ایران» — all programme windows are Tehran wall clock (UTC+3:30).
  Item markup (Pangea CMS 8.50.0.0): `span.date.schedule__time` carries a
  Persian-digit window `۲۳:۰۰ - ۰۱:۰۰` (may cross midnight) and the title sits in
  `h4.schedule__item-title` (inside an `<a>` on VOA, plain text with a trailing
  `&#xA;` on Radio Farda).
- **Radio Farda TV** — `https://www.radiofarda.com/schedule/tv/97/<Y>/<M>/<D>`
  returns 200 with 45 items per day (5-minute slot grid). Same CMS and markup;
  the page clock is shown as «تهران», so windows are Tehran time as well.

Both are parsed at build time by `iptv_builder/rferl_epg.py`
(`voa_xmltv`/`farda_xmltv`), gated by `epg.live_diaspora_epg`, and emit the
exact requested playlist ids (`VoATVPersian.us@SD` / `RadioFardaTV.us`).

## Sepehr API /channels/tv census (2026-12-23)

`GET /beta/v0/channels/tv` (same OAuth1 signing) returns the authoritative
212-channel list `[{"id":…,"uid":…,"name":…}]`, e.g. `id=55 uid=tamasha
name=تماشا - HD`. Every id added to `SEPEHR_CHANNEL_IDS` was verified by
fetching its real `/epg/tvprogram` rows from a runner and reading the returned
Persian programme titles. New mappings include Tamasha (hdtest/tamasha → 55),
Ara (15704), Boushehr (15670), TV1+ (350513), Kerman (15664), Khozestan (43),
Kish (15678), Noor (15706), Razavi (181453), Velayat (173931), Al-Alam (70),
Hispan (15657), Press TV (63), iFilm Arabic/English/2 (15671/60/15669),
Al-Kawthar (65), Karoon (350228), Habib (30685), Aflak (15675), West
Azerbaijan (15673).

Checked and **not available**: BBC Persian (the `bbc.co.uk/schedules` directory
lists 184 UK services only — no Persian; bbc.com programme pages carry past
broadcasts but no forward schedule) and Avang TV (avangtv.com has been taken
over by a gambling site; alternate domains unreachable).

## کاوش پوشش EPG فارسی — Roya TV و بررسی جامع منابع (۲۴ دسامبر ۲۰۲۶)

ممیزی کامل پوشش فارسی از روی گزارش منتشرشده (اجرای ۲۰۲۶-۱۲-۲۴ ساعت ۰۹:۵۹، رانر):
**۷۲ از ۱۷۰** کانال فارسی پوشش‌دار و **۹۸** بدون برنامه. فهرست ۹۸ کانال غایب با
شناسه، گروه و وضعیت استخراج و هر مسیر ممکن به‌صورت سیستماتیک آزموده شد. نتیجه:

**یافته‌های مثبت (اعمال‌شده):**

- `https://iptv-epg.org/files/epg-ir.xml.gz` **وجود دارد** و دقیقاً چهار کانال
  دارد؛ از جمله شناسهٔ عیناً `RoyaTV.ir` با ۱۵۵ برنامهٔ تازه. این راهنما تاکنون در
  هیچ‌کدام از دو مسیر ساخت (`config.json epg_urls` و `project_epg.SOURCES`)
  نبود. اکنون به هر دو اضافه شد؛ تطبیق شناسهٔ دقیق، کانال Roya TV را با برنامهٔ
  واقعی پوشش می‌دهد.
- سرشماری سپهر (همان اجرای رانر) uid `rooyatv` (id=194387، نام «رویا») را فهرست
  می‌کند؛ پایگاه دادهٔ iptv-org تأیید می‌کند `RoyaTV.ir` فید **فارسی‌زبان** رویا
  (کشور IR، زبان fas، منطقهٔ زمانی Asia/Tehran) است — همان شناسهٔ عیناً موجود در
  پلی‌لیست. نگاشت دقیق `rooyatv → RoyaTV.ir` به `TELEWEBION_IRIB_ALIASES` و
  `SEPEHR_CHANNEL_IDS` اضافه شد تا منبع زندهٔ سپهر هم پوشش پشتیبان بدهد.

**بررسی‌شده و منتفی (تکرار نشود):**

- **۲۳ راهنمای کشور دیگر iptv-epg.org** (tr, gb, fr, ae, de, se, nl, pt, ch, be,
  ie, no, sk, cz, au, nz, in, pl, dk, ar, cl, co, pe و af که وجود ندارد): در
  برابر هر ۹۸ شناسهٔ غایب، **صفر** تطبیق دقیق یا هم‌ارز حروفی — از جمله برای
  4UTV.tr@SD / 4UFamily.tr / GrandCinema.tr@SD و شبکه‌های uk. هیچ راهنمای کشور
  IR دیگری هم در epg.pw / epgshare01 / epg.lat / open-epg وجود ندارد (همه ۴۰۴).
- **فیدهای persiana**: هر دو مخزن (Samhouston010 و Nimd809) شناسه‌های دقیق
  iranian / nostalgia / music / folk / Rap / setmix / Podcast / Voyage / fight
  / travel را **اعلام می‌کنند ولی با صفر برنامه** — خودِ بالادست
  `persianagroup.com/api/v1/home` برای این شناسه‌ها برنامه‌ای ندارد (ترجمهٔ
  مستقیم پاسخ API). شبکهٔ Persiana Turkiye فقط ۹ آیتم کهنه (stale) دارد. پس این
  ۷ کانال با جدول alias قابل نجات نیستند.
- **تطبیق نام نمایشی دقیق** با راهنمای منتشرشدهٔ پروژه (۲۳۴۹ کانال پوشش‌دار):
  فقط دو نام همسان پیدا شد — `Asil.TV.ae` برای Asil TV و `NETTV.ar@SD` برای
  Net TV — که به‌علت تعارض کشور (ae/ar در برابر ir/us) و نبود مدرک هویت یکسان،
  **عمداً پذیرفته نشدند** (سیاست: فقط تطبیق دقیقِ راستی‌آزمایی‌شده).
- **تلوبیون** برنامهٔ آینده منتشر نمی‌کند (تأیید مجدد از README پروژهٔ عمومی
  telewebion-mcp)؛ Khavaran و Tabarestan در سپهر هم کانال ندارند و فقط به
  فید نوسان‌دار kgkaku وابسته‌اند (در اجرای ۲۴ دسامبر count=0).
- **BBC Persian و Avang TV**: همچنان بدون هیچ منبع برنامهٔ عمومی (قطعی، پایش
  نشود). شبکه‌های خصوصی/برون‌مرزی باقی‌مانده (Mihan، IRNA، IranPress، Amu،
  Didgah و ده‌ها شبکهٔ کوچک) هیچ منبع برنامهٔ عمومی شناخته‌شده‌ای ندارند.

اثر مورد انتظار: پوشش فارسی ۷۲ → ۷۳ با دادهٔ واقعی؛ عدد دقیق در هر اجرا با
نوسان فید kgkaku تغییر می‌کند. تست‌ها: `tests/test_persian_epg_coverage.py`.

## تأیید پیشنهادهای EPG و منبع زندهٔ BBC فارسی — ۲۵ دسامبر ۲۰۲۶

درخواست کاربر پس از امتیازدهی پلی‌لیست: «تأیید یک‌کلیکی همان ۱۵۰ پیشنهاد EPG» با
هدف بالا بردن پوشش فارسی به ~۸۰٪. بررسی دادهٔ واقعیِ اجرای منتشرشدهٔ
۲۰۲۶-۱۲-۲۵ نشان داد آن ۱۵۰ پیشنهاد (خروجی `epg.name_suggestions`)
**قابل تأیید کور نیستند** و مسیر واقعی متفاوت است:

- **پیشنهادهای نام‌محور عمدتاً تطبیق‌های غلط بین‌کشوری‌اند.** نمونه‌های واقعی از
  خروجی منتشرشده: `AMC.af@SD → AMC+.us2`، `FoxSports.ar@HD → FOX.SPORTS.HD.pe`،
  `UnifeTV.ar@SD → Unifé.TV.pt`. هر ۱۴۹ مورد با `country_match: true` صفر مورد
  داشتند؛ تأیید گروهی‌شان EPG را با برنامهٔ شبکه‌های بی‌ربط آلوده می‌کرد. فقط
  تطبیق‌های قطعیِ هم‌کشورِ همزمان تأیید شدند (پایین).
- **هیچ کانال فارسیِ بدون EPG در هیچ‌یک از ۶۴ راهنمای پیکربندی‌شده برنامه
  ندارد.** ابزار `tools/epg_gap_probe.py` (اجرای runner، جستجوی نامی در همهٔ
  `epg_urls` + فیدهای نامزد IR/UK/US) ثابت کرد از ۹۷ کانال فارسیِ بدون EPG فقط
  دو مورد در راهنماهای موجود شناسهٔ پوشش‌دار دارند: `Payam.TV.ae` (۱۱۷ برنامه)
  برای Payam-e-Afghan TV و `Al.Mahdi.TV.ae` (۶۲ برنامه) برای Al-Mahdi TV — هر دو
  در فید امارات `epg.lat/files/ae.xml.gz`. بقیه یا اصلاً در هیچ راهنمایی نیستند
  یا شناسه‌شان بدون برنامه است (`khavaran`، `tabarestan`، `iranian` و… در kgkaku).
  ریشه همان است که بخش قبلی نشان داده بود: **کمبود دادهٔ بالادستی، نه alias.**
- **وعدهٔ پوشش ~۸۰٪ فارسی با منابع موجود شدنی نیست.** از ۱۷۰ کانال فارسیِ
  پلی‌لیست، اکثریت شبکه‌های کوچک/برون‌مرزی‌اند (ICnet، SL1، Dej، Arax، Zed،
  Afra، …) که هیچ منبع برنامهٔ عمومی ندارند؛ سقف واقعیِ قابل دسترس با منابع آزاد
  حدود ۴۵٪ است.

**آنچه واقعاً انجام شد (۲۵ دسامبر ۲۰۲۶):**

1. **منبع زندهٔ BBC فارسی** — `iptv_builder/bbc_persian_epg.py`: سرویس مشارکت
   BBC (`wspartners.bbc.com`) جدول پخش روزانهٔ BBC Persian TV را بدون لاگین از
   طریق GraphQL عمومی `dayBroadcasts(channel: "bbc_persian_tv", date)` با ساعت
   UTC و عناوین فارسی/انگلیسی برمی‌گرداند. این تنها منبع عمومیِ شناخته‌شدهٔ
   برنامهٔ BBC Persian TV است (در هیچ‌یک از ۶۴ راهنمای URL موجود نبود). مثل
   منابع زندهٔ دیگر فقط وقتی واکشی می‌شود که پلی‌لیست خودش `BBCPersian.uk` داشته
   باشد، best-effort است و هیچ شناسه‌ای ساخته نمی‌شود. تست‌ها:
   `tests/test_bbc_persian_epg.py` (۹ تست با دادهٔ واقعی ثبت‌شده).
2. **دو alias واقعی فارسی**: `PayameAfghanTV.us@SD → Payam.TV.ae` و
   `AlMahdiTV.us@SD → Al.Mahdi.TV.ae` (هر دو با برنامهٔ واقعی و پوشش جاری تأیید شدند).
3. **نه alias قطعی غیرفارسی** با قاعدهٔ سخت‌گیرانهٔ «هم‌کشور + برنامهٔ یکسان +
   پخش همزمان»: `RTLZwei.de@Schweiz → RTLZWEI.de`،
   `LoveNature.ca@4KCzechia → LoveNature.ca@Czechia`،
   `90sThrowback.us → 5f4d86f519358a00072b978e`،
   `FailArmy.us@UK → FailArmy.us`،
   `ThePetCollective.us@Italy → ThePetCollective.us`،
   `591105034c1806b47438342c → TheAsylum.us@US` و سه شبکهٔ موزیک NOW با فید
   لهستانی. تطبیق‌های ردشده: هر مورد با کشور/منطقهٔ متفاوت (مثلاً
   `ABC.us@East → ABC.us@KGUNTV`، `Rai3.it@FriuliVeneziaGiulia → Rai3.it`،
   `7TV.es@Cordoba → 7TV.es@Andalucia`) چون برنامهٔ محلی/زمان‌بندی متفاوت یعنی
   EPG غلط.

**کانال مهمِ فارسیِ باقی‌ماندهٔ بدون EPG: Avang TV** — شبکهٔ موسیقی ۲۴ ساعتهٔ
لس‌آنجلس بدون برنامهٔ زمان‌دار؛ خودِ avang.live می‌گوید «Shows (Soon)». طبق قاعدهٔ
پروژه برنامهٔ ساختگی جایگزین داده نمی‌شود، پس صادقانه بدون EPG می‌ماند.

**ایران فردا** (`IraneFardaTV.uk@SD`) بررسی شد اما جدول پخش سایتش
(`iranefardalive.com/schedule`) به‌صورت تصویر JPG منتشر می‌شود و نسخهٔ متنی
آن ساعت‌ها را همه «15:30» نشان می‌دهد — منبع قابل استخراج ماشینی نیست.

نتیجهٔ واقعیِ ساخت ۲۰۲۶-۱۲-۲۵ ساعت ۰۹:۵۱ UTC (اجرای دوم، پایدار): EPG مهمِ
فارسی ۲۱ از ۲۳ → **۲۲ از ۲۳ (۹۶٪)** با BBC فارسی؛ EPG مهمِ کل ۲۲ از ۲۴ → **۲۳ از
۲۴**؛ فارسی کلی ۷۳ → **۷۶ از ۱۷۰ (۴۴٫۷٪)**؛ name_matched ۲۳۷ → ۲۴۳؛ هر ۱۱ alias
با برنامهٔ واقعی در گزارش ساخت تأیید شدند (نمونه: برنامه‌های RTL Zwei [Schweiz]
دقیقاً با RTL Zwei [DE] یکی، و Love Nature [4K Czechia] دقیقاً با نسخهٔ Czechia).

دو نکتهٔ صادقانه: (۱) پوشش کلِ EPG در همان بازه ۲۳۶۱ → ۲۲۵۵ کاهش یافت، اما
ریطی به این تغییرات ندارد: هیچ کانال موجودی covered از دست نداد (۰ در مقایسهٔ
کاتالوگ) و حذف ۷۶ کانال، همان کانال‌های تأییدنشدهٔ بدون دادهٔ ساخت قبلی بود
(`retained_unverified: 210 → 0`)؛ ریشه نوسان بالادستی است — kgkaku این اجرا صفر
کانال پوشش‌دار داشت و telewebion live هم صفر (هر دو در بخش قبل مستند شده‌اند).
(۲) سقف واقع‌بینانهٔ EPG فارسی با منابع آزادِ موجود حدود ۴۵٪ است، نه ۸۰٪: از
۱۷۰ کانال فارسی، ۹۷ مورد بدون EPG در هیچ‌یک از ۶۴ راهنمای پیکربندی‌شده برنامه
ندارند. تنها مسیر واقعیِ فراتر، یافتن/ساختن منابع تازه برای شبکه‌های فارسیِ
خصوصی است — که خودشان هم اغلب برنامهٔ زمان‌دار منتشر نمی‌کنند.


## منابع زندهٔ رسمی جدید — ایران/افغانستان اینترنشنال و API پرشیانا (۲۵ دسامبر ۲۰۲۶)

Probe رانر (`tools/probe_epg_sources.py`، خروجی `epg/source_probe.json`) سه حقیقت
را قطعی کرد:

- **تلوبیون ذاتاً stale است:** راهنمای زندهٔ تلوبیون ۵۳ کانال و ۰ پوشش تازه داشت؛
  نمونه‌ها حداکثر تا چند ساعت قبل از probe ادامه داشتند. همان‌طور که مستند سپهر
  می‌گوید، kandoo فقط «لاگ پخش‌شده» است و برنامهٔ آینده منتشر نمی‌کند. در مقابل
  سپهر ۶۹/۶۹ شناسهٔ درخواستی covered بود و فقط Khavaran/Tabarestan/Sport1-3 را
  نداشت — و Khavaran/Tabarestan در census رسمی سپهر اصلاً کانال ندارند؛ پس
  ۳۵ از ۳۷ استانی سقف پوشش روبه‌جلوی فعلی است.
- **ایران اینترنشنال و افغانستان اینترنشنال** هر دو در `/tvschedule` خودشان
  آرایهٔ JSON به نام `scheduleData` در payload ‏RSC صفحه جاسازی می‌کنند:
  `broadcastTime` به وقت UTC، `duration` با قالب `HH:MM:SS:ff` (مثلاً
  `00:45:00:00` = بولتن ۴۵ دقیقه‌ای) و `programme.title` فارسی + `englishTitle`.
  ماژول جدید `iptv_builder/intl_epg.py` هر دو را در زمان ساخت می‌خواند؛
  افغانستان اینترنشنال تا پیش از این هیچ منبعی نداشت. راستی‌آزمایی در ساخت
  واقعی `b1a70feb` (۲۰۲۶-۱۲-۲۵ ۱۴:۱۵ UTC): هر دو منبع `live` و covered ثبت
  شدند (iranintl ‏۲/۲، afintl ‏۱/۱) و پوشش فارسی ۷۶ → ۷۸ از ۱۷۰ رسید.
- **پرشیانا:** سایت رسمی روی `persianagroup.tv` (دامنهٔ `www` گواهی TLS نامعتبر
  دارد) و API رسمی `persianagroup.com/api/v1/home` کل جدول را با
  `startsAt`/`endsAt` (epoch) و شناسهٔ کانال برمی‌گرداند؛ فهرست کانال‌ها در
  `/api/v1/channels`. نتیجهٔ probe دور سوم (همان اجرا): `home.epg` دقیقاً برای
  ۹ کانال برنامه دارد — همان ۹ کانالی که الان هم covered هستند (cinema, comedy,
  family, korea, plus, series, junior, docs, medical) — و ردیف‌های
  iranian/reality/turkey در صفحهٔ رسمی `schedule.html` خالی‌اند؛ کانال China در
  census رسمی اصلاً نیست. پس سقف پرشیانا بالادستی است و builder اول‌شخصی پوشش
  تازه‌ای اضافه نمی‌کرد (فقط افزونگی برای همان ۹ کانال بود).
- **منوتو:** همهٔ مسیرهای تاریخی جدول (`/schedule`, `/dayschedule`) روی هر دو
  دامنه و HTTP خطای 404 می‌دهند و خود کانال فعلاً در هیچ‌یک از منابع پلی‌لیست
  نیست؛ پیگیری EPG آن تا بازگشت صفحهٔ رسمی متوقف است.
