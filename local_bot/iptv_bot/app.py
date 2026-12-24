"""Private long-polling Telegram bot and read-only publication monitor."""

import argparse
import getpass
import hmac
import json
import re
import secrets
import sys
import time
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from .config import (
    HOUR_CYCLE,
    POLL_CYCLE,
    QUIET_ON,
    Config,
    ConfigurationError,
    atomic_json,
    instance_lock,
    load_config,
    quiet_active,
    read_json,
)
from .network import GitHub, ServiceError, Telegram
from .probe import (
    find_channel_in_m3u,
    format_clip_caption,
    format_probe_result,
    iter_m3u_channels,
    parse_clip_argument,
    probe_stream,
    record_clip,
)
from .views import (
    HELP,
    INLINE_CHANGES_LIMIT,
    LINKS,
    MENU,
    alerts_view,
    archive_view,
    changes_document_text,
    changes_view,
    channel_changes_lines,
    compact_report,
    dashboard_url,
    digest_view,
    downloads_view,
    epg_view,
    favorites_view,
    get_inline_keyboard,
    health_view,
    links_text,
    normalized,
    now_playing_page,
    now_playing_view,
    profiles,
    programme_at,
    random_row,
    raw_url,
    resolve_download,
    schedule_view,
    search,
    settings_view,
    stats,
    total_listed_changes,
    trend_view,
    update_summary,
    uptime_view,
    version_view,
    watch_view,
    weekly_view,
)


def log(text):
    print(datetime.now(timezone.utc).strftime("%H:%M:%S UTC"), text, flush=True)


def local_bot_version():
    """Version shipped inside this package; empty when the file is missing."""
    path = Path(__file__).resolve().parents[1] / "VERSION"
    try:
        text = path.read_text(encoding="utf-8").strip()
    except OSError:
        return ""
    return text if re.fullmatch(r"[0-9A-Za-z][0-9A-Za-z._-]{0,31}", text) else ""


_QUALITY_VARIANT = re.compile(r"(?:sd|hd|fhd|uhd|4k|\d{3,4}p)", re.I)


def stable_channel_id(tvg_id):
    """Mirror of the builder's stable_id for matching catalog identities."""
    value = (tvg_id or "").strip().casefold()
    stem, separator, variant = value.partition("@")
    stem = re.sub(r"\.gb$", ".uk", stem)
    if not separator or _QUALITY_VARIANT.fullmatch(variant):
        return stem
    return f"{stem}@{variant}"


def base_display_name(name):
    """Mirror of the builder's base_name for name:-style identities."""
    value = re.sub(r"\s*\(?\d{3,4}\s*p\)?", "", str(name or ""), flags=re.I)
    value = re.sub(r"\s*\[.*?\]", "", value)
    value = re.sub(r"\b(?:FHD|UHD|HD|4K|SD)\b", "", value, flags=re.I)
    return re.sub(r"\s+", " ", value).strip().casefold()


def identity_of_entry(entry):
    """Catalog-space identity for one playlist entry (mirrors the builder)."""
    if not isinstance(entry, dict):
        return ""
    channel_id = (entry.get("x_tvg_id") or "") or (entry.get("tvg_id") or "")
    if channel_id:
        return "id:" + stable_channel_id(channel_id)
    base = base_display_name(entry.get("name", ""))
    return f"name::{base}" if base else ""


def lookup_identity(by_identity, identity):
    """Map a catalog identity to the key used in an entry-identity map."""
    if isinstance(identity, str) and identity.startswith("name:"):
        parts = identity.split(":", 2)
        if len(parts) == 3:
            return f"name::{parts[2]}"
    return identity


def entry_matches_identity(entry, identity):
    """True when one playlist entry belongs to a catalog identity."""
    if not isinstance(entry, dict) or not isinstance(identity, str) or not identity:
        return False
    found = identity_of_entry(entry)
    if identity.startswith("id:"):
        return found == identity
    if identity.startswith("name:"):
        parts = identity.split(":", 2)
        base = parts[2] if len(parts) == 3 else ""
        return bool(base) and found == f"name::{base}"
    return False


def run_text(config, run):
    if not run:
        return "هنوز اجرای Update playlist پیدا نشد."
    status = {"completed": "پایان‌یافته", "in_progress": "در حال اجرا", "queued": "در صف"}.get(
        run.get("status"), "نامشخص"
    )
    result = {
        "success": "موفق",
        "failure": "ناموفق",
        "cancelled": "لغوشده",
        "timed_out": "اتمام مهلت",
    }.get(run.get("conclusion"), "هنوز نتیجه ندارد")
    return f"✅ وضعیت Update playlist\n{status} · {result}\nhttps://github.com/{config.repository}/actions/runs/{run['id']}"


class Bot:
    def __init__(self, config, data_dir, telegram=None, github=None, pairing_code=None):
        self.config, self.data_dir = config, data_dir
        self.telegram = telegram or Telegram(config.token)
        self.github = github or GitHub(config)
        self.state = read_json(data_dir / "state.json")
        self.report = read_json(data_dir / "report.json", maximum=32 * 1024 * 1024)
        self.favorites = read_json(
            data_dir / "favorites.json", default={"items": [], "status": {}}
        )
        self.pin = pairing_code or secrets.token_urlsafe(9)
        self.run_cache = {}
        self.run_checked = -float("inf")
        self.pages_cache = []
        self.pages_checked = -float("inf")
        self.last_trigger = -float("inf")
        self.next_check = 0.0
        self._validate_state()
        self._validate_report_cache()
        self._validate_favorites()

    def _validate_report_cache(self):
        if not self.report:
            return
        report = self.report
        catalog = report.get("channel_catalog")
        profiles = report.get("profiles")
        changes = report.get("changes")
        if (
            type(report.get("channels")) is not int
            or not isinstance(catalog, list)
            or any(
                not isinstance(row, dict)
                or any(
                    not isinstance(row.get(key), str)
                    for key in ("name", "group", "identity", "status")
                )
                for row in catalog
            )
            or not isinstance(report.get("groups"), dict)
            or not isinstance(profiles, dict)
            or any(
                not isinstance(item, dict) or not isinstance(item.get("file"), str)
                for item in profiles.values()
            )
            or not isinstance(changes, dict)
            or any(
                not isinstance(value, list) or any(not isinstance(name, str) for name in value)
                for value in changes.values()
            )
        ):
            raise ConfigurationError(
                "Invalid report cache. Back up and remove data/report.json; it will be restored without replaying notifications."
            )

    def _validate_state(self):
        import re

        if type(self.state.get("offset", 0)) is not int or self.state.get("offset", 0) < 0:
            raise ConfigurationError("Invalid Telegram offset in local state.")
        pending = self.state.get("pending", [])
        if (
            not isinstance(pending, list)
            or len(pending) > 20
            or any(
                not isinstance(sha, str) or not re.fullmatch(r"[0-9a-f]{40}", sha)
                for sha in pending
            )
        ):
            raise ConfigurationError("Invalid publication queue in local state.")
        seen = self.state.get("last_seen")
        if seen is not None and (
            not isinstance(seen, str) or not re.fullmatch(r"[0-9a-f]{40}", seen)
        ):
            raise ConfigurationError("Invalid publication cursor in local state.")
        deferred = self.state.get("deferred")
        if deferred is not None and (
            not isinstance(deferred, list)
            or len(deferred) > 10
            or any(not isinstance(text, str) for text in deferred)
        ):
            raise ConfigurationError("Invalid deferred notifications in local state.")
        subjects = self.state.get("pending_subjects")
        if subjects is not None and (
            not isinstance(subjects, dict)
            or len(subjects) > 40
            or any(
                not isinstance(key, str) or not isinstance(value, str)
                for key, value in subjects.items()
            )
        ):
            raise ConfigurationError("Invalid commit subjects in local state.")
        watch = self.state.get("watch")
        if watch is not None and (
            not isinstance(watch, dict)
            or len(watch) > 50
            or any(
                not isinstance(key, str)
                or not isinstance(entry, dict)
                or not isinstance(entry.get("name", ""), str)
                or not isinstance(entry.get("title", ""), str)
                for key, entry in watch.items()
            )
        ):
            raise ConfigurationError("Invalid watch reminders in local state.")
        for key in ("alert_targets", "fav_tokens"):
            mapping = self.state.get(key)
            if mapping is not None and (
                not isinstance(mapping, dict)
                or len(mapping) > 64
                or any(
                    not isinstance(map_key, str) or not isinstance(map_value, str)
                    for map_key, map_value in mapping.items()
                )
            ):
                raise ConfigurationError("Invalid callback targets in local state.")

    def _validate_favorites(self):
        items = self.favorites.get("items", [])
        status = self.favorites.get("status", {})
        if (
            not isinstance(items, list)
            or len(items) > 200
            or any(
                not isinstance(item, dict)
                or not isinstance(item.get("identity"), str)
                or not item["identity"]
                or len(item["identity"]) > 200
                or not isinstance(item.get("name"), str)
                or not isinstance(item.get("group", ""), str)
                for item in items
            )
            or not isinstance(status, dict)
            or len(status) > 400
            or any(
                not isinstance(key, str) or not isinstance(value, str)
                for key, value in status.items()
            )
        ):
            raise ConfigurationError(
                "Invalid favorites in data/favorites.json; back up and remove that file to start fresh."
            )

    def save(self):
        atomic_json(self.data_dir / "state.json", self.state)

    def send(self, text):
        if self.config.owner_chat_id:
            self.telegram.send(self.config.owner_chat_id, text, MENU)

    def push(self, text, *, urgent=False):
        """Automated notification: respects quiet hours unless urgent."""
        if self.config.owner_chat_id is None:
            return
        if not urgent and quiet_active(self.config):
            deferred = self.state.get("deferred")
            if not isinstance(deferred, list):
                deferred = []
            # Keep the newest 10; never silently drop the incoming message
            # just because the deferred queue is already full.
            deferred.append(text)
            self.state["deferred"] = deferred[-10:]
            self.save()
            return
        self.send(text)

    def flush_deferred(self):
        if quiet_active(self.config):
            return
        # Deliver one message at a time and only remove it after Telegram
        # accepted it, so a mid-loop failure retries the rest instead of
        # wiping the whole queue from disk.
        while True:
            items = self.state.get("deferred")
            if not items:
                return
            text = items[0]
            if not isinstance(text, str):
                self.state["deferred"] = items[1:]
                if not self.state["deferred"]:
                    self.state.pop("deferred", None)
                self.save()
                continue
            self.send(text)
            self.state["deferred"] = items[1:]
            if not self.state["deferred"]:
                self.state.pop("deferred", None)
            self.save()

    def _save_favorites(self):
        atomic_json(self.data_dir / "favorites.json", self.favorites)

    def _send_publication_summary(self, report, sha, *, initial=False, auto=False, note=None):
        if auto:
            # Compact notification; full statistics are in /stats and the
            # complete added/recovered/removed lists in /changes.
            text = update_summary(self.config, report, sha, initial=initial)
            if note:
                text += "\n\n" + note
            self.push(text)
            return
        # Manual /changes: full lists inline when small, .txt document when large.
        total = total_listed_changes(report)
        send_doc = getattr(self.telegram, "send_document", None)
        if total > INLINE_CHANGES_LIMIT and callable(send_doc) and self.config.owner_chat_id:
            head = changes_view(self.config, report, sha, include_all_changes=False)
            if note:
                head += "\n\n" + note
            self.send(head)
            doc_bytes = changes_document_text(report, sha).encode("utf-8")
            short_sha = (sha or "latest")[:7]
            try:
                send_doc(
                    self.config.owner_chat_id,
                    f"changes-{short_sha}.txt",
                    doc_bytes,
                    caption=f"📋 فهرست کامل تغییرات ({total} شبکه)",
                )
                return
            except ServiceError:
                self.send("\n".join(channel_changes_lines(report)).lstrip("\n"))
                return
        text = changes_view(self.config, report, sha)
        if note:
            text += "\n\n" + note
        self.send(text)

    def latest_run(self, now):
        if now - self.run_checked >= 60:
            self.run_cache = self.github.latest_run()
            self.run_checked = now
        return self.run_cache

    def _load_epg_catalog(self):
        now_mono = time.monotonic()
        catalog = self.pages_cache
        if now_mono - self.pages_checked >= 600:
            try:
                full = self.github.pages_report()
                if isinstance(full, dict):
                    catalog = list(full.get("channel_catalog") or []) + list(
                        full.get("indian_catalog") or []
                    )
                    self.pages_cache = catalog
                    self.pages_checked = now_mono
            except (ServiceError, AttributeError):
                if not catalog and isinstance(self.report, dict):
                    catalog = self.report.get("channel_catalog") or []
        return catalog

    def _send_playlist_file(self, target):
        try:
            data = self.github.playlist_file(target)
            doc_name = target.replace("/", "-")
            self.telegram.send_document(
                self.config.owner_chat_id,
                doc_name,
                data,
                caption=f"📥 {target}",
            )
        except ServiceError:
            if target.endswith(("playlist-dvr.m3u", "playlist-en-groups.m3u", "lineup.json")):
                fallback = dashboard_url(self.config).rstrip("/") + "/" + target
            else:
                fallback = raw_url(self.config, target)
            self.send(f"دریافت مستقیم {target} ناموفق بود؛ لینک مستقیم:\n{fallback}")

    def _run_probe(self, query, *, snapshot=False):
        term = (query or "").strip()
        if not term or len(term) > 128:
            self.send(
                "استفاده: /probe irib 2 یا /probe #1\n"
                "برای دریافت عکس لحظه‌ای: /probe snap irib 2"
            )
            return
        try:
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت فهرست شبکه‌ها برای تست زنده ناموفق بود.")
            return
        ch, total = find_channel_in_m3u(text, term)
        if not ch:
            groups = {}
            for entry in iter_m3u_channels(text):
                group = (entry.get("group") or "").strip()
                if group:
                    groups.setdefault(group.casefold(), group)
            group = groups.get(term.casefold())
            if group and not snapshot:
                self._run_group_probe(text, group)
                return
            self.send("شبکه‌ای با این نام یا شماره در playlist.m3u پیدا نشد.")
            return
        result, photo = probe_stream(
            ch["url"], ch.get("headers"), snapshot=snapshot
        )
        msg = format_probe_result(ch, result, total_matches=total)
        if photo:
            send_photo = getattr(self.telegram, "send_photo", None)
            if callable(send_photo):
                try:
                    send_photo(self.config.owner_chat_id, "probe.jpg", photo, caption=msg)
                    return
                except ServiceError:
                    pass
        if (
            not snapshot
            and result.get("status") == "decoded"
            and result.get("video", True)
            and ch.get("chno", "").isdigit()
        ):
            kb = {
                "inline_keyboard": [
                    [
                        {"text": "📸 اسکرین‌شات لحظه‌ای", "callback_data": f"probe:snap:{ch['chno']}"},
                        {"text": "🎬 کلیپ ۸ ثانیه‌ای", "callback_data": f"probe:clip:{ch['chno']}"},
                    ]
                ]
            }
            self.telegram.send(self.config.owner_chat_id, msg, kb)
            return
        self.send(msg)

    def _run_group_probe(self, text, group, limit=10):
        entries = [
            entry
            for entry in iter_m3u_channels(text)
            if (entry.get("group") or "").strip().casefold() == group.casefold()
        ]
        if not entries:
            self.send(f"گروه «{group}» کانالی ندارد.")
            return
        selected = entries[:limit]
        lines = [f"🧪 تست گروه «{group}» ({len(selected)} از {len(entries)} شبکه):"]
        ok_count = fail_count = 0
        for entry in selected:
            res, _ = probe_stream(entry["url"], entry.get("headers"), snapshot=False)
            st = str(res.get("status", "failed"))
            name = entry.get("name") or "نامشخص"
            if st == "decoded":
                ok_count += 1
                extra = []
                if res.get("resolution"):
                    extra.append(f"{res['resolution']}p")
                if res.get("fps"):
                    extra.append(f"{res['fps']:g}fps")
                anoms = res.get("anomalies") or []
                if anoms:
                    extra.append("هشدار:" + ",".join(str(a) for a in anoms[:3]))
                suffix = f" ({' · '.join(extra)})" if extra else ""
                lines.append(f"✅ {name}{suffix}")
            else:
                fail_count += 1
                lines.append(f"⚠️ {name} — {st}")
        lines.append(f"\nجمع‌بندی: ✅ {ok_count} سالم · ⚠️ {fail_count} خطا")
        if len(entries) > len(selected):
            lines.append(f"نمایش {limit} مورد اول؛ برای شبکهٔ خاص: /probe <نام>")
        self.send("\n".join(lines))

    def _run_clip(self, argument, *, seconds=None):
        if seconds is None:
            term, duration = parse_clip_argument(argument)
        else:
            term, duration = (argument or "").strip(), seconds
        if not term or len(term) > 128:
            self.send(
                "استفاده: /clip <نام یا #شماره> [ثانیه بین 5 تا 15]\n"
                "مثال: /clip #1 8  یا  /clip irib 2 10"
            )
            return
        try:
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت فهرست شبکه‌ها برای ضبط کلیپ ناموفق بود.")
            return
        ch, total = find_channel_in_m3u(text, term)
        if not ch:
            self.send("شبکه‌ای با این نام یا شماره در playlist.m3u پیدا نشد.")
            return
        result, video = record_clip(ch["url"], ch.get("headers"), seconds=duration)
        caption = format_clip_caption(ch, result, total_matches=total)
        if video:
            send_video = getattr(self.telegram, "send_video", None)
            if callable(send_video):
                try:
                    send_video(
                        self.config.owner_chat_id,
                        "clip.mp4",
                        video,
                        caption=caption,
                        duration=int(result.get("seconds", duration)),
                    )
                    return
                except ServiceError:
                    self.send("❌ ارسال فایل ویدیویی به تلگرام ناموفق بود (فایل موقت حذف شد).")
                    return
        self.send(caption)

    def _run_important_check(
        self, argument="", *, heading="🩺 گزارش زنده شبکه‌های مهم", auto=False
    ):
        raw = (argument or "").strip()
        limit = 8
        if raw:
            if not raw.isdigit():
                self.send("استفاده: /important [تعداد بین 1 تا 24]\nمثال: /important 10")
                return
            limit = max(1, min(24, int(raw)))
        try:
            important_ids = self.github.important_channels()
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت important_channels.json یا playlist.m3u ناموفق بود.")
            return
        if not important_ids:
            self.send("فهرست important_channels.json خالی است.")
            return
        by_base_id = {}
        for ch in iter_m3u_channels(text):
            tid = (ch.get("tvg_id") or "").split("@", 1)[0].strip().casefold()
            if tid and tid not in by_base_id:
                by_base_id[tid] = ch
        selected = important_ids[:limit]
        ok_count = fail_count = miss_count = 0
        lines = [f"{heading} ({len(selected)} از {len(important_ids)}):"]
        for cid in selected:
            key = cid.split("@", 1)[0].strip().casefold()
            ch = by_base_id.get(key)
            if not ch:
                miss_count += 1
                lines.append(f"❓ {cid} — در playlist.m3u پیدا نشد")
                continue
            res, _ = probe_stream(ch["url"], ch.get("headers"), snapshot=False)
            st = str(res.get("status", "failed"))
            name = ch.get("name") or cid
            if st == "decoded":
                ok_count += 1
                height = res.get("resolution") or 0
                fps = res.get("fps") or 0
                extra = []
                if height:
                    extra.append(f"{height}p")
                if fps:
                    extra.append(f"{fps:g}fps")
                anoms = res.get("anomalies") or []
                if anoms:
                    extra.append("هشدار:" + ",".join(str(a) for a in anoms[:3]))
                suffix = f" ({' · '.join(extra)})" if extra else ""
                lines.append(f"✅ {name}{suffix}")
            else:
                fail_count += 1
                lines.append(f"⚠️ {name} — {st}")
        lines.append(f"\nجمع‌بندی: ✅ {ok_count} سالم · ⚠️ {fail_count} خطا · ❓ {miss_count} یافت‌نشده")
        if len(important_ids) > len(selected):
            lines.append(f"برای بررسی بیشتر: /important {min(24, len(important_ids))}")
        emit = self.push if auto else self.send
        emit("\n".join(lines))

    def check_daily_important(self, utc_now=None):
        hour = getattr(self.config, "daily_important_check_hour", -1)
        if self.config.owner_chat_id is None or type(hour) is not int or hour < 0:
            return False
        now_dt = utc_now or datetime.now(timezone.utc)
        today = now_dt.strftime("%Y-%m-%d")
        if now_dt.hour < hour or self.state.get("last_important_date") == today:
            return False
        self._run_important_check(
            "12", heading=f"📅 گزارش روزانه شبکه‌های مهم ({today} UTC)", auto=True
        )
        self.state["last_important_date"] = today
        self.save()
        return True

    # ------------------------------------------------------------------
    # Personal favorites (add/remove, live status pushes, personal playlist)
    # ------------------------------------------------------------------
    def _favorite_add(self, query):
        if not self.report:
            return "گزارش هنوز دریافت نشده است؛ کمی بعد دوباره تلاش کنید."
        term = normalized(query)
        matches = [
            row
            for row in self.report.get("channel_catalog", [])
            if isinstance(row, dict)
            and term in normalized(str(row.get("name", "")) + " " + str(row.get("identity", "")))
        ]
        if not matches:
            return f"«{query}» در آخرین گزارش پیدا نشد."
        row = matches[0]
        identity = str(row.get("identity", ""))
        items = self.favorites.setdefault("items", [])
        if any(item.get("identity") == identity for item in items):
            return f"«{row.get('name', '')}» قبلاً به علاقه‌مندی‌ها اضافه شده است."
        items.append(
            {
                "identity": identity,
                "name": str(row.get("name", "")),
                "group": str(row.get("group", "")),
            }
        )
        self.favorites.setdefault("status", {})[identity] = str(row.get("status", ""))
        self._save_favorites()
        return f"⭐ «{row.get('name', '')}» به علاقه‌مندی‌ها اضافه شد."

    def _favorite_remove(self, query):
        term = normalized(query)
        items = self.favorites.get("items", [])
        for item in list(items):
            if term in normalized(str(item.get("name", ""))):
                items.remove(item)
                self.favorites.get("status", {}).pop(item.get("identity", ""), None)
                self._save_favorites()
                return f"❌ «{item.get('name', '')}» از علاقه‌مندی‌ها حذف شد."
        return "موردی با این نام در علاقه‌مندی‌ها نیست."

    def _favorites_screen(self):
        items = self.favorites.get("items", [])
        text = favorites_view(items, self.favorites.get("status", {}))
        tokens = {}
        rows = []
        for item in items[:24]:
            token = secrets.token_hex(2)
            tokens[token] = str(item.get("identity", ""))
            rows.append(
                [
                    {
                        "text": f"❌ {str(item.get('name', ''))[:20]}",
                        "callback_data": f"fav:del:{token}",
                    }
                ]
            )
        rows.append(
            [
                {"text": "➕ افزودن", "callback_data": "fav:add"},
                {"text": "🔍 تست همه", "callback_data": "fav:test"},
            ]
        )
        rows.append([{"text": "📥 پلی‌لیست شخصی", "callback_data": "fav:playlist"}])
        self.state["fav_tokens"] = tokens
        self.save()
        return text, {"inline_keyboard": rows}

    def _favorite_check(self):
        items = self.favorites.get("items", [])
        if not items:
            self.send("فهرست علاقه‌مندی‌ها خالی است.")
            return
        try:
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت playlist.m3u برای تست علاقه‌مندی‌ها ناموفق بود.")
            return
        by_identity = {}
        for ch in iter_m3u_channels(text):
            key = identity_of_entry(ch)
            if key:
                by_identity.setdefault(key, ch)
        selected = items[:12]
        ok_count = fail_count = miss_count = 0
        lines = [f"⭐ تست شبکه‌های علاقه‌مندی ({len(selected)} از {len(items)}):"]
        for item in selected:
            identity = str(item.get("identity", ""))
            ch = by_identity.get(lookup_identity(by_identity, identity))
            name = str(item.get("name", "")) or identity
            if not ch:
                miss_count += 1
                lines.append(f"❓ {name} — در playlist.m3u پیدا نشد")
                continue
            res, _ = probe_stream(ch["url"], ch.get("headers"), snapshot=False)
            st = str(res.get("status", "failed"))
            if st == "decoded":
                ok_count += 1
                extra = []
                if res.get("resolution"):
                    extra.append(f"{res['resolution']}p")
                if res.get("fps"):
                    extra.append(f"{res['fps']:g}fps")
                suffix = f" ({' · '.join(extra)})" if extra else ""
                lines.append(f"✅ {name}{suffix}")
            else:
                fail_count += 1
                lines.append(f"⚠️ {name} — {st}")
        lines.append(f"\nجمع‌بندی: ✅ {ok_count} سالم · ⚠️ {fail_count} خطا · ❓ {miss_count} یافت‌نشده")
        self.send("\n".join(lines))

    def _send_personal_playlist(self):
        items = self.favorites.get("items", [])
        if not items:
            self.send("فهرست علاقه‌مندی‌ها خالی است؛ اول با /fav یا دکمهٔ «➕ افزودن» اضافه کنید.")
            return
        try:
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت playlist.m3u برای ساخت پلی‌لیست شخصی ناموفق بود.")
            return
        wanted = [str(item.get("identity", "")) for item in items if item.get("identity")]
        lines_out = ["#EXTM3U"]
        kept = 0
        pending_extinf = ""
        for raw_line in text.splitlines():
            line = raw_line.strip()
            if line.startswith("#EXTINF:"):
                pending_extinf = line
                continue
            if pending_extinf and line and not line.startswith("#"):
                head = pending_extinf.partition(",")[0]
                tvg = re.search(r'tvg-id="([^"]*)"', head)
                orig = re.search(r'x-original-tvg-id="([^"]*)"', head)
                pseudo = {
                    "tvg_id": tvg.group(1) if tvg else "",
                    "x_tvg_id": orig.group(1) if orig else "",
                    "name": pending_extinf.partition(",")[2].strip(),
                }
                if any(entry_matches_identity(pseudo, ident) for ident in wanted):
                    lines_out.append(pending_extinf)
                    lines_out.append(line)
                    kept += 1
                pending_extinf = ""
                continue
            if line.startswith("#") and not line.startswith("#EXTINF:"):
                continue
        if not kept:
            self.send("هیچ‌کدام از علاقه‌مندی‌ها در playlist.m3u پیدا نشد.")
            return
        data = ("\n".join(lines_out) + "\n").encode("utf-8")
        send_doc = getattr(self.telegram, "send_document", None)
        if callable(send_doc) and self.config.owner_chat_id:
            try:
                send_doc(
                    self.config.owner_chat_id,
                    "personal.m3u",
                    data,
                    caption=f"⭐ پلی‌لیست شخصی شما ({kept} شبکه)",
                )
                return
            except ServiceError:
                pass
        self.send(f"ارسال فایل personal.m3u ناموفق شد؛ {kept} شبکه آماده شد.")

    def _favorite_transitions(self, report):
        items = self.favorites.get("items")
        if not items:
            return
        status_map = self.favorites.get("status")
        if not isinstance(status_map, dict):
            status_map = {}
            self.favorites["status"] = status_map
        catalog = {
            row.get("identity"): row
            for row in report.get("channel_catalog", [])
            if isinstance(row, dict) and row.get("identity")
        }
        new_status = dict(status_map)
        for item in items:
            identity = item.get("identity", "")
            name = str(item.get("name", "")) or identity
            row = catalog.get(identity)
            old = status_map.get(identity)
            if row is None:
                if old is not None and old != "missing":
                    new_status[identity] = "missing"
                    self.push(f"⚠️ شبکهٔ علاقه‌مندی «{name}» دیگر در گزارش نیست.", urgent=True)
                continue
            st = str(row.get("status", ""))
            new_status[identity] = st
            healthy = st in {"healthy", "ok"}
            if old is None:
                continue
            if old == "missing":
                self.push(f"↩️ «{name}» دوباره در گزارش است.")
                continue
            old_healthy = old in {"healthy", "ok"}
            if old_healthy and not healthy:
                self.push(f"❌ شبکهٔ علاقه‌مندی «{name}» خراب شد ({st}).", urgent=True)
            elif not old_healthy and healthy:
                self.push(f"✅ شبکهٔ علاقه‌مندی «{name}» دوباره سالم شد.")
        self.favorites["status"] = new_status
        self._save_favorites()

    # ------------------------------------------------------------------
    # EPG watch reminders, trend, digest, version notice, random, /best
    # ------------------------------------------------------------------
    def _watch_items(self):
        watch = self.state.get("watch")
        return watch if isinstance(watch, dict) else {}

    def check_watch_reminders(self, now_epoch=None):
        if self.config.owner_chat_id is None:
            return
        items = self._watch_items()
        if not items:
            return
        import time as _time

        now = _time.time() if now_epoch is None else float(now_epoch)
        catalog = self._load_epg_catalog()
        by_id = {
            row.get("identity"): row
            for row in catalog
            if isinstance(row, dict) and row.get("identity")
        }
        changed = False
        for identity, entry in list(items.items()):
            row = by_id.get(identity)
            if not row:
                continue
            current, _ = programme_at(row, now)
            title = str(current.get("title", "")) if isinstance(current, dict) else ""
            if not title:
                continue
            previous = entry.get("title", "")
            if previous and previous != title:
                self.push(f"📺 «{entry.get('name', identity)}» الان پخش می‌شود:\n{title}")
            if previous != title:
                entry["title"] = title
                changed = True
        if changed:
            self.save()

    def _append_trend(self, report, sha):
        epg = report.get("epg") if isinstance(report.get("epg"), dict) else {}
        total = report.get("channels", 0) or 0
        covered = epg.get("covered", 0) or 0
        entry = {
            "ts": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "sha": str(sha)[:7],
            "channels": total,
            "added": report.get("added", 0),
            "removed": report.get("removed", 0),
            "changed": report.get("changed_urls", 0),
            "epg": round(100.0 * covered / total, 1) if total and covered else None,
            "dead": report.get("unavailable_count", 0),
        }
        path = self.data_dir / "trend.jsonl"
        old_lines = []
        if path.exists():
            try:
                old_lines = [
                    line for line in path.read_text(encoding="utf-8").splitlines() if line.strip()
                ][-59:]
            except OSError:
                old_lines = []
        old_lines.append(json.dumps(entry, ensure_ascii=False))
        try:
            path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
            path.write_text("\n".join(old_lines) + "\n", encoding="utf-8")
        except OSError:
            pass

    def _read_trend(self):
        path = self.data_dir / "trend.jsonl"
        if not path.exists():
            return []
        entries = []
        try:
            for line in path.read_text(encoding="utf-8").splitlines():
                if not line.strip():
                    continue
                try:
                    value = json.loads(line)
                except ValueError:
                    continue
                if isinstance(value, dict) and type(value.get("channels")) is int:
                    entries.append(value)
        except OSError:
            return []
        return entries[-60:]

    def check_digest(self, utc_now=None):
        hour = self.config.digest_hour
        if hour < 0 or self.config.owner_chat_id is None:
            return False
        now = utc_now or datetime.now(timezone.utc)
        today = now.strftime("%Y-%m-%d")
        # Fire once per day at or after the configured hour so a restart during
        # that exact hour never silently skips the whole day's digest.
        if now.hour < hour or self.state.get("last_digest_date") == today:
            return False
        # Push first: a Telegram failure must not mark the day as delivered.
        # Quiet-hour deferral still records the message inside push().
        self.push(digest_view(self.report, self.favorites, self._read_trend()))
        self.state["last_digest_date"] = today
        self.save()
        return True

    def check_weekly(self, utc_now=None):
        """Once per week (Friday, at/after the digest hour) push the weekly report."""
        hour = self.config.digest_hour
        if hour < 0 or self.config.owner_chat_id is None:
            return False
        now = utc_now or datetime.now(timezone.utc)
        if now.weekday() != 4 or now.hour < hour:
            return False
        week = now.strftime("%G-W%V")
        if self.state.get("last_weekly_week") == week:
            return False
        # Deliver (or defer) before marking the week so a failed send retries.
        self.push(weekly_view(self.report, self._load_epg_catalog(), self._read_trend()))
        self.state["last_weekly_week"] = week
        self.save()
        return True

    def check_version(self, utc_now=None):
        if self.config.owner_chat_id is None:
            return False
        local = local_bot_version()
        if not local:
            return False
        today = (utc_now or datetime.now(timezone.utc)).strftime("%Y-%m-%d")
        if self.state.get("version_date") == today:
            return False
        try:
            remote = self.github.bot_version()
        except ServiceError:
            # Transient failure: retry on the next poll instead of silently
            # suppressing the version check for the rest of the day.
            return False
        if not isinstance(remote, str) or not remote or remote == local:
            self.state["version_date"] = today
            self.save()
            return False
        seen = self.state.get("seen_versions")
        if not isinstance(seen, list):
            seen = []
        if remote in seen:
            self.state["version_date"] = today
            self.save()
            return False
        # Notify first; only mark the day/version after Telegram accepted the
        # message (or queued it for quiet hours) so a failed send can retry.
        self.push(
            f"🆕 نسخهٔ جدید بات محلی: {remote} (نسخهٔ فعلی {local}).\n"
            "برای ارتقا، بستهٔ جدید را دانلود کنید و پوشهٔ data را به آن منتقل کنید."
        )
        self.state["version_date"] = today
        self.state["seen_versions"] = (seen + [remote])[-10:]
        self.save()
        return True

    def _send_random(self, group=""):
        if not self.report:
            self.send("گزارش هنوز دریافت نشده است.")
            return
        row = random_row(self.report, group)
        if not row:
            self.send(
                "🎲 کانال مناسبی پیدا نشد"
                + (f" در گروه «{group}»." if group else ".")
            )
            return
        self.state["random_group"] = group
        self.save()
        chno = str(row.get("chno", ""))
        lines = [
            "🎲 پیشنهاد تصادفی:",
            f"• {row.get('name')}",
            f"گروه: {row.get('group') or '—'} · وضعیت: {row.get('status') or '—'}",
        ]
        kb_rows = []
        if chno.isdigit():
            kb_rows.append(
                [
                    {"text": "🔍 تست زنده", "callback_data": f"probe:snap:{chno}"},
                    {"text": "🎬 کلیپ ۸ ثانیه‌ای", "callback_data": f"probe:clip:{chno}"},
                ]
            )
        kb_rows.append([{"text": "🎲 یکی دیگر", "callback_data": "rnd"}])
        self.telegram.send(
            self.config.owner_chat_id, "\n".join(lines), {"inline_keyboard": kb_rows}
        )

    def _run_best(self, argument):
        import re as _re

        term = (argument or "").strip()
        if not term or len(term) > 128:
            self.send("استفاده: /best <نام یا #شماره>\nمثال: /best bbc")
            return
        try:
            raw_m3u = self.github.playlist_file("playlist.m3u", maximum=4 * 1024 * 1024)
            text = raw_m3u.decode("utf-8", "replace")
        except ServiceError:
            self.send("دریافت playlist.m3u ناموفق بود.")
            return
        ch, _total = find_channel_in_m3u(text, term)
        if not ch:
            self.send("شبکه‌ای با این نام یا شماره پیدا نشد.")
            return
        candidates = [ch]
        try:
            raw_alt = self.github.playlist_file(
                "playlist-alternatives.m3u", maximum=4 * 1024 * 1024
            )
            alt_text = raw_alt.decode("utf-8", "replace")
        except ServiceError:
            alt_text = ""
        if alt_text:
            base_name = _re.sub(r"\s*\[جایگزین\]\s*$", "", ch.get("name", "")).casefold()
            primary_identity = identity_of_entry(ch)
            seen_urls = {ch.get("url", "")}
            for entry in iter_m3u_channels(alt_text):
                entry_name = _re.sub(
                    r"\s*\[جایگزین\]\s*$", "", entry.get("name", "")
                ).casefold()
                entry_identity = identity_of_entry(entry)
                matches = (primary_identity and entry_identity == primary_identity) or (
                    base_name and entry_name == base_name
                )
                if matches and entry.get("url") and entry["url"] not in seen_urls:
                    seen_urls.add(entry["url"])
                    candidates.append(entry)
        selected = candidates[:3]
        if len(selected) == 1:
            self.send(
                f"«{ch.get('name')}» جایگزین ثبت‌شده ندارد؛ فقط لینک اصلی تست می‌شود."
            )
        results = []
        for entry in selected:
            res, _ = probe_stream(entry["url"], entry.get("headers"), snapshot=False)
            results.append((entry, res))

        def rank(item):
            res = item[1]
            return (
                res.get("status") == "decoded",
                res.get("resolution") or 0,
                res.get("fps") or 0,
            )

        ordered = sorted(results, key=rank, reverse=True)
        lines = [f"⚖️ مقایسهٔ لینک‌های «{ch.get('name')}» ({len(ordered)} لینک):"]
        best_ok = bool(ordered) and rank(ordered[0])[0]
        for index, (entry, res) in enumerate(ordered):
            mark = "🏆" if best_ok and index == 0 else "•"
            st = str(res.get("status", "failed"))
            if st == "decoded":
                detail = f"{res.get('resolution') or 0}p · {res.get('fps') or 0}fps"
                anoms = res.get("anomalies") or []
                if anoms:
                    detail += " · هشدار:" + ",".join(str(a) for a in anoms[:3])
            else:
                detail = st
            label = (
                "جایگزین" if entry.get("name", "").endswith("[جایگزین]") else "اصلی"
            )
            lines.append(f"{mark} [{label}] {detail}")
        if best_ok:
            lines.append("\n🏆 بهترین نتیجهٔ فعلی در بالا است.")
        self.send("\n".join(lines))

    # ------------------------------------------------------------------
    # Alerts buttons, trigger menu, settings menu
    # ------------------------------------------------------------------
    def _alert_targets(self):
        targets = []
        watched = self.report.get("watched_failures")
        if isinstance(watched, list):
            for item in watched:
                if isinstance(item, dict):
                    name = str(item.get("name") or item.get("identity") or "").strip()
                    if name and name not in targets:
                        targets.append(name)
        pb = self.report.get("playback")
        if isinstance(pb, dict) and pb.get("enabled") and isinstance(pb.get("issues"), list):
            for item in pb["issues"]:
                if isinstance(item, dict):
                    name = str(item.get("name") or item.get("identity") or "").strip()
                    if name and name not in targets:
                        targets.append(name)
        return targets[:8]

    def _alerts_keyboard(self, targets):
        tokens = {}
        rows = []
        for name in targets:
            token = secrets.token_hex(2)
            tokens[token] = name
            rows.append(
                [{"text": f"🔍 {name[:18]}", "callback_data": f"aprobe:{token}"}]
            )
        self.state["alert_targets"] = tokens
        self.save()
        return {"inline_keyboard": rows}

    @staticmethod
    def _trigger_defaults():
        return {"mode": "normal", "force": False, "playback": False, "dry": False, "indian": False}

    def _trigger_opts(self):
        opts = self.state.get("trigger_opts")
        defaults = self._trigger_defaults()
        if not isinstance(opts, dict):
            return defaults
        merged = dict(defaults)
        if opts.get("mode") in {"normal", "quick", "full"}:
            merged["mode"] = opts["mode"]
        for key in ("force", "playback", "dry", "indian"):
            if isinstance(opts.get(key), bool):
                merged[key] = opts[key]
        return merged

    def _trigger_screen(self):
        opts = self._trigger_opts()

        def mark(value):
            return "✅" if value else "⬜"
        lines = [
            "🚀 اجرای دستی Update playlist",
            f"• حالت (mode): {opts['mode']}",
            f"• force_check: {mark(opts['force'])} — نادیده‌گرفتن کش سلامت",
            f"• playback_checks: {mark(opts['playback'])} — نمونه‌گیری ffmpeg",
            f"• dry_run: {mark(opts['dry'])} — بدون commit و بدون deploy",
            f"• skip_indian: {mark(opts['indian'])} — رد کردن پلی‌لیست هندی",
            "",
            "با دکمه‌ها تغییر دهید، سپس «اجرا» را بزنید.",
        ]
        kb = {
            "inline_keyboard": [
                [{"text": f"حالت: {opts['mode']}", "callback_data": "trg:mode"}],
                [
                    {"text": f"{mark(opts['force'])} force_check", "callback_data": "trg:force"},
                    {
                        "text": f"{mark(opts['playback'])} playback",
                        "callback_data": "trg:playback",
                    },
                ],
                [
                    {"text": f"{mark(opts['dry'])} dry_run", "callback_data": "trg:dry"},
                    {
                        "text": f"{mark(opts['indian'])} skip_indian",
                        "callback_data": "trg:indian",
                    },
                ],
                [
                    {"text": "🚀 اجرا", "callback_data": "trg:run"},
                    {"text": "✖️ انصراف", "callback_data": "trg:no"},
                ],
            ]
        }
        return "\n".join(lines), kb

    def _settings_screen(self):
        return settings_view(self.config), {
            "inline_keyboard": [
                [{"text": "⏱ فاصلهٔ بررسی", "callback_data": "set:poll"}],
                [{"text": "📅 گزارش روزانهٔ مهم", "callback_data": "set:imp"}],
                [{"text": "🗓 دیجست روزانه", "callback_data": "set:digest"}],
                [{"text": "🌙 ساعات سکوت", "callback_data": "set:quiet"}],
                [{"text": "🚀 اجرای دستی workflow", "callback_data": "set:dispatch"}],
            ]
        }

    def _handle_callback(self, callback):
        import re

        if self.config.owner_chat_id is None or not isinstance(callback, dict):
            return
        cb_id = callback.get("id")
        sender = callback.get("from", {})
        message = callback.get("message", {})
        chat = message.get("chat", {}) if isinstance(message, dict) else {}
        if not isinstance(sender, dict) or not isinstance(chat, dict):
            return
        chat_id, user_id = chat.get("id"), sender.get("id")
        if (
            chat.get("type") != "private"
            or type(chat_id) is not int
            or chat_id != self.config.owner_chat_id
            or user_id != chat_id
        ):
            return
        data = callback.get("data", "")
        if not isinstance(data, str) or len(data) > 64:
            return
        answer = getattr(self.telegram, "answer_callback", None)
        if data.startswith("get:"):
            target = resolve_download(data[4:])
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال ارسال فایل…" if target else "گزینه نامعتبر")
                except ServiceError:
                    pass
            if target:
                self._send_playlist_file(target)
            return
        match = re.fullmatch(r"now:([a-z]{2,8}):([0-9]{1,4})", data)
        if match:
            flt, page = match.group(1), int(match.group(2))
            text, kb = now_playing_page(self._load_epg_catalog(), flt, page)
            msg_id = message.get("message_id")
            edit_fn = getattr(self.telegram, "edit_message", None)
            if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                try:
                    edit_fn(chat_id, msg_id, text, kb)
                except ServiceError:
                    self.telegram.send(chat_id, text, kb)
            else:
                self.telegram.send(chat_id, text, kb)
            if callable(answer) and cb_id:
                try:
                    answer(cb_id)
                except ServiceError:
                    pass
            return
        probe_match = re.fullmatch(r"probe:snap:([0-9]{1,6})", data)
        if probe_match:
            chno = probe_match.group(1)
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال تست و گرفتن اسکرین‌شات…")
                except ServiceError:
                    pass
            self._run_probe(f"#{chno}", snapshot=True)
            return
        clip_match = re.fullmatch(r"probe:clip:([0-9]{1,6})", data)
        if clip_match:
            chno = clip_match.group(1)
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال ضبط کلیپ کوتاه ۸ ثانیه‌ای…")
                except ServiceError:
                    pass
            self._run_clip(f"#{chno}", seconds=8)
            return
        aprobe_match = re.fullmatch(r"aprobe:([0-9a-f]{4,8})", data)
        if aprobe_match:
            name = (self.state.get("alert_targets") or {}).get(aprobe_match.group(1))
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال تست زنده…" if name else "هدف منقضی شده؛ دوباره /alerts بزنید")
                except ServiceError:
                    pass
            if name:
                self._run_probe(name)
            return
        if data == "rnd":
            if callable(answer) and cb_id:
                try:
                    answer(cb_id)
                except ServiceError:
                    pass
            self._send_random(str(self.state.get("random_group", "")))
            return
        fav_match = re.fullmatch(r"fav:del:([0-9a-f]{4,8})", data)
        if fav_match:
            identity = (self.state.get("fav_tokens") or {}).get(fav_match.group(1))
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال حذف…" if identity else "منقضی شده؛ دوباره /fav بزنید")
                except ServiceError:
                    pass
            if identity:
                items = self.favorites.get("items", [])
                for item in list(items):
                    if item.get("identity") == identity:
                        items.remove(item)
                        self.favorites.get("status", {}).pop(identity, None)
                        break
                self._save_favorites()
                text, kb = self._favorites_screen()
                msg_id = message.get("message_id")
                edit_fn = getattr(self.telegram, "edit_message", None)
                if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                    try:
                        edit_fn(chat_id, msg_id, text, kb)
                    except ServiceError:
                        self.telegram.send(chat_id, text, kb)
                else:
                    self.telegram.send(chat_id, text, kb)
            return
        if data == "fav:add":
            if callable(answer) and cb_id:
                try:
                    answer(cb_id)
                except ServiceError:
                    pass
            self.state["awaiting"] = "favorite"
            self.save()
            self.send("نام شبکه را بفرستید (مثال: bbc).\nبرای لغو: /cancel")
            return
        if data == "fav:test":
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال تست شبکه‌ها…")
                except ServiceError:
                    pass
            self._favorite_check()
            return
        if data == "fav:playlist":
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "در حال ساخت پلی‌لیست شخصی…")
                except ServiceError:
                    pass
            self._send_personal_playlist()
            return
        trg_match = re.fullmatch(r"trg:(mode|force|playback|dry|indian|run|no)", data)
        if trg_match:
            action = trg_match.group(1)
            opts = self._trigger_opts()
            if action == "no":
                if callable(answer) and cb_id:
                    try:
                        answer(cb_id, "لغو شد")
                    except ServiceError:
                        pass
                self.state.pop("trigger_opts", None)
                self.save()
                msg_id = message.get("message_id")
                edit_fn = getattr(self.telegram, "edit_message", None)
                if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                    try:
                        edit_fn(chat_id, msg_id, "✖️ اجرای دستی لغو شد.")
                    except ServiceError:
                        pass
                return
            if action == "mode":
                order = ["normal", "full", "quick"]
                opts["mode"] = order[(order.index(opts["mode"]) + 1) % len(order)]
            elif action == "run":
                if time.monotonic() - self.last_trigger < 300:
                    if callable(answer) and cb_id:
                        try:
                            answer(cb_id, "حداقل ۵ دقیقه بین دو اجرای دستی صبر کنید.")
                        except ServiceError:
                            pass
                    return
                if callable(answer) and cb_id:
                    try:
                        answer(cb_id, "در حال ارسال درخواست…")
                    except ServiceError:
                        pass
                try:
                    self.github.dispatch_workflow(
                        self.config.github_token,
                        force_check=opts["force"],
                        playback_checks=opts["playback"],
                        mode=opts["mode"],
                        dry_run=opts["dry"],
                        skip_indian=opts["indian"],
                    )
                except ServiceError:
                    self.send("ارسال درخواست workflow_dispatch به GitHub ناموفق بود.")
                    return
                self.last_trigger = time.monotonic()
                self.state.pop("trigger_opts", None)
                self.save()
                note = " (dry_run — بدون انتشار)" if opts["dry"] else ""
                text = (
                    f"🚀 درخواست ارسال شد — mode={opts['mode']}"
                    f" · force={'بله' if opts['force'] else 'خیر'}"
                    f" · playback={'بله' if opts['playback'] else 'خیر'}"
                    f" · skip_indian={'بله' if opts['indian'] else 'خیر'}{note}."
                )
                msg_id = message.get("message_id")
                edit_fn = getattr(self.telegram, "edit_message", None)
                if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                    try:
                        edit_fn(chat_id, msg_id, text)
                    except ServiceError:
                        self.telegram.send(chat_id, text)
                else:
                    self.telegram.send(chat_id, text)
                return
            else:
                opts[action] = not opts[action]
            self.state["trigger_opts"] = opts
            self.save()
            text, kb = self._trigger_screen()
            msg_id = message.get("message_id")
            edit_fn = getattr(self.telegram, "edit_message", None)
            if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                try:
                    edit_fn(chat_id, msg_id, text, kb)
                except ServiceError:
                    self.telegram.send(chat_id, text, kb)
            else:
                self.telegram.send(chat_id, text, kb)
            if callable(answer) and cb_id:
                try:
                    answer(cb_id)
                except ServiceError:
                    pass
            return
        set_match = re.fullmatch(r"set:(poll|imp|digest|quiet|dispatch)", data)
        if set_match:
            action = set_match.group(1)
            if action == "poll":
                cycle = POLL_CYCLE
                current = cycle.index(self.config.poll_seconds) if self.config.poll_seconds in cycle else 0
                self.config = replace(self.config, poll_seconds=cycle[(current + 1) % len(cycle)])
                self.next_check = 0.0
            elif action == "imp":
                cycle = HOUR_CYCLE
                current = (
                    cycle.index(self.config.daily_important_check_hour)
                    if self.config.daily_important_check_hour in cycle
                    else 0
                )
                self.config = replace(
                    self.config, daily_important_check_hour=cycle[(current + 1) % len(cycle)]
                )
            elif action == "digest":
                cycle = HOUR_CYCLE
                current = cycle.index(self.config.digest_hour) if self.config.digest_hour in cycle else 0
                self.config = replace(self.config, digest_hour=cycle[(current + 1) % len(cycle)])
            elif action == "quiet":
                if self.config.quiet_start >= 0:
                    self.config = replace(self.config, quiet_start=-1, quiet_end=-1)
                else:
                    self.config = replace(
                        self.config, quiet_start=QUIET_ON[0], quiet_end=QUIET_ON[1]
                    )
            elif action == "dispatch":
                if not self.config.allow_workflow_dispatch and not self.config.github_token:
                    if callable(answer) and cb_id:
                        try:
                            answer(cb_id, "برای فعال‌سازی github_token لازم است.")
                        except ServiceError:
                            pass
                    return
                self.config = replace(
                    self.config, allow_workflow_dispatch=not self.config.allow_workflow_dispatch
                )
            atomic_json(self.data_dir / "config.json", self.config.data())
            text, kb = self._settings_screen()
            msg_id = message.get("message_id")
            edit_fn = getattr(self.telegram, "edit_message", None)
            if callable(edit_fn) and type(msg_id) is int and msg_id > 0:
                try:
                    edit_fn(chat_id, msg_id, text, kb)
                except ServiceError:
                    self.telegram.send(chat_id, text, kb)
            else:
                self.telegram.send(chat_id, text, kb)
            if callable(answer) and cb_id:
                try:
                    answer(cb_id, "ذخیره شد")
                except ServiceError:
                    pass
            return

    def handle_update(self, update):
        """Ignore every non-owner chat after pairing; never trust usernames."""
        if "callback_query" in update:
            self._handle_callback(update.get("callback_query"))
            return
        message = update.get("message", {})
        if not isinstance(message, dict):
            return
        chat = message.get("chat", {})
        sender = message.get("from", {})
        if not isinstance(chat, dict) or not isinstance(sender, dict):
            return
        chat_id, user_id = chat.get("id"), sender.get("id")
        if (
            chat.get("type") != "private"
            or type(chat_id) is not int
            or chat_id <= 0
            or user_id != chat_id
        ):
            return
        text = message.get("text", "")
        if not isinstance(text, str) or len(text) > 4096:
            return
        if self.config.owner_chat_id is None:
            # Do not let the first stranger sending /start claim the bot.
            parts = text.strip().split()
            if (
                len(parts) != 2
                or parts[0] != "/start"
                or not hmac.compare_digest(parts[1].encode(), self.pin.encode())
            ):
                return
            candidate = replace(self.config, owner_chat_id=chat_id)
            # A failed welcome leaves pairing retryable; unauthorized users
            # never receive an acknowledgement or any project data.
            self.telegram.send(chat_id, "✅ اتصال امن انجام شد.\n" + HELP, MENU)
            atomic_json(self.data_dir / "config.json", candidate.data())
            self.config = candidate
            self.pin = ""
            log("Owner paired. Monitoring is active.")
            return
        if chat_id != self.config.owner_chat_id:
            return
        text = text.strip()
        command, _, argument = text.partition(" ")
        command = command.split("@", 1)[0].casefold()
        awaiting = self.state.get("awaiting")
        if awaiting:
            self.state.pop("awaiting", None)
            self.save()
            if awaiting == "favorite" and not command.startswith("/"):
                self.send(self._favorite_add(text))
                return
            if command == "/cancel":
                self.send("لغو شد.")
                return
        if command in {"/start", "/help"} or text in {"⚙️ راهنما", "❓ راهنما"}:
            self.send(HELP)
        elif command == "/links" or text == "📥 همه لینک‌ها":
            self.send(links_text(self.config))
        elif text == "🌐 داشبورد" or command == "/dashboard":
            self.send("🌐 داشبورد (در صورت فعال بودن Pages):\n" + dashboard_url(self.config))
        elif text in dict(LINKS):
            fname = dict(LINKS)[text]
            url = (
                dashboard_url(self.config).rstrip("/") + "/" + fname
                if fname.endswith(("playlist-dvr.m3u", "playlist-en-groups.m3u", "lineup.json"))
                else raw_url(self.config, fname)
            )
            self.send(text + "\n" + url)
        elif command == "/status" or text == "✅ وضعیت ساخت":
            try:
                run = self.latest_run(time.monotonic())
                text = run_text(self.config, run)
                extras = []
                try:
                    jobs = self.github.run_jobs(run["id"]) if run.get("id") else []
                except ServiceError:
                    jobs = []
                if isinstance(jobs, list) and jobs:
                    gate = None
                    deploy = None
                    for job in jobs:
                        if job.get("name") == "update":
                            for step in job.get("steps", []):
                                if step.get("name") == "Preflight sources and decide whether to skip":
                                    gate = step.get("conclusion")
                        if job.get("name") == "deploy-pages":
                            deploy = job.get("conclusion")
                    if gate == "success":
                        extras.append("🚦 گیت: عبور (build اجرا شد)")
                    elif gate == "skipped":
                        extras.append("🚦 گیت: skip (بدون نیاز به build)")
                    elif gate == "failure":
                        extras.append("🚦 گیت: خطا")
                    if deploy == "success":
                        extras.append("🚀 انتشار Pages: انجام شد")
                    elif deploy == "skipped":
                        extras.append("🚀 انتشار Pages: انجام نشد (dry_run یا بدون تغییر)")
                    elif deploy == "failure":
                        extras.append("🚀 انتشار Pages: ناموفق")
                if extras:
                    text += "\n" + "\n".join(extras)
            except ServiceError:
                text = "وضعیت GitHub فعلاً در دسترس نیست؛ کمی بعد دوباره تلاش کنید. گزارش قبلی حفظ شده است."
            self.send(text)
        elif command == "/get":
            if (argument or "").strip().casefold() in {"personal", "mine", "fav"}:
                self._send_personal_playlist()
                return
            target = resolve_download(argument)
            if not target:
                self.telegram.send(
                    self.config.owner_chat_id,
                    "📥 فایل موردنظر را با دکمه‌های زیر انتخاب کنید یا بنویسید: /get smart-tv\n"
                    "(گزینه‌های دیگر: music, movies, news, sports, kids, fa-en, indian-dvr, indian-lineup)",
                    get_inline_keyboard(),
                )
            else:
                self._send_playlist_file(target)
        elif command == "/now" or text == "📺 الآن در پخش":
            catalog = self._load_epg_catalog()
            if argument.strip():
                self.send(now_playing_view(catalog, argument))
            else:
                page_text, kb = now_playing_page(catalog, "all", 0)
                self.telegram.send(self.config.owner_chat_id, page_text, kb)
        elif command in {"/weekly", "/هفتگی"} or text.startswith("🗓 گزارش هفتگی"):
            self.send(weekly_view(self.report, self._load_epg_catalog(), self._read_trend()))
        elif command in {"/uptime", "/پایداری"} or text.startswith("🫀 پایداری"):
            if text.startswith("🫀 پایداری"):
                argument = text.removeprefix("🫀 پایداری").strip(" :")
            self.send(uptime_view(self._load_epg_catalog(), argument))
        elif command in {"/schedule", "/برنامه"} or text.startswith("📅 برنامهٔ امروز"):
            if text.startswith("📅 برنامهٔ امروز"):
                argument = text.removeprefix("📅 برنامهٔ امروز").strip(" :")
            self.send(schedule_view(self._load_epg_catalog(), argument))
        elif command == "/probe":
            arg = argument.strip()
            head, _, rest = arg.partition(" ")
            if head.casefold() in {"snap", "shot", "photo", "img", "عکس"} and rest.strip():
                self._run_probe(rest.strip(), snapshot=True)
            else:
                self._run_probe(arg, snapshot=False)
        elif command == "/clip":
            self._run_clip(argument)
        elif command in {"/important", "/watchcheck"}:
            self._run_important_check(argument)
        elif command == "/trigger":
            if not self.config.allow_workflow_dispatch:
                self.send(
                    "اجرای دستی workflow غیرفعال است (allow_workflow_dispatch=false).\n"
                    "برای فعال‌سازی، در فایل محلی config.json مقدار "
                    "\"allow_workflow_dispatch\": true و \"github_token\" را تنظیم کنید."
                )
            elif not self.config.github_token:
                self.send("github_token در config.json محلی تنظیم نشده است.")
            elif argument.strip():
                if time.monotonic() - self.last_trigger < 300:
                    self.send("حداقل ۵ دقیقه بین دو اجرای دستی صبر کنید.")
                else:
                    arg = argument.strip().lower()
                    opts = self._trigger_defaults()
                    opts["force"] = "force" in arg
                    opts["playback"] = "playback" in arg or "ffmpeg" in arg
                    opts["dry"] = "dry" in arg
                    opts["indian"] = "indian" in arg
                    if "quick" in arg:
                        opts["mode"] = "quick"
                    elif "full" in arg:
                        opts["mode"] = "full"
                    try:
                        self.github.dispatch_workflow(
                            self.config.github_token,
                            force_check=opts["force"],
                            playback_checks=opts["playback"],
                            mode=opts["mode"],
                            dry_run=opts["dry"],
                            skip_indian=opts["indian"],
                        )
                        self.last_trigger = time.monotonic()
                        note = " (dry_run — بدون انتشار)" if opts["dry"] else ""
                        self.send(
                            f"🚀 درخواست اجرای Update playlist ارسال شد — mode={opts['mode']}"
                            + (" · force_check" if opts["force"] else "")
                            + (" · playback_checks" if opts["playback"] else "")
                            + (" · skip_indian" if opts["indian"] else "")
                            + note
                            + "."
                        )
                    except ServiceError:
                        self.send("ارسال درخواست workflow_dispatch به GitHub ناموفق بود.")
            else:
                text, kb = self._trigger_screen()
                self.telegram.send(self.config.owner_chat_id, text, kb)
        elif command == "/fav" or text == "⭐ علاقه‌مندی‌ها":
            arg = argument.strip()
            if arg.lower().startswith("add "):
                self.send(self._favorite_add(arg[4:].strip()))
            elif arg.lower().startswith(("del ", "remove ")):
                self.send(self._favorite_remove(arg.split(" ", 1)[1].strip()))
            elif arg:
                self.send(self._favorite_add(arg))
            else:
                fav_text, kb = self._favorites_screen()
                self.telegram.send(self.config.owner_chat_id, fav_text, kb)
        elif command == "/watch":
            arg = argument.strip()
            watch = self._watch_items()
            if arg.lower().startswith("off "):
                term = normalized(arg[4:])
                removed = [
                    key
                    for key, entry in watch.items()
                    if term in normalized(str(entry.get("name", "")))
                ]
                for key in removed:
                    watch.pop(key, None)
                self.state["watch"] = watch
                self.save()
                self.send(
                    f"{len(removed)} یادآور حذف شد." if removed else "موردی با این نام در فهرست نیست."
                )
            elif arg:
                if not self.report:
                    self.send("گزارش هنوز دریافت نشده است؛ کمی بعد دوباره تلاش کنید.")
                    return
                term = normalized(arg)
                matches = [
                    row
                    for row in self.report.get("channel_catalog", [])
                    if isinstance(row, dict)
                    and term
                    in normalized(str(row.get("name", "")) + " " + str(row.get("identity", "")))
                ]
                if not matches:
                    self.send(f"«{arg}» در آخرین گزارش پیدا نشد.")
                    return
                row = matches[0]
                identity = str(row.get("identity", ""))
                watch[identity] = {"name": str(row.get("name", "")), "title": ""}
                self.state["watch"] = watch
                self.save()
                self.send(
                    f"📺 یادآور «{row.get('name', '')}» فعال شد؛ شروع هر برنامهٔ زنده از EPG اعلام می‌شود."
                )
            else:
                self.send(watch_view(list(watch.values())))
        elif command == "/random" or text == "🎲 شبکه تصادفی":
            self._send_random(argument.strip())
        elif command == "/trend" or text == "📈 روند":
            self.send(trend_view(self._read_trend()))
        elif command == "/settings" or text == "⚙️ تنظیمات":
            settings_text, kb = self._settings_screen()
            self.telegram.send(self.config.owner_chat_id, settings_text, kb)
        elif command == "/best":
            self._run_best(argument)
        elif text == "🔎 جستجو":
            self.send("نام شبکه را بفرستید؛ مثال: bbc\nیا از /search bbc استفاده کنید.")
        elif not self.report:
            self.send(
                "گزارش هنوز دریافت نشده است؛ لینک‌ها آماده‌اند، دریافت گزارش به‌صورت خودکار تلاش می‌شود."
            )
        elif command == "/alerts" or text in {"🚨 هشدار شبکه‌ها", "🚨 هشدارها"}:
            targets = self._alert_targets()
            if targets:
                self.telegram.send(
                    self.config.owner_chat_id,
                    alerts_view(self.report),
                    self._alerts_keyboard(targets),
                )
            else:
                self.send(alerts_view(self.report))
        elif command == "/stats" or text == "📊 آمار":
            self.send(stats(self.report))
        elif command == "/epg" or text == "📺 گزارش EPG":
            self.send(epg_view(self.report))
        elif command == "/health" or text == "🩺 سلامت لینک‌ها":
            self.send(health_view(self.report))
        elif command == "/profiles" or text == "📶 پروفایل‌ها":
            self.send(profiles(self.config, self.report))
        elif command == "/changes" or text == "🔄 آخرین تغییرات":
            self._send_publication_summary(
                self.report,
                self.report.get("publication_sha", self.state.get("report_sha", "")),
            )
        elif command == "/version" or text == "📦 آخرین نسخه":
            self.send(
                version_view(
                    self.config,
                    self.report,
                    self.report.get("publication_sha", self.state.get("report_sha", "")),
                )
            )
        elif command == "/archive" or text == "🗄 آرشیو":
            self.send(
                archive_view(
                    self.config,
                    self.report,
                    self.report.get("publication_sha", self.state.get("report_sha", "")),
                )
            )
        elif command == "/downloads" or text in {"📲 دانلود (اندروید/ویندوز/m3u)", "📄 آخرین m3u"}:
            try:
                releases = self.github.latest_release_assets()
            except ServiceError:
                releases = None
            self.send(
                downloads_view(
                    self.config,
                    self.report,
                    self.report.get("publication_sha", self.state.get("report_sha", "")),
                    releases,
                )
            )
        elif command == "/search":
            self.send(search(self.config, self.report, argument))
        elif not text.startswith("/"):
            self.send(search(self.config, self.report, text))
        else:
            self.send("دستور ناشناخته است. /help")

    def process_updates(self):
        updates = self.telegram.updates(self.state.get("offset", 0))
        for update in updates:
            if not isinstance(update, dict) or type(update.get("update_id")) is not int:
                continue
            if update["update_id"] < self.state.get("offset", 0):
                continue
            self.handle_update(update)
            # Advance only after handling/sending succeeds. A failed API send
            # can be retried on the next poll instead of silently losing input.
            self.state["offset"] = update["update_id"] + 1
            self.save()

    def check_publications(self, now):
        if self.config.owner_chat_id is None or now < self.next_check:
            return
        self.next_check = now + self.config.poll_seconds
        run = self.latest_run(now)
        if run.get("status") == "completed" and run.get("conclusion") in {
            "failure",
            "timed_out",
            "cancelled",
        }:
            fingerprint = f"{run['id']}/{run.get('run_attempt', 1)}"
            if self.state.get("last_failed_run") != fingerprint:
                self.push(
                    "⚠️ آخرین اجرای به‌روزرسانی موفق نبوده است.\n" + run_text(self.config, run),
                    urgent=True,
                )
                self.state["last_failed_run"] = fingerprint
                self.save()
        pending = self.state.get("pending", [])
        if not pending:
            raw_commits = self.github.commits(with_messages=True)
            if not raw_commits:
                return
            commits, subjects = [], {}
            for row in raw_commits:
                if isinstance(row, str) and re.fullmatch(r"[0-9a-f]{40}", row):
                    commits.append(row)
                elif (
                    isinstance(row, dict)
                    and isinstance(row.get("sha"), str)
                    and re.fullmatch(r"[0-9a-f]{40}", row["sha"])
                ):
                    commits.append(row["sha"])
                    subject = row.get("subject")
                    if isinstance(subject, str) and subject:
                        subjects[row["sha"]] = subject
                else:
                    raise ServiceError("GitHub")
            if not commits:
                return
            seen = self.state.get("last_seen")
            if seen is None:
                pending = commits[:1]
                self.state["initial"] = True
            elif seen in commits:
                pending = list(reversed(commits[: commits.index(seen)]))
            else:
                pending = list(reversed(commits))
                self.state["history_gap"] = True
            self.state["pending"] = pending
            self.state["pending_subjects"] = {
                sha: subjects[sha] for sha in pending if sha in subjects
            }
            self.save()
            if not pending and not self.report and seen:
                # Losing the optional search cache must not require deleting
                # delivery state or replaying an already delivered notification.
                cached = compact_report(self.github.report(seen))
                cached["publication_sha"] = seen
                atomic_json(self.data_dir / "report.json", cached)
                self.report = cached
        if self.state.get("history_gap"):
            self.push(
                "ℹ️ مرجع قبلی در ۲۰ انتشار اخیر پیدا نشد؛ حداکثر همین ۲۰ انتشار گزارش می‌شود و تاریخچهٔ قدیمی‌تر ممکن است جا مانده باشد."
            )
            self.state.pop("history_gap", None)
            self.save()
        if not pending:
            return
        sha = pending[0]
        report = compact_report(self.github.report(sha))
        report["publication_sha"] = sha
        subject = (self.state.get("pending_subjects") or {}).get(sha, "")
        note = None
        if subject.startswith('Revert "Auto-update playlist'):
            note = (
                "↩️ این انتشار، بازگردانیِ انتشار قبلی است "
                "(معمولاً پس از شکست در راستی‌آزمایی انتشار Pages)."
            )
        self._send_publication_summary(
            report, sha, initial=self.state.get("initial", False), auto=True, note=note
        )
        # Keep the old report in memory/on disk until a new one is validated
        # and delivered. No stream URLs or Telegram credentials enter this cache.
        atomic_json(self.data_dir / "report.json", report)
        self.report = report
        self.state.update(last_seen=sha, report_sha=sha, pending=pending[1:])
        self.state.pop("initial", None)
        self.save()
        self._append_trend(report, sha)
        self._favorite_transitions(report)
        log("Publication report delivered.")
        if self.state["pending"]:
            self.next_check = now + 10

    def run(self):
        self.telegram.call("getMe", {})
        webhook = self.telegram.call("getWebhookInfo", {})
        if not isinstance(webhook, dict):
            raise ServiceError("Telegram")
        if webhook.get("url"):
            raise ConfigurationError(
                "This bot has an active webhook. Stop its hosted service or use a NEW bot token; no webhook was deleted."
            )
        self.telegram.call(
            "setMyCommands",
            {
                "commands": [
                    {"command": command, "description": description}
                    for command, description in (
                    ("start", "منوی اصلی"),
                    ("links", "لینک‌های M3U"),
                    ("get", "ارسال فایل M3U/DVR/lineup"),
                    ("search", "جستجوی شبکه"),
                    ("now", "الآن در پخش (EPG)"),
                    ("schedule", "برنامهٔ امروز شبکه (به وقت تهران)"),
                    ("uptime", "پایداری ۳۰روزهٔ شبکه‌ها"),
                    ("weekly", "گزارش هفتگی روند و بدترین‌ها"),
                    ("alerts", "هشدار شبکه‌های مهم"),
                    ("changes", "فهرست کامل تغییرات"),
                    ("stats", "آمار کامل انتشار"),
                    ("epg", "گزارش پوشش EPG"),
                    ("health", "سلامت لینک‌ها"),
                    ("status", "وضعیت ساخت"),
                    ("version", "آخرین نسخهٔ داده"),
                    ("archive", "آرشیو تاریخ‌دار"),
                    ("downloads", "دانلود اندروید/ویندوز/m3u"),
                    ("important", "تست شبکه‌های مهم"),
                    ("best", "مقایسه جایگزین‌ها"),
                    ("probe", "تست زندهٔ شبکه"),
                    ("clip", "ضبط کلیپ تست"),
                    ("fav", "علاقه‌مندی‌های شخصی"),
                    ("watch", "یادآور برنامه"),
                    ("random", "کانال تصادفی"),
                    ("trend", "روند انتشارها"),
                    ("profiles", "پروفایل‌ها"),
                    ("dashboard", "داشبورد"),
                    ("settings", "تنظیمات بات"),
                    ("trigger", "اجرای دستی ساخت"),
                    ("help", "راهنما"),
                    )
                ]
            },
        )
        if self.config.owner_chat_id is None:
            print(f"\nSend this PRIVATE message to your bot: /start {self.pin}\n", flush=True)
            print(
                "کد بالا را فقط در گفت‌وگوی خصوصی با بات خودتان بفرستید؛ در چت/عکس عمومی منتشر نکنید."
            )
        log("Local bot is running. Stop with Ctrl+C. No repository writes are performed.")
        while True:
            try:
                self.flush_deferred()
                self.check_publications(time.monotonic())
                self.check_daily_important()
                self.check_digest()
                self.check_weekly()
                self.check_version()
                self.check_watch_reminders()
            except (ServiceError, ConfigurationError) as error:
                log(f"Publication check unavailable ({error}); previous report kept.")
                self.next_check = time.monotonic() + (
                    max(self.config.poll_seconds, error.retry_after)
                    if isinstance(error, ServiceError)
                    else self.config.poll_seconds
                )
            try:
                self.process_updates()
            except ServiceError as error:
                if error.code in {401, 404, 409}:
                    # 409 generally means another getUpdates consumer/webhook.
                    raise ConfigurationError(
                        "Telegram rejected polling (401/404/409). Check the LOCAL token and stop other instances/hosted bots."
                    ) from None
                log(
                    f"Telegram unavailable (HTTP {error.code}); retrying without discarding pending updates."
                )
                time.sleep(error.retry_after)


def setup(data_dir):
    print("تنظیم بات محلی — توکن را فقط همین‌جا وارد کنید، نه در چت.")
    print("If the token input is invisible, that is intentional.")
    token = getpass.getpass("Telegram bot token (hidden): ").strip()
    repository = input("Repository [4kings6114/IPTV]: ").strip() or "4kings6114/IPTV"
    config = Config(token, repository)
    atomic_json(data_dir / "config.json", config.data())
    # A new token may belong to another bot; its update IDs must start fresh.
    atomic_json(data_dir / "state.json", {})
    (data_dir / "report.json").unlink(missing_ok=True)
    print("تنظیمات فقط در data/config.json ذخیره شد. این پوشه را به کسی ندهید.")
    return config


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Private local IPTV Telegram bot; Python 3.10+, no external packages."
    )
    parser.add_argument(
        "--setup", action="store_true", help="Replace local configuration and pair again"
    )
    parser.add_argument(
        "--data-dir", type=Path, default=Path(__file__).resolve().parents[1] / "data"
    )
    args = parser.parse_args(argv)
    try:
        with instance_lock(args.data_dir / "bot.lock"):
            path = args.data_dir / "config.json"
            config = setup(args.data_dir) if args.setup or not path.exists() else load_config(path)
            Bot(config, args.data_dir).run()
    except KeyboardInterrupt:
        print("\nبات متوقف شد؛ وضعیت برای اجرای بعد ذخیره است.")
        return 0
    except (ConfigurationError, ServiceError) as error:
        # These are controlled messages only, never raw urllib exceptions.
        print(f"Stopped: {error}", file=sys.stderr)
        return 1
    except (OSError, EOFError):
        print(
            "Stopped: cannot read input/save local data. Check folder permissions and run in a terminal.",
            file=sys.stderr,
        )
        return 1
    return 0
