"""A standalone, escaped HTML snapshot: no CDN, server, player or fetch calls."""

import base64
import hashlib
import json
from pathlib import Path


def dashboard_revision() -> str:
    base = Path(__file__).parent
    body = (
        _TEMPLATE
        + (base / "qr.js").read_text(encoding="utf-8")
        + (base / "editor.js").read_text(encoding="utf-8")
    )
    return hashlib.sha256(body.encode()).hexdigest()[:16]


def _pack_editor(editor: dict) -> dict:
    """Pack repeated source URLs, groups, and #EXTINF prefixes losslessly for index.html."""
    rows = editor.get("channels")
    if not isinstance(rows, list) or not rows:
        return editor
    sources_map: dict[str, int] = {}
    sources: list[str] = []
    ext_map: dict[str, int] = {}
    ext: list[str] = []
    groups_map: dict[str, int] = {}
    groups: list[str] = []
    packed: list[list] = []
    for row in rows:
        if not isinstance(row, dict) or not isinstance(row.get("m3u"), str):
            return editor
        raw_m3u = row["m3u"]
        src = str(row.get("source", ""))
        src_idx = sources_map.get(src)
        if src_idx is None:
            src_idx = len(sources)
            sources_map[src] = src_idx
            sources.append(src)
        grp = str(row.get("group", ""))
        grp_idx = groups_map.get(grp)
        if grp_idx is None:
            grp_idx = len(groups)
            groups_map[grp] = grp_idx
            groups.append(grp)
        status = str(row.get("status", "healthy"))
        flags = (1 if row.get("drm") else 0) | (2 if row.get("vod") else 0)
        if status == "unchecked":
            flags |= 4
        lines = raw_m3u.rstrip("\n").split("\n")
        if len(lines) == 2 and raw_m3u.endswith("\n") and "," in lines[0]:
            attrs_part, _, disp_name = lines[0].partition(",")
            ext_idx = ext_map.get(attrs_part)
            if ext_idx is None:
                ext_idx = len(ext)
                ext_map[attrs_part] = ext_idx
                ext.append(attrs_part)
            entry = [
                str(row.get("identity", "")),
                src_idx,
                str(row.get("country", "")),
                str(row.get("language", "")),
                row.get("resolution", 0) or 0,
                row.get("bitrate", 0) or 0,
                str(row.get("protocol", "")),
                flags,
                row.get("stability", 10),
                ext_idx,
                disp_name,
                lines[1],
                grp_idx,
            ]
        else:
            entry = [
                str(row.get("identity", "")),
                src_idx,
                str(row.get("country", "")),
                str(row.get("language", "")),
                row.get("resolution", 0) or 0,
                row.get("bitrate", 0) or 0,
                str(row.get("protocol", "")),
                flags,
                row.get("stability", 10),
                -1,
                raw_m3u,
                str(row.get("request_url", "")),
                grp_idx,
            ]
        if status not in {"healthy", "unchecked"}:
            entry.append(status)
        packed.append(entry)
    return {
        **{k: v for k, v in editor.items() if k != "channels"},
        "sources": sources,
        "ext": ext,
        "groups": groups,
        "packed": packed,
    }


def _pack_dashboard_report(report: dict) -> dict:
    if not isinstance(report, dict):
        return report
    editor = report.get("editor")
    if isinstance(editor, dict) and isinstance(editor.get("channels"), list):
        return {**report, "editor": _pack_editor(editor)}
    return report


def render_dashboard(report: dict) -> str:
    payload = json.dumps(_pack_dashboard_report(report), ensure_ascii=False, separators=(",", ":"))
    payload = (
        payload.replace("&", "\\u0026")
        .replace("<", "\\u003c")
        .replace(">", "\\u003e")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")
    )
    # Expand trusted code/CSP first, then insert user data exactly once. A
    # channel name containing a template marker must remain literal data.
    base = Path(__file__).parent
    template = _TEMPLATE.replace(
        "__QR_SCRIPT__", (base / "qr.js").read_text(encoding="utf-8"), 1
    ).replace("__EDITOR_SCRIPT__", (base / "editor.js").read_text(encoding="utf-8"), 1)
    script = template.rsplit("<script>", 1)[1].split("</script>", 1)[0]
    digest = base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()
    template = template.replace("script-src 'unsafe-inline'", f"script-src 'sha256-{digest}'", 1)
    return template.replace("__REPORT_JSON__", payload, 1)


_TEMPLATE = """<!doctype html>
<html lang="fa" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'self'; style-src 'unsafe-inline'; connect-src https: http:; media-src https: http: blob:; img-src 'self' https:; base-uri 'none'; form-action 'none'">
<meta name="color-scheme" content="dark light">
<title>IPTV · گزارش سلامت کانال‌ها</title>
<style>
:root{--bg:#0c111b;--surface:#141d2b;--surface-alt:#182333;--row-line:#243044;--badge-bg:#253248;--good-bg:#1a3d37;--warn-bg:#443b29;--bad-bg:#432b36;--line:#28354a;--muted:#a2b2c9;--text:#edf3ff;--accent:#77d9c1;--warn:#f6cc7b;--bad:#ff9eae;--radius:14px}
@media(prefers-color-scheme:light){:root:not([data-theme="dark"]){--bg:#f4f6fb;--surface:#ffffff;--surface-alt:#eaf0f8;--row-line:#e2e8f2;--badge-bg:#e5ecf5;--good-bg:#d6f5ec;--warn-bg:#fdf0d5;--bad-bg:#fde2e7;--line:#cbd5e1;--muted:#475569;--text:#0f172a;--accent:#0f766e;--warn:#9a5b00;--bad:#be123c}}
:root[data-theme="light"]{--bg:#f4f6fb;--surface:#ffffff;--surface-alt:#eaf0f8;--row-line:#e2e8f2;--badge-bg:#e5ecf5;--good-bg:#d6f5ec;--warn-bg:#fdf0d5;--bad-bg:#fde2e7;--line:#cbd5e1;--muted:#475569;--text:#0f172a;--accent:#0f766e;--warn:#9a5b00;--bad:#be123c}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.8 system-ui,-apple-system,sans-serif}main{max-width:1440px;margin:auto;padding:32px 28px 60px}
header{display:flex;justify-content:space-between;gap:22px;align-items:center;border-bottom:1px solid var(--line);padding-bottom:24px}.header-meta{display:flex;gap:12px;align-items:center;flex-wrap:wrap}.brand{font:700 13px/1.5 monospace;color:var(--accent);letter-spacing:2px}h1{font-size:27px;margin:8px 0}h2{font-size:18px;margin:0 0 14px}h3{font-size:15px}p{margin:5px 0}.muted,small{color:var(--muted)}.stamp{border:1px solid var(--line);padding:10px 16px;border-radius:var(--radius);white-space:nowrap;font-size:12px;background:var(--surface)}
a{color:var(--accent);text-decoration:none}a:hover{text-decoration:underline}button,input,select{font:inherit;color:inherit;background:var(--surface);border:1px solid var(--line);border-radius:8px;padding:9px 12px}button{cursor:pointer}button:hover{border-color:var(--accent)}button:disabled{opacity:.35;cursor:default}input:focus,select:focus,button:focus{outline:2px solid var(--accent);outline-offset:2px}
.notice{background:var(--surface-alt);border-right:3px solid var(--accent);border-radius:6px;padding:12px 16px;margin:22px 0;font-size:13px}.cards{display:grid;grid-template-columns:repeat(6,1fr);gap:12px;margin:24px 0}.card{border:1px solid var(--line);border-radius:var(--radius);padding:18px;background:var(--surface)}.number{font:600 29px/1.4 system-ui}.label{color:var(--muted);font-size:12px}
.panel{border:1px solid var(--line);border-radius:var(--radius);padding:22px;background:var(--surface);margin:18px 0}.downloads{display:flex;flex-wrap:wrap;gap:8px;align-items:center}.dl-item{display:inline-flex;align-items:center;gap:4px}.download{font-size:13px;padding:6px 12px;border:1px solid var(--line);border-radius:7px}.toolbar{display:flex;flex-wrap:wrap;gap:9px;margin:18px 0}.toolbar input{flex:1;min-width:210px}.toolbar select{max-width:230px;font-size:13px}.count{font-size:12px;color:var(--muted);margin-bottom:12px}.scroll{overflow:auto}table{width:100%;border-collapse:collapse;text-align:right;font-size:13px}th{color:var(--muted);font-weight:500;border-bottom:1px solid var(--line);padding:10px;white-space:nowrap}.sort-btn{border:0;background:transparent;padding:2px 4px;font-weight:500;color:var(--muted)}.sort-btn:hover{color:var(--accent)}td{padding:12px 10px;border-bottom:1px solid var(--row-line);vertical-align:top}tbody tr:last-child td{border-bottom:0}td.ch-cell{min-width:220px}td small{display:block;font:11px/1.8 monospace;direction:ltr;text-align:right}td img.ch-logo{vertical-align:middle;margin-left:6px;border-radius:6px;object-fit:contain;background:var(--surface-alt)}.badge{display:inline-block;font-size:11px;white-space:nowrap;border-radius:5px;padding:2px 7px;background:var(--badge-bg);color:var(--muted)}.good{background:var(--good-bg);color:var(--accent)}.warn{background:var(--warn-bg);color:var(--warn)}.bad{background:var(--bad-bg);color:var(--bad)}.tiny{font-size:11px;padding:5px 8px}.pagination{display:flex;align-items:center;justify-content:center;gap:16px;margin-top:18px}.two{display:grid;grid-template-columns:1fr 1fr;gap:18px}.two .panel{margin:0}details{border-bottom:1px solid var(--line);padding:12px 0}summary{cursor:pointer;color:var(--muted)}ul{padding-right:20px}li{margin:6px 0;overflow-wrap:anywhere}.ltr{direction:ltr;unicode-bidi:plaintext;text-align:left;word-break:break-all}.empty{padding:25px;text-align:center;color:var(--muted)}footer{margin-top:24px;font-size:12px;color:var(--muted)}dialog{background:var(--surface);color:var(--text);border:1px solid var(--line);border-radius:var(--radius);max-width:700px;width:90%;padding:24px}dialog::backdrop{background:#0009}dl{display:grid;grid-template-columns:120px 1fr;gap:9px}dt{color:var(--muted)}dd{margin:0;overflow-wrap:anywhere}.dialog-actions{display:flex;flex-wrap:wrap;gap:8px;margin-top:14px}.qr-box{display:flex;flex-direction:column;align-items:center;gap:12px;margin:14px 0}.qr-box svg{border-radius:10px;border:1px solid var(--line)}.guide-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:10px;margin-top:12px}.guide-card{border:1px solid var(--line);border-radius:10px;padding:12px;background:var(--surface-alt)}.prog-bar{height:5px;border-radius:999px;background:var(--line);overflow:hidden;margin:6px 0}.prog-fill{height:100%;background:var(--accent)}.setup-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:10px;margin-top:10px}.setup-card{border:1px solid var(--line);border-radius:9px;padding:10px 12px;background:var(--surface-alt);font-size:12px}.apk-banner{display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:12px;border:1px solid var(--line);border-right:3px solid var(--accent);border-radius:10px;padding:12px 16px;background:var(--surface-alt);margin:12px 0}.trend-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:14px;margin-top:8px}.trend-card{border:1px solid var(--line);border-radius:10px;padding:12px 14px;background:var(--surface-alt)}.stacked-bar{display:flex;height:12px;border-radius:999px;overflow:hidden;background:var(--line);margin:8px 0}.stacked-seg{height:100%}.seg-good{background:var(--accent)}.seg-warn{background:var(--warn)}.seg-bad{background:var(--bad)}.seg-muted{background:#64748b}.legend{display:flex;flex-wrap:wrap;gap:8px;font-size:11px;color:var(--muted)}.sparkline{width:100%;height:72px;display:block;margin-top:6px}.editor-preview{display:grid;grid-template-columns:repeat(auto-fill,minmax(230px,1fr));gap:8px;margin:10px 0 14px}.ep-item{display:flex;align-items:center;justify-content:space-between;gap:8px;border:1px solid var(--line);border-radius:8px;padding:7px 10px;background:var(--surface-alt);font-size:12px}.ep-item .ep-meta{color:var(--muted);font-size:11px;display:block}
@media(max-width:1000px){.cards{grid-template-columns:repeat(3,1fr)}.two{grid-template-columns:1fr}}@media(max-width:600px){main{padding:20px 14px}header{display:block}.header-meta{margin-top:14px}h1{font-size:23px}.cards{grid-template-columns:repeat(2,1fr)}.panel{padding:15px}.toolbar select{flex:1;max-width:100%}}
</style>
</head>
<body><main>
<header><div><div class="brand">IPTV / HEALTH SNAPSHOT</div><h1>کانال‌ها، روشن و قابل‌بررسی</h1><p class="muted">فهرست کانال‌ها، سلامت منابع، راهنمای پخش و تغییرات آخرین انتشار</p></div><div class="header-meta"><button id="theme-toggle" type="button" aria-label="تغییر تم روشن/تیره">☀ تم روشن</button><div class="stamp">آخرین تغییر محتوایی<br><span id="published" dir="ltr"></span><br>آخرین اجرای ساخت<br><span id="last-run" dir="ltr"></span></div></div></header>
<div class="notice">این صفحه گزارش ثابت است، نه پخش‌کنندهٔ خودکار یا مانیتور لحظه‌ای؛ پیش‌نمایش پخش فقط با کلیک صریح شما و برای همان یک کانال آغاز می‌شود. «سالم» یعنی پاسخ ساختاری معتبر در همان بررسی کوتاه، نه تضمین پخش. نتیجهٔ کش، بررسی تازه نیست. زمان آخرین اجرا با زمان آخرین تغییر محتوایی تفاوت دارد. امتیاز پایداری از مشاهدات روزانه است، نه آپ‌تایم ۲۴ ساعته.</div>
<p id="site-notice" class="notice" aria-live="polite"></p>
<section class="cards" id="cards" aria-label="خلاصهٔ ساخت"></section>
<section class="panel"><h2>دریافت پلی‌لیست</h2>
<div class="apk-banner" id="android-app-card"><div><strong>📱 اپلیکیشن رسمی اندروید و Android TV — 4Kings TV</strong><p class="muted tiny">امضای دائمی <code>owner-release</code> (آپدیت مستقیم درون‌برنامه‌ای)، دکودر FFmpeg، راهنمای EPG، نسخه <code>standard</code> و نسخه خالص متن‌باز <code>foss</code> — بدون درخواست شبکه‌ای خودکار از این صفحه.</p></div><div class="downloads"><a class="download" href="https://github.com/4kings6114/IPTV/releases?q=Android&amp;expanded=true" target="_blank" rel="noopener noreferrer">دانلود نسخهٔ اندروید (APK)</a><a class="download" href="https://github.com/4kings6114/IPTV/releases/latest/download/SHA256SUMS.txt" target="_blank" rel="noopener noreferrer">SHA256SUMS.txt</a><button type="button" id="apk-qr-btn" class="tiny" title="کد QR صفحه دانلود اپ">QR اپ</button></div></div>
<div class="apk-banner" id="windows-app-card"><div><strong>🪟 برنامهٔ رسمی ویندوز — 4Kings TV Desktop</strong><p class="muted tiny">ویندوز ۶۴ بیتی، رابط فارسی و انگلیسی، موتور libVLC توکار، راهنمای EPG و به‌روزرسانی از داخل برنامه.</p></div><div class="downloads"><a class="download" href="https://github.com/4kings6114/IPTV/releases?q=Windows&amp;expanded=true" target="_blank" rel="noopener noreferrer">دانلود نسخهٔ ویندوز (Setup)</a></div></div>
<div class="downloads" id="downloads"></div><div class="downloads" id="extra-downloads" style="margin-top:8px"></div><p class="muted tiny">نسخهٔ «یک راهنمای EPG» فقط هدر را ساده می‌کند؛ نسخهٔ «هدر Pipe» دستورهای VLC را به قالب <code>|Header=Value</code> (سازگارتر با Kodi/اندروید) تبدیل می‌کند. فرمت‌های DVR (Jellyfin/Plex/Emby) و <code>lineup.json</code> و XSPF/TVBox/CSV/JSON فقط شامل کانال‌های عمومی تأییدشده هستند. دکمهٔ QR برای اسکن سریع روی تلویزیون و موبایل است (کاملاً آفلاین در مرورگر).</p><p class="muted tiny" id="favorites"></p>
<p><a class="download" href="guide.html">📘 راهنمای کامل فارسی نصب و استفاده (TiviMate، Smarters، VLC، Kodi، عیب‌یابی)</a></p><details id="app-setup-guide"><summary>راهنمای سریع نصب در پلیرها (TiviMate, VLC, Kodi, Apple TV, Jellyfin/Plex)</summary><div class="setup-grid"><div class="setup-card"><strong>TiviMate / Televizo (Android TV)</strong><p>Add Playlist → M3U → لینک <code>profile-smart-tv.m3u</code> یا <code>playlist.m3u</code> را وارد (یا QR اسکن) کنید. برای EPG آدرس <code>epg/guide.xml.gz</code> را بزنید.</p></div><div class="setup-card"><strong>Apple TV / iPhone (UHF, IPTVX, iPlayTV)</strong><p>از <code>profile-https-hls.m3u</code> یا <code>profile-smart-tv.m3u</code> استفاده کنید (فقط HTTPS + HLS، سازگار با AVPlayer).</p></div><div class="setup-card"><strong>VLC (دسکتاپ و موبایل)</strong><p>Media → Open Network Stream → آدرس <code>playlist.m3u</code> یا فایل <code>playlist.xspf</code> را باز کنید.</p></div><div class="setup-card"><strong>Kodi (PVR IPTV Simple Client)</strong><p>آدرس <code>playlist-pipe.m3u</code> (هدرهای Pipe) و راهنمای <code>epg/guide.xml.gz</code> را در تنظیمات افزونه قرار دهید.</p></div><div class="setup-card"><strong>Jellyfin / Emby / Plex / Channels DVR</strong><p>M3U Tuner: آدرس <code>playlist-dvr.m3u</code> (دارای <code>tvg-chno</code> و <code>channel-id</code>) یا <code>lineup.json</code> برای پل HDHomeRun؛ XMLTV: <code>epg/guide.xml.gz</code> (و برای هندی: <code>indian/guide.xml.gz</code>).</p></div><div class="setup-card"><strong>اینترنت ضعیف / موبایل</strong><p>از <code>profile-low-bandwidth.m3u</code> (سقف 720p و 2Mbps) استفاده کنید.</p></div></div></details>
</section>
<section class="panel" id="trends-panel"><h2>نمودار سلامت لینک‌ها، پوشش EPG و روند ساخت</h2><p class="muted tiny">محاسبهٔ کاملاً آفلاین از داده‌های همین تصویر (تا ۳۰ نقطهٔ روزانهٔ UTC در کش Actions).</p><div class="trend-grid" id="trend-grid"></div></section>
<section class="panel" id="tv-guide-panel"><h2>الآن در پخش و برنامهٔ بعدی (TV Guide)</h2><p class="muted tiny">بر اساس جدول زمانی داخل این تصویر از <code>epg/guide.xml.gz</code> (شامل کانال‌های اصلی و هندی)؛ بدون تماس با سرور خارجی.</p><div class="toolbar"><input id="guide-search" type="search" placeholder="جست‌وجوی شبکه یا عنوان برنامهٔ در حال پخش…" aria-label="جست‌وجوی راهنمای پخش"><select id="guide-group" aria-label="گروه راهنمای پخش"><option value="">همهٔ گروه‌ها</option></select><label><input type="checkbox" id="guide-favs-only"> فقط علاقه‌مندی‌ها</label></div><p id="guide-count" class="count"></p><div id="guide-grid" class="guide-grid"></div><div class="pagination"><button type="button" id="guide-more" class="tiny" hidden>نمایش بیشتر</button></div></section>
<section class="panel"><h2>کاوش کانال‌ها</h2><p class="muted tiny">آیکون‌های محلی پروژه (<code>icons/*.png</code>) بدون اتصال ثالث نمایش داده می‌شوند؛ نمایش لوگوهای خارجی اختیاری است و باعث اتصال مرورگر به میزبان‌های ثالث می‌شود. دکمهٔ ▶ در جزئیات هر کانال، پیش‌نمایش پخش را فقط با درخواست شما و از میزبان خودِ همان کانال می‌گیرد؛ هیچ استریمی خودکار بارگیری نمی‌شود.</p><label><input type="checkbox" id="show-logos"> نمایش لوگوهای ثالث</label> <label><input type="checkbox" id="filter-no-drm"> بدون DRM</label> <label><input type="checkbox" id="filter-no-geo"> بدون محدودیت جغرافیایی</label> <label><input type="checkbox" id="filter-live-only"> فقط پخش زنده</label><div class="toolbar"><input id="search" type="search" placeholder="جست‌وجوی نام، شناسه، شماره، گروه یا منبع…" aria-label="جست‌وجوی کانال"><select id="group" aria-label="گروه"><option value="">همهٔ گروه‌ها</option></select><select id="country" aria-label="کشور"><option value="">همهٔ کشورها</option></select><select id="language" aria-label="زبان"><option value="">همهٔ زبان‌ها</option></select><select id="protocol" aria-label="پروتکل"><option value="">همهٔ پروتکل‌ها</option></select><select id="health" aria-label="سلامت"><option value="">همهٔ وضعیت‌ها</option><option value="healthy">پاسخ معتبر</option><option value="cached">نتیجهٔ کش</option><option value="unchecked">بررسی‌نشده</option><option value="unverified">تأییدنشده</option></select><select id="epg" aria-label="راهنمای برنامه"><option value="">همهٔ وضعیت‌های EPG</option><option value="covered">برنامهٔ معتبر</option><option value="missing">بدون پوشش معتبر</option></select></div>
<div id="count" class="count" aria-live="polite"></div><div class="scroll"><table><thead><tr><th><button type="button" class="sort-btn" data-sort="chno">#</button></th><th><button type="button" class="sort-btn" data-sort="name">کانال / شناسه</button></th><th><button type="button" class="sort-btn" data-sort="group">گروه</button></th><th><button type="button" class="sort-btn" data-sort="country">کشور / زبان</button></th><th><button type="button" class="sort-btn" data-sort="resolution">کیفیت</button></th><th><button type="button" class="sort-btn" data-sort="status">وضعیت پاسخ</button></th><th><button type="button" class="sort-btn" data-sort="checked_at">سن بررسی در این گزارش</button></th><th><button type="button" class="sort-btn" data-sort="epg">EPG</button></th></tr></thead><tbody id="channels"></tbody></table></div><div class="pagination"><button id="prev">قبلی</button><span id="page" class="tiny"></span><button id="next">بعدی</button></div></section>
<section class="panel" id="indian-panel"><h2>پلی‌لیست مستقل هندی</h2><p class="muted tiny">فهرست جدا از کانال‌ها و ویرایشگر اصلی است؛ وضعیت پخش در این بخش دوباره بررسی نشده است.</p><div id="indian-downloads" class="downloads"></div><input id="indian-search" type="search" placeholder="جست‌وجوی شبکه یا گروه هندی" aria-label="جست‌وجوی هندی"><p id="indian-count" class="count"></p><div id="indian-rows"></div></section>
<section class="panel" id="eastasia-panel"><h2>پلی‌لیست مستقل شرق آسیا</h2><p class="muted tiny">کرهٔ جنوبی، تایوان، تایلند، هنگ‌کنگ، چین، ژاپن و مغولستان — فهرست جدا از کانال‌های اصلی است؛ وضعیت پخش در این بخش دوباره بررسی نشده است.</p><div id="eastasia-downloads" class="downloads"></div><input id="eastasia-search" type="search" placeholder="جست‌وجوی شبکه یا کشور شرق آسیا" aria-label="جست‌وجوی شرق آسیا"><p id="eastasia-count" class="count"></p><div id="eastasia-rows"></div></section>
<section class="panel" id="personal-editor"><h2>فهرست شخصی، فقط در مرورگر شما</h2>
<p class="muted tiny">با ستارهٔ کنار نام کانال علاقه‌مندی انتخاب کنید. هیچ انتخابی به سرور یا مخزن فرستاده نمی‌شود؛ به‌صورت پیش‌فرض پس از بستن صفحه نگه‌داری نمی‌شود (مگر گزینهٔ ذخیرهٔ محلی مرورگر را فعال کنید). استریم خصوصی یا دارای توکن عمداً در دادهٔ ویرایشگر قرار نمی‌گیرد.</p>
<div class="toolbar"><label>پروفایل <select id="edit-profile" aria-label="پروفایل موجود"></select></label><label>نام فایل تنظیمات <input id="edit-name" value="personal" maxlength="40" dir="ltr" aria-label="نام پروفایل"></label><label><input type="checkbox" id="edit-remember-favs"> ذخیرهٔ اختیاری علاقه‌مندی‌ها در مرورگر (localStorage)</label></div>
<div class="toolbar"><label>گروه‌ها (انتخاب چندتایی)<br><select multiple size="4" id="edit-group" aria-label="گروه‌های فهرست شخصی"></select></label><label>زبان‌ها (انتخاب چندتایی)<br><select multiple size="4" id="edit-language" aria-label="زبان‌های فهرست شخصی"></select></label><label>کشورها (انتخاب چندتایی)<br><select multiple size="4" id="edit-country" aria-label="کشورهای فهرست شخصی"></select></label><label>حداکثر ارتفاع تصویر<br><select id="edit-resolution"><option value="0">بدون سقف</option><option value="2160">2160p</option><option value="1080">1080p</option><option value="720">720p</option><option value="480">480p</option><option value="360">360p</option></select></label><label>حداقل ارتفاع تصویر<br><select id="edit-min-resolution"><option value="0">بدون کف</option><option value="480">480p+</option><option value="720">720p+</option><option value="1080">1080p+</option><option value="2160">4K (2160p)</option></select></label><label>حداکثر بیت‌ریت، kbps (صفر: بدون سقف)<br><input id="edit-bitrate" type="number" min="0" max="1000000" value="0" step="1" dir="ltr"></label></div>
<div class="toolbar"><label><input type="checkbox" id="edit-favorites-only"> فقط علاقه‌مندی‌ها</label><label><input type="checkbox" id="edit-exclude-drm"> حذف کانال‌های DRM</label><label><input type="checkbox" id="edit-live-only"> فقط پخش زنده (حذف VOD)</label><label><input type="checkbox" id="edit-https-only"> فقط HTTPS</label><label><input type="checkbox" id="edit-exclude-raw-ip"> حذف آدرس IP خام</label><label><input type="checkbox" id="edit-exclude-not-24-7"> حذف [Not 24/7]</label><label><input type="checkbox" id="edit-dedupe-names"> حذف نام‌های تکراری</label><label><input type="checkbox" id="edit-unknown-quality"> پذیرش کیفیت نامشخص زیر سقف</label><label><input type="checkbox" id="edit-unknown-bitrate"> پذیرش بیت‌ریت نامشخص زیر سقف</label><label><input type="checkbox" id="edit-unchecked"> پذیرش لینک بررسی‌نشده (بدون تأیید سلامت)</label></div>
<p class="muted tiny">بیت‌ریت از اعلام معتبر HLS گرفته می‌شود و ممکن است تغییر کند؛ سقف، تضمین ترافیک نیست. لینک واقعی کم‌کیفیت‌تر انتخاب می‌شود؛ تبدیل کیفیت انجام نمی‌شود. نبود انتخاب در گروه/زبان/کشور یعنی همه.</p>
<p id="editor-status" role="status" class="count"></p><div id="editor-preview" class="editor-preview" aria-label="پیش‌نمایش کانال‌های منتخب"></div><p id="editor-error" role="alert" class="warn"></p><div class="toolbar"><button id="download-favorites">دانلود favorites.json</button><button id="download-profile">دانلود profiles.json</button><button id="download-personal">دانلود personal.m3u</button><button id="download-personal-dvr">دانلود personal-dvr.m3u</button><button id="download-personal-lineup">دانلود personal-lineup.json</button><label>ورود علاقه‌مندی‌های قبلی <input id="import-favorites" type="file" accept=".json,application/json"></label></div></section>
<div class="two"><section class="panel"><h2>تغییرات کانال‌ها</h2><p class="muted tiny">تغییر آدرس همان کانال، اضافه/حذف شدن کانال نیست. کیفیت فقط وقتی قابل‌مقایسه باشد گزارش می‌شود.</p><div id="changes"></div></section><section class="panel"><h2>منابع ورودی</h2><div id="sources"></div></section><section class="panel"><h2>فراداده و راهنمای برنامه</h2><div id="metadata"></div><div id="guides"></div></section><section class="panel"><h2>نمونهٔ بررسی واقعی پخش</h2><div id="playback"></div></section></div>
<footer>گزارش ثابت · بدون بارگیری خودکار استریم (پیش‌نمایش پخش فقط با کلیک شما)؛ لوگوی ثالث فقط با انتخاب شما بارگیری می‌شود · جزئیات ماشینی: <a href="build_report.json">build_report.json</a> · گزارش متنی: <a href="build_stats.txt">build_stats.txt</a></footer>
</main><dialog id="detail"><h2 id="detail-title"></h2><dl id="detail-body"></dl><div class="dialog-actions"><button type="button" id="detail-preview">▶ پیش‌نمایش پخش</button><button type="button" id="detail-copy-url">کپی آدرس پخش</button><button type="button" id="detail-dl-m3u">دانلود فایل .m3u این شبکه</button><button type="button" id="close-detail">بستن</button></div></dialog>
<dialog id="player-dialog"><h2 id="player-title">پیش‌نمایش پخش</h2><video id="player-video" controls playsinline preload="none" style="width:100%;max-height:60vh;background:#000;border-radius:10px" aria-label="پخش کانال"></video><p id="player-status" class="tiny" role="status" aria-live="polite"></p><p class="muted tiny">پخش از میزبان خودِ کانال و فقط با درخواست شما انجام می‌شود؛ توقف یا بستن پنجره، بارگیری را قطع می‌کند. «سالم» بودن در گزارش، تضمین پخش نیست — محدودیت جغرافیایی، قطعی میزبان یا DRM ممکن است پخش را ناممکن کند. برای کانال‌های DRM پخش در مرورگر پشتیبانی نمی‌شود.</p><div class="dialog-actions"><button type="button" id="player-stop">توقف پخش</button><button type="button" id="close-player">بستن</button></div></dialog>
<dialog id="qr-dialog"><h2 id="qr-title">کد QR لینک پلی‌لیست</h2><div id="qr-box" class="qr-box"></div><p id="qr-url" class="ltr tiny muted"></p><div class="dialog-actions"><button type="button" id="qr-copy">کپی لینک</button><button type="button" id="close-qr">بستن</button></div></dialog>
<script id="report" type="application/json">__REPORT_JSON__</script>
<script>
'use strict';
const report=JSON.parse(document.getElementById('report').textContent);
const rows=report.channel_catalog||[], $=id=>document.getElementById(id);
function node(tag,text,cls){const el=document.createElement(tag);if(text!==undefined)el.textContent=String(text);if(cls)el.className=cls;return el}
function badge(text,cls){return node('span',text,'badge '+(cls||''))}
function date(value){if(!value)return 'نامشخص';const d=new Date(value);return Number.isNaN(d.getTime())?'نامشخص':d.toLocaleString('en-GB',{timeZone:'UTC'})+' UTC'}
function age(value){if(!value)return 'بررسی نشده';const seconds=(Date.now()-new Date(value))/1000;if(!Number.isFinite(seconds)||seconds<0)return 'نامشخص';if(seconds<3600)return Math.floor(seconds/60)+' دقیقه';if(seconds<86400)return Math.floor(seconds/3600)+' ساعت';return Math.floor(seconds/86400)+' روز'}
__QR_SCRIPT__
(() => {
  const btn=$('theme-toggle');
  const root=document.documentElement;
  const sysLight=()=>window.matchMedia&&window.matchMedia('(prefers-color-scheme: light)').matches;
  const current=()=>root.getAttribute('data-theme')||(sysLight()?'light':'dark');
  const paint=()=>{const t=current();btn.textContent=t==='light'?'☾ تم تیره':'☀ تم روشن'};
  btn.addEventListener('click',()=>{root.setAttribute('data-theme',current()==='light'?'dark':'light');paint()});
  paint();
})();
$('published').textContent=date(report.generated_at);
$('last-run').textContent=report.last_run?date(report.last_run.generated_at):'در این تصویر ثبت نشده';
$('site-notice').textContent=report.site&&report.site.offline?'پیش‌نمایش آفلاین از فایل موجود مخزن؛ هیچ لینک یا برنامه‌ای در این تصویر بررسی نشده و پلی‌لیست اصلی تغییر نکرده است.':report.site&&report.site.preview?'پیش‌نمایش آزمایشیِ نمونهٔ محدود؛ این صفحه انتشار یا جایگزینی پلی‌لیست اصلی نیست.':report.last_run?'آخرین وضعیت اجرا: '+report.last_run.status+' · انتشار خودکار صفحه پس از ساخت موفق؛ بدون نیاز به کامیت روزانهٔ گزارش.':'این فایل یک تصویر آفلاین است؛ برای اجرای جدیدتر گزارش Actions را بررسی کنید.';
if(report.site&&report.site.omitted_sensitive_streams)$('site-notice').textContent+=' لینک دارای اطلاعات حساس از دانلودهای عمومی این صفحه کنار گذاشته شده است.';
const cardItems=[[report.channels,'کانال موجود در این تصویر'],[report.checked_links,'درخواست بررسی‌شده در این اجرا'],[report.cached_links||0,'پاسخ سالم از کش'],[report.added||0,'کانال جدید'],[report.removed||0,'کانال حذف‌شده'],[report.recovered||0,'کانال بازیابی‌شده']];
if(report.cached_dead_links)cardItems.push([report.cached_dead_links,'بک‌آف کش (مرده/محدود)']);
if(report.epg&&report.epg.enabled){const epgTotal=Number(report.epg.as_of_channels)||Number(report.channels)||0,epgCovered=Number(report.epg.covered)||0,epgPercent=epgTotal?((100*epgCovered)/epgTotal).toFixed(1):'0.0';cardItems.push([epgCovered,report.epg.stale?'پوشش EPG آخرین اجرای کامل ('+epgTotal+' کانال، '+epgPercent+'٪)':'پوشش EPG ('+epgPercent+'٪)'])}
for(const [value,label] of cardItems){const card=node('div',undefined,'card');card.append(node('div',value,'number'),node('div',label,'label'));$('cards').append(card)}
function openQr(title,url){$('qr-title').textContent='QR · '+title;$('qr-url').textContent=url;const box=$('qr-box');box.replaceChildren();const svg=iptvQrSvg(url,220);if(svg)box.append(svg);else box.append(node('p','آدرس برای کد QR بسیار طولانی است؛ از دکمهٔ کپی لینک استفاده کنید.','muted tiny'));$('qr-copy').textContent='کپی لینک';if($('qr-dialog').showModal)$('qr-dialog').showModal()}
$('qr-copy').addEventListener('click',async()=>{try{await navigator.clipboard.writeText($('qr-url').textContent);$('qr-copy').textContent='کپی شد'}catch(e){$('qr-copy').textContent='کپی نشد'}});
$('close-qr').addEventListener('click',()=>{if($('qr-dialog').close)$('qr-dialog').close()});
if($('apk-qr-btn'))$('apk-qr-btn').addEventListener('click',()=>openQr('4Kings TV Android','https://github.com/4kings6114/IPTV/releases?q=Android&expanded=true'));
(() => {
  const tg=$('trend-grid');if(!tg)return;
  const h=report.health||{};
  const hItems=[['healthy','سالم','seg-good'],['restricted','محدود (403/451)','seg-warn'],['timeout','مهلت (timeout)','seg-warn'],['http_error','خطای HTTP','seg-bad'],['network_error','خطای شبکه','seg-bad'],['invalid','نامعتبر','seg-muted']];
  const hTotal=hItems.reduce((a,[k])=>a+(Number(h[k])||0),0);
  const hc=node('div',undefined,'trend-card');
  hc.append(node('strong','توزیع سلامت لینک‌ها'));
  if(hTotal>0){
    const bar=node('div',undefined,'stacked-bar'),leg=node('div',undefined,'legend');
    for(const [k,lbl,cls] of hItems){const v=Number(h[k])||0;if(!v)continue;const seg=node('div',undefined,'stacked-seg '+cls);seg.style.width=((100*v)/hTotal).toFixed(2)+'%';seg.title=lbl+': '+v;bar.append(seg);leg.append(node('span',lbl+': '+v+' ('+Math.round((100*v)/hTotal)+'٪)'))}
    hc.append(bar,leg);
  }else{hc.append(node('p','دادهٔ سلامت لینک در این تصویر ثبت نشده است.','muted tiny'))}
  tg.append(hc);
  const ec=node('div',undefined,'trend-card');
  ec.append(node('strong','پوشش راهنمای برنامه (EPG)'));
  const epgInfo=report.epg||{};
  if(epgInfo.enabled){
    const totalCh=Math.max(1,Number(epgInfo.as_of_channels)||Number(report.channels)||rows.length||1);
    const cov=Number(epgInfo.covered)||0,pct=Math.min(100,(100*cov)/totalCh);
    const bar=node('div',undefined,'stacked-bar'),seg=node('div',undefined,'stacked-seg seg-good');seg.style.width=pct.toFixed(1)+'%';bar.append(seg);
    const coverageLabel=epgInfo.stale?'آخرین اجرای کامل: ':'کل: ';
    ec.append(node('p',coverageLabel+cov+' از '+totalCh+' ('+pct.toFixed(1)+'٪)'+(epgInfo.stale?' · بررسی تازه نشده':''),'tiny muted'),bar);
    let faTot=Number(epgInfo.persian_total)||0,faCov=Number(epgInfo.persian_covered)||0;
    if(!faTot&&rows.length){for(const r of rows){const g=String(r.group||'');if(g.startsWith('فارسی')||g==='اخبار - فارسی'){faTot++;if(r.epg==='covered')faCov++}}}
    if(faTot>0){const fp=Math.min(100,(100*faCov)/faTot);const fb=node('div',undefined,'stacked-bar'),fs=node('div',undefined,'stacked-seg seg-good');fs.style.width=fp.toFixed(1)+'%';fb.append(fs);ec.append(node('p','فارسی: '+faCov+' از '+faTot+' ('+fp.toFixed(1)+'٪)','tiny muted'),fb)}
  }else{ec.append(node('p','EPG در این اجرا غیرفعال بوده است.','muted tiny'))}
  tg.append(ec);
  const pts=Array.isArray(report.trend_history)?report.trend_history.filter(p=>p&&typeof p.date==='string'):[];
  if(pts.length>=2){
    const sc=node('div',undefined,'trend-card');
    sc.append(node('strong','روند روزانه ('+pts.length+' روز)'));
    const ns='http://www.w3.org/2000/svg';
    const svg=document.createElementNS(ns,'svg');svg.setAttribute('viewBox','0 0 240 64');svg.setAttribute('class','sparkline');svg.setAttribute('role','img');svg.setAttribute('aria-label','روند کانال‌ها و پوشش EPG');
    const maxV=Math.max(1,...pts.map(p=>Math.max(Number(p.channels)||0,Number(p.epg_covered)||0)));
    const mkLine=(key,color)=>{const poly=document.createElementNS(ns,'polyline');poly.setAttribute('fill','none');poly.setAttribute('stroke',color);poly.setAttribute('stroke-width','2');poly.setAttribute('points',pts.map((p,i)=>((i/(pts.length-1))*232+4).toFixed(1)+','+(58-((Number(p[key])||0)/maxV)*50).toFixed(1)).join(' '));svg.appendChild(poly)};
    mkLine('channels','#77d9c1');mkLine('epg_covered','#f6cc7b');
    sc.append(svg,node('p','سبز: کانال‌ها ('+pts[0].channels+' → '+pts[pts.length-1].channels+') · زرد: EPG ('+pts[0].epg_covered+' → '+pts[pts.length-1].epg_covered+')','tiny muted'));
    tg.append(sc);
  }
})();
const downloads=[['playlist.m3u','همهٔ کانال‌ها'],['persian.m3u','فارسی'],['news.m3u','اخبار'],['music.m3u','موسیقی'],['sports.m3u','ورزش'],['gaming.m3u','گیمینگ و پوکر'],['movies.m3u','فیلم'],['kids.m3u','کودک'],['favorites.m3u','علاقه‌مندی‌ها']];
if(report.alternatives)downloads.push(['playlist-alternatives.m3u','اصلی + جایگزین دستی · '+report.alternatives.channels_with_alternative+' شبکه با لینک دوم']);
if(report.stable)downloads.push(['playlist-stable.m3u','پایدارترین · '+report.stable.channels+' شبکه با آپ‌تایم ≥'+(report.stable.uptime_min||90)+'٪']);
for(const [name,profile] of Object.entries((report.personalization||{}).profiles||{}))if(/^profile-[a-z0-9][a-z0-9-]{0,39}\\.m3u$/.test(profile.file))downloads.push([profile.file,name+' · '+profile.channels]);
function downloadLink(parent,file,label){const wrap=node('span',undefined,'dl-item');const a=node('a',label,'download');a.href=file;a.setAttribute('download',file);const copy=node('button','کپی لینک','tiny');copy.type='button';copy.addEventListener('click',async()=>{try{await navigator.clipboard.writeText(a.href);copy.textContent='کپی شد'}catch(e){copy.textContent='کپی نشد؛ روی لینک نگه دارید'}});const qr=node('button','QR','tiny');qr.type='button';qr.title='نمایش کد QR';qr.addEventListener('click',()=>openQr(label,a.href));wrap.append(a,copy,qr);parent.append(wrap)}
for(const [file,label] of downloads)downloadLink($('downloads'),file,label);
const compatible=(report.site||{}).compatible_playlists||[];
for(const [file,label] of [['playlist-compatible.m3u','اصلی · یک راهنمای EPG'],['playlist-alternatives-compatible.m3u','جایگزین‌ها · یک راهنمای EPG']])if(compatible.includes(file))downloadLink($('downloads'),file,label);
const simpleLists=(report.site||{}).simple_playlists||{};if(simpleLists['playlist-simple.m3u']){const n=simpleLists['playlist-simple.m3u'];downloadLink($('downloads'),'playlist-simple.m3u','نسخهٔ ساده · '+n.entries+' شبکه، '+n.omitted+' حذف‌شده')}
const extraFormats=(report.site||{}).extra_formats||{};
for(const [file,label] of [['playlist.m3u8','M3U8'],['playlist-en-groups.m3u','گروه‌های انگلیسی (LTR)'],['playlist-pipe.m3u','هدر Pipe (Kodi/اندروید)'],['playlist-dvr.m3u','DVR (Jellyfin/Plex/Emby)'],['lineup.json','lineup.json (HDHomeRun)'],['playlist.xspf','XSPF (VLC)'],['playlist-tvbox.txt','TVBox (#genre#)'],['channels.json','JSON سبک'],['channels.csv','CSV (Excel)']])if(extraFormats[file])downloadLink($('extra-downloads'),file,label+' · '+extraFormats[file]);
const personal=report.personalization||{};$('favorites').textContent='علاقه‌مندی‌های موجود: '+(personal.favorites||0)+' · شناسه‌های پیدا‌نشده: '+(personal.missing_favorites||[]).join('، ');
for(const key of ['group','country','language'])for(const value of [...new Set(rows.map(r=>r[key]).filter(Boolean))].sort()){const option=node('option',value);option.value=value;$(key).append(option)}
for(const value of [...new Set(rows.map(r=>r.protocol).filter(Boolean))].sort()){const option=node('option',value.toUpperCase());option.value=value;$('protocol').append(option)}
const healthLabels={healthy:'پاسخ معتبر',unchecked:'بررسی‌نشده',timeout:'مهلت تمام شد',restricted:'دسترسی محدود',http_error:'خطای HTTP',network_error:'خطای شبکه',invalid:'پاسخ نامعتبر'};
const epgLabels={covered:'برنامهٔ معتبر',missing_id:'شناسه پیدا نشد',no_id:'بدون شناسه',no_programmes:'بدون برنامه',stale:'منقضی',future:'فقط آیندهٔ دور',invalid:'نامعتبر',unchecked:'بررسی‌نشده'};
function nowNext(row){const now=Date.now(),entries=(row.programmes||[]).filter(p=>Number.isFinite(Date.parse(p.start))&&Number.isFinite(Date.parse(p.stop)));const current=entries.find(p=>Date.parse(p.start)<=now&&now<Date.parse(p.stop));const next=entries.find(p=>Date.parse(p.start)>now);return {current,next,now}}
function programme(row){const {current,next}=nowNext(row);return (current?'اکنون: '+current.title:'برنامهٔ فعلی موجود نیست')+(next?' · بعدی: '+next.title:'')}
const sensitiveParam=/(^|&)(token|auth|key|apikey|api_key|sig|signature|secret|password|pass|session|cookie|hdnts)=/i;
function isFirstPartyIcon(raw){if(/^icons\\/[a-z0-9._-]+\\.png$/i.test(raw))return true;try{const u=new URL(raw,window.location.href);if(u.origin===window.location.origin&&/\\/icons\\/[a-z0-9._-]+\\.png$/i.test(u.pathname))return true;return u.hostname==='4kings6114.github.io'&&/^\\/IPTV\\/icons\\/[a-z0-9._-]+\\.png$/i.test(u.pathname)}catch(e){return false}}
function logo(row){if(!row.logo)return null;const firstParty=isFirstPartyIcon(row.logo);if(!firstParty&&!$('show-logos').checked)return null;try{const u=new URL(row.logo,window.location.href);if(u.protocol!=='https:'||u.username||u.password||u.hash)return null;if(u.search&&sensitiveParam.test(u.search.slice(1)))return null;const img=node('img',undefined,'ch-logo');img.src=u.href;img.alt='';img.loading='lazy';img.referrerPolicy='no-referrer';img.width=28;img.height=28;return img}catch(e){return null}}
let activeDetailRow=null;
function singleChannelM3u(row){const safeName=String(row.name||'Channel').replace(/[\\r\\n]/g,' ');const id=String(row.identity||'').replace(/^id:/i,'').replace(/"/g,"'");const grp=String(row.group||'').replace(/"/g,"'");const chno=String(row.chno||'').replace(/"/g,"'");const parts=[];if(chno)parts.push('tvg-chno="'+chno+'"');if(id)parts.push('tvg-id="'+id+'"');if(grp)parts.push('group-title="'+grp+'"');return '#EXTM3U\\n#EXTINF:-1 '+(parts.length?parts.join(' '):'')+','+safeName+'\\n'+String(row.url||'')+'\\n'}
function details(row){activeDetailRow=row;$('detail-title').textContent=(row.chno?'#'+row.chno+' · ':'')+row.name;const body=$('detail-body');body.replaceChildren();const flags=[row.protocol?row.protocol.toUpperCase():'',row.drm?'DRM':'',row.vod?'VOD/پایان‌یافته':'',row.geo_blocked?'محدودیت جغرافیایی':'',row.not_24x7?'۲۴ساعته نیست':'',row.new?'تازه‌واردشده':''].filter(Boolean).join(' · ')||'نامشخص';for(const [label,value] of [['شماره کانال',row.chno||'—'],['شناسه',row.identity],['منبع',row.source],['آدرس پخش',row.url],['پروتکل / نوع',flags],['برنامه',programme(row)],['نتیجه',row.reason],['زمان بررسی',date(row.checked_at)],['نتیجه از کش',row.cached?'بله؛ بررسی تازه نیست':'خیر'],['بیت‌ریت',row.bitrate?(row.bitrate/1000)+' kbps · '+row.bitrate_source:'نامشخص؛ از کیفیت تصویر حدس زده نمی‌شود'],['پایداری مشاهدات',row.reliability?row.reliability.score+'/100 · '+row.reliability.observed_days+' روز مشاهده‌شده از ۳۰ روز':'هنوز دادهٔ کافی نیست']])body.append(node('dt',label),node('dd',value,'ltr'));const hasUrl=typeof row.url==='string'&&/^https?:\\/\\//i.test(row.url);const urlQuery=String(row.url||'').split('?')[1]||'';const previewable=hasUrl&&!row.drm&&!sensitiveParam.test(urlQuery);$('detail-preview').disabled=!previewable;$('detail-preview').textContent=row.drm?'پخش DRM در مرورگر ممکن نیست':'▶ پیش‌نمایش پخش';$('detail-copy-url').disabled=!hasUrl;$('detail-copy-url').textContent='کپی آدرس پخش';$('detail-dl-m3u').disabled=!hasUrl;if($('detail').showModal)$('detail').showModal()}
$('detail-copy-url').addEventListener('click',async()=>{if(!activeDetailRow||!activeDetailRow.url)return;try{await navigator.clipboard.writeText(activeDetailRow.url);$('detail-copy-url').textContent='کپی شد'}catch(e){$('detail-copy-url').textContent='کپی نشد'}});
$('detail-dl-m3u').addEventListener('click',()=>{if(!activeDetailRow||!activeDetailRow.url)return;const slug=String(activeDetailRow.name||'channel').toLowerCase().replace(/[^a-z0-9]+/g,'-').replace(/^-|-$/g,'')||'channel';triggerDownload(slug+'.m3u',singleChannelM3u(activeDetailRow),'audio/x-mpegurl')});
// --- Opt-in HLS playback preview (nothing loads until the user asks) ---
let hlsLoadPromise=null,previewHls=null,previewRow=null;
function loadHlsJs(){if(window.Hls)return Promise.resolve(window.Hls);if(hlsLoadPromise)return hlsLoadPromise;hlsLoadPromise=new Promise(resolve=>{const s=document.createElement('script');s.src='hls.min.js';s.async=true;const done=()=>{clearTimeout(timer);resolve(window.Hls||null)};const timer=setTimeout(done,8000);s.onload=done;s.onerror=done;document.head.append(s)});return hlsLoadPromise}
function playerStatus(text){$('player-status').textContent=text}
function stopPreview(){if(previewHls){try{previewHls.destroy()}catch(e){}previewHls=null}const v=$('player-video');try{v.pause();v.removeAttribute('src');v.load()}catch(e){}playerStatus('پخش متوقف شد.')}
function previewFailed(detail){stopPreview();playerStatus('پخش این کانال ممکن نشد'+(detail?' ('+detail+')':'')+' — محدودیت جغرافیایی، قطعی میزبان یا DRM؛ «سالم» بودن در گزارش تضمین پخش نیست.')}
function attachNative(url){const v=$('player-video');v.src=url;playerStatus('در حال بارگیری از میزبان کانال…');const p=v.play();if(p&&p.catch)p.catch(()=>{playerStatus('برای شروع پخش، دکمهٔ پخش ویدیو را بزنید.')})}
function startPreview(url){stopPreview();const video=$('player-video');video.onerror=()=>previewFailed('خطای ویدیو');const looksHls=/\\.m3u8(\\?|$)/i.test(url)||(previewRow&&previewRow.protocol==='hls');if(!looksHls){attachNative(url);return}const nativeHls=video.canPlayType&&video.canPlayType('application/vnd.apple.mpegurl');if(nativeHls){attachNative(url);return}playerStatus('در حال بارگیری پخش‌کنندهٔ داخلی صفحه…');loadHlsJs().then(Hls=>{if(!Hls||!Hls.isSupported()){if(video.canPlayType&&video.canPlayType('application/vnd.apple.mpegurl')){attachNative(url);return}previewFailed('مرورگر شما پخش HLS را پشتیبانی نمی‌کند');return}try{previewHls=new Hls({enableWorker:false,lowLatencyMode:false,maxBufferLength:20,maxMaxBufferLength:30,manifestLoadingMaxRetry:2,levelLoadingMaxRetry:2,fragLoadingMaxRetry:2});previewHls.on(Hls.Events.ERROR,(event,data)=>{if(data&&data.fatal)previewFailed('خطای پخش')});previewHls.on(Hls.Events.MANIFEST_PARSED,()=>{playerStatus('پخش در جریان است');const pr=video.play();if(pr&&pr.catch)pr.catch(()=>{playerStatus('برای شروع پخش، دکمهٔ پخش ویدیو را بزنید.')})});previewHls.loadSource(url);previewHls.attachMedia(video)}catch(e){previewFailed('راه‌اندازی پخش‌کننده')}})}
function openPreview(row){if(!row)return;const url=String(row.url||'');if(!/^https?:\\/\\//i.test(url))return;if(row.drm){$('player-title').textContent='پیش‌نمایش پخش · '+row.name;playerStatus('این کانال DRM دارد و پخش آن در مرورگر پشتیبانی نمی‌شود.');if($('player-dialog').showModal)$('player-dialog').showModal();return}previewRow=row;$('player-title').textContent='پیش‌نمایش پخش · '+(row.chno?'#'+row.chno+' · ':'')+row.name;playerStatus('در حال آماده‌سازی…');if($('player-dialog').showModal)$('player-dialog').showModal();startPreview(url)}
$('detail-preview').addEventListener('click',()=>openPreview(activeDetailRow));
$('player-stop').addEventListener('click',stopPreview);
$('close-player').addEventListener('click',()=>{stopPreview();if($('player-dialog').close)$('player-dialog').close()});
$('player-dialog').addEventListener('cancel',stopPreview);
__EDITOR_SCRIPT__
let page=0,filtered=[],size=100,sortKey='',sortDir=1;
function sortRows(list){if(!sortKey)return list;const cmp=(a,b)=>{if(sortKey==='chno'){const na=Number(a.chno)||999999,nb=Number(b.chno)||999999;return na-nb}if(sortKey==='resolution')return (a.resolution||0)-(b.resolution||0);if(sortKey==='checked_at')return (Date.parse(a.checked_at||0)||0)-(Date.parse(b.checked_at||0)||0);return String(a[sortKey]||'').localeCompare(String(b[sortKey]||''),'fa')};return [...list].sort((a,b)=>cmp(a,b)*sortDir)}
document.querySelectorAll('.sort-btn').forEach(btn=>{btn.addEventListener('click',()=>{const key=btn.dataset.sort;if(sortKey===key)sortDir=-sortDir;else{sortKey=key;sortDir=key==='resolution'||key==='checked_at'?-1:1}document.querySelectorAll('th').forEach(th=>th.removeAttribute('aria-sort'));btn.parentElement.setAttribute('aria-sort',sortDir===1?'ascending':'descending');page=0;draw()})});
function draw(){const query=$('search').value.trim().toLocaleLowerCase(),noDrm=$('filter-no-drm').checked,liveOnly=$('filter-live-only').checked,noGeo=$('filter-no-geo')&&$('filter-no-geo').checked;filtered=rows.filter(r=>{const h=$('health').value;return(!query||[r.name,r.identity,r.source,r.group,r.chno||''].join(' ').toLocaleLowerCase().includes(query))&&['group','country','language','protocol'].every(k=>!$(k).value||r[k]===$(k).value)&&(!noDrm||!r.drm)&&(!liveOnly||!r.vod)&&(!noGeo||!r.geo_blocked)&&(!h||(h==='cached'?r.cached:h==='unverified'?!['healthy','unchecked'].includes(r.status):h==='healthy'?r.status==='healthy'&&!r.cached:r.status===h))&&(!$('epg').value||($('epg').value==='covered'?r.epg==='covered':r.epg!=='covered'))});
const ordered=sortRows(filtered);
const max=Math.max(1,Math.ceil(ordered.length/size));page=Math.min(page,max-1);const body=$('channels');body.replaceChildren();
for(const row of ordered.slice(page*size,(page+1)*size)){const tr=node('tr');tr.append(node('td',row.chno||'—','tiny muted'));const name=node('td',undefined,'ch-cell');const button=node('button',row.name);button.addEventListener('click',()=>details(row));const picture=logo(row);if(picture)name.append(picture);name.append(favoriteButton(row),button,node('small',row.identity),node('small',programme(row)));tr.append(name,node('td',row.group),node('td',(row.country||'—')+' / '+(row.language||'—')),node('td',row.resolution?row.resolution+'p':'نامشخص'));const status=node('td');status.append(badge(row.cached?'سالم · کش':healthLabels[row.status]||row.status,row.status==='healthy'?(row.cached?'warn':'good'):'warn'));if(row.protocol)status.append(' ',badge(row.protocol.toUpperCase()));if(row.drm)status.append(' ',badge('DRM','warn'));if(row.vod)status.append(' ',badge('VOD'));if(row.geo_blocked)status.append(' ',badge('محدودیت جغرافیایی','warn'));if(row.not_24x7)status.append(' ',badge('۲۴ساعته نیست',''));if(row.new)status.append(' ',badge('جدید','good'));const epg=node('td');epg.append(badge(epgLabels[row.epg]||row.epg,row.epg==='covered'?'good':''));tr.append(status,node('td',age(row.checked_at)),epg);body.append(tr)}
if(!ordered.length){const td=node('td','کانالی با این فیلتر پیدا نشد.','empty');td.colSpan=8;const tr=node('tr');tr.append(td);body.append(tr)}$('count').textContent=ordered.length+' از '+rows.length+' کانال · برای جزئیات، کپی لینک یا دانلود .m3u تکی روی نام کانال بزنید.';$('page').textContent=(page+1)+' / '+max;$('prev').disabled=page===0;$('next').disabled=page>=max-1}
for(const key of ['search','group','country','language','protocol','health','epg','filter-no-drm','filter-no-geo','filter-live-only'])$(key).addEventListener(key==='search'?'input':'change',()=>{page=0;draw()});$('prev').addEventListener('click',()=>{page--;draw()});$('next').addEventListener('click',()=>{page++;draw()});$('close-detail').addEventListener('click',()=>$('detail').close());$('show-logos').addEventListener('change',draw);draw();
const india=report.indian_catalog||[];
if(india.length){if(simpleLists['indian/playlist-simple.m3u']){const n=simpleLists['indian/playlist-simple.m3u'];downloadLink($('indian-downloads'),'indian/playlist-simple.m3u','هندی ساده · '+n.entries+' شبکه، '+n.omitted+' حذف‌شده')}downloadLink($('indian-downloads'),'indian/playlist.m3u','پلی‌لیست هندی');if(report.site&&report.site.indian_alternatives)downloadLink($('indian-downloads'),'indian/playlist-alternatives.m3u','هندی با جایگزین دستی');if(report.site&&report.site.indian_guide_file)downloadLink($('indian-downloads'),report.site.indian_guide_file,'راهنمای EPG هندی (guide.xml.gz)');for(const [file,label] of [['indian/movies.m3u','فیلم هندی و بالیوود'],['indian/music.m3u','موسیقی هندی'],['indian/favorites.m3u','علاقه‌مندی‌های هندی']])if((report.site.indian_category_playlists||[]).includes(file))downloadLink($('indian-downloads'),file,label);if(report.site&&report.site.indian_epg_gaps_file)downloadLink($('indian-downloads'),report.site.indian_epg_gaps_file,'شناسه‌های هندی بدون EPG');for(const [file,label] of [['indian/playlist-compatible.m3u','هندی · یک راهنمای EPG'],['indian/playlist-alternatives-compatible.m3u','جایگزین هندی · یک راهنمای EPG']])if(compatible.includes(file))downloadLink($('indian-downloads'),file,label);for(const [file,label] of [['indian/playlist.m3u8','هندی M3U8'],['indian/playlist-en-groups.m3u','هندی · گروه انگلیسی (LTR)'],['indian/playlist-pipe.m3u','هندی Pipe'],['indian/playlist-dvr.m3u','هندی DVR (Jellyfin/Plex)'],['indian/lineup.json','هندی lineup.json'],['indian/playlist.xspf','هندی XSPF'],['indian/playlist-tvbox.txt','هندی TVBox'],['indian/channels.json','هندی JSON'],['indian/channels.csv','هندی CSV']])if(extraFormats[file])downloadLink($('indian-downloads'),file,label)}
const eastasia=report.eastasia_catalog||[];const eastasiaNames={kr:'کرهٔ جنوبی',tw:'تایوان',th:'تایلند',hk:'هنگ‌کنگ',cn:'چین',jp:'ژاپن',mn:'مغولستان'};
if(eastasia.length){const byCountry={};for(const r of eastasia){const c=r.country||'';byCountry[c]=(byCountry[c]||0)+1}const summary=Object.keys(byCountry).sort().map(c=>(eastasiaNames[c]||c||'نامشخص')+': '+byCountry[c]).join(' · ');downloadLink($('eastasia-downloads'),'eastasia/playlist.m3u','پلی‌لیست شرق آسیا · '+eastasia.length+' شبکه');const eal=(report.site&&report.site.eastasia_playlists)||[];if(eal.includes('eastasia/playlist-alternatives.m3u'))downloadLink($('eastasia-downloads'),'eastasia/playlist-alternatives.m3u','شرق آسیا با جایگزین دستی');if(eal.includes('eastasia/playlist-stable.m3u'))downloadLink($('eastasia-downloads'),'eastasia/playlist-stable.m3u','شرق آسیا · پایدارترین‌ها');if(eal.includes('eastasia/playlist-backup.m3u'))downloadLink($('eastasia-downloads'),'eastasia/playlist-backup.m3u','شرق آسیا · پشتیبان');if(report.site&&report.site.eastasia_guide_file)downloadLink($('eastasia-downloads'),report.site.eastasia_guide_file,'راهنمای EPG شرق آسیا (guide.xml.gz)');$('eastasia-count').textContent=eastasia.length+' شبکهٔ مستقل شرق آسیا — '+summary}else{$('eastasia-count').textContent='در این ساخت هنوز فهرست شرق آسیا منتشر نشده است.'}
function drawEastAsia(){const q=$('eastasia-search').value.trim().toLocaleLowerCase();const matches=eastasia.filter(r=>[r.name,r.group,r.identity,r.country].join(' ').toLocaleLowerCase().includes(q));$('eastasia-rows').replaceChildren();for(const row of matches.slice(0,200))$('eastasia-rows').append(node('p',row.name+' · '+row.group+' · '+(eastasiaNames[row.country]||row.country||'—')+' / '+(row.language||'—')+' · '+programme(row)));if(matches.length>200)$('eastasia-rows').append(node('p','نمایش به ۲۰۰ مورد محدود است؛ جست‌وجو را دقیق‌تر کنید.','muted tiny'))}$('eastasia-search').addEventListener('input',drawEastAsia);drawEastAsia();
function drawIndia(){const q=$('indian-search').value.trim().toLocaleLowerCase();const matches=india.filter(r=>[r.name,r.group,r.identity,r.country,r.language].join(' ').toLocaleLowerCase().includes(q));$('indian-count').textContent=matches.length+' از '+india.length+' شبکهٔ مستقل هندی';$('indian-rows').replaceChildren();for(const row of matches.slice(0,200))$('indian-rows').append(node('p',row.name+' · '+row.group+' · '+(row.country||'—')+' / '+(row.language||'—')+' · '+programme(row)));if(matches.length>200)$('indian-rows').append(node('p','نمایش به ۲۰۰ مورد محدود است؛ جست‌وجو را دقیق‌تر کنید.','muted tiny'))}$('indian-search').addEventListener('input',drawIndia);drawIndia();
const allGuideRows=[...rows,...india];
for(const value of [...new Set(allGuideRows.filter(r=>(r.programmes||[]).length).map(r=>r.group).filter(Boolean))].sort()){const o=node('option',value);o.value=value;$('guide-group').append(o)}
let guideLimit=24;
function hhmm(iso){const d=new Date(iso);return Number.isNaN(d.getTime())?'':String(d.getUTCHours()).padStart(2,'0')+':'+String(d.getUTCMinutes()).padStart(2,'0')}
function drawGuide(){const q=$('guide-search').value.trim().toLocaleLowerCase(),grp=$('guide-group').value,favOnly=$('guide-favs-only')&&$('guide-favs-only').checked;const active=[];for(const r of allGuideRows){if(favOnly&&typeof favoritesSet!=='undefined'&&!favoritesSet.has(r.identity))continue;const info=nowNext(r);if(!info.current&&!info.next)continue;if(grp&&r.group!==grp)continue;const hay=[r.name,r.group,r.chno?'#'+r.chno:'',info.current?info.current.title:'',info.next?info.next.title:''].join(' ').toLocaleLowerCase();if(q&&!hay.includes(q))continue;active.push({r,info})}const shown=Math.min(active.length,guideLimit);$('guide-count').textContent=active.length+' شبکه دارای برنامهٔ فعال (نمایش '+shown+' مورد)';const grid=$('guide-grid');grid.replaceChildren();const moreBtn=$('guide-more');if(!active.length){grid.append(node('p','برنامهٔ فعالی در این لحظه مطابق فیلتر شما ثبت نشده است.','muted tiny'));if(moreBtn)moreBtn.hidden=true;return}for(const {r,info} of active.slice(0,guideLimit)){const card=node('div',undefined,'guide-card');const title=node('strong',(r.chno?'#'+r.chno+' · ':'')+r.name);if(typeof r.url==='string'&&/^https?:\\/\\//i.test(r.url)&&!r.drm){const pb=node('button','▶','tiny');pb.type='button';pb.title='پیش‌نمایش پخش با درخواست شما';pb.setAttribute('aria-label','پیش‌نمایش پخش '+r.name);pb.addEventListener('click',()=>openPreview(r));title.append(' ',pb)}card.append(title,node('div',r.group||'—','muted tiny'));if(info.current){const st=Date.parse(info.current.start),en=Date.parse(info.current.stop),pct=en>st?Math.max(0,Math.min(100,Math.round(((info.now-st)/(en-st))*100))):0;const span=hhmm(info.current.start)&&hhmm(info.current.stop)?' ('+hhmm(info.current.start)+'–'+hhmm(info.current.stop)+' UTC)':'';card.append(node('p','▶ '+info.current.title+span));const bar=node('div',undefined,'prog-bar'),fill=node('div',undefined,'prog-fill');fill.style.width=pct+'%';bar.append(fill);card.append(bar)}if(info.next){const nt=hhmm(info.next.start)?' ('+hhmm(info.next.start)+' UTC)':'';card.append(node('p','⏭ بعدی: '+info.next.title+nt,'muted tiny'))}grid.append(card)}if(moreBtn){moreBtn.hidden=active.length<=guideLimit;moreBtn.textContent='نمایش بیشتر ('+(active.length-shown)+' باقی‌مانده)'}}$('guide-search').addEventListener('input',()=>{guideLimit=24;drawGuide()});$('guide-group').addEventListener('change',()=>{guideLimit=24;drawGuide()});if($('guide-favs-only'))$('guide-favs-only').addEventListener('change',()=>{guideLimit=24;drawGuide()});if($('guide-more'))$('guide-more').addEventListener('click',()=>{guideLimit+=24;drawGuide()});drawGuide();setInterval(()=>{draw();drawIndia();drawGuide()},60000);
const moves=report.category_changes||{};if(moves.routes&&moves.routes.length){const d=node('details'),summary=node('summary','جابه‌جایی دسته‌ها · '+moves.moved);d.append(summary);const list=node('ul');for(const route of moves.routes.slice(0,100))list.append(node('li',route.from+' → '+route.to+' · '+route.count));d.append(list);$('changes').append(d)}
const quarantine=report.quarantine||{};if(quarantine.pending&&quarantine.pending.length){const d=node('details'),summary=node('summary','در انتظار تأیید کانال‌های تازه · '+quarantine.pending.length);d.append(summary);d.append(node('p','کانال‌های تازه‌وارد پس از '+(quarantine.days||3)+' روز سلامت پیاپی منتشر می‌شوند.','tiny muted'));const list=node('ul');for(const q of quarantine.pending.slice(0,100))list.append(node('li',(q.name||'')+' · '+(q.days_left||0)+' روز تا انتشار'));d.append(list);$('changes').append(d)}
for(const [key,label] of [['added_channels','جدید'],['removed_channels','حذف‌شده'],['url_changes','تغییر آدرس یا هدر'],['quality_changes','تغییر کیفیت'],['name_changes','تغییر نام'],['epg_gained','برنامهٔ تازه پیدا شده'],['recovered_channels','بازیابی‌شده'],['returned_unverified_channels','بازگشت بدون بررسی تازهٔ سالم']]){const items=(report.changes||{})[key]||[];const d=node('details'),summary=node('summary',label+' · '+items.length);d.append(summary);const list=node('ul');for(const item of items.slice(0,200))list.append(node('li',item.name+(key==='quality_changes'?' · '+item.before+'p → '+item.after+'p':key==='name_changes'?' · '+item.before+' → '+item.after:'')+' · '+item.identity));if(items.length>200)list.append(node('li','موارد بیشتر در گزارش JSON موجود است.'));d.append(list);$('changes').append(d)}
const scoreByUrl=new Map((Array.isArray(report.source_scores)?report.source_scores:(report.source_scores&&Array.isArray(report.source_scores.items)?report.source_scores.items:[])).map(s=>[s.url,s]));
const recLabels={'keep':'نگه‌داری','watch':'نیازمند بررسی','prune-candidate':'نامزد حذف'};
for(const source of report.sources||[]){const d=node('details');const sc=scoreByUrl.get(source.url);const stText=source.status==='fresh'?'دریافت تازه':source.status==='cached'?'کش معتبر':'ناموفق';const sum=node('summary');sum.append(node('span',(sc&&sc.label?sc.label+' · ':'')+stText));if(sc){sum.append(' ',badge('امتیاز '+sc.score+'/100',sc.score>=70?'good':sc.score>=40?'warn':'bad'),' ',badge(recLabels[sc.recommendation]||sc.recommendation,sc.recommendation==='keep'?'good':sc.recommendation==='watch'?'warn':'bad'))}d.append(sum,node('p',source.url,'ltr tiny'));if(sc)d.append(node('p','کل: '+sc.parsed+' · سالم: '+sc.healthy+' · ناموفق: '+sc.failed+' · منتخب اصلی: '+sc.primary+' · منحصربه‌فرد سالم: '+sc.unique_healthy,'tiny muted'));if(source.error)d.append(node('p',source.error,'tiny muted'));$('sources').append(d)}
const meta=report.metadata||{};$('metadata').append(node('p','مطابقت با مرجع: '+(meta.matched||0)+' · بدون تطبیق: '+(meta.missing||0)+' · نام‌های مبهم: '+(meta.ambiguous||0)),node('p','تطبیق خودکار با شناسه انجام می‌شود؛ نام‌های مشابه حدس زده نمی‌شوند.','muted tiny'));
const epg=report.epg||{};$('guides').append(node('p',epg.enabled?(epg.stale?'آخرین بررسی کامل EPG: ':'پوشش EPG: ')+epg.covered+' · بدون برنامهٔ معتبر: '+epg.missing+(epg.stale?' · پلی‌لیست فعلی دوباره بررسی نشده':''):'اعتبارسنجی EPG غیرفعال است.'));for(const [key,label] of [['important_coverage','شبکه‌های مهم'],['important_persian_coverage','شبکه‌های مهم فارسی']]){const item=epg[key];if(item&&item.configured)$('guides').append(node('p',label+': '+item.covered+' از '+item.present+' حاضر · '+item.missing+' بدون برنامهٔ معتبر · '+item.absent+' غایب','tiny muted'))}if(report.site&&report.site.epg_gaps_file){ const gp=node('p',undefined,'tiny');const ga=node('a','فهرست شناسه‌های بدون برنامه (epg/gaps.json)');ga.href=report.site.epg_gaps_file;gp.append(ga);$('guides').append(gp)}for(const guide of epg.guides||[]){const d=node('details');d.append(node('summary',guide.status+' · '+guide.channels+' شناسه'),node('p',guide.url,'ltr tiny'),node('p',JSON.stringify(guide.coverage||{}),'ltr tiny'));if(guide.error)d.append(node('p',guide.error,'tiny muted'));$('guides').append(d)}
const pendingEpg=(epg.name_suggestions||[]).filter(s=>s&&s.id&&Array.isArray(s.candidates)&&s.candidates.length);
if(epg.enabled&&pendingEpg.length){const box=node('details');box.append(node('summary','پیشنهادهای EPG برای افزودن دستی · '+pendingEpg.length+' مورد'));box.append(node('p','برای هر کانال شناسهٔ درست را انتخاب کنید، سپس «دانلود epg_aliases.json» را بزنید و فایل دریافتی را جایگزین فایل مخزن کنید.','tiny muted'));const chosen=new Map();for(const s of pendingEpg){const row=node('div',undefined,'toolbar');const label=node('span',s.name+' → ','tiny');const sel=node('select');sel.setAttribute('aria-label','شناسهٔ EPG برای '+s.name);for(const c of s.candidates){const o=node('option',c);o.value=c;sel.append(o)}sel.addEventListener('change',()=>chosen.set(s.id,sel.value));chosen.set(s.id,s.candidates[0]);row.append(label,sel);box.append(row)}const btn=node('button','دانلود epg_aliases.json','tiny');btn.type='button';btn.addEventListener('click',()=>{const merged=Object.assign({},epg.aliases||{});for(const [id,target] of chosen)if(id&&target)merged[id]=target;triggerDownload('epg_aliases.json',JSON.stringify(merged,null,2)+'\\n','application/json')});box.append(btn);$('guides').append(box)}
const seg=report.segment_verification||{};if(seg.enabled)$('playback').append(node('p','راستی‌آزمایی سبک ۱ سگمنت (لینک‌های منتخب تازه): '+seg.checked+' بررسی · '+seg.healthy+' سالم · '+seg.failed+' ناموفق · '+seg.replaced+' جایگزینی','tiny muted'));
const play=report.playback||{};const pbAnomLabels={black:'صفحه سیاه',frozen:'تصویر فریز',silent:'بی‌صدا',no_audio:'بدون ترک صدا'};if(play.enabled){const ps=play.summary||{};const dec=typeof ps.decoded==='number'?ps.decoded:(play.samples||[]).filter(s=>s.status==='decoded').length;const to=typeof ps.timeout==='number'?ps.timeout:(play.samples||[]).filter(s=>s.status==='timeout').length;const fl=typeof ps.failed==='number'?ps.failed:(play.samples||[]).filter(s=>s.status==='failed').length;const sp=node('p',undefined,'muted');sp.append(node('span','نمونه‌های ffmpeg این اجرا: '+play.sampled+' / '+play.total_channels+' · '),badge(dec+' سالم','good'),' ',badge(to+' timeout',to?'warn':'good'),' ',badge(fl+' ناموفق',fl?'bad':'good'));for(const [k,lbl] of Object.entries(pbAnomLabels)){if(ps[k]>0)sp.append(' ',badge(ps[k]+' '+lbl,'warn'))}if(ps.repeated_issues>0)sp.append(' ',badge(ps.repeated_issues+' تکراری','bad'));$('playback').append(sp)}else{$('playback').append(node('p','بررسی اختیاری ffmpeg در این اجرا فعال نبوده است.','muted'))}for(const sample of play.samples||[]){const p=node('p');p.append(node('span',sample.name+' · '),badge(sample.status,sample.status==='decoded'?'good':sample.status==='failed'?'bad':'warn'));const specs=[];if(sample.resolution)specs.push(sample.resolution+'p');if(sample.fps)specs.push(sample.fps+'fps');if(Array.isArray(sample.codecs)&&sample.codecs.length)specs.push(sample.codecs.join('+'));if(sample.bitrate>=100000)specs.push((sample.bitrate/1000000).toFixed(1)+' Mbps');if(sample.hdr_or_10bit)specs.push('10-bit');if(sample.interlaced)specs.push('interlaced');if(sample.tv_compat==='universal')specs.push('TV ✓');else if(sample.tv_compat==='modern')specs.push('مدرن/HEVC');if(typeof sample.probe_ms==='number'&&sample.probe_ms>0)specs.push((sample.probe_ms/1000).toFixed(1)+'s');if(specs.length)p.append(' ',badge(specs.join(' · '),''));for(const a of sample.anomalies||[])p.append(' ',badge(pbAnomLabels[a]||a,'warn'));if(sample.repeated_issue)p.append(' ',badge('تکراری ×'+(sample.issue_streak||2),'bad'));if(sample.backup_status)p.append(' ',badge('بکاپ: '+sample.backup_status,sample.backup_status==='decoded'?'good':'warn'));$('playback').append(p,node('p',sample.reason,'tiny muted'))}$('playback').append(node('p','موفقیت چند ثانیه رمزگشایی فقط دربارهٔ همان نمونه و همان زمان است؛ کانال‌های دیگر، DRM، محدودیت جغرافیایی و کیفیت شبکهٔ شما را تأیید نمی‌کند.','tiny muted'));
</script></body></html>
"""
