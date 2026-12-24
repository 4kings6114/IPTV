"""Offline coverage for the /uptime (پایداری) bot view and dispatch."""

import unittest
from datetime import datetime, timedelta, timezone

from local_bot.iptv_bot.views import MENU, uptime_view


def _row(name, percent=None, days=20, observations=200, score=None, identity=None, chno=""):
    row = {
        "identity": identity or f"id:{name.lower().replace(' ', '')}.ir",
        "name": name,
        "group": "فارسی - تلویزیون",
        "chno": chno,
        "status": "healthy",
        "checked_at": "2026-12-23 10:00 UTC",
    }
    if percent is not None:
        row["uptime"] = {
            "percent": percent,
            "observed_days": days,
            "observations": observations,
            "window_days": 30,
        }
    if score is not None:
        row["reliability"] = {"score": score, "observed_days": days}
    return row


class UptimeViewTests(unittest.TestCase):
    def test_detail_view_for_one_channel(self):
        rows = [_row("شبکه سه", percent=96, score=93, chno="102")]
        text = uptime_view(rows, "شبکه سه")
        self.assertIn("آپ‌تایم: 96%", text)
        self.assertIn("امتیاز پایداری: 93", text)
        self.assertIn("#102", text)
        self.assertIn("20 روز مشاهده", text)

    def test_low_uptime_gets_warning_icon(self):
        rows = [_row("ضعیف", percent=40)]
        text = uptime_view(rows, "ضعیف")
        self.assertIn("❌", text)
        self.assertIn("40%", text)

    def test_unknown_channel_without_history(self):
        text = uptime_view([_row("بی‌سابقه", percent=None)], "بی‌سابقه")
        self.assertIn("سابقهٔ پایداری ثبت نشده", text)

    def test_summary_buckets_and_worst_list(self):
        rows = [
            _row("خوب", percent=99),
            _row("متوسط", percent=75),
            _row("بد", percent=20, observations=50, days=10),
        ]
        text = uptime_view(rows)
        self.assertIn("3 شبکه دارای سابقه", text)
        self.assertIn("۹۰٪ به بالا: 1", text)
        self.assertIn("۷۰ تا ۸۹٪: 1", text)
        self.assertIn("زیر ۷۰٪: 1", text)
        self.assertIn("کم‌پایدارترین‌ها", text)
        self.assertIn("بد — 20%", text)

    def test_summary_without_any_data(self):
        text = uptime_view([_row("بی‌سابقه", percent=None)])
        self.assertIn("هنوز سابقهٔ پایداری در دسترس نیست", text)

    def test_healthy_fleet_has_no_worst_section(self):
        rows = [_row("خوب", percent=99), _row("خوب۲", percent=95)]
        text = uptime_view(rows)
        self.assertNotIn("کم‌پایدارترین‌ها", text)


class MenuAndDispatchTests(unittest.TestCase):
    def test_menu_has_uptime_button_and_keeps_required_buttons(self):
        buttons = [button for row in MENU["keyboard"] for button in row]
        self.assertIn("🫀 پایداری", buttons)
        self.assertIn("📲 دانلود (اندروید/ویندوز/m3u)", buttons)
        self.assertIn("📄 آخرین m3u", buttons)
        self.assertEqual(len(buttons), 31)

    def test_uptime_command_and_button_dispatch(self):
        import tempfile
        from pathlib import Path
        from unittest.mock import Mock

        from local_bot.iptv_bot.app import Bot
        from local_bot.iptv_bot.config import Config
        from local_bot.iptv_bot.views import compact_report
        from tests.test_local_bot import TOKEN, published, update

        live = _row("شبکه سه", percent=96, score=93)
        live["programmes"] = [
            {
                "start": (datetime.now(timezone.utc) + timedelta(minutes=5)).isoformat(),
                "stop": (datetime.now(timezone.utc) + timedelta(minutes=65)).isoformat(),
                "title": "زنده",
            }
        ]
        with tempfile.TemporaryDirectory() as tmp:
            tg = Mock()
            gh = Mock()
            gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
            gh.commits.return_value = ["a" * 40]
            gh.report.return_value = published()
            bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
            bot.report = compact_report(published())
            bot.state["report_sha"] = "a" * 40
            bot.pages_cache = [live]
            bot.pages_checked = 10**12
            tg.reset_mock()
            bot.handle_update(update("/uptime شبکه سه"))
            self.assertIn("آپ‌تایم: 96%", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("🫀 پایداری شبکه سه"))
            self.assertIn("آپ‌تایم: 96%", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("🫀 پایداری"))
            self.assertIn("شبکه دارای سابقه", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("/uptime"))
            self.assertIn("شبکه دارای سابقه", tg.send.call_args.args[1])
