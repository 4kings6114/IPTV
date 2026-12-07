"""Private long-polling Telegram bot and read-only publication monitor."""

import argparse
import getpass
import hmac
import secrets
import sys
import time
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from .config import Config, ConfigurationError, atomic_json, instance_lock, load_config, read_json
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
    changes_document_text,
    channel_changes_lines,
    compact_report,
    dashboard_url,
    epg_view,
    get_inline_keyboard,
    health_view,
    links_text,
    now_playing_page,
    now_playing_view,
    profiles,
    raw_url,
    resolve_download,
    search,
    stats,
    summary,
    total_listed_changes,
)


def log(text):
    print(datetime.now(timezone.utc).strftime("%H:%M:%S UTC"), text, flush=True)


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
        self.pin = pairing_code or secrets.token_urlsafe(9)
        self.run_cache = {}
        self.run_checked = -float("inf")
        self.pages_cache = []
        self.pages_checked = -float("inf")
        self.last_trigger = -float("inf")
        self.next_check = 0.0
        self._validate_state()
        self._validate_report_cache()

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

    def save(self):
        atomic_json(self.data_dir / "state.json", self.state)

    def send(self, text):
        if self.config.owner_chat_id:
            self.telegram.send(self.config.owner_chat_id, text, MENU)

    def _send_publication_summary(self, report, sha, *, initial=False):
        total = total_listed_changes(report)
        send_doc = getattr(self.telegram, "send_document", None)
        if total > INLINE_CHANGES_LIMIT and callable(send_doc) and self.config.owner_chat_id:
            self.send(
                summary(self.config, report, sha, initial=initial, include_all_changes=False)
            )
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
        self.send(summary(self.config, report, sha, initial=initial))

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

    def _run_important_check(self, argument="", *, heading="🩺 گزارش زنده شبکه‌های مهم"):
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
        self.send("\n".join(lines))

    def check_daily_important(self, utc_now=None):
        hour = getattr(self.config, "daily_important_check_hour", -1)
        if self.config.owner_chat_id is None or type(hour) is not int or hour < 0:
            return False
        now_dt = utc_now or datetime.now(timezone.utc)
        today = now_dt.strftime("%Y-%m-%d")
        if now_dt.hour < hour or self.state.get("last_important_date") == today:
            return False
        self._run_important_check(
            "12", heading=f"📅 گزارش روزانه شبکه‌های مهم ({today} UTC)"
        )
        self.state["last_important_date"] = today
        self.save()
        return True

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
        if command in {"/start", "/help"} or text == "⚙️ راهنما":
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
                text = run_text(self.config, self.latest_run(time.monotonic()))
            except ServiceError:
                text = "وضعیت GitHub فعلاً در دسترس نیست؛ کمی بعد دوباره تلاش کنید. گزارش قبلی حفظ شده است."
            self.send(text)
        elif command == "/get":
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
            elif time.monotonic() - self.last_trigger < 300:
                self.send("حداقل ۵ دقیقه بین دو اجرای دستی صبر کنید.")
            else:
                arg = argument.strip().lower()
                force = "force" in arg
                playback = "playback" in arg or "ffmpeg" in arg
                try:
                    self.github.dispatch_workflow(
                        self.config.github_token,
                        force_check=force,
                        playback_checks=playback,
                    )
                    self.last_trigger = time.monotonic()
                    self.send(
                        "🚀 درخواست اجرای Update playlist ارسال شد"
                        + (" (force_check)" if force else "")
                        + (" (playback_checks)" if playback else "")
                        + "."
                    )
                except ServiceError:
                    self.send("ارسال درخواست workflow_dispatch به GitHub ناموفق بود.")
        elif text == "🔎 جستجو":
            self.send("نام شبکه را بفرستید؛ مثال: bbc\nیا از /search bbc استفاده کنید.")
        elif not self.report:
            self.send(
                "گزارش هنوز دریافت نشده است؛ لینک‌ها آماده‌اند، دریافت گزارش به‌صورت خودکار تلاش می‌شود."
            )
        elif command == "/alerts" or text == "🚨 هشدار شبکه‌ها":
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
                self.send("⚠️ آخرین اجرای به‌روزرسانی موفق نبوده است.\n" + run_text(self.config, run))
                self.state["last_failed_run"] = fingerprint
                self.save()
        pending = self.state.get("pending", [])
        if not pending:
            commits = self.github.commits()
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
            self.save()
            if not pending and not self.report and seen:
                # Losing the optional search cache must not require deleting
                # delivery state or replaying an already delivered notification.
                cached = compact_report(self.github.report(seen))
                cached["publication_sha"] = seen
                atomic_json(self.data_dir / "report.json", cached)
                self.report = cached
        if self.state.get("history_gap"):
            self.send(
                "ℹ️ مرجع قبلی در ۲۰ انتشار اخیر پیدا نشد؛ حداکثر همین ۲۰ انتشار گزارش می‌شود و تاریخچهٔ قدیمی‌تر ممکن است جا مانده باشد."
            )
            self.state.pop("history_gap", None)
            self.save()
        if not pending:
            return
        sha = pending[0]
        report = compact_report(self.github.report(sha))
        report["publication_sha"] = sha
        self._send_publication_summary(report, sha, initial=self.state.get("initial", False))
        # Keep the old report in memory/on disk until a new one is validated
        # and delivered. No stream URLs or Telegram credentials enter this cache.
        atomic_json(self.data_dir / "report.json", report)
        self.report = report
        self.state.update(last_seen=sha, report_sha=sha, pending=pending[1:])
        self.state.pop("initial", None)
        self.save()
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
                        ("search", "جستجوی شبکه"),
                        ("stats", "آمار"),
                        ("status", "وضعیت ساخت"),
                        ("important", "تست شبکه‌های مهم"),
                        ("changes", "آخرین تغییرات"),
                        ("profiles", "پروفایل‌ها"),
                        ("dashboard", "داشبورد"),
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
                self.check_publications(time.monotonic())
                self.check_daily_important()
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
