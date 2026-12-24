"""Standalone Persian end-user setup guide published to Pages as guide.html.

The page is a static, script-free HTML document: same-origin relative links
only, no CDN, no fetch, strict CSP (script-src 'none'). Dynamic values
(channel count, EPG coverage, generation date) come from the same public
report snapshot the dashboard uses and are always escaped.
"""

from html import escape

_CSS = """
:root{color-scheme:light dark;--bg:#f6f7fb;--panel:#ffffff;--text:#172033;--muted:#5b6478;--accent:#0b57d0;--border:#d9deea;--ok:#0f7b3a}
@media (prefers-color-scheme:dark){:root{--bg:#0f1420;--panel:#171e2e;--text:#e8ecf6;--muted:#9aa4bb;--accent:#8ab4f8;--border:#2a3550;--ok:#5dd39e}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font-family:Vazirmatn,Tahoma,'Segoe UI',sans-serif;line-height:1.9}
main{max-width:900px;margin:0 auto;padding:16px}
h1{font-size:1.5rem;margin:.6em 0 .2em}
h2{font-size:1.15rem;margin:1.4em 0 .4em;border-inline-start:4px solid var(--accent);padding-inline-start:10px}
.panel{background:var(--panel);border:1px solid var(--border);border-radius:14px;padding:14px 18px;margin:12px 0}
a{color:var(--accent)}
code{background:rgba(127,127,127,.15);border-radius:6px;padding:1px 6px;direction:ltr;unicode-bidi:embed;font-size:.9em;word-break:break-all}
ol,ul{padding-inline-start:22px}
li{margin:.25em 0}
.muted{color:var(--muted)}
.tiny{font-size:.85rem}
.ok{color:var(--ok);font-weight:700}
.badge{display:inline-block;border:1px solid var(--border);border-radius:999px;padding:0 10px;font-size:.82rem;color:var(--muted)}
.nav{display:flex;gap:10px;flex-wrap:wrap;margin:8px 0}
.notice{border:1px solid var(--border);border-radius:12px;padding:10px 14px;background:rgba(11,87,208,.07)}
table{border-collapse:collapse;width:100%}
td,th{border:1px solid var(--border);padding:6px 10px;text-align:start}
"""

_PLAYER_SECTIONS = """
<section class="panel" id="tivimate"><h2>📱 TiviMate و Televizo (اندروید و Android TV)</h2>
<ol>
<li>برنامه را از فروشگاه رسمی نصب کنید (TiviMate از Google Play؛ Televizo از Google Play).</li>
<li>در TiviMate: <span dir="ltr">Settings → Playlists → Add playlist → M3U playlist</span>.</li>
<li>آدرس <code>playlist.m3u</code> یا برای شروع سبک‌تر <code>profile-smart-tv.m3u</code> را وارد کنید (یا کد QR کنار لینک‌ها را اسکن کنید).</li>
<li>برای راهنمای برنامه (EPG): <span dir="ltr">Settings → EPG sources → Add source</span> و آدرس <code>epg/guide.xml.gz</code> را بزنید؛ سپس <span dir="ltr">Update EPG</span>.</li>
<li>در Televizo مسیر مشابه است: افزودن فهرست از لینک M3U و سپس افزودن منبع EPG.</li>
</ol>
<p class="tiny muted">به‌روزرسانی روزانه: در TiviMate از تنظیمات هر Playlist گزینهٔ به‌روزرسانی خودکار را روشن کنید تا تغییر لینک‌های سالم به دستگاه شما هم برسد.</p></section>

<section class="panel" id="smarters"><h2>📡 IPTV Smarters (موبایل، اندروید TV، iOS، ویندوز)</h2>
<ol>
<li>برنامهٔ <span dir="ltr">IPTV Smarters Pro</span> یا <span dir="ltr">Smarters Player Lite</span> را از فروشگاه رسمی دستگاه خود نصب کنید.</li>
<li>صفحهٔ <span dir="ltr">Add User</span> را باز کنید و <span dir="ltr">Load Your Playlist or File / URL</span> را انتخاب کنید (نه ورود با نام کاربری/رمز، چون این پروژه اکانت ندارد).</li>
<li>یک نام دلخواه (مثلاً <code>4Kings IPTV</code>) بنویسید، در فیلد Playlist URL آدرس <code>playlist.m3u</code> را وارد کنید.</li>
<li>در فیلد EPG URL (اختیاری) آدرس <code>epg/guide.xml.gz</code> را وارد کنید و ذخیره کنید.</li>
<li>کانال‌ها پس از بارگیری در دسته‌بندی‌های فیلم/سریال/زنده ظاهر می‌شوند؛ دستهٔ Live TV فهرست اصلی است.</li>
</ol></section>

<section class="panel" id="vlc"><h2>🎬 VLC (ویندوز، مک، لینوکس، اندروید، iOS)</h2>
<ol>
<li>در دسکتاپ: <span dir="ltr">Media → Open Network Stream</span> (میان‌بر <span dir="ltr">Ctrl+N</span>) و واردکردن آدرس <code>playlist.m3u</code>؛ یا فایل <code>playlist.xspf</code> را دانلود و باز کنید.</li>
<li>برای نگه‌داشتن فهرست: پس از بازکردن، آن را با <span dir="ltr">Media → Save Playlist to File</span> ذخیره کنید.</li>
<li>در اندروید/iOS: از بخش <span dir="ltr">Browse/Network</span> گزینهٔ بازکردن آدرس شبکه را بزنید و لینک را وارد کنید.</li>
</ol>
<p class="tiny muted">VLC راهنمای برنامه (EPG) نمایش نمی‌دهد؛ برای EPG از TiviMate، Smarters یا Kodi استفاده کنید. اگر کانالی در VLC باز نشد، پیش‌نمایش ▶ داشبورد سایت را امتحان کنید تا وضعیت همان لحظهٔ لینک را ببینید.</p></section>

<section class="panel" id="kodi"><h2>🧩 Kodi (افزونهٔ PVR IPTV Simple Client)</h2>
<ol>
<li>از <span dir="ltr">Add-ons → Install from repository → PVR clients</span> افزونهٔ <span dir="ltr">PVR IPTV Simple Client</span> را نصب کنید.</li>
<li>در تنظیمات افزونه، بخش General: گزینهٔ <span dir="ltr">M3U Play List URL</span> را روی <code>playlist-pipe.m3u</code> بگذارید (هدرهای Pipe با Kodi سازگارترند).</li>
<li>در بخش EPG: گزینهٔ <span dir="ltr">XMLTV URL</span> را روی <code>epg/guide.xml.gz</code> بگذارید.</li>
<li>افزونه را فعال کنید؛ کانال‌ها در بخش TV و راهنما در بخش Guide ظاهر می‌شوند.</li>
</ol></section>

<section class="panel" id="apple"><h2>🍎 Apple TV و iPhone/iPad</h2>
<ol>
<li>از App Store یکی از پخش‌کننده‌های <span dir="ltr">UHF</span>، <span dir="ltr">IPTVX</span> یا <span dir="ltr">iPlayTV</span> را نصب کنید.</li>
<li>هنگام افزودن فهرست، آدرس <code>profile-https-hls.m3u</code> یا <code>profile-smart-tv.m3u</code> را وارد کنید — این نسخه‌ها فقط HTTPS و HLS دارند و با AVPlayer اپل سازگارند.</li>
<li>برای EPG (در برنامه‌هایی که پشتیبانی می‌کنند) آدرس <code>epg/guide.xml.gz</code> را وارد کنید.</li>
</ol></section>

<section class="panel" id="servers"><h2>🗄️ Jellyfin، Emby و Plex (سرور خانگی)</h2>
<ol>
<li><strong>Jellyfin / Emby:</strong> در <span dir="ltr">Dashboard → Live TV → Tuner Devices</span> یک <span dir="ltr">M3U Tuner</span> با آدرس <code>playlist-dvr.m3u</code> بسازید (این نسخه شمارهٔ کانال <code>tvg-chno</code> دارد) و سپس راهنمای <span dir="ltr">XMLTV</span> با آدرس <code>epg/guide.xml.gz</code> اضافه کنید. برای شبکه‌های هندی: <code>indian/guide.xml.gz</code>.</li>
<li><strong>Plex:</strong> بخش Live TV به Plex Pass نیاز دارد؛ در <span dir="ltr">Live TV &amp; DVR</span> آدرس <code>lineup.json</code> (قالب HDHomeRun) و راهنمای <code>epg/guide.xml.gz</code> را معرفی کنید.</li>
</ol></section>

<section class="panel" id="official-apps"><h2>📲 اپ‌های رسمی خود پروژه</h2>
<ul>
<li><strong>اندروید و Android TV — 4Kings TV:</strong> دانلود APK از <a href="https://github.com/4kings6114/IPTV/releases?q=Android&amp;expanded=true">صفحهٔ Releases</a> (نسخهٔ <code>standard</code> با دکودر FFmpeg و راهنمای EPG، یا نسخهٔ سبک‌تر و خالص متن‌باز <code>foss</code>). امضای دائمی <code>owner-release</code> به‌روزرسانی درون‌برنامه‌ای را ممکن می‌کند.</li>
<li><strong>ویندوز — 4Kings TV Desktop:</strong> دانلود نصب‌کننده از <a href="https://github.com/4kings6114/IPTV/releases?q=Windows&amp;expanded=true">صفحهٔ Releases</a>؛ رابط فارسی/انگلیسی، موتور libVLC و به‌روزرسانی از داخل برنامه.</li>
</ul>
<p class="tiny muted">این دو اپ ساختهٔ همین پروژه‌اند و فهرست و EPG را مستقیم از همین سایت می‌گیرند؛ برای اکثر کاربران ساده‌ترین راه شروع هستند.</p></section>
"""

_EPG_SECTION = """
<section class="panel" id="epg"><h2>🗓️ راهنمای برنامه (EPG) چیست و چطور اضافه می‌شود؟</h2>
<p>EPG جدول «الآن در پخش / بعدی» شبکه‌هاست. فایل راهنمای این پروژه هر روز بازسازی می‌شود و نشانی ثابت دارد:</p>
<ul>
<li>راهنمای اصلی: <code>epg/guide.xml.gz</code></li>
<li>راهنمای شبکه‌های هندی: <code>indian/guide.xml.gz</code></li>
</ul>
<p>در بیشتر پخش‌کننده‌ها کافی است این آدرس را در بخش EPG وارد کنید (TiviMate: EPG sources؛ Smarters: فیلد EPG URL؛ Kodi: XMLTV URL). پوشش راهنما کامل نیست و برخی شبکه‌ها برنامهٔ قابل‌دریافت ندارند؛ درصد پوشش روز در <a href="index.html">داشبورد</a> نمایش داده می‌شود.</p>
<p>دو فهرست مستقل هم کنار فهرست اصلی منتشر می‌شوند: <code>eastasia/playlist.m3u</code> (کرهٔ جنوبی، تایوان، تایلند، هنگ‌کنگ، چین، ژاپن، مغولستان) و <code>indian/playlist.m3u</code> (شبکه‌های هندی)؛ هر کدام را می‌توانید جداگانه به پخش‌کننده اضافه کنید.</p>
</section>
"""

_TROUBLE_SECTION = """
<section class="panel" id="troubleshooting"><h2>🔧 عیب‌یابی سریع</h2>
<ul>
<li><strong>کانال باز نمی‌شود:</strong> لینک‌ها روزانه از نظر سلامت بررسی می‌شوند، اما میزبان هر کانال مستقل است و ممکن است موقتاً قطع شود. ابتدا فهرست را به‌روزرسانی کنید؛ سپس در <a href="index.html">داشبورد</a> همان کانال را با ▶ پیش‌نمایش امتحان کنید و اگر قطع بود ساعت بعد دوباره سر بزنید. نسخهٔ کانال‌های پایدارتر <code>playlist-stable.m3u</code> (آپ‌تایم ≥۹۰٪) هم در دسترس است.</li>
<li><strong>پخش در کشور شما کار نمی‌کند:</strong> برخی شبکه‌ها فقط داخل کشور مبدأ قابل‌پخش‌اند؛ محدودیت جغرافیایی با فهرست ما قابل‌حل نیست.</li>
<li><strong>پلیر http را باز نمی‌کند:</strong> بعضی برنامه‌ها و شبکه‌ها لینک بدون رمزگذاری (http) را مسدود می‌کنند؛ در این حالت از <code>profile-https-hls.m3u</code> استفاده کنید که فقط لینک‌های HTTPS دارد.</li>
<li><strong>تصویر یا صدا مشکل دارد:</strong> در اپ اندرویدی پروژه، دکودر FFmpeg را امتحان کنید؛ در VLC از <span dir="ltr">Tools → Preferences → Input/Codecs</span> مقدار کش شبکه را بیشتر کنید.</li>
<li><strong>کانال DRM دارد:</strong> بعضی شبکه‌ها (با برچسب DRM در داشبورد) فقط در اپ رسمی خودشان پخش می‌شوند و در پخش‌کننده‌های عمومی باز نمی‌شوند.</li>
<li><strong>شمارهٔ کانال‌ها نمی‌آید:</strong> شماره‌گذاری <code>tvg-chno</code> در <code>playlist-dvr.m3u</code> و <code>lineup.json</code> است؛ فهرست اصلی شماره ندارد.</li>
<li><strong>اینترنت ضعیف:</strong> از <code>profile-low-bandwidth.m3u</code> (سقف 720p و 2Mbps) یا نسخهٔ ساده‌شدهٔ <code>playlist-simple.m3u</code> استفاده کنید.</li>
</ul></section>

<section class="panel" id="faq"><h2>❓ پرسش‌های متداول</h2>
<ul>
<li><strong>این پروژه چیست؟</strong> این مخزن فقط <em>فهرست</em> لینک‌های پخش عمومی اینترنت را جمع‌آوری، بررسی و دسته‌بندی می‌کند؛ میزبان هیچ ویدیویی نیست و اکانت، رمز یا اشتراک نمی‌فروشد.</li>
<li><strong>استفاده از فهرست قانونی است؟</strong> لینک‌ها همان آدرس‌های عمومی منتشرشده در اینترنت‌اند؛ مسئولیت نحوهٔ استفاده از آن‌ها با خود شماست.</li>
<li><strong>هر چند وقت به‌روز می‌شود؟</strong> فهرست اصلی روزانه بازسازی و لینک‌های ناسالم با جایگزین‌های سالم ترمیم می‌شوند؛ تاریخ آخرین ساخت در داشبورد دیده می‌شود.</li>
<li><strong>کانالی اضافه یا حذف شده؟ پیشنهاد دارم؟</strong> در <a href="https://github.com/4kings6114/IPTV/issues">بخش Issues گیت‌هاب</a> مطرح کنید؛ پیشنهادهای دقیق (نام + کشور + لینک رسمی) سریع‌تر بررسی می‌شوند.</li>
<li><strong>آیا خود سایت کانال پخش می‌کند؟</strong> داشبورد فقط پیش‌نمایش اختیاری با کلیک شما دارد؛ پخش اصلی کار پخش‌کنندهٔ شماست.</li>
</ul></section>
"""


def render_user_guide(report: dict | None = None) -> str:
    """Return the standalone Persian user guide as a static HTML document."""
    report = report or {}
    channels = escape(str(report.get("channels", "")))
    generated = escape(str(report.get("generated_at", "")))
    epg = report.get("epg") if isinstance(report.get("epg"), dict) else {}
    covered = escape(str(epg.get("covered", "")))
    facts = ""
    if channels:
        facts += f'<span class="badge">{channels} کانال در آخرین ساخت</span> '
    if covered:
        facts += f'<span class="badge">{covered} کانال دارای راهنمای برنامه</span> '
    if generated:
        facts += f'<span class="badge">آخرین ساخت: <span dir="ltr">{generated}</span></span>'
    facts_line = f"<p>{facts}</p>" if facts else ""
    return f"""<!DOCTYPE html>
<html lang="fa" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src 'self' data:; base-uri 'none'; form-action 'none'">
<title>راهنمای نصب و استفاده · IPTV 4Kings</title>
<style>{_CSS}</style></head><body><main>
<h1>📘 راهنمای فارسی نصب و استفاده</h1>
<p class="muted">این صفحه برای کاربر نهایی است: چطور فهرست کانال‌ها و راهنمای برنامه را روی تلویزیون، موبایل یا کامپیوتر خود پخش کنید.</p>
{facts_line}
<div class="notice">این پروژه فقط فهرست لینک‌های <strong>عمومی</strong> اینترنت را منتشر می‌کند و میزبان هیچ ویدیویی نیست؛ نه اکانت می‌فروشد و نه تضمین می‌کند هر کانال همیشه پخش شود. پخش هر شبکه به میزبان خودش بستگی دارد.</div>
<div class="nav"><a href="index.html">← بازگشت به داشبورد</a><a href="playlist.m3u">دانلود فهرست کامل (M3U)</a><a href="persian.m3u">فهرست فارسی</a><a href="epg/guide.xml.gz">راهنمای برنامه (EPG)</a></div>
<section class="panel"><h2>🚀 شروع سریع در ۳ قدم</h2>
<ol>
<li>یکی از پخش‌کننده‌های بالا را نصب کنید (برای تلویزیون اندرویدی TiviMate یا Smarters، برای کامپیوتر VLC، برای شروع بدون دردسر اپ رسمی 4Kings TV).</li>
<li>هنگام افزودن فهرست، آدرس <code dir="ltr">https://4kings6114.github.io/IPTV/playlist.m3u</code> را وارد کنید؛ اگر فقط شبکه‌های فارسی می‌خواهید <code dir="ltr">.../persian.m3u</code> کافی است.</li>
<li>برای جدول برنامه‌ها، آدرس EPG یعنی <code dir="ltr">https://4kings6114.github.io/IPTV/epg/guide.xml.gz</code> را در همان برنامه اضافه کنید.</li>
</ol></section>
{_PLAYER_SECTIONS}
{_EPG_SECTION}
<section class="panel" id="files"><h2>🗂️ کدام فایل برای کدام دستگاه؟</h2>
<table><tr><th>فایل</th><th>مناسب برای</th></tr>
<tr><td><code>playlist.m3u</code></td><td>همهٔ کانال‌ها — انتخاب پیش‌فرض</td></tr>
<tr><td><code>persian.m3u</code></td><td>فقط شبکه‌های فارسی‌زبان</td></tr>
<tr><td><code>profile-smart-tv.m3u</code></td><td>تلویزیون هوشمند و اندروید TV (شروع سبک)</td></tr>
<tr><td><code>profile-https-hls.m3u</code></td><td>Apple TV/iPhone و شبکه‌هایی که فقط HTTPS باز می‌کنند</td></tr>
<tr><td><code>profile-low-bandwidth.m3u</code></td><td>اینترنت ضعیف و موبایل (سقف 720p)</td></tr>
<tr><td><code>playlist-stable.m3u</code></td><td>فقط کانال‌های با آپ‌تایم ≥۹۰٪</td></tr>
<tr><td><code>playlist-simple.m3u</code></td><td>فهرست ساده‌شده برای پخش‌کننده‌های قدیمی</td></tr>
<tr><td><code>playlist-pipe.m3u</code></td><td>Kodi (هدرهای Pipe)</td></tr>
<tr><td><code>playlist-dvr.m3u</code> / <code>lineup.json</code></td><td>Jellyfin، Emby، Plex و HDHomeRun (با شمارهٔ کانال)</td></tr>
<tr><td><code>playlist.xspf</code></td><td>VLC</td></tr>
<tr><td><code>epg/guide.xml.gz</code></td><td>راهنمای برنامه (EPG) در همهٔ پخش‌کننده‌های سازگار</td></tr>
<tr><td><code>eastasia/playlist.m3u</code></td><td>فهرست مستقل شرق آسیا: کرهٔ جنوبی، تایوان، تایلند، هنگ‌کنگ، چین، ژاپن و مغولستان</td></tr>
<tr><td><code>indian/playlist.m3u</code></td><td>فهرست مستقل شبکه‌های هندی</td></tr>
</table></section>
{_TROUBLE_SECTION}
<footer class="tiny muted">صفحهٔ راهنما · بدون اسکریپت و بدون بارگیری خودکار · <a href="index.html">داشبورد وضعیت کانال‌ها</a> · <a href="https://github.com/4kings6114/IPTV">مخزن پروژه در گیت‌هاب</a></footer>
</main></body></html>
"""
