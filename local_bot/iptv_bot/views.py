"""Persian menus and plain-text views; no HTML/Markdown interpretation."""

import re
import unicodedata
from datetime import datetime, timedelta, timezone
from urllib.parse import quote

from .config import ConfigurationError

LINKS = (
    ("📥 همهٔ کانال‌ها", "playlist.m3u"),
    ("🔁 اصلی + جایگزین دستی", "playlist-alternatives.m3u"),
    ("🔁 با جایگزین", "playlist-alternatives.m3u"),
    ("🇮🇷 فارسی", "persian.m3u"),
    ("🇮🇷 فارسی پاک (زنده)", "profile-persian-clean.m3u"),
    ("🇮🇷 فارسی HD (720p+)", "profile-persian-hd.m3u"),
    ("📺 تلویزیون هوشمند (Smart TV)", "profile-smart-tv.m3u"),
    ("📺 Smart TV", "profile-smart-tv.m3u"),
    ("🔒 سازگار Apple/TV (HTTPS+HLS)", "profile-https-hls.m3u"),
    ("⚽ ورزش HD (50/60fps)", "profile-sports-hd.m3u"),
    ("🎮 گیمینگ، Esports و پوکر", "gaming.m3u"),
    ("🎵 پک موزیک (HD/پاک)", "profile-music-pack.m3u"),
    ("🎬 سینما HD (720p+)", "profile-cinema-hd.m3u"),
    ("✨ 4K / Full HD (1080p+)", "profile-4k-fhd.m3u"),
    ("🌐 گروه‌های انگلیسی (LTR)", "playlist-en-groups.m3u"),
    ("🇮🇳 هندی", "indian/playlist.m3u"),
    ("🇮🇳 هندی + جایگزین دستی", "indian/playlist-alternatives.m3u"),
    ("📰 اخبار", "news.m3u"),
    ("🎵 موسیقی", "music.m3u"),
    ("⚽ ورزشی", "sports.m3u"),
    ("🎬 فیلم", "movies.m3u"),
    ("👶 کودک", "kids.m3u"),
    ("⭐ علاقه‌مندی‌های پروژه", "favorites.m3u"),
)
DOWNLOAD_ALIASES = {
    "all": "playlist.m3u",
    "main": "playlist.m3u",
    "alt": "playlist-alternatives.m3u",
    "alternatives": "playlist-alternatives.m3u",
    "fa": "persian.m3u",
    "persian": "persian.m3u",
    "persian-clean": "profile-persian-clean.m3u",
    "persian-hd": "profile-persian-hd.m3u",
    "fa-hd": "profile-persian-hd.m3u",
    "smart-tv": "profile-smart-tv.m3u",
    "smarttv": "profile-smart-tv.m3u",
    "tv": "profile-smart-tv.m3u",
    "https-hls": "profile-https-hls.m3u",
    "hls": "profile-https-hls.m3u",
    "low-bandwidth": "profile-low-bandwidth.m3u",
    "low": "profile-low-bandwidth.m3u",
    "fa-en": "profile-fa-en.m3u",
    "music-pack": "profile-music-pack.m3u",
    "cinema-hd": "profile-cinema-hd.m3u",
    "cinema": "profile-cinema-hd.m3u",
    "sports-hd": "profile-sports-hd.m3u",
    "sport-hd": "profile-sports-hd.m3u",
    "gaming": "gaming.m3u",
    "esports": "gaming.m3u",
    "poker": "gaming.m3u",
    "gaming-poker": "profile-gaming-poker.m3u",
    "4k-fhd": "profile-4k-fhd.m3u",
    "fhd": "profile-4k-fhd.m3u",
    "4k": "profile-4k-fhd.m3u",
    "music": "music.m3u",
    "movies": "movies.m3u",
    "news": "news.m3u",
    "sports": "sports.m3u",
    "sport": "sports.m3u",
    "kids": "kids.m3u",
    "favorites": "favorites.m3u",
    "fav": "favorites.m3u",
    "indian": "indian/playlist.m3u",
    "in": "indian/playlist.m3u",
    "indian-alt": "indian/playlist-alternatives.m3u",
    "en-groups": "playlist-en-groups.m3u",
    "ltr": "playlist-en-groups.m3u",
    "en": "playlist-en-groups.m3u",
    "indian-en": "indian/playlist-en-groups.m3u",
    "dvr": "playlist-dvr.m3u",
    "jellyfin": "playlist-dvr.m3u",
    "plex": "playlist-dvr.m3u",
    "lineup": "lineup.json",
    "hdhr": "lineup.json",
    "indian-dvr": "indian/playlist-dvr.m3u",
    "indian-lineup": "indian/lineup.json",
}

# Iran abolished DST in 2022; Tehran is a fixed UTC+03:30 all year.
TEHRAN_TZ = timezone(timedelta(hours=3, minutes=30))

NOW_FILTERS = (
    ("all", "همه", ""),
    ("fa", "🇮🇷 فارسی", "فارسی"),
    ("mov", "🎬 فیلم", "فیلم"),
    ("mus", "🎵 موزیک", "موزیک"),
    ("sport", "⚽ ورزش", "ورزش"),
    ("game", "🎮 گیم/پوکر", "گیمینگ"),
    ("news", "📰 خبر", "اخبار"),
)


def get_inline_keyboard():
    return {
        "inline_keyboard": [
            [
                {"text": "📺 Smart TV", "callback_data": "get:smart-tv"},
                {"text": "🇮🇷 فارسی", "callback_data": "get:persian"},
            ],
            [
                {"text": "🇮🇷 فارسی پاک", "callback_data": "get:persian-clean"},
                {"text": "⭐ علاقه‌مندی‌ها", "callback_data": "get:favorites"},
            ],
            [
                {"text": "🇮🇷 فارسی HD", "callback_data": "get:persian-hd"},
                {"text": "⚽ ورزش HD", "callback_data": "get:sports-hd"},
            ],
            [
                {"text": "🎮 گیمینگ و پوکر", "callback_data": "get:gaming"},
                {"text": "🌐 گروه انگلیسی (LTR)", "callback_data": "get:en-groups"},
            ],
            [
                {"text": "🎵 پک موزیک", "callback_data": "get:music-pack"},
                {"text": "🎬 سینما HD", "callback_data": "get:cinema-hd"},
            ],
            [
                {"text": "✨ 4K / FHD", "callback_data": "get:4k-fhd"},
                {"text": "🔒 HTTPS+HLS", "callback_data": "get:https-hls"},
            ],
            [
                {"text": "📱 کم‌حجم", "callback_data": "get:low-bandwidth"},
                {"text": "🇮🇳 هندی", "callback_data": "get:indian"},
            ],
            [
                {"text": "🧩 DVR (Plex/Jellyfin)", "callback_data": "get:dvr"},
                {"text": "📡 lineup.json", "callback_data": "get:lineup"},
            ],
            [
                {"text": "📥 کل پلی‌لیست", "callback_data": "get:all"},
                {"text": "🔁 با جایگزین", "callback_data": "get:alt"},
            ],
        ]
    }
MENU = {
    "keyboard": [
        ["📥 همه لینک‌ها", "🔎 جستجو"],
        ["📲 دانلود (اندروید/ویندوز/m3u)", "📄 آخرین m3u"],
        ["🇮🇷 فارسی", "📺 Smart TV"],
        ["📰 اخبار", "🎵 موسیقی"],
        ["⚽ ورزشی", "🎬 فیلم"],
        ["👶 کودک", "🇮🇳 هندی"],
        ["📺 الآن در پخش", "📅 برنامهٔ امروز", "🎲 شبکه تصادفی"],
        ["⭐ علاقه‌مندی‌ها", "🚨 هشدارها"],
        ["🔄 آخرین تغییرات", "📈 روند", "🫀 پایداری"],
        ["📊 آمار", "✅ وضعیت ساخت", "🗓 گزارش هفتگی"],
        ["📺 گزارش EPG", "🩺 سلامت لینک‌ها"],
        ["📶 پروفایل‌ها", "🔁 با جایگزین"],
        ["📦 آخرین نسخه", "🗄 آرشیو"],
        ["🌐 داشبورد", "⚙️ تنظیمات", "❓ راهنما"],
    ],
    "resize_keyboard": True,
    "is_persistent": True,
}


def clean(value, length=160):
    return "".join(c for c in str(value) if unicodedata.category(c) != "Cc")[:length]


def normalized(value):
    value = unicodedata.normalize("NFKC", value).casefold().translate(str.maketrans("يك", "یک"))
    return " ".join("".join(c for c in value if not unicodedata.combining(c)).split())


def raw_url(config, filename):
    return f"https://raw.githubusercontent.com/{config.repository}/{quote(config.branch, safe='/')}/{filename}"


def archive_name(report):
    """Best-effort dated archive path for the report's publication time, or None."""
    raw = report.get("generated_at") if isinstance(report, dict) else None
    if not raw:
        return None
    try:
        dt = datetime.fromisoformat(str(raw).replace("Z", "+00:00"))
    except ValueError:
        return None
    return f"archive/playlist-{dt.strftime('%Y%m%d-%H%M')}.m3u"


def format_time(raw):
    """Compact readable UTC timestamp, e.g. 2026-12-23 09:43 UTC."""
    if not raw:
        return "نامشخص"
    try:
        dt = datetime.fromisoformat(str(raw).replace("Z", "+00:00"))
    except ValueError:
        return clean(raw, 40) or "نامشخص"
    if dt.tzinfo is not None:
        dt = dt.astimezone(timezone.utc)
    return dt.strftime("%Y-%m-%d %H:%M UTC")


def _alternatives_count(report):
    """Manual-alternative channel count, normalized from int or report dict."""
    alt = report.get("alternatives", 0) if isinstance(report, dict) else 0
    if isinstance(alt, dict):
        alt = alt.get("channels_with_alternative", 0)
    return alt if type(alt) is int and alt >= 0 else 0


def version_view(config, report, sha):
    """Human-readable data-version card: when published, how many channels, archive, commit."""
    lines = ["📦 آخرین نسخهٔ داده"]
    lines.append(f"زمان انتشار: {format_time(report.get('generated_at'))}")
    lines.append(f"شبکه‌ها: {report.get('channels', '؟')}")
    archive = archive_name(report)
    if archive:
        lines.append(f"فایل آرشیو: {archive}")
        lines.append(raw_url(config, archive))
    short = (sha or "")[:7]
    if short:
        lines.append(f"شناسه انتشار (commit): {short}")
        lines.append(f"https://github.com/{config.repository}/commit/{sha}")
    lines.append("")
    lines.append("پلی‌لیست اصلی:")
    lines.append(raw_url(config, "playlist.m3u"))
    return "\n".join(lines)


def archive_view(config, report, sha):
    """The dated archive snapshot for the current publication plus its raw link."""
    lines = ["🗄 آرشیو نسخه‌های تاریخ‌دار پلی‌لیست"]
    archive = archive_name(report)
    if archive:
        lines.append(f"جدیدترین نسخه آرشیو: {archive}")
        lines.append(raw_url(config, archive))
        lines.append("۳۰ نسخهٔ آخر (به‌وقت UTC) نگه داشته می‌شوند.")
    else:
        lines.append("آرشیو در دسترس نیست.")
    lines.append("")
    lines.append(raw_url(config, "playlist.m3u"))
    return "\n".join(lines)


def _release_asset(config, tag, asset):
    return f"https://github.com/{config.repository}/releases/download/{tag}/{quote(asset)}"


# Fallback assets used only when the live Releases lookup is unavailable.
_FALLBACK_ANDROID = ("v0.6.1", "4kings-tv-0.6.1-universal.apk")
_FALLBACK_WINDOWS = ("desktop-v1.15.2", "4KingsTV-Desktop-1.15.2-Setup.exe")


def _version_label(tag):
    return (tag or "").removeprefix("desktop-").removeprefix("v") or (tag or "")


def _asset_entry(releases, key, fallback):
    """Live {"tag","asset"} pair when present and well-formed, else the fallback."""
    item = releases.get(key) if isinstance(releases, dict) else None
    tag = item.get("tag") if isinstance(item, dict) else None
    asset = item.get("asset") if isinstance(item, dict) else None
    if isinstance(tag, str) and isinstance(asset, str) and tag and asset:
        return tag, asset
    return fallback


def downloads_view(config, report, sha, releases=None):
    """Direct download links for the latest Android app, Windows software, and the M3U playlist.

    `releases` may carry live {"android"/"windows": {"tag","asset"}} data from the
    GitHub Releases API; without it, built-in fallbacks keep every link working.
    """
    page = f"https://github.com/{config.repository}/releases"
    android_tag, android_apk = _asset_entry(releases, "android", _FALLBACK_ANDROID)
    windows_tag, windows_setup = _asset_entry(releases, "windows", _FALLBACK_WINDOWS)
    lines = ["📲 دانلودها — آخرین نسخه‌ها"]
    lines.append(f"🤖 اندروید (APK نسخه {_version_label(android_tag)}):")
    lines.append(_release_asset(config, android_tag, android_apk))
    lines.append(f"💻 ویندوز / دسکتاپ (نسخه {_version_label(windows_tag)}):")
    lines.append(_release_asset(config, windows_tag, windows_setup))
    lines.append(f"📦 سایر معماری‌ها و نسخه‌ها: {page}")
    channels = report.get("channels") if isinstance(report, dict) else None
    lines.append("")
    lines.append("📄 آخرین فایل پلی‌لیست (M3U)" + (f" — {channels} شبکه" if channels else "") + ":")
    lines.append(raw_url(config, "playlist.m3u"))
    archive = archive_name(report) if isinstance(report, dict) else None
    if archive:
        lines.append("")
        lines.append("🗄 نسخهٔ آرشیو تاریخ‌دار (اختیاری):")
        lines.append(raw_url(config, archive))
    return "\n".join(lines)


def dashboard_url(config):
    owner, repo = config.repository.split("/")
    return f"https://{owner}.github.io/{repo}/"


_PAGES_ONLY_FILES = ("playlist-dvr.m3u", "playlist-en-groups.m3u", "lineup.json")


def public_file_url(config, filename):
    if filename.endswith(_PAGES_ONLY_FILES):
        return dashboard_url(config).rstrip("/") + "/" + filename
    return raw_url(config, filename)


def links_text(config):
    parts = ["📥 پلی‌لیست‌های پروژه"]
    for title, filename in LINKS:
        parts.extend(("", title, public_file_url(config, filename)))
    parts.extend(
        (
            "",
            "نسخهٔ قبلی پلی‌لیست اصلی؛ لینک جایگزین یک شبکه نیست:",
            raw_url(config, "playlist-backup.m3u"),
            "",
            "اگر لینک اصلی پخش نشد، در نسخهٔ دولینکی ورودی [جایگزین] را دستی انتخاب کنید.",
        )
    )
    return "\n".join(parts)


def compact_report(data):
    """Persist only UI data, never the large editor manifest or stream URLs."""
    try:
        return _compact_report(data)
    except (AttributeError, KeyError, TypeError, ValueError):
        raise ConfigurationError(
            "Published report has invalid fields; previous snapshot preserved."
        ) from None


def _compact_report(data):
    if (
        not isinstance(data, dict)
        or type(data.get("channels")) is not int
        or not 0 < data["channels"] <= 50000
        or not isinstance(data.get("channel_catalog"), list)
        or len(data["channel_catalog"]) > 50000
    ):
        raise ConfigurationError(
            "Published report is missing/invalid; previous snapshot preserved."
        )
    result = {"channels": data["channels"], "generated_at": clean(data.get("generated_at", ""))}
    for key in (
        "added",
        "removed",
        "changed_urls",
        "upgraded",
        "downgraded",
        "recovered",
        "retained_unverified",
        "checked_links",
        "cached_links",
        "cached_dead_links",
        "unavailable_count",
    ):
        value = data.get(key, 0)
        result[key] = value if type(value) is int and value >= 0 else 0
    raw_sources = data.get("sources")
    if isinstance(raw_sources, dict):
        result["sources"] = {
            key: raw_sources[key]
            if type(raw_sources.get(key)) is int and raw_sources[key] >= 0
            else 0
            for key in ("total", "fresh", "cached", "failed")
        }
    raw_health = data.get("health")
    if isinstance(raw_health, dict):
        result["health"] = {
            clean(key, 40): value
            for key, value in raw_health.items()
            if type(value) is int and value >= 0
        }
    raw_watched = data.get("watched_failures")
    if isinstance(raw_watched, list):
        result["watched_failures"] = [
            {
                key: clean(item.get(key, ""), 120)
                for key in ("identity", "name", "status", "reason")
            }
            for item in raw_watched[:100]
            if isinstance(item, dict)
        ]
    raw_seg = data.get("segment_verification")
    if isinstance(raw_seg, dict) and raw_seg.get("enabled") is True:
        result["segment_verification"] = {
            "enabled": True,
            **{
                key: raw_seg[key]
                if type(raw_seg.get(key)) is int and raw_seg[key] >= 0
                else 0
                for key in ("checked", "healthy", "failed", "replaced")
            },
        }
    raw_epg = data.get("epg")
    if isinstance(raw_epg, dict) and raw_epg.get("enabled") is True:
        epg_out = {
            "enabled": True,
            **{
                key: raw_epg[key]
                if type(raw_epg.get(key)) is int and raw_epg[key] >= 0
                else 0
                for key in (
                    "covered",
                    "missing",
                    "no_id",
                    "missing_id",
                    "rewritten_ids",
                    "persian_covered",
                    "persian_total",
                    "guides_total",
                    "guides_fresh",
                    "guides_cached",
                    "guides_failed",
                )
            },
        }
        mbc = raw_epg.get("missing_by_country")
        if isinstance(mbc, dict):
            epg_out["missing_by_country"] = {
                clean(k, 16): v
                for k, v in list(mbc.items())[:20]
                if type(v) is int and v >= 0
            }
        mbg = raw_epg.get("missing_by_group")
        if isinstance(mbg, dict):
            epg_out["missing_by_group"] = {
                clean(k, 80): v
                for k, v in list(mbg.items())[:15]
                if type(v) is int and v >= 0
            }
        result["epg"] = epg_out
    raw_removed = data.get("watched_removed")
    if isinstance(raw_removed, list):
        result["watched_removed"] = [
            {key: clean(item.get(key, ""), 120) for key in ("identity", "name")}
            for item in raw_removed[:50]
            if isinstance(item, dict)
        ]
    raw_repair = data.get("watched_repair")
    if isinstance(raw_repair, dict):
        still = raw_repair.get("still_missing")
        result["watched_repair"] = {
            "enabled": raw_repair.get("enabled") is True,
            "repaired_count": raw_repair.get("repaired_count", 0)
            if type(raw_repair.get("repaired_count")) is int
            else 0,
            "still_missing": [
                {key: clean(item.get(key, ""), 120) for key in ("identity", "name")}
                for item in (still if isinstance(still, list) else [])[:50]
                if isinstance(item, dict)
            ],
        }
    raw_pb = data.get("playback")
    if isinstance(raw_pb, dict) and raw_pb.get("enabled") is True:
        raw_sum = raw_pb.get("summary") if isinstance(raw_pb.get("summary"), dict) else {}
        pb_sum = {
            k: raw_sum[k] if type(raw_sum.get(k)) is int and raw_sum[k] >= 0 else 0
            for k in (
                "decoded",
                "timeout",
                "failed",
                "unavailable",
                "black",
                "frozen",
                "silent",
                "no_audio",
                "repeated_issues",
            )
        }
        pb_issues = []
        for item in (raw_pb.get("issues") or [])[:30]:
            if not isinstance(item, dict):
                continue
            row_out = {
                "identity": clean(item.get("identity", ""), 100),
                "name": clean(item.get("name", ""), 100),
                "status": clean(item.get("status", ""), 24),
            }
            if isinstance(item.get("anomalies"), list):
                row_out["anomalies"] = [
                    clean(a, 24) for a in item["anomalies"][:6] if isinstance(a, str)
                ]
            if type(item.get("issue_streak")) is int and item["issue_streak"] > 0:
                row_out["issue_streak"] = item["issue_streak"]
            if item.get("repeated_issue") is True:
                row_out["repeated_issue"] = True
            if isinstance(item.get("backup_status"), str) and item["backup_status"]:
                row_out["backup_status"] = clean(item["backup_status"], 24)
            pb_issues.append(row_out)
        result["playback"] = {
            "enabled": True,
            "sampled": raw_pb["sampled"]
            if type(raw_pb.get("sampled")) is int and raw_pb["sampled"] >= 0
            else 0,
            "total_channels": raw_pb["total_channels"]
            if type(raw_pb.get("total_channels")) is int and raw_pb["total_channels"] >= 0
            else 0,
            "summary": pb_sum,
            "issues": pb_issues,
        }
    result["channel_catalog"] = [
        {
            key: clean(row.get(key, ""), 200)
            for key in ("name", "group", "identity", "status", "language")
        }
        for row in data["channel_catalog"]
        if isinstance(row, dict)
    ]
    result["groups"] = {
        clean(key): value
        for key, value in data.get("groups", {}).items()
        if type(value) is int and value >= 0
    }
    alt = data.get("alternatives", {})
    count = alt.get("channels_with_alternative", 0) if isinstance(alt, dict) else 0
    result["alternatives"] = count if type(count) is int and count >= 0 else 0
    result["profiles"] = {
        name: {"file": item["file"], "channels": item.get("channels", 0)}
        for name, item in data.get("personalization", {}).get("profiles", {}).items()
        if isinstance(item, dict)
        and isinstance(item.get("file"), str)
        and re.fullmatch(r"profile-[a-z0-9][a-z0-9-]{0,39}\.m3u", item["file"])
    }
    result["changes"] = {}
    full_change_keys = {"added_channels", "removed_channels", "recovered_channels"}
    for key in (
        "added_channels",
        "removed_channels",
        "url_changes",
        "quality_changes",
        "recovered_channels",
    ):
        raw_items = data.get("changes", {}).get(key, [])
        if not isinstance(raw_items, list):
            result["changes"][key] = []
            continue
        selected = raw_items[:50000] if key in full_change_keys else raw_items[:30]
        result["changes"][key] = [
            name
            for item in selected
            if isinstance(item, dict)
            for name in (clean(item.get("name", "")),)
            if name
        ]
    return result


INLINE_CHANGES_LIMIT = 300
_FULL_CHANGE_SECTIONS = (
    ("added_channels", "added", "➕ شبکه‌های اضافه‌شده"),
    ("recovered_channels", "recovered", "♻️ شبکه‌های بازیابی‌شده"),
    ("removed_channels", "removed", "➖ شبکه‌های حذف‌شده"),
)


def total_listed_changes(report):
    changes = report.get("changes", {}) if isinstance(report, dict) else {}
    if not isinstance(changes, dict):
        return 0
    return sum(
        len(changes.get(key, []))
        for key, _, _ in _FULL_CHANGE_SECTIONS
        if isinstance(changes.get(key, []), list)
    )


def channel_changes_lines(report):
    changes = report.get("changes", {}) if isinstance(report, dict) else {}
    if not isinstance(changes, dict):
        return []
    lines = []
    for key, count_key, label in _FULL_CHANGE_SECTIONS:
        raw = changes.get(key, [])
        names = [clean(n) for n in raw if isinstance(n, str) and clean(n)] if isinstance(raw, list) else []
        reported_total = report.get(count_key, 0)
        if type(reported_total) is not int or reported_total < len(names):
            reported_total = len(names)
        if not names:
            continue
        lines.append("")
        lines.append(f"{label} ({reported_total}):")
        lines.extend(f"• {name}" for name in names)
        if reported_total > len(names):
            lines.append(
                f"… و {reported_total - len(names)} مورد دیگر (در خلاصهٔ این انتشار قدیمی فقط {len(names)} نام ثبت شده بود)."
            )
    return lines


def changes_document_text(report, sha):
    header = [
        "فهرست کامل شبکه‌های اضافه‌شده، بازیابی‌شده و حذف‌شده",
        f"زمان گزارش: {report.get('generated_at', 'نامشخص')}",
        f"انتشار: {sha or 'نامشخص'}",
        f"اضافه: {report.get('added', 0)} | بازیابی: {report.get('recovered', 0)} | حذف: {report.get('removed', 0)}",
    ]
    body = channel_changes_lines(report)
    if not body:
        body = ["", "تغییری در لیست شبکه‌ها ثبت نشده است."]
    return "\n".join(header + body) + "\n"


def _playback_line(report):
    pb = report.get("playback")
    if not isinstance(pb, dict) or not pb.get("enabled"):
        return ""
    ps = pb.get("summary") if isinstance(pb.get("summary"), dict) else {}
    line = (
        f"تست واقعی ffmpeg: {ps.get('decoded', 0)}/{pb.get('sampled', 0)} سالم"
        f" | timeout: {ps.get('timeout', 0)} | ناموفق: {ps.get('failed', 0)}"
    )
    anoms = [
        f"{lbl}: {ps.get(k, 0)}"
        for k, lbl in (
            ("black", "سیاه"),
            ("frozen", "فریز"),
            ("silent", "بی‌صدا"),
            ("no_audio", "بدون صدا"),
        )
        if ps.get(k, 0)
    ]
    if anoms:
        line += " | هشدار (" + "، ".join(anoms) + ")"
    return line


def summary(config, report, sha, initial=False, *, include_all_changes=True):
    title = "📌 آخرین تصویر منتشرشده (شروع پایش محلی)" if initial else "✅ انتشار جدید پلی‌لیست"
    lines = [
        title,
        f"زمان گزارش: {format_time(report.get('generated_at'))}",
        f"📦 نسخه داده: {archive_name(report) or 'نامشخص'} · rev {(sha or '')[:7]}",
        f"شبکه‌ها: {report['channels']} | دارای جایگزین: {_alternatives_count(report)}",
        f"اضافه: {report.get('added', 0)} | حذف: {report.get('removed', 0)}",
        f"تغییر آدرس: {report.get('changed_urls', 0)} | بازیابی: {report.get('recovered', 0)}",
        f"کیفیت بهتر/کمتر: {report.get('upgraded', 0)}/{report.get('downgraded', 0)}",
        f"نگه‌داری موقت بدون تأیید سلامت: {report.get('retained_unverified', 0)}",
    ]
    if report.get("checked_links") or report.get("cached_links") or report.get("cached_dead_links"):
        lines.append(
            f"تست‌شده: {report.get('checked_links', 0)}"
            f" | کش سالم: {report.get('cached_links', 0)}"
            f" | بک‌آف کش: {report.get('cached_dead_links', 0)}"
        )
    if report.get("unavailable_count"):
        lines.append(f"لینک‌های ناموفق: {report['unavailable_count']}")
    epg = report.get("epg")
    if isinstance(epg, dict) and epg.get("enabled"):
        total = report.get("channels", 0) or 0
        covered = epg.get("covered", 0) or 0
        pct = f" ({100.0 * covered / total:.1f}%)" if total else ""
        lines.append(
            f"پوشش EPG: {covered}/{total}{pct} | بدون EPG: {epg.get('missing', 0)}"
            f" | بازنویسی ID: {epg.get('rewritten_ids', 0)}"
        )
    sources = report.get("sources")
    if isinstance(sources, dict) and sources.get("total"):
        lines.append(
            f"منابع: {sources.get('fresh', 0)} تازه / {sources.get('cached', 0)} کش"
            f" / {sources.get('failed', 0)} ناموفق (کل: {sources['total']})"
        )
    pb_line = _playback_line(report)
    if pb_line:
        lines.append(pb_line)
    if include_all_changes:
        lines.extend(channel_changes_lines(report))
    else:
        total_changes = total_listed_changes(report)
        if total_changes:
            lines.append("")
            lines.append(
                f"📎 به‌دلیل تعداد زیاد تغییرات ({total_changes} شبکه)، فهرست کامل شبکه‌های اضافه‌شده، بازیابی‌شده و حذف‌شده در فایل متنی ضمیمه ارسال شد."
            )
    lines.extend(
        (
            "",
            "اصلی:",
            raw_url(config, "playlist.m3u"),
            "",
            "اصلی + جایگزین دستی:",
            raw_url(config, "playlist-alternatives.m3u"),
            "",
            "مرجع همین انتشار:",
            f"https://github.com/{config.repository}/commit/{sha}",
            "این آمار همان انتشار است؛ تضمین پخش لحظه‌ای در شبکهٔ شما نیست.",
        )
    )
    return "\n".join(lines)


def update_summary(config, report, sha, initial=False):
    """Compact publication notification: what changed, when, and where to get it.

    Deliberately short; full statistics live in /stats and the complete
    added/recovered/removed lists in /changes.
    """
    title = "📌 شروع پایش — آخرین انتشار" if initial else "✅ پلی‌لیست به‌روز شد"
    data = report if isinstance(report, dict) else {}
    rev = (sha or "")[:7] or "—"
    lines = [
        title,
        f"🕒 {format_time(data.get('generated_at'))} · rev {rev}",
        f"📺 {data.get('channels', '؟')} شبکه",
    ]
    changes = []
    for key, emoji in (
        ("added", "➕"),
        ("removed", "➖"),
        ("changed_urls", "🔗"),
        ("recovered", "♻️"),
    ):
        value = data.get(key, 0)
        if type(value) is int and value > 0:
            changes.append(f"{emoji}{value}")
    lines.append("تغییرات: " + (" ".join(changes) if changes else "بدون تغییر"))
    lines.append("")
    lines.append("📥 " + raw_url(config, "playlist.m3u"))
    archive = archive_name(data)
    if archive:
        lines.append(f"🗄 آرشیو: {archive.rsplit('/', 1)[-1]}")
    lines.append("")
    lines.append("جزئیات: /stats · /changes · /health · /version")
    return "\n".join(lines)


def changes_view(config, report, sha, *, include_all_changes=True):
    """Full added/recovered/removed channel lists for the last publication."""
    data = report if isinstance(report, dict) else {}
    rev = (sha or "")[:7] or "—"
    lines = [
        "🔄 آخرین تغییرات انتشار",
        f"🕒 {format_time(data.get('generated_at'))} · rev {rev} · 📺 {data.get('channels', '؟')} شبکه",
    ]
    counts = []
    for key, label in (
        ("added", "➕ اضافه"),
        ("recovered", "♻️ بازیابی"),
        ("removed", "➖ حذف"),
        ("changed_urls", "🔗 تغییر آدرس"),
    ):
        value = data.get(key, 0)
        if type(value) is int and value > 0:
            counts.append(f"{label}: {value}")
    lines.append(" | ".join(counts) if counts else "در این انتشار تغییری ثبت نشده است.")
    if include_all_changes:
        lines.extend(channel_changes_lines(report))
    else:
        total_changes = total_listed_changes(report)
        if total_changes:
            lines.append("")
            lines.append(
                f"📎 به‌دلیل تعداد زیاد تغییرات ({total_changes} شبکه)، فهرست کامل شبکه‌های اضافه‌شده، بازیابی‌شده و حذف‌شده در فایل متنی ضمیمه ارسال شد."
            )
    lines.append("")
    lines.append("📥 " + raw_url(config, "playlist.m3u"))
    return "\n".join(lines)


def stats(report):
    lines = [
        "📊 آمار آخرین تصویر منتشرشده",
        f"زمان: {format_time(report.get('generated_at'))}",
        f"شبکه‌ها: {report['channels']} | دارای جایگزین: {_alternatives_count(report)}",
    ]
    epg = report.get("epg")
    if isinstance(epg, dict) and epg.get("enabled"):
        total = report.get("channels", 0) or 0
        covered = epg.get("covered", 0) or 0
        pct = f" ({100.0 * covered / total:.1f}%)" if total else ""
        lines.append(f"پوشش EPG: {covered}/{total}{pct} | بدون EPG: {epg.get('missing', 0)}")
    sources = report.get("sources")
    if isinstance(sources, dict) and sources.get("total"):
        lines.append(
            f"منابع سالم: {sources.get('fresh', 0) + sources.get('cached', 0)}/{sources['total']}"
            f" | ناموفق: {sources.get('failed', 0)}"
        )
    if report.get("cached_dead_links") or report.get("unavailable_count"):
        lines.append(
            f"بک‌آف کش: {report.get('cached_dead_links', 0)}"
            f" | لینک ناموفق: {report.get('unavailable_count', 0)}"
        )
    lines.extend(f"{name}: {count}" for name, count in list(report.get("groups", {}).items())[:60])
    return "\n".join(lines)


def profiles(config, report):
    lines = ["📶 پروفایل‌های منتشرشده"]
    for name, item in report.get("profiles", {}).items():
        lines.extend(
            ("", f"{clean(name)} · {item.get('channels', '?')} شبکه", raw_url(config, item["file"]))
        )
    if len(lines) == 1:
        lines.append("هنوز پروفایلی در گزارش موجود نیست.")
    return "\n".join(lines)


def search(config, report, query):
    if not query.strip() or len(query) > 128:
        return "استفاده: /search bbc\nعبارت باید ۱ تا ۱۲۸ نویسه باشد."
    term = normalized(query)
    matches = [
        row
        for row in report.get("channel_catalog", [])
        if term in normalized(row.get("name", "") + " " + row.get("identity", ""))
    ]
    if not matches:
        return "شبکه‌ای با این عبارت در آخرین گزارش پیدا نشد."
    lines = [f"🔎 {len(matches)} نتیجه؛ نمایش حداکثر ۱۰ مورد:"]
    for row in matches[:10]:
        lines.extend(("", row["name"], row["group"], "وضعیت زمان بررسی: " + row["status"]))
    lines.extend(
        (
            "",
            "نام شبکه را در فهرست پلیر جستجو کنید:",
            raw_url(config, "playlist.m3u"),
            "نسخهٔ دارای جایگزین دستی:",
            raw_url(config, "playlist-alternatives.m3u"),
        )
    )
    return "\n".join(lines)


def epg_view(report):
    epg = report.get("epg")
    if not isinstance(epg, dict) or not epg.get("enabled"):
        return "📺 گزارش EPG در آخرین تصویر منتشرشده فعال یا ثبت نشده است."
    total = report.get("channels", 0) or 0
    covered = epg.get("covered", 0) or 0
    pct = f" ({100.0 * covered / total:.1f}%)" if total else ""
    lines = [
        "📺 گزارش پوشش EPG",
        f"کل پوشش: {covered}/{total}{pct}",
        f"بدون EPG: {epg.get('missing', 0)} (شناسه نامنطبق: {epg.get('missing_id', 0)} | بدون شناسه: {epg.get('no_id', 0)})",
        f"شناسه‌های بازنویسی‌شده: {epg.get('rewritten_ids', 0)}",
    ]
    fa_total = epg.get("persian_total", 0) or 0
    if fa_total:
        fa_cov = epg.get("persian_covered", 0) or 0
        lines.append(f"فارسی: {fa_cov}/{fa_total} ({100.0 * fa_cov / fa_total:.1f}%)")
    if epg.get("guides_total"):
        ok_guides = epg["guides_total"] - epg.get("guides_failed", 0)
        lines.append(
            f"فایل‌های گاید سالم: {ok_guides}/{epg['guides_total']}"
            f" (ناموفق: {epg.get('guides_failed', 0)})"
        )
    mbc = epg.get("missing_by_country") or {}
    if mbc:
        top = "، ".join(f"{k}: {v}" for k, v in list(mbc.items())[:10])
        lines.extend(("", "بیشترین پسوندهای بدون EPG:", top))
    return "\n".join(lines)


def health_view(report):
    lines = [
        "🩺 وضعیت سلامت لینک‌ها",
        f"زمان: {report.get('generated_at', 'نامشخص')}",
        f"شبکه‌های منتشرشده: {report['channels']} | لینک‌های ناموفق: {report.get('unavailable_count', 0)}",
        (
            f"تست‌شده: {report.get('checked_links', 0)}"
            f" | کش سالم: {report.get('cached_links', 0)}"
            f" | بک‌آف کش: {report.get('cached_dead_links', 0)}"
        ),
    ]
    sources = report.get("sources")
    if isinstance(sources, dict) and sources.get("total"):
        lines.append(
            f"منابع: {sources.get('fresh', 0)} تازه / {sources.get('cached', 0)} کش"
            f" / {sources.get('failed', 0)} ناموفق (کل: {sources['total']})"
        )
    health = report.get("health") or {}
    if health:
        labels = (
            ("healthy", "سالم"),
            ("restricted", "محدود/ژئوبلاک (401/403/451)"),
            ("http_error", "خطای HTTP"),
            ("network_error", "خطای شبکه/DNS/TLS"),
            ("timeout", "اتمام زمان"),
            ("invalid", "محتوای نامعتبر"),
        )
        lines.append("")
        for key, label in labels:
            if key in health:
                lines.append(f"• {label}: {health[key]}")
    seg = report.get("segment_verification")
    if isinstance(seg, dict) and seg.get("enabled"):
        lines.append(
            f"\nتست سگمنت: بررسی {seg.get('checked', 0)} | سالم {seg.get('healthy', 0)}"
            f" | ناموفق {seg.get('failed', 0)} | جایگزین‌شده {seg.get('replaced', 0)}"
        )
    pb_line = _playback_line(report)
    if pb_line:
        lines.append(pb_line)
    return "\n".join(lines)


def resolve_download(query):
    key = (query or "").strip().lower().lstrip("/")
    return DOWNLOAD_ALIASES.get(key, "")


def programme_at(row, now_epoch=None):
    """Return (current, next) programme dicts for one catalog row."""
    import time as _time
    from datetime import datetime as _dt

    now = _time.time() if now_epoch is None else float(now_epoch)
    progs = row.get("programmes") if isinstance(row, dict) else None
    if not isinstance(progs, list) or not progs:
        return None, None
    current = nxt = None
    for p in progs:
        if not isinstance(p, dict):
            continue
        try:
            st = _dt.fromisoformat(str(p.get("start", "")).replace("Z", "+00:00")).timestamp()
            en = _dt.fromisoformat(str(p.get("stop", "")).replace("Z", "+00:00")).timestamp()
        except ValueError:
            continue
        if st <= now < en:
            current = p
        elif st > now and nxt is None:
            nxt = p
    return current, nxt


def _collect_now_matches(catalog, query="", now_epoch=None):
    term = normalized(query) if query and query.strip() else ""
    matches = []
    for row in catalog or []:
        if not isinstance(row, dict):
            continue
        if not row.get("programmes"):
            continue
        if term and term not in normalized(
            f"{row.get('name', '')} {row.get('group', '')} {row.get('identity', '')}"
        ):
            continue
        current, nxt = programme_at(row, now_epoch)
        if current or nxt:
            matches.append((row, current, nxt))
    return matches


def now_playing_view(catalog, query="", now_epoch=None):
    """Render live Now & Next EPG entries from a published Pages report catalog."""
    term = normalized(query) if query and query.strip() else ""
    matches = _collect_now_matches(catalog, query, now_epoch)
    if not matches:
        if term:
            return "📺 برنامهٔ فعالی برای این شبکه در راهنمای فعلی پیدا نشد."
        return (
            "📺 هنوز دادهٔ برنامهٔ «الآن در پخش» در دسترس نیست.\n"
            "از دستور /now <نام شبکه> پس از انتشار راهنمای EPG در GitHub Pages استفاده کنید."
        )
    lines = [f"📺 الآن در پخش ({len(matches)} شبکه دارای جدول؛ نمایش حداکثر ۱۲ مورد):"]
    for row, cur, nxt in matches[:12]:
        chno = clean(str(row.get("chno", "")), 10)
        prefix = f"#{chno} · " if chno else ""
        lines.append(f"\n• {prefix}{clean(row.get('name', ''), 80)} ({clean(row.get('group', ''), 50)})")
        if cur:
            lines.append(f"  ▶ اکنون: {clean(cur.get('title', ''), 120)}")
        if nxt:
            lines.append(f"  ⏭ بعدی: {clean(nxt.get('title', ''), 120)}")
    return "\n".join(lines)


def schedule_view(catalog, query, now_epoch=None, max_lines=14):
    """Today's (and tomorrow's) programme list for one channel, Tehran time."""
    import time as _time

    now = _time.time() if now_epoch is None else float(now_epoch)
    term = normalized(query or "")
    if not term:
        return (
            "📅 برای دیدن برنامهٔ امروز، نام شبکه را بفرستید:\n"
            "مثال: /schedule شبکه سه\n"
            "یا: /schedule BBC Persian"
        )
    matches = []
    for row in catalog or []:
        if not isinstance(row, dict) or not row.get("programmes"):
            continue
        haystack = normalized(
            f"{row.get('name', '')} {row.get('group', '')} {row.get('identity', '')}"
        )
        if term in haystack:
            matches.append(row)
    if not matches:
        return (
            "📅 شبکه‌ای با این نام در راهنمای فعلی EPG پیدا نشد.\n"
            "راهنما بعد از هر انتشار پلی‌لیست به‌روز می‌شود؛ /now را هم امتحان کنید."
        )
    matches.sort(
        key=lambda r: (
            normalized(r.get("name", "")) != term,
            len(str(r.get("name", ""))),
            str(r.get("name", "")),
        )
    )
    row = matches[0]
    now_dt = datetime.fromtimestamp(now, TEHRAN_TZ)
    today = now_dt.date()
    tomorrow = today + timedelta(days=1)
    entries = []
    for item in row.get("programmes") or []:
        if not isinstance(item, dict):
            continue
        try:
            start = datetime.fromisoformat(str(item.get("start", "")).replace("Z", "+00:00"))
            stop = datetime.fromisoformat(str(item.get("stop", "")).replace("Z", "+00:00"))
        except ValueError:
            continue
        start_local = start.astimezone(TEHRAN_TZ)
        stop_local = stop.astimezone(TEHRAN_TZ)
        if stop.timestamp() <= now:
            continue
        title = clean(item.get("title", ""), 100)
        if not title:
            continue
        current = start.timestamp() <= now < stop.timestamp()
        entries.append((start_local, stop_local, title, current))
    if not entries:
        return (
            f"📅 برای «{clean(row.get('name', ''), 80)}» برنامهٔ آینده‌ای در راهنمای فعلی نیست.\n"
            "ممکن است راهنما قدیمی باشد؛ پس از انتشار بعدی دوباره امتحان کنید."
        )
    entries.sort(key=lambda item: (item[0], item[1], item[2]))
    chno = clean(str(row.get("chno", "")), 10)
    prefix = f"#{chno} · " if chno else ""
    lines = [
        f"📅 برنامهٔ «{prefix}{clean(row.get('name', ''), 80)}» — به وقت تهران:"
    ]
    if len(matches) > 1:
        lines.append(f"(از بین {len(matches)} نتیجه؛ برای دقت بیشتر نام دقیق‌تری بفرستید)")
    shown = 0
    truncated = 0
    current_day = None
    day_labels = {today: "امروز", tomorrow: "فردا"}
    for start_local, stop_local, title, current in entries:
        label = day_labels.get(start_local.date())
        if label is None and start_local.date() > tomorrow:
            truncated += 1
            continue
        if shown >= max_lines:
            truncated += 1
            continue
        if start_local.date() != current_day:
            current_day = start_local.date()
            lines.append(f"\n— {label or current_day.strftime('%Y-%m-%d')} —")
        marker = "▶ " if current else "• "
        lines.append(
            f"{marker}{start_local.strftime('%H:%M')}–{stop_local.strftime('%H:%M')} {title}"
        )
        shown += 1
    if truncated:
        lines.append(f"\n… و {truncated} برنامهٔ دیگر در راهنما")
    return "\n".join(lines)


def _uptime_parts(row):
    """Validated (percent, observed_days, observations, score) for a catalog row."""
    up = row.get("uptime") if isinstance(row, dict) else None
    rel = row.get("reliability") if isinstance(row, dict) else None
    percent = up.get("percent") if isinstance(up, dict) else None
    days = up.get("observed_days", 0) if isinstance(up, dict) else 0
    observations = up.get("observations", 0) if isinstance(up, dict) else 0
    score = rel.get("score") if isinstance(rel, dict) else None
    if type(percent) is not int or type(days) is not int or days <= 0:
        return None
    return percent, days, observations if type(observations) is int else 0, score


def uptime_view(catalog, query="", now_epoch=None):
    """30-day observed uptime for one channel, or a compact fleet summary."""
    rows = [row for row in (catalog or []) if isinstance(row, dict)]
    term = normalized(query or "")
    if term:
        matches = []
        for row in rows:
            parts = _uptime_parts(row)
            if parts is None:
                continue
            haystack = normalized(
                f"{row.get('name', '')} {row.get('group', '')} {row.get('identity', '')}"
            )
            if term in haystack:
                matches.append((row, parts))
        if not matches:
            return (
                "🫀 برای این شبکه هنوز سابقهٔ پایداری ثبت نشده است.\n"
                "سابقه با هر build کامل‌تر می‌شود؛ نام دقیق‌تری را امتحان کنید."
            )
        matches.sort(
            key=lambda item: (
                normalized(item[0].get("name", "")) != term,
                len(str(item[0].get("name", ""))),
                str(item[0].get("name", "")),
            )
        )
        row, (percent, days, observations, score) = matches[0]
        chno = clean(str(row.get("chno", "")), 10)
        prefix = f"#{chno} · " if chno else ""
        icon = "✅" if percent >= 90 else ("⚠️" if percent >= 70 else "❌")
        lines = [
            f"🫀 پایداری «{prefix}{clean(row.get('name', ''), 80)}» (۳۰ روز اخیر):",
            f"{icon} آپ‌تایم: {percent}% ({days} روز مشاهده، {observations} بررسی)",
        ]
        if type(score) is int:
            lines.append(f"امتیاز پایداری: {score} از ۱۰۰")
        status = clean(row.get("status", ""), 24)
        if status:
            lines.append(f"وضعیت آخرین بررسی: {status}")
        checked = clean(str(row.get("checked_at", "") or ""), 32)
        if checked:
            lines.append(f"زمان بررسی: {checked}")
        if len(matches) > 1:
            lines.append(f"(از بین {len(matches)} نتیجه؛ برای دقت بیشتر نام دقیق‌تری بفرستید)")
        return "\n".join(lines)
    tracked = []
    for row in rows:
        parts = _uptime_parts(row)
        if parts is not None:
            tracked.append((row, parts))
    if not tracked:
        return (
            "🫀 هنوز سابقهٔ پایداری در دسترس نیست.\n"
            "داده پس از چند build پیوسته جمع می‌شود؛ بعداً دوباره امتحان کنید."
        )
    good = sum(1 for _, (p, *_rest) in tracked if p >= 90)
    mid = sum(1 for _, (p, *_rest) in tracked if 70 <= p < 90)
    bad = sum(1 for _, (p, *_rest) in tracked if p < 70)
    lines = [
        f"🫀 پایداری لینک‌ها (۳۰ روز اخیر، {len(tracked)} شبکه دارای سابقه):",
        f"✅ ۹۰٪ به بالا: {good} | ⚠️ ۷۰ تا ۸۹٪: {mid} | ❌ زیر ۷۰٪: {bad}",
    ]
    worst = sorted(tracked, key=lambda item: (item[1][0], str(item[0].get("name", ""))))[:5]
    if worst and worst[0][1][0] < 70:
        lines.append("\nکم‌پایدارترین‌ها:")
        for row, (percent, days, observations, _score) in worst:
            name = clean(row.get("name", ""), 60) or clean(row.get("identity", ""), 60)
            lines.append(f"• {name} — {percent}% ({observations} بررسی در {days} روز)")
    lines.append("\nبرای یک شبکهٔ مشخص: /uptime <نام شبکه>")
    return "\n".join(lines)


def now_playing_page(catalog, filter_key="all", page=0, now_epoch=None, per_page=8):
    """Build paginated Now & Next text plus Telegram inline filter/navigation keyboard."""
    filter_map = {key: (label, term) for key, label, term in NOW_FILTERS}
    if filter_key not in filter_map:
        filter_key = "all"
    label, term = filter_map[filter_key]
    matches = _collect_now_matches(catalog, term, now_epoch)
    total = len(matches)
    pages = max(1, (total + per_page - 1) // per_page)
    safe_page = max(0, min(int(page), pages - 1))
    start = safe_page * per_page
    chunk = matches[start : start + per_page]
    if not chunk:
        text = (
            f"📺 برنامهٔ فعالی برای دستهٔ «{label}» پیدا نشد."
            if filter_key != "all"
            else "📺 هنوز دادهٔ برنامهٔ «الآن در پخش» در دسترس نیست.\n"
            "از دستور /now <نام شبکه> پس از انتشار راهنمای EPG در GitHub Pages استفاده کنید."
        )
    else:
        lines = [
            f"📺 الآن در پخش · {label} ({total} شبکه · صفحه {safe_page + 1}/{pages}):"
        ]
        for row, cur, nxt in chunk:
            chno = clean(str(row.get("chno", "")), 10)
            prefix = f"#{chno} · " if chno else ""
            lines.append(
                f"\n• {prefix}{clean(row.get('name', ''), 80)} ({clean(row.get('group', ''), 50)})"
            )
            if cur:
                lines.append(f"  ▶ اکنون: {clean(cur.get('title', ''), 120)}")
            if nxt:
                lines.append(f"  ⏭ بعدی: {clean(nxt.get('title', ''), 120)}")
        text = "\n".join(lines)
    filter_rows = [
        [
            {
                "text": ("• " + lbl if k == filter_key else lbl),
                "callback_data": f"now:{k}:0",
            }
            for k, lbl, _ in NOW_FILTERS[:3]
        ],
        [
            {
                "text": ("• " + lbl if k == filter_key else lbl),
                "callback_data": f"now:{k}:0",
            }
            for k, lbl, _ in NOW_FILTERS[3:]
        ],
    ]
    nav = []
    if safe_page > 0:
        nav.append({"text": "◀ قبلی", "callback_data": f"now:{filter_key}:{safe_page - 1}"})
    if safe_page + 1 < pages:
        nav.append({"text": "بعدی ▶", "callback_data": f"now:{filter_key}:{safe_page + 1}"})
    if nav:
        filter_rows.append(nav)
    return text, {"inline_keyboard": filter_rows}


def alerts_view(report):
    items = report.get("watched_failures")
    removed = report.get("watched_removed") if isinstance(report.get("watched_removed"), list) else []
    repair = report.get("watched_repair") if isinstance(report.get("watched_repair"), dict) else {}
    repair_missing = repair.get("still_missing") if isinstance(repair.get("still_missing"), list) else []
    pb = report.get("playback") if isinstance(report.get("playback"), dict) else {}
    pb_issues = pb.get("issues") if pb.get("enabled") and isinstance(pb.get("issues"), list) else []
    has_watched = isinstance(items, list) and bool(items)
    if not has_watched and not pb_issues and not removed and not repair_missing:
        return "🚨 هشدار شبکه‌های مهم: همهٔ شبکه‌های فهرست important_channels.json سالم هستند (یا خطایی ثبت نشده)."
    lines = []
    if removed:
        lines.append(f"⛔ {len(removed)} شبکهٔ مهم از پلی‌لیست حذف شده است:")
        for item in removed[:15]:
            name = clean(item.get("name") or item.get("identity") or "نامشخص", 80)
            lines.append(f"• {name}")
    if repair_missing:
        lines.append(f"🛠 ترمیم خودکار برای {len(repair_missing)} شبکهٔ مهم ناموفق بود:")
        for item in repair_missing[:15]:
            name = clean(item.get("name") or item.get("identity") or "نامشخص", 80)
            lines.append(f"• {name}")
    if has_watched:
        lines.append(f"🚨 {len(items)} شبکهٔ مهم در آخرین بررسی ناموفق بوده‌اند:")
        for item in items[:25]:
            name = clean(item.get("name") or item.get("identity") or "نامشخص", 80)
            status = clean(item.get("status", ""), 32)
            reason = clean(item.get("reason", ""), 100)
            detail = f"{status}: {reason}" if reason else status
            lines.append(f"• {name}" + (f" — {detail}" if detail else ""))
    elif not removed and not repair_missing:
        lines.append("✅ همهٔ شبکه‌های مهم از نظر بررسی لینک سالم هستند.")
    if pb_issues:
        anom_fa = {
            "black": "سیاه",
            "frozen": "فریز",
            "silent": "بی‌صدا",
            "no_audio": "بدون صدا",
        }
        lines.append(f"\n🎞️ موارد نیازمند بررسی در تست ffmpeg ({len(pb_issues)} مورد):")
        for row in pb_issues[:15]:
            name = clean(row.get("name") or row.get("identity") or "نامشخص", 80)
            parts = [clean(row.get("status", ""), 24)]
            anoms = row.get("anomalies") or []
            if anoms:
                parts.append("، ".join(anom_fa.get(a, clean(a, 24)) for a in anoms))
            if row.get("repeated_issue"):
                parts.append(f"تکراری ×{row.get('issue_streak', 2)}")
            if row.get("backup_status"):
                parts.append(f"بکاپ: {clean(row['backup_status'], 24)}")
            lines.append(f"• {name} — " + " · ".join(p for p in parts if p))
    return "\n".join(lines)


def favorites_view(items, status):
    if not items:
        return (
            "⭐ علاقه‌مندی‌های شخصی خالی است.\n"
            "با دکمهٔ «➕ افزودن» یا دستور /fav add <نام شبکه> اضافه کنید؛ "
            "بات وضعیت سالم/خراب آن‌ها را پیگیری و خرابی را فوری اعلام می‌کند."
        )
    lines = [f"⭐ علاقه‌مندی‌های شما ({len(items)}):"]
    for row in items:
        name = clean(row.get("name", ""), 80)
        group = clean(row.get("group", ""), 40)
        st = status.get(row.get("identity", ""), "")
        icon = "✅" if st in {"healthy", "ok"} else ("❌" if st else "•")
        lines.append(f"{icon} {name}" + (f" — {group}" if group else ""))
    lines.append("")
    lines.append("وضعیت‌ها از آخرین گزارش خوانده می‌شود؛ خرابی/بازیابی فوری اعلام می‌شود.")
    return "\n".join(lines)


def watch_view(items):
    if not items:
        return (
            "📺 یادآور برنامه فعال نیست.\n"
            "با /watch <نام شبکه> شبکه‌ای را اضافه کنید تا شروع هر برنامهٔ زنده از EPG اعلام شود."
        )
    lines = [f"📺 یادآورهای فعال ({len(items)}):"]
    for entry in items:
        name = clean(entry.get("name", ""), 80)
        title = clean(entry.get("title", ""), 80)
        lines.append(f"• {name}" + (f" — آخرین برنامه: {title}" if title else ""))
    lines.append("برای حذف: /watch off <نام>")
    return "\n".join(lines)


def settings_view(config):
    quiet = (
        f"{config.quiet_start}:00 تا {config.quiet_end}:00 (UTC)"
        if config.quiet_start >= 0
        else "غیرفعال"
    )
    lines = [
        "⚙️ تنظیمات بات (با دکمه تغییر دهید)",
        f"• فاصلهٔ بررسی انتشارها: {config.poll_seconds} ثانیه",
        "• گزارش روزانهٔ شبکه‌های مهم: "
        + (f"ساعت {config.daily_important_check_hour}:00 UTC" if config.daily_important_check_hour >= 0 else "غیرفعال"),
        "• دیجست روزانه: "
        + (f"ساعت {config.digest_hour}:00 UTC" if config.digest_hour >= 0 else "غیرفعال"),
        f"• ساعات سکوت (بدون اعلان خودکار): {quiet}",
        "• اجرای دستی workflow: " + ("فعال" if config.allow_workflow_dispatch else "غیرفعال"),
        "",
        "تغییرات در data/config.json ذخیره می‌شود.",
    ]
    return "\n".join(lines)


def trend_view(entries):
    if not entries:
        return (
            "📈 هنوز داده‌ای ثبت نشده است؛ با هر انتشار جدید یک ردیف اضافه می‌شود."
        )
    rows = entries[-10:]
    lines = [f"📈 روند انتشارها ({len(entries)} مورد ثبت‌شده؛ نمایش {len(rows)} مورد اخیر):"]
    for entry in rows:
        sha = clean(entry.get("sha", ""), 8)
        channels = entry.get("channels", 0)
        delta = []
        if entry.get("added") or entry.get("removed"):
            delta.append(f"+{entry.get('added', 0)}/−{entry.get('removed', 0)}")
        if entry.get("changed"):
            delta.append(f"آدرس:{entry['changed']}")
        epg = entry.get("epg")
        parts = [f"{channels} کانال"]
        if delta:
            parts.append(" · ".join(delta))
        if epg is not None:
            parts.append(f"EPG {epg}٪")
        if entry.get("dead"):
            parts.append(f"بدون پخش {entry['dead']}")
        lines.append(f"• {clean(entry.get('ts', ''), 16)} {sha} — {' · '.join(parts)}")
    first, last = entries[0], entries[-1]
    if first.get("channels") and last.get("channels") and first is not last:
        diff = last["channels"] - first["channels"]
        sign = "+" if diff >= 0 else "−"
        lines.append(f"\nجمع‌بندی از ابتدا: {first['channels']} → {last['channels']} ({sign}{abs(diff)})")
    return "\n".join(lines)


def digest_view(report, favorites, trend):
    lines = ["🗓 دیجست روزانهٔ بات"]
    total = report.get("channels", 0) or 0 if isinstance(report, dict) else 0
    if not isinstance(report, dict) or not report:
        lines.append("گزارش هنوز دریافت نشده است.")
        return "\n".join(lines)
    change = []
    if report.get("added") or report.get("removed"):
        change.append(f"تغییر آخرین انتشار: +{report.get('added', 0)}/−{report.get('removed', 0)}")
    lines.append(f"• کانال‌ها: {total}" + (f" ({change[0]})" if change else ""))
    epg = report.get("epg") if isinstance(report.get("epg"), dict) else {}
    if epg.get("enabled") and total:
        covered = epg.get("covered", 0) or 0
        lines.append(f"• پوشش EPG: {100.0 * covered / total:.1f}٪ ({covered}/{total})")
    if report.get("unavailable_count"):
        lines.append(f"• لینک‌های بدون پخش: {report['unavailable_count']}")
    items = favorites.get("items") if isinstance(favorites, dict) else []
    status = favorites.get("status") if isinstance(favorites, dict) else {}
    if items:
        broken = [
            clean(row.get("name", ""), 40)
            for row in items
            if status.get(row.get("identity", "")) not in {"healthy", "ok", ""}
        ]
        if broken:
            lines.append(f"• علاقه‌مندی‌های خراب: {len(broken)} — " + "، ".join(broken[:5]))
        else:
            lines.append(f"• علاقه‌مندی‌ها: همهٔ {len(items)} مورد سالم‌اند")
    if trend and len(trend) >= 2:
        first, last = trend[0], trend[-1]
        if first.get("channels") and last.get("channels"):
            diff = last["channels"] - first["channels"]
            sign = "+" if diff >= 0 else "−"
            lines.append(f"• روند کانال‌ها: {sign}{abs(diff)} از ابتدا")
    return "\n".join(lines)


def weekly_view(report, catalog, trend, now_epoch=None):
    """Compact weekly report: 7-day trend deltas, worst links, improvements."""
    import time as _time

    now = _time.time() if now_epoch is None else float(now_epoch)
    lines = ["🗓 گزارش هفتگی بات"]
    entries = [item for item in (trend or []) if isinstance(item, dict)]
    cutoff = datetime.fromtimestamp(now, timezone.utc) - timedelta(days=7)
    week = []
    for item in entries:
        try:
            stamp = datetime.fromisoformat(str(item.get("ts", "")))
        except ValueError:
            continue
        if stamp.tzinfo is None:
            stamp = stamp.replace(tzinfo=timezone.utc)
        if stamp >= cutoff:
            week.append((stamp, item))
    if len(week) >= 2:
        first, last = week[0][1], week[-1][1]

        def delta_line(label, key, good_down=False):
            old, new = first.get(key), last.get(key)
            if type(old) is not int or type(new) is not int or new == old:
                return None
            diff = new - old
            sign = "+" if diff > 0 else "−"
            icon = ""
            if good_down:
                icon = " ✅" if diff < 0 else " ⚠️"
            return f"• {label}: {new} ({sign}{abs(diff)} در ۷ روز){icon}"

        lines.append(f"📈 روند ۷ روز اخیر ({len(week)} انتشار):")
        for args in (
            ("کانال‌ها", "channels", False),
            ("لینک‌های بدون پخش", "dead", True),
        ):
            line = delta_line(*args)
            if line:
                lines.append(line)
        epg_points = [
            item.get("epg") for _s, item in week if isinstance(item.get("epg"), (int, float))
        ]
        if len(epg_points) >= 2 and epg_points[0] is not None and epg_points[-1] is not None:
            diff = round(epg_points[-1] - epg_points[0], 1)
            if diff:
                sign = "+" if diff > 0 else "−"
                lines.append(f"• پوشش EPG: {epg_points[-1]}٪ ({sign}{abs(diff)} در ۷ روز)")
    elif entries:
        lines.append("📈 برای روند هفتگی هنوز دادهٔ کافی نیست؛ بات چند روز روشن بماند.")
    else:
        lines.append("📈 هنوز روندی ثبت نشده است.")
    tracked = []
    for row in catalog or []:
        if not isinstance(row, dict):
            continue
        parts = _uptime_parts(row)
        if parts is not None:
            tracked.append((row, parts))
    worst = sorted(tracked, key=lambda item: (item[1][0], str(item[0].get("name", ""))))[:5]
    if worst and worst[0][1][0] < 70:
        lines.append("\n🔻 کم‌پایدارترین‌ها (۳۰ روز اخیر):")
        for row, (percent, days, observations, _score) in worst:
            name = clean(row.get("name", ""), 60) or clean(row.get("identity", ""), 60)
            lines.append(f"• {name} — {percent}% ({observations} بررسی)")
    elif tracked:
        lines.append("\n✅ هیچ شبکهٔ دارای سابقه‌ای زیر ۷۰٪ پایداری نیست.")
    bits = []
    if isinstance(report, dict) and report:
        if type(report.get("recovered")) is int and report.get("recovered"):
            bits.append(f"بازیابی‌شده: {report['recovered']}")
        repair = report.get("watched_repair")
        if isinstance(repair, dict) and type(repair.get("repaired_count")) is int and repair["repaired_count"]:
            bits.append(f"ترمیم کانال مهم: {repair['repaired_count']}")
        upgrade = report.get("https_upgrade")
        if isinstance(upgrade, dict) and type(upgrade.get("upgraded")) is int and upgrade["upgraded"]:
            bits.append(f"ارتقای https: {upgrade['upgraded']}")
    if bits:
        lines.append("\n🔧 در آخرین انتشار: " + " | ".join(bits))
    elif isinstance(report, dict) and report:
        lines.append("\n🔧 در آخرین انتشار بهبودی ثبت نشد.")
    return "\n".join(lines)


def random_row(report, group=""):
    """Pick a healthy catalog row, optionally filtered by group."""
    catalog = report.get("channel_catalog") if isinstance(report, dict) else None
    if not isinstance(catalog, list):
        return None
    rows = [
        row
        for row in catalog
        if isinstance(row, dict) and row.get("name") and row.get("status") in {"healthy", "ok"}
    ]
    if not rows:
        rows = [row for row in catalog if isinstance(row, dict) and row.get("name")]
    if group:
        term = normalized(group)
        rows = [row for row in rows if term in normalized(str(row.get("group", "")))]
    if not rows:
        return None
    import random as _random

    return _random.choice(rows)


HELP = (
    "راهنمای بات محلی IPTV\n"
    "/start — منو\n/links — لینک‌های M3U\n/search bbc — جستجوی شبکه\n"
    "/probe [snap] <نام، #شماره یا گروه> — تست زنده ffmpeg (رزولوشن، FPS، کدک، سیاه/فریز/بی‌صدا + عکس لحظه‌ای)؛ با نام گروه، تست گروهی\n"
    "/clip <نام یا #شماره> [ثانیه 5-15] — ضبط و ارسال کلیپ کوتاه تست MP4 (حداکثر ۱۲ مگابایت، حذف خودکار)\n"
    "/important [تعداد 1-24] — تست زنده شبکه‌های مهم (important_channels.json) و خلاصه سلامت\n"
    "/best <نام> — مقایسهٔ زندهٔ لینک اصلی و جایگزین‌های ثبت‌شده و اعلام بهترین\n"
    "/get [نام] — ارسال مستقیم فایل M3U/DVR/lineup.json/en-groups (بدون آرگومان: دکمه‌های شیشه‌ای انتخاب)؛ /get personal پلی‌لیست شخصی\n"
    "/now [نام] — برنامهٔ الآن در پخش و بعدی با فیلتر گروه و صفحه‌بندی (EPG)\n"
    "/alerts — وضعیت خرابی شبکه‌های مهم و هشدارهای ffmpeg (با دکمهٔ تست خودکار زیر پیام)\n"
    "/fav [add|del <نام>] — علاقه‌مندی‌های شخصی؛ اعلام فوری خرابی/بازیابی آن‌ها + پلی‌لیست شخصی\n"
    "/watch <نام> — یادآور شروع برنامهٔ زندهٔ آن شبکه از EPG (بدون آرگومان: فهرست)\n"
    "/random [گروه] — پیشنهاد تصادفی یک کانال سالم\n"
    "/trend — روند کانال‌ها، EPG و لینک‌های بدون پخش در انتشارهای اخیر\n"
    "/settings — تنظیمات بات با دکمه (فاصلهٔ بررسی، دیجست، ساعات سکوت)\n"
    "/stats — آمار\n/epg — گزارش پوشش EPG\n/health — وضعیت سلامت لینک‌ها و کش\n"
    "/status — آخرین وضعیت Update playlist + نتیجهٔ گیت و انتشار Pages\n"
    "/changes — فهرست کامل شبکه‌های اضافه‌شده، بازیابی‌شده و حذف‌شدهٔ آخرین انتشار\n/profiles — پروفایل‌ها\n/dashboard — داشبورد\n"
    "/version — آخرین نسخهٔ داده (زمان انتشار، شبکه‌ها، فایل آرشیو، commit)\n/archive — فایل آرشیو تاریخ‌دار جدیدترین انتشار\n/downloads — لینک دانلود آخرین اندروید، ویندوز و فایل M3U\n"
    "/trigger [force|playback|dry|indian|quick|full] — اجرای دستی ساخت با منوی دکمه (اختیاری؛ پیش‌فرض غیرفعال)\n"
    "پایش انتشارها خودکار است؛ بات باید روی کامپیوتر روشن بماند.\n"
    "اعلان هر انتشار کوتاه است؛ آمار کامل با /stats و فهرست کامل تغییرات با /changes در دسترس است.\n"
    "داشبورد فقط در صورت فعال بودن GitHub Pages در دسترس است."
)
