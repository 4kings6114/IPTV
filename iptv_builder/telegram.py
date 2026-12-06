"""Telegram summaries with real newlines and checked API responses."""

import json
import os
import sys
from pathlib import Path
from urllib.request import Request, urlopen

from .alerts import alert_plan
from .storage import atomic_write, json_text, read_json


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
        f"اضافه: {report.get('added', 0)} | حذف: {report.get('removed', 0)}",
        f"تغییر آدرس: {report.get('changed_urls', 0)} | کیفیت بهتر/کمتر: {report.get('upgraded', 0)}/{report.get('downgraded', 0)}",
        f"بازیابی‌شده: {report.get('recovered', 0)} | نتیجهٔ سلامت از کش: {report.get('cached_links', 0)}"
        + (
            f" | بک‌آف مرده: {report['cached_dead_links']}"
            if report.get("cached_dead_links")
            else ""
        ),
        f"لینک‌های ناموفق: {len(report.get('unavailable_links', []))}",
        f"نگه‌داری موقت بدون تأیید سلامت: {report.get('retained_unverified', 0)}",
    ]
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
    for key, label in (
        ("added_channels", "جدید"),
        ("removed_channels", "حذف‌شده"),
        ("name_changes", "تغییر نام"),
        ("epg_gained", "دارای برنامهٔ جدید"),
    ):
        items = changes.get(key, [])
        if isinstance(items, list) and items:

            def clean(value):
                return " ".join(str(value).split())[:70]

            examples = [clean(item.get("name", "")) for item in items[:3] if isinstance(item, dict)]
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
    return "\n".join(
        (
            "🇮🇳 پلی‌لیست هندی به‌روزرسانی شد",
            f"شبکه‌ها: {report.get('channels', '?')} | اضافه: {report.get('added', 0)} | حذف: {report.get('removed', 0)}",
            f"لینک‌های دارای جایگزین: {report.get('alternatives', {}).get('channels_with_alternative', 0)}",
            "",
            "پلی‌لیست هندی:",
            f"{base}/playlist.m3u",
            "جایگزین دستی:",
            f"{base}/playlist-alternatives.m3u",
            f"https://github.com/{repository}/actions/runs/{run_id}",
        )
    )


def send_message(token: str, chat_id: str, text: str) -> None:
    payload = json.dumps(
        {"chat_id": chat_id, "text": text[:4096], "disable_web_page_preview": True}
    ).encode("utf-8")
    request = Request(
        f"https://api.telegram.org/bot{token}/sendMessage",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urlopen(request, timeout=20) as response:
        result = json.loads(response.read(65536))
    if result.get("ok") is not True:
        raise RuntimeError("Telegram API did not accept the message")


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
    elif indian_outcome != "success" and previous.get("indian_failure_active"):
        state["indian_failure_active"] = True
    if not events and not summary and not indian_summary and not indian_failure:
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
