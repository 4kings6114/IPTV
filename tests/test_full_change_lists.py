"""Unit tests ensuring full added/recovered/removed channel lists across builder and bots."""

import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from iptv_builder.builder import summary_report
from iptv_builder.telegram import indian_message_text, message_text, send_message, utf16_chunks
from local_bot.iptv_bot.app import Bot
from local_bot.iptv_bot.config import Config
from local_bot.iptv_bot.network import ServiceError, Telegram
from local_bot.iptv_bot.views import (
    INLINE_CHANGES_LIMIT,
    changes_document_text,
    compact_report,
    summary,
)
from tests.helpers import Response

TOKEN = "123456789:" + "synthetic_test_token_not_for_telegram"
SHA_A, SHA_B = "a" * 40, "b" * 40


def _make_raw_report(added=0, removed=0, recovered=0, urls=0, quality=0):
    added_items = [
        {"name": f"Added Channel {i:03d}", "url": f"https://s.test/a{i}?token=secret"}
        for i in range(1, added + 1)
    ]
    removed_items = [
        {"name": f"Removed Channel {i:03d}", "url": f"https://s.test/r{i}?token=secret"}
        for i in range(1, removed + 1)
    ]
    recovered_items = [
        {"name": f"Recovered Channel {i:03d}", "url": f"https://s.test/c{i}?token=secret"}
        for i in range(1, recovered + 1)
    ]
    url_items = [{"name": f"URL Channel {i:03d}"} for i in range(1, urls + 1)]
    quality_items = [{"name": f"Quality Channel {i:03d}"} for i in range(1, quality + 1)]
    return {
        "status": "published",
        "channels": max(1, added),
        "generated_at": "2026-12-06T17:00:00Z",
        "added": added,
        "removed": removed,
        "recovered": recovered,
        "changed_urls": urls,
        "upgraded": quality,
        "downgraded": 0,
        "alternatives": {"channels_with_alternative": 5},
        "channel_catalog": [
            {
                "name": "Sample TV",
                "identity": "id:sample.ir",
                "group": "فارسی - تلویزیون",
                "status": "healthy",
            }
        ],
        "groups": {"فارسی - تلویزیون": 1},
        "changes": {
            "added_channels": added_items,
            "removed_channels": removed_items,
            "recovered_channels": recovered_items,
            "url_changes": url_items,
            "quality_changes": quality_items,
        },
        "personalization": {"profiles": {}, "managed_files": []},
    }


class BuilderSummaryReportFullChangesTests(unittest.TestCase):
    def test_summary_report_keeps_all_added_removed_recovered_and_caps_url_quality(self):
        raw = _make_raw_report(added=65, removed=48, recovered=42, urls=55, quality=40)
        sr = summary_report(raw)
        changes = sr["changes"]
        self.assertEqual(len(changes["added_channels"]), 65)
        self.assertEqual(len(changes["removed_channels"]), 48)
        self.assertEqual(len(changes["recovered_channels"]), 42)
        self.assertEqual(changes["added_channels"][-1], {"name": "Added Channel 065"})
        self.assertEqual(changes["removed_channels"][-1], {"name": "Removed Channel 048"})
        self.assertEqual(changes["recovered_channels"][-1], {"name": "Recovered Channel 042"})
        # Never leak raw URLs/tokens into build_summary.json
        self.assertNotIn("secret", json.dumps(sr))
        # High-churn metadata lists remain bounded at 30
        self.assertEqual(len(changes["url_changes"]), 30)
        self.assertEqual(len(changes["quality_changes"]), 30)


class LocalBotFullChangesTests(unittest.TestCase):
    def test_compact_report_and_summary_list_every_added_recovered_and_removed_channel(self):
        raw = _make_raw_report(added=45, removed=38, recovered=12, urls=50, quality=40)
        rep = compact_report(raw)
        self.assertNotIn("secret", json.dumps(rep))
        self.assertEqual(len(rep["changes"]["added_channels"]), 45)
        self.assertEqual(len(rep["changes"]["removed_channels"]), 38)
        self.assertEqual(len(rep["changes"]["recovered_channels"]), 12)
        self.assertEqual(len(rep["changes"]["url_changes"]), 30)
        self.assertEqual(len(rep["changes"]["quality_changes"]), 30)

        text = summary(Config(TOKEN), rep, SHA_A)
        self.assertIn("➕ شبکه‌های اضافه‌شده (45):", text)
        self.assertIn("♻️ شبکه‌های بازیابی‌شده (12):", text)
        self.assertIn("➖ شبکه‌های حذف‌شده (38):", text)
        for i in range(1, 46):
            self.assertIn(f"• Added Channel {i:03d}", text)
        for i in range(1, 39):
            self.assertIn(f"• Removed Channel {i:03d}", text)
        for i in range(1, 13):
            self.assertIn(f"• Recovered Channel {i:03d}", text)

    def test_summary_notes_legacy_truncated_commit_snapshot(self):
        raw = _make_raw_report(added=30, removed=5)
        raw["added"] = 47
        rep = compact_report(raw)
        text = summary(Config(TOKEN), rep, SHA_A)
        self.assertIn("➕ شبکه‌های اضافه‌شده (47):", text)
        self.assertIn("17 مورد دیگر", text)

    def test_bot_sends_compact_update_and_full_lists_only_via_changes_command(self):
        with tempfile.TemporaryDirectory() as tmp:
            tg = Mock()
            gh = Mock()
            gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
            gh.commits.return_value = [SHA_B, SHA_A]
            gh.report.return_value = _make_raw_report(added=40, removed=35, recovered=5)
            bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
            bot.state["last_seen"] = SHA_A

            bot.check_publications(0)

            # The automatic update notification is compact: no per-channel names.
            tg.send.assert_called_once()
            tg.send_document.assert_not_called()
            sent_text = tg.send.call_args.args[1]
            self.assertIn("پلی‌لیست به‌روز شد", sent_text)
            self.assertNotIn("• Added Channel", sent_text)
            self.assertNotIn("پوشش EPG", sent_text)
            self.assertIn("/changes", sent_text)

            # The /changes command still lists every added/recovered/removed channel.
            tg.reset_mock()
            bot.handle_update(
                {
                    "update_id": 1,
                    "message": {"chat": {"id": 42, "type": "private"}, "from": {"id": 42}, "text": "/changes"},
                }
            )
            tg.send_document.assert_not_called()
            changes_text = tg.send.call_args.args[1]
            self.assertIn("• Added Channel 040", changes_text)
            self.assertIn("• Removed Channel 035", changes_text)
            self.assertIn("• Recovered Channel 005", changes_text)

    def test_changes_command_attaches_txt_document_when_changes_exceed_inline_limit(self):
        added = INLINE_CHANGES_LIMIT // 2 + 10
        removed = INLINE_CHANGES_LIMIT // 2 + 10
        with tempfile.TemporaryDirectory() as tmp:
            tg = Mock()
            gh = Mock()
            gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
            gh.commits.return_value = [SHA_B, SHA_A]
            gh.report.return_value = _make_raw_report(added=added, removed=removed)
            bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
            bot.state["last_seen"] = SHA_A

            # The automatic notification stays compact even for huge changes.
            bot.check_publications(0)
            tg.send.assert_called_once()
            tg.send_document.assert_not_called()

            # Manual /changes sends the head message plus the full .txt document.
            tg.reset_mock()
            bot.handle_update(
                {
                    "update_id": 1,
                    "message": {"chat": {"id": 42, "type": "private"}, "from": {"id": 42}, "text": "/changes"},
                }
            )
            self.assertIn("فایل متنی ضمیمه", tg.send.call_args.args[1])
            tg.send_document.assert_called_once()
            _, filename, payload = tg.send_document.call_args.args[:3]
            self.assertEqual(filename, f"changes-{SHA_B[:7]}.txt")
            decoded = payload.decode("utf-8")
            self.assertIn(f"• Added Channel {added:03d}", decoded)
            self.assertIn(f"• Removed Channel {removed:03d}", decoded)

            # Fallback to inline messages when send_document fails
            tg.reset_mock()
            tg.send_document.side_effect = ServiceError("Telegram", 500)
            bot.handle_update(
                {
                    "update_id": 1,
                    "message": {"chat": {"id": 42, "type": "private"}, "from": {"id": 42}, "text": "/changes"},
                }
            )
            self.assertEqual(tg.send.call_count, 2)
            fallback_text = tg.send.call_args_list[1].args[1]
            self.assertIn(f"• Added Channel {added:03d}", fallback_text)
            self.assertIn(f"• Removed Channel {removed:03d}", fallback_text)

    def test_send_document_uses_utf8_text_content_type_for_txt(self):
        opened = Mock()
        opened.open.return_value = Response(b'{"ok":true,"result":{}}')
        with patch("local_bot.iptv_bot.network.build_opener", return_value=opened):
            Telegram(TOKEN).send_document(42, "changes-abc.txt", "سلام".encode())
        body = opened.open.call_args.args[0].data
        self.assertIn(b"Content-Type: text/plain; charset=utf-8", body)

    def test_changes_document_text_handles_empty_changes(self):
        rep = compact_report(_make_raw_report())
        doc = changes_document_text(rep, SHA_A)
        self.assertIn("تغییری در لیست شبکه‌ها ثبت نشده است", doc)


class ActionsTelegramFullChangesTests(unittest.TestCase):
    def test_message_text_and_indian_message_list_all_added_recovered_removed(self):
        raw = _make_raw_report(added=15, removed=12, recovered=4)
        raw["changes"]["name_changes"] = [{"name": f"Renamed {i}"} for i in range(1, 7)]
        text = message_text(raw, "owner/repo", "99", changed=True)
        for i in range(1, 16):
            self.assertIn(f"• Added Channel {i:03d}", text)
        for i in range(1, 13):
            self.assertIn(f"• Removed Channel {i:03d}", text)
        for i in range(1, 5):
            self.assertIn(f"• Recovered Channel {i:03d}", text)
        self.assertIn("تغییر نام: Renamed 1، Renamed 2، Renamed 3 و 3 مورد دیگر", text)

        in_text = indian_message_text(raw, "owner/repo", "99")
        self.assertIn("• Added Channel 015", in_text)
        self.assertIn("• Removed Channel 012", in_text)

    def test_utf16_chunks_and_send_message_split_long_lists_without_truncation(self):
        raw = _make_raw_report(added=180, removed=120)
        text = message_text(raw, "owner/repo", "100", changed=True)
        chunks = utf16_chunks(text)
        self.assertGreater(len(chunks), 1)
        self.assertEqual("\n".join(chunks), text)
        self.assertTrue(all(len(c.encode("utf-16-le")) // 2 <= 3900 for c in chunks))

        with patch("iptv_builder.telegram.open_public_url") as opened:
            opened.side_effect = [Response(b'{"ok": true}', "application/json") for _ in chunks]
            send_message("test-token", "test-chat", text)
        self.assertEqual(opened.call_count, len(chunks))
        reconstructed = "\n".join(
            json.loads(call.args[0].data)["text"] for call in opened.call_args_list
        )
        self.assertIn("• Added Channel 180", reconstructed)
        self.assertIn("• Removed Channel 120", reconstructed)

    def test_utf16_chunks_handles_surrogate_pair_emojis(self):
        emoji_line = "🎬" * 2500
        chunks = utf16_chunks(emoji_line, max_units=3900)
        self.assertEqual("".join(chunks), emoji_line)
        self.assertTrue(all(len(c.encode("utf-16-le")) // 2 <= 3900 for c in chunks))


if __name__ == "__main__":
    unittest.main()
