"""Offline coverage for the /schedule (برنامهٔ امروز) bot view and dispatch."""

import unittest
from datetime import datetime, timezone

from local_bot.iptv_bot.views import MENU, schedule_view

NOW = datetime(2026, 12, 23, 12, 0, tzinfo=timezone.utc).timestamp()


def _row(name="شبکه سه", group="فارسی - تلویزیون", identity="id:irib3.ir", chno="102", programmes=None):
    return {
        "identity": identity,
        "name": name,
        "group": group,
        "chno": chno,
        "programmes": programmes
        if programmes is not None
        else [
            # 12:00 UTC == 15:30 Tehran: this one is current.
            {"start": "2026-12-23T11:30:00+00:00", "stop": "2026-12-23T12:30:00+00:00", "title": "خبر ظهر"},
            {"start": "2026-12-23T13:00:00+00:00", "stop": "2026-12-23T14:00:00+00:00", "title": "سریال بعدازظهر"},
            # 19:00 UTC Dec 23 == 22:30 Tehran; 20:00 UTC Dec 23 == 23:30 Tehran... crosses? no.
            {"start": "2026-12-23T18:30:00+00:00", "stop": "2026-12-23T19:30:00+00:00", "title": "فیلم شب"},
            # Tomorrow Tehran: 20:30 UTC Dec 23 == 00:00 Tehran Dec 24.
            {"start": "2026-12-23T20:30:00+00:00", "stop": "2026-12-23T21:30:00+00:00", "title": "برنامهٔ بامداد"},
        ],
    }


class ScheduleViewTests(unittest.TestCase):
    def test_no_query_gives_usage_hint(self):
        text = schedule_view([], "", NOW)
        self.assertIn("/schedule", text)

    def test_no_match_message(self):
        text = schedule_view([_row()], "کانال ناموجود", NOW)
        self.assertIn("پیدا نشد", text)

    def test_schedule_renders_tehran_times_and_marks_current(self):
        text = schedule_view([_row()], "شبکه سه", NOW)
        self.assertIn("به وقت تهران", text)
        # 11:30 UTC -> 15:00 Tehran, current programme marked.
        self.assertIn("▶ 15:00–16:00 خبر ظهر", text)
        # 13:00 UTC -> 16:30 Tehran.
        self.assertIn("• 16:30–17:30 سریال بعدازظهر", text)
        self.assertIn("— امروز —", text)
        # 20:30 UTC Dec 23 is 00:00 Dec 24 in Tehran -> tomorrow section.
        self.assertIn("— فردا —", text)
        self.assertIn("00:00–01:00 برنامهٔ بامداد", text)
        self.assertIn("#102", text)

    def test_past_programmes_are_omitted(self):
        row = _row(
            programmes=[
                {"start": "2026-12-23T08:00:00+00:00", "stop": "2026-12-23T09:00:00+00:00", "title": "تمام‌شده"},
                {"start": "2026-12-23T13:00:00+00:00", "stop": "2026-12-23T14:00:00+00:00", "title": "آینده"},
            ]
        )
        text = schedule_view([row], "شبکه سه", NOW)
        self.assertNotIn("تمام‌شده", text)
        self.assertIn("آینده", text)

    def test_all_past_programmes_explains_stale_guide(self):
        row = _row(
            programmes=[
                {"start": "2026-12-23T08:00:00+00:00", "stop": "2026-12-23T09:00:00+00:00", "title": "گذشته"},
            ]
        )
        text = schedule_view([row], "شبکه سه", NOW)
        self.assertIn("راهنما", text)

    def test_multiple_matches_are_noted_and_best_match_wins(self):
        rows = [
            _row(name="شبکه سه", identity="id:irib3.ir"),
            _row(name="شبکه سه中断", identity="id:other.ir", chno="999"),
        ]
        text = schedule_view(rows, "شبکه سه", NOW)
        self.assertIn("از بین 2 نتیجه", text)
        self.assertIn("«#102 · شبکه سه»", text)

    def test_line_limit_truncates_with_note(self):
        many = [
            {
                "start": f"2026-12-23T{12 + (i % 10)}:{(i * 7) % 60:02d}:00+00:00",
                "stop": f"2026-12-23T{13 + (i % 10)}:{(i * 7) % 60:02d}:00+00:00",
                "title": f"برنامه {i}",
            }
            for i in range(20)
        ]
        # keep all stops in the future relative to NOW
        many = [p for p in many if p["stop"] > "2026-12-23T12:00:00+00:00"]
        row = _row(programmes=many)
        text = schedule_view([row], "شبکه سه", NOW, max_lines=5)
        self.assertIn("برنامهٔ دیگر", text)
        body_lines = [line for line in text.splitlines() if line.startswith(("▶ ", "• "))]
        self.assertLessEqual(len(body_lines), 5)


class MenuAndDispatchTests(unittest.TestCase):
    def test_menu_has_schedule_button_and_keeps_required_buttons(self):
        buttons = [button for row in MENU["keyboard"] for button in row]
        self.assertIn("📅 برنامهٔ امروز", buttons)
        self.assertIn("📲 دانلود (اندروید/ویندوز/m3u)", buttons)
        self.assertIn("📄 آخرین m3u", buttons)
        self.assertEqual(len(buttons), 31)

    def test_schedule_command_and_button_dispatch(self):
        import tempfile
        from pathlib import Path
        from unittest.mock import Mock

        from local_bot.iptv_bot.app import Bot
        from local_bot.iptv_bot.config import Config
        from local_bot.iptv_bot.views import compact_report
        from tests.test_local_bot import TOKEN, published, update

        with tempfile.TemporaryDirectory() as tmp:
            tg = Mock()
            gh = Mock()
            gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
            gh.commits.return_value = ["a" * 40]
            gh.report.return_value = published()
            bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
            bot.report = compact_report(published())
            bot.state["report_sha"] = "a" * 40
            from datetime import timedelta

            base = datetime.now(timezone.utc).replace(microsecond=0)
            live_row = _row(
                programmes=[
                    {
                        "start": (base + timedelta(minutes=30)).isoformat(),
                        "stop": (base + timedelta(minutes=90)).isoformat(),
                        "title": "برنامهٔ زنده",
                    }
                ]
            )
            bot.pages_cache = [live_row]
            bot.pages_checked = 10**12  # never refetch from network in tests
            tg.reset_mock()
            bot.handle_update(update("/schedule شبکه سه"))
            self.assertIn("به وقت تهران", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("📅 برنامهٔ امروز شبکه سه"))
            self.assertIn("به وقت تهران", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("📅 برنامهٔ امروز"))
            self.assertIn("/schedule", tg.send.call_args.args[1])
            tg.reset_mock()
            bot.handle_update(update("/برنامه شبکه سه"))
            self.assertIn("به وقت تهران", tg.send.call_args.args[1])
