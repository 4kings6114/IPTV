"""Telegram summaries with real newlines and checked API responses."""

import json
import os
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request

from .alerts import alert_plan
from .network_safety import open_public_url
from .storage import atomic_write, json_text, read_json

# Transient Telegram/network conditions only: rate limits and server errors.
_TRANSIENT_HTTP = {429, 500, 502, 503, 504}
_TRANSIENT_ATTEMPTS = 3
_TRANSIENT_BACKOFF = 2.0


def _clean_name(value: object, limit: int = 120) -> str:
    return " ".join(str(value or "").split())[:limit]


def _full_change_sections(changes: object) -> list[str]:
    if not isinstance(changes, dict):
        return []
    lines: list[str] = []
    for key, label in (
        ("added_channels", "➕ شبکه‌های اضافه‌شده"),
        ("recovered_channels", "♻️ شبکه‌های بازیابی‌شده"),
        ("removed_channels", "➖ شبکه‌های حذف‌شده"),
    ):
        items = changes.get(key, [])
        if not isinstance(items, list) or not items:
            continue
        names = [
            _clean_name(item.get("name", ""))
            for item in items
            if isinstance(item, dict) and _clean_name(item.get("name", ""))
        ]
        if names:
            lines.append("")
            lines.append(f"{label} ({len(names)}):")
            lines.extend(f"• {name}" for name in names)
    return lines


def _utf16_len(text: str) -> int:
    return len(text.encode("utf-16-le")) // 2


def utf16_chunks(text: str, max_units: int = 3900) -> list[str]:
    """Split text into Telegram-safe chunks measured in UTF-16 code units."""
    if not text:
        return []
    if _utf16_len(text) <= max_units:
        return [text]
    chunks: list[str] = []
    current: list[str] = []
    current_units = 0

    def flush() -> None:
        nonlocal current, current_units
        if current:
            chunks.append("\n".join(current))
            current = []
            current_units = 0

    for line in text.split("\n"):
        line_units = _utf16_len(line)
        if line_units > max_units:
            flush()
            part: list[str] = []
            part_units = 0
            for ch in line:
                u = _utf16_len(ch)
                if part_units + u > max_units and part:
                    chunks.append("".join(part))
                    part = [ch]
                    part_units = u
                else:
                    part.append(ch)
                    part_units += u
            if part:
                chunks.append("".join(part))
            continue
        added_units = line_units + (1 if current else 0)
        if current and current_units + added_units > max_units:
            flush()
            added_units = line_units
        current.append(line)
        current_units += added_units
    flush()
    return chunks


def message_text(
    report: dict, repository: str, run_id: str, failed: bool = False, changed: bool = False
) -> str:
    run_url = f"https://github.com/{repository}/actions/runs/{run_id}"
    if failed:
        title = "❌ به‌روزرسانی یا انتشار ناموفق بود"
        if report.get("status") == "blocked":
            title += "؛ خروجی قبلی حفظ شد"
        return "\n".join((title, report.get("error", "جزئیات در گزارش اجرا موجود است."), run_url))
    title = "✅ پلی‌لیست به‌روزرسانی شد" if changed else "ℹ️ تغییری برای انتشار نبود"
    lines = [
        title,
        f"کانال‌ها: {report.get('channels', '?')}",
        f"اضافه: {report.get('added', 0)} | حذف: {report.get('removed', 0)}"
        + (
            f" | قرنطینه پخش: {report.get('quarantined', 0)}"
            if report.get("quarantined")
            else ""
        ),
        f"تغییر آدرس: {report.get('changed_urls', 0)} | کیفیت بهتر/کمتر: {report.get('upgraded', 0)}/{report.get('downgraded', 0)}",
    ]
    risk = report.get("at_risk")
    if isinstance(risk, dict) and risk.get("count"):
        lines.append(
            f"⚠️ در خطر: {risk.get('count', 0)} لینک منتشرشده هم‌اکنون ناموفق است"
        )
    iptv_org = report.get("iptv_org")
    if isinstance(iptv_org, dict) and iptv_org.get("closed_removed"):
        lines.append(f"حذف کانال‌های تعطیل‌شده در iptv-org: {iptv_org.get('closed_removed')}")
    if report.get("claimed_quality_fixed"):
        lines.append(f"اصلاح کیفیت ادعایی از روی manifest: {report.get('claimed_quality_fixed')} کانال")
    guard = report.get("watch_guard")
    if isinstance(guard, dict) and guard.get("dead"):
        dead = guard.get("dead") or []
        for item in dead[:3]:
            name = _clean_name(item.get("name", "")) if isinstance(item, dict) else ""
            if not name:
                continue
            alt = item.get("alternative_host", "")
            line = f"⚠️ {name} — {item.get('days', 0)} روز است قطع است"
            line += f"؛ آینهٔ سالم: {alt}" if alt else "؛ آینه‌ای ندارد"
            lines.append(line)
        if len(dead) > 3:
            lines.append(f"و {len(dead) - 3} محبوب دیگر در گزارش داشبورد")
    prune = report.get("source_prune")
    if isinstance(prune, dict) and prune.get("pruned"):
        lines.append(f"حذف خودکار منابع ضعیف: {len(prune.get('pruned', []))}")
    quarantine = report.get("quarantine")
    if isinstance(quarantine, dict) and quarantine.get("pending"):
        lines.append(
            f"⏳ در انتظار تأیید کانال‌های تازه: {len(quarantine.get('pending', []))}"
        )
    if report.get("mode") == "quick":
        lines.append("حالت سریع: سلامت، EPG و پخش دوباره بررسی نشد؛ نتایج قبلی حفظ شد.")
    else:
        lines.extend(
            (
                f"بازیابی‌شده: {report.get('recovered', 0)} | نتیجهٔ سلامت از کش: {report.get('cached_links', 0)}"
                + (
                    f" | بک‌آف مرده: {report['cached_dead_links']}"
                    if report.get("cached_dead_links")
                    else ""
                ),
                f"لینک‌های ناموفق: {len(report.get('unavailable_links', []))}",
                f"نگه‌داری موقت بدون تأیید سلامت: {report.get('retained_unverified', 0)}",
            )
        )
    epg = report.get("epg", {})
    if isinstance(epg, dict) and epg.get("enabled"):
        total = report.get("channels", 0) or 0
        covered = epg.get("covered", 0) or 0
        pct = f" ({100.0 * covered / total:.1f}%)" if total else ""
        lines.append(f"پوشش EPG: {covered}/{total}{pct} | بدون EPG: {epg.get('missing', 0)}")
    pb = report.get("playback", {})
    if isinstance(pb, dict) and pb.get("enabled"):
        pb_sum = pb.get("summary") if isinstance(pb.get("summary"), dict) else {}
        samples = pb.get("samples", []) if isinstance(pb.get("samples"), list) else []
        decoded = pb_sum.get(
            "decoded", sum(isinstance(s, dict) and s.get("status") == "decoded" for s in samples)
        )
        timeout_n = pb_sum.get(
            "timeout", sum(isinstance(s, dict) and s.get("status") == "timeout" for s in samples)
        )
        failed_n = pb_sum.get(
            "failed", sum(isinstance(s, dict) and s.get("status") == "failed" for s in samples)
        )
        sampled = pb.get("sampled", len(samples))
        pb_line = (
            f"تست واقعی پخش (ffmpeg): {decoded}/{sampled} سالم"
            f" | timeout: {timeout_n} | ناموفق: {failed_n}"
        )
        anoms = [
            f"{lbl}: {pb_sum.get(k, 0)}"
            for k, lbl in (
                ("black", "سیاه"),
                ("frozen", "فریز"),
                ("silent", "بی‌صدا"),
                ("no_audio", "بدون صدا"),
            )
            if pb_sum.get(k, 0)
        ]
        if anoms:
            pb_line += " | هشدار (" + "، ".join(anoms) + ")"
        lines.append(pb_line)
    changes = report.get("changes", {})
    lines.extend(_full_change_sections(changes))
    for key, label in (
        ("name_changes", "تغییر نام"),
        ("epg_gained", "دارای برنامهٔ جدید"),
    ):
        items = changes.get(key, []) if isinstance(changes, dict) else []
        if isinstance(items, list) and items:
            examples = [
                _clean_name(item.get("name", ""), 70)
                for item in items[:3]
                if isinstance(item, dict) and _clean_name(item.get("name", ""), 70)
            ]
            if examples:
                lines.append(
                    f"{label}: "
                    + "، ".join(examples)
                    + (f" و {len(items) - 3} مورد دیگر" if len(items) > 3 else "")
                )
    alternatives = report.get("alternatives", {})
    if alternatives:
        lines.append(
            f"شبکه‌های دارای لینک جایگزین: {alternatives.get('channels_with_alternative', 0)}"
        )
    cached = sum(item.get("status") == "cached" for item in report.get("sources", []))
    if cached:
        lines.append(f"منابع بازیابی‌شده از کش: {cached}")
    if changed:
        base = f"https://raw.githubusercontent.com/{repository}/main"
        for label, name in (
            ("همهٔ کانال‌ها", "playlist"),
            *([("اصلی + جایگزین دستی", "playlist-alternatives")] if alternatives else []),
            ("فارسی", "persian"),
            ("اخبار", "news"),
            ("موزیک", "music"),
            ("ورزشی", "sports"),
            ("فیلم", "movies"),
            ("کودک", "kids"),
        ):
            lines.extend(("", f"{label}:", f"{base}/{name}.m3u"))
    lines.extend(("", "گزارش اجرا:", run_url))
    return "\n".join(lines)


def indian_message_text(report: dict, repository: str, run_id: str) -> str:
    base = f"https://raw.githubusercontent.com/{repository}/main/indian"
    alternatives = report.get("alternatives", {})
    lines = [
        "🇮🇳 پلی‌لیست هندی به‌روزرسانی شد",
        f"شبکه‌ها: {report.get('channels', '?')} | اضافه: {report.get('added', 0)} "
        f"| حذف: {report.get('removed', 0)}",
        "لینک‌های دارای جایگزین: "
        f"{alternatives.get('channels_with_alternative', 0) if isinstance(alternatives, dict) else 0}",
    ]
    if report.get("mode") == "quick":
        lines.append("حالت سریع: سلامت و پخش دوباره بررسی نشد؛ نتایج قبلی حفظ شد.")
    else:
        lines.extend(
            (
                f"بررسی تازه: {report.get('checked_links', 0)} "
                f"| سالم از کش: {report.get('cached_links', 0)}",
                f"لینک‌های ناموفق: {len(report.get('unavailable_links', []))} "
                f"| نگه‌داری موقت: {report.get('retained_unverified', 0)}",
            )
        )
    epg = report.get("epg", {})
    if isinstance(epg, dict) and epg.get("enabled"):
        total = report.get("channels", 0) or 0
        covered = epg.get("covered", 0) or 0
        pct = f" ({100.0 * covered / total:.1f}%)" if total else ""
        lines.append(
            f"پوشش EPG: {covered}/{total}{pct} "
            f"| بدون برنامهٔ معتبر: {epg.get('missing', 0)}"
        )
    playback = report.get("playback", {})
    if isinstance(playback, dict) and playback.get("enabled"):
        summary = playback.get("summary") if isinstance(playback.get("summary"), dict) else {}
        samples = playback.get("samples", []) if isinstance(playback.get("samples"), list) else []
        decoded = summary.get(
            "decoded",
            sum(isinstance(item, dict) and item.get("status") == "decoded" for item in samples),
        )
        timeouts = summary.get(
            "timeout",
            sum(isinstance(item, dict) and item.get("status") == "timeout" for item in samples),
        )
        failed = summary.get(
            "failed",
            sum(isinstance(item, dict) and item.get("status") == "failed" for item in samples),
        )
        sampled = playback.get("sampled", len(samples))
        lines.append(
            f"تست پخش ffmpeg: {decoded}/{sampled} سالم "
            f"| timeout: {timeouts} | ناموفق: {failed}"
        )
    lines.extend(_full_change_sections(report.get("changes", {})))
    lines.extend(
        (
            "",
            "پلی‌لیست هندی:",
            f"{base}/playlist.m3u",
            "جایگزین دستی:",
            f"{base}/playlist-alternatives.m3u",
            "فیلم هندی:",
            f"{base}/movies.m3u",
            "موسیقی هندی:",
            f"{base}/music.m3u",
            f"https://github.com/{repository}/actions/runs/{run_id}",
        )
    )
    return "\n".join(lines)

def send_message(token: str, chat_id: str, text: str) -> None:
    """Send every chunk, retrying transient network failures with backoff.

    Permanent rejections (HTTP 4xx other than 429, or ``ok: false``) raise
    immediately; the caller already withholds delivery state so a later run
    can send the summary again.
    """
    chunks = utf16_chunks(text) or [""]
    for chunk in chunks:
        payload = json.dumps(
            {"chat_id": chat_id, "text": chunk, "disable_web_page_preview": True}
        ).encode("utf-8")
        for attempt in range(1, _TRANSIENT_ATTEMPTS + 1):
            request = Request(
                f"https://api.telegram.org/bot{token}/sendMessage",
                data=payload,
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            try:
                with open_public_url(request, timeout=20) as response:
                    result = json.loads(response.read(65536))
            except HTTPError as error:
                if error.code in _TRANSIENT_HTTP and attempt < _TRANSIENT_ATTEMPTS:
                    time.sleep(_TRANSIENT_BACKOFF * attempt)
                    continue
                raise
            except (URLError, TimeoutError, OSError):
                if attempt < _TRANSIENT_ATTEMPTS:
                    time.sleep(_TRANSIENT_BACKOFF * attempt)
                    continue
                raise
            if result.get("ok") is not True:
                raise RuntimeError("Telegram API did not accept the message")
            break


def main() -> int:
    token, chat = os.environ.get("TG_TOKEN"), os.environ.get("TG_CHAT")
    if not token or not chat:
        print("::warning::Telegram secrets are not configured; skipping notification.")
        return 0
    report = read_json(Path(".cache/iptv/last_run.json"))
    state_path = Path(".cache/iptv/alerts.json")
    previous = read_json(state_path)
    failed = os.environ.get("BUILD_JOB_STATUS") != "success" or report.get("status") in {
        "failed",
        "blocked",
    }
    events, state = alert_plan(report, previous, failed)
    repository, run_id = os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_RUN_ID"]
    run_key = f"{repository}/{run_id}/{os.environ.get('GITHUB_RUN_ATTEMPT', '1')}"
    # A local build is not proof of a successful Git push. Only the publisher's
    # explicit output can authorize a change summary; never announce a dry run,
    # blocked build, or failed/stale publication as a successful update.
    changed = (
        not failed
        and os.environ.get("PLAYLIST_CHANGED") == "true"
        and report.get("status") in {"published", "unchanged"}
    )
    summary = changed and previous.get("last_summary_run") != run_key
    indian_outcome = os.environ.get("INDIAN_BUILD_OUTCOME", "")
    indian_report = (
        read_json(Path("indian/.cache/iptv/last_run.json"))
        if os.environ.get("INDIAN_CHANGED") == "true" and not failed
        else {}
    )
    indian_summary = (
        not failed
        and indian_outcome == "success"
        and indian_report.get("status") in {"published", "unchanged"}
        and previous.get("last_indian_summary_run") != run_key
    )
    indian_failure = indian_outcome == "failure" and not previous.get("indian_failure_active")
    for key in ("last_summary_run", "last_indian_summary_run"):
        if key in previous:
            state[key] = previous[key]
    if indian_outcome == "failure":
        state["indian_failure_active"] = True
    elif indian_outcome == "success":
        state.pop("indian_failure_active", None)
    elif previous.get("indian_failure_active"):
        state["indian_failure_active"] = True
    metrics_path = Path(".cache/iptv/metrics-alert.txt")
    metrics_text = ""
    if not failed and metrics_path.is_file():
        metrics_text = metrics_path.read_text(encoding="utf-8").strip()
    if not events and not summary and not indian_summary and not indian_failure and not metrics_text:
        atomic_write(state_path, json_text(state))
        print(
            "No unpublished change summary or new targeted incident; Telegram notification suppressed."
        )
        return 0
    parts = []
    if summary:
        parts.append(message_text(report, repository, run_id, changed=True))
    if indian_summary:
        parts.append(indian_message_text(indian_report, repository, run_id))
    if indian_failure:
        parts.append(
            "⚠️ بررسی پلی‌لیست هندی ناموفق بود؛ فایل قبلی حفظ شد.\n"
            + f"https://github.com/{repository}/actions/runs/{run_id}"
        )
    if metrics_text:
        parts.append("⚠️ هشدار عملکرد\n" + metrics_text)
    if events:
        text = "⚠️ هشدار هدفمند IPTV\n" + "\n".join(event["title"][:250] for event in events[:10])
        if len(events) > 10:
            text += f"\nو {len(events) - 10} مورد دیگر؛ گزارش اجرا را ببینید."
        text += f"\nhttps://github.com/{repository}/actions/runs/{run_id}"
        parts.append(text)
    # Keep targeted warnings first so Telegram's size limit cannot hide them
    # behind the ordinary summary/download links.
    text = "\n\n".join(reversed(parts))
    try:
        send_message(token, chat, text)
        # Record delivery only after Telegram accepted it; failed delivery can retry.
        if summary:
            state["last_summary_run"] = run_key
        if indian_summary:
            state["last_indian_summary_run"] = run_key
        atomic_write(state_path, json_text(state))
        print("Telegram notification accepted by the API.")
    except Exception as error:
        # Do not print Request/HTTPError URLs: they contain the bot token.
        print(f"Telegram notification failed ({type(error).__name__}).", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
