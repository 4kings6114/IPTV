"""Offline coverage for the /weekly report and its automatic Friday push."""

import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import Mock

from local_bot.iptv_bot.views import MENU, weekly_view

NOW = datetime(2026, 12, 25, 12, 0, tzinfo=timezone.utc).timestamp()


def _trend_entry(days_ago, channels=4900, dead=2600, epg=45.0):
    stamp = datetime.fromtimestamp(NOW, timezone.utc) - timedelta(days=days_ago)
    return {
        "ts": stamp.isoformat(timespec="seconds"),
        "sha": "abc1234",
        "channels": channels,
        "dead": dead,
        "epg": epg,
    }


def _row(name, percent):
    return {
        "identity": f"id:{name.replace(' ', '')}.ir",
        "name": name,
        "group": "فارسی - تلویزیون",
        "uptime": {"percent": percent, "observed_days": 20, "observations": 100, "window_days": 30},
    }


class WeeklyViewTests(unittest.TestCase):
    def test_weekly_deltas_worst_and_improvements(self):
        trend = [
            _trend_entry(6, channels=4880, dead=2700, epg=44.0),
            _trend_entry(3, channels=4900, dead=2650, epg=45.5),
            _trend_entry(0, channels=4939, dead=2548, epg=47.0),
        ]
        catalog = [_row("بد", 20), _row("خوب", 99)]
        report = {
            "channels": 4939,
            "recovered": 12,
            "watched_repair": {"enabled": True, "repaired_count": 2, "still_missing": []},
            "https_upgrade": {"enabled": True, "upgraded": 30},
        }
        text = weekly_view(report, catalog, trend, NOW)
        self.assertIn("گزارش هفتگی", text)
        self.assertIn("کانال‌ها: 4939 (+59 در ۷ روز)", text)
        self.assertIn("لینک‌های بدون پخش: 2548 (−152 در ۷ روز) ✅", text)
        self.assertIn("پوشش EPG: 47.0٪ (+3.0 در ۷ روز)", text)
        self.assertIn("کم‌پایدارترین‌ها", text)
        self.assertIn("بد — 20%", text)
        self.assertIn("بازیابی‌شده: 12", text)
        self.assertIn("ترمیم کانال مهم: 2", text)
        self.assertIn("ارتقای https: 30", text)

    def test_insufficient_trend_data_is_explained(self):
        text = weekly_view({}, [], [_trend_entry(0)], NOW)
        self.assertIn("دادهٔ کافی نیست", text)
        text_empty = weekly_view({}, [], [], NOW)
        self.assertIn("هنوز روندی ثبت نشده", text_empty)

    def test_healthy_fleet_and_no_improvements_stay_honest(self):
        catalog = [_row("خوب", 99)]
        report = {"channels": 100, "recovered": 0}
        text = weekly_view(report, catalog, [], NOW)
        self.assertIn("زیر ۷۰٪ پایداری نیست", text)
        self.assertIn("بهبودی ثبت نشد", text)

    def test_old_trend_entries_outside_window_are_ignored(self):
        trend = [
            _trend_entry(30, channels=4000, dead=3000),
            _trend_entry(0, channels=4939, dead=2548),
        ]
        text = weekly_view({}, [], trend, NOW)
        self.assertIn("دادهٔ کافی نیست", text)


class WeeklyPushAndDispatchTests(unittest.TestCase):
    def _bot(self, tmp):
        from local_bot.iptv_bot.app import Bot
        from local_bot.iptv_bot.config import Config
        from local_bot.iptv_bot.views import compact_report
        from tests.test_local_bot import TOKEN, published

        tg = Mock()
        gh = Mock()
        gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
        gh.commits.return_value = ["a" * 40]
        gh.report.return_value = published()
        bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
        bot.report = compact_report(published())
        bot.state["report_sha"] = "a" * 40
        return bot, tg

    def test_weekly_push_fires_once_on_friday_after_digest_hour(self):
        from dataclasses import replace

        with tempfile.TemporaryDirectory() as tmp:
            bot, tg = self._bot(tmp)
            bot.config = replace(bot.config, digest_hour=15)
            friday = datetime(2026, 12, 25, 15, 10, tzinfo=timezone.utc)  # 2026-12-25 is a Friday
            thursday = datetime(2026, 12, 24, 16, 0, tzinfo=timezone.utc)
            before_hour = datetime(2026, 12, 25, 14, 0, tzinfo=timezone.utc)
            self.assertFalse(bot.check_weekly(thursday))
            self.assertFalse(bot.check_weekly(before_hour))
            self.assertTrue(bot.check_weekly(friday))
            self.assertFalse(bot.check_weekly(friday + timedelta(minutes=30)))
            self.assertIn("گزارش هفتگی", tg.send.call_args.args[1])

    def test_weekly_push_disabled_without_digest_hour(self):
        from dataclasses import replace

        with tempfile.TemporaryDirectory() as tmp:
            bot, tg = self._bot(tmp)
            bot.config = replace(bot.config, digest_hour=-1)
            friday = datetime(2026, 12, 25, 15, 10, tzinfo=timezone.utc)
            self.assertFalse(bot.check_weekly(friday))

    def test_weekly_command_and_button_dispatch(self):
        from tests.test_local_bot import update

        with tempfile.TemporaryDirectory() as tmp:
            bot, tg = self._bot(tmp)
            tg.reset_mock()
            bot.handle_update(update("/weekly"))
            self.assertIn("گزارش هفتگی", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("🗓 گزارش هفتگی"))
            self.assertIn("گزارش هفتگی", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("/هفتگی"))
            self.assertIn("گزارش هفتگی", tg.send.call_args.args[1])

    def test_menu_has_weekly_button(self):
        buttons = [button for row in MENU["keyboard"] for button in row]
        self.assertIn("🗓 گزارش هفتگی", buttons)
        self.assertIn("📲 دانلود (اندروید/ویندوز/m3u)", buttons)
        self.assertIn("📄 آخرین m3u", buttons)
        self.assertEqual(len(buttons), 32)
