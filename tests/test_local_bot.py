"""Offline tests for the independently packaged local bot. Never contact Telegram."""

import hashlib
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from dataclasses import replace
from pathlib import Path
from unittest.mock import Mock, patch
from urllib.error import HTTPError, URLError

from local_bot.iptv_bot.app import Bot
from local_bot.iptv_bot.config import (
    Config,
    ConfigurationError,
    atomic_json,
    instance_lock,
    load_config,
    read_json,
)
from local_bot.iptv_bot.network import GitHub, ServiceError, Telegram, request_json, text_chunks
from local_bot.iptv_bot.views import (
    MENU,
    archive_view,
    compact_report,
    links_text,
    search,
    summary,
    version_view,
)
from tests.helpers import ROOT, Response
from tools.package_local_bot import FILES, package

TOKEN = "123456789:" + "synthetic_test_token_not_for_telegram"
SHA_A, SHA_B, SHA_C = "a" * 40, "b" * 40, "c" * 40


def published(name="BBC فارسی"):
    return {
        "channels": 1,
        "generated_at": "2026-11-20T11:00:00Z",
        "added": 1,
        "removed": 0,
        "changed_urls": 2,
        "alternatives": {"channels_with_alternative": 1},
        "channel_catalog": [
            {
                "name": name,
                "identity": "id:bbc.uk",
                "group": "فارسی",
                "status": "healthy",
                "url": "https://s.test/?token=never_cache",
            }
        ],
        "groups": {"فارسی": 1},
        "changes": {"added_channels": [{"name": name, "url": "https://s.test/?token=never_cache"}]},
        "editor": {"private": "never_cache"},
        "personalization": {
            "profiles": {
                "slow": {"file": "profile-slow.m3u", "channels": 1},
                "unsafe": {"file": "../../secret", "channels": 1},
            }
        },
    }


def update(text, chat_id=42, kind="private", update_id=1, user_id=None):
    return {
        "update_id": update_id,
        "message": {
            "chat": {"id": chat_id, "type": kind},
            "from": {"id": chat_id if user_id is None else user_id},
            "text": text,
        },
    }


class LocalConfigTests(unittest.TestCase):
    def test_token_hidden_from_repr_and_config_round_trip(self):
        config = Config(TOKEN)
        self.assertNotIn(TOKEN, repr(config))
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "config.json"
            atomic_json(path, config.data())
            self.assertEqual(load_config(path), config)
            if os.name != "nt":
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)

    def test_invalid_settings_never_accept_arbitrary_urls_or_group_owner(self):
        for change in (
            {"token": "bad"},
            {"repository": "https://evil.test/owner/repo"},
            {"repository": "owner/.."},
            {"branch": "../main"},
            {"branch": "main?token=x"},
            {"owner_chat_id": -100},
            {"owner_chat_id": True},
            {"poll_seconds": 10},
            {"poll_seconds": 300.0},
        ):
            with self.subTest(change=change), self.assertRaises(ConfigurationError):
                Config(**{**Config(TOKEN).data(), **change})

    def test_invalid_or_oversize_local_data_is_not_silently_reset(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "state.json"
            self.assertEqual(read_json(path), {})
            for value in ("not-json", "[]", "{" + " " * 20):
                path.write_text(value)
                with self.assertRaises(ConfigurationError):
                    read_json(path, maximum=10)

    def test_local_lock_is_exclusive_and_reusable(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "bot.lock"
            with instance_lock(path):
                with self.assertRaises(ConfigurationError):
                    with instance_lock(path):
                        pass
            with instance_lock(path):
                pass


class LocalNetworkTests(unittest.TestCase):
    def test_request_is_post_json_bounded_and_without_parse_mode(self):
        opened = Mock()
        opened.open.return_value = Response(b'{"ok":true,"result":{}}')
        with patch("local_bot.iptv_bot.network.build_opener", return_value=opened):
            Telegram(TOKEN).send(42, "سلام <script> &", MENU)
        request = opened.open.call_args.args[0]
        payload = json.loads(request.data)
        self.assertNotIn("parse_mode", payload)
        self.assertEqual(payload["chat_id"], 42)
        self.assertIn("reply_markup", payload)
        self.assertEqual(request.get_method(), "POST")

    def test_errors_never_include_token_or_original_url(self):
        for error in (
            URLError("https://api.telegram.org/bot" + TOKEN),
            HTTPError("https://api.telegram.org/bot" + TOKEN, 409, TOKEN, {}, None),
        ):
            with patch("local_bot.iptv_bot.network.build_opener") as opener:
                opener.return_value.open.side_effect = error
                with self.assertRaises(ServiceError) as caught:
                    Telegram(TOKEN).updates(0)
            self.assertNotIn(TOKEN, str(caught.exception))

    def test_response_size_and_invalid_json_are_rejected(self):
        for body in (b"123456789", b"bad-json"):
            with patch("local_bot.iptv_bot.network.build_opener") as opener:
                opener.return_value.open.return_value = Response(body)
                with self.assertRaises(ServiceError):
                    request_json("GitHub", "https://api.github.com/", maximum=8)

    def test_api_rejection_and_retry_after_are_checked(self):
        with patch(
            "local_bot.iptv_bot.network.request_json",
            return_value={
                "ok": False,
                "error_code": 429,
                "parameters": {"retry_after": 120},
            },
        ):
            with self.assertRaises(ServiceError) as caught:
                Telegram(TOKEN).call("getMe", {})
            self.assertEqual(caught.exception.retry_after, 120)

    def test_http_429_honors_telegram_json_retry_after(self):
        error = HTTPError(
            "https://api.telegram.org/bot" + TOKEN,
            429,
            "limited",
            {},
            io.BytesIO(b'{"ok":false,"parameters":{"retry_after":120}}'),
        )
        with patch("local_bot.iptv_bot.network.build_opener") as opener:
            opener.return_value.open.side_effect = error
            with self.assertRaises(ServiceError) as caught:
                Telegram(TOKEN).updates(0)
        self.assertEqual(caught.exception.retry_after, 120)
        self.assertNotIn(TOKEN, str(caught.exception))

    def test_chunking_respects_utf16_telegram_limit(self):
        chunks = list(text_chunks("😀" * 5000))
        self.assertEqual("".join(chunks), "😀" * 5000)
        self.assertTrue(all(len(chunk.encode("utf-16-le")) // 2 < 4096 for chunk in chunks))

    def test_malformed_github_runs_and_commits_are_rejected(self):
        client = GitHub(Config(TOKEN))
        for row in ({"sha": None}, {"sha": []}):
            with patch("local_bot.iptv_bot.network.request_json", return_value=[row]):
                with self.assertRaises(ServiceError):
                    client.commits()
        for row in ({"id": 1, "status": []}, {"id": 1, "status": "completed", "conclusion": []}):
            with patch(
                "local_bot.iptv_bot.network.request_json", return_value={"workflow_runs": [row]}
            ):
                with self.assertRaises(ServiceError):
                    client.latest_run()

    def test_github_pins_report_to_commit_and_uses_raw_media_type(self):
        with patch("local_bot.iptv_bot.network.request_json", return_value=published()) as request:
            GitHub(Config(TOKEN)).report(SHA_A)
        self.assertIn(SHA_A, request.call_args.args[1])
        self.assertIn("build_summary.json", request.call_args.args[1])
        self.assertEqual(request.call_args.kwargs["maximum"], 8 * 1024 * 1024)
        with self.assertRaises(ServiceError):
            GitHub(Config(TOKEN)).report("main?anything")


class LocalViewTests(unittest.TestCase):
    def test_report_cache_omits_raw_streams_editor_and_unsafe_profile(self):
        report = compact_report(published())
        self.assertNotIn("never_cache", json.dumps(report))
        self.assertEqual(set(report["profiles"]), {"slow"})
        self.assertEqual(report["alternatives"], 1)
        self.assertIn("جایگزین", summary(Config(TOKEN), report, SHA_A))

    def test_persian_search_and_missing_empty_long_queries(self):
        report = compact_report(published("شبکه يک"))
        self.assertIn("1 نتیجه", search(Config(TOKEN), report, "شبکه یک"))
        self.assertIn("پیدا نشد", search(Config(TOKEN), report, "unknown"))
        for query in ("", "x" * 129):
            self.assertIn("۱۲۸", search(Config(TOKEN), report, query))

    def test_bad_report_never_becomes_valid_snapshot(self):
        for data in ({}, [], {"channels": 0}, {**published(), "groups": None}):
            with self.subTest(data=str(data)[:100]), self.assertRaises(ConfigurationError):
                compact_report(data)

    def test_all_playlist_links_are_published_urls_not_localhost(self):
        text = links_text(Config(TOKEN))
        self.assertIn("/main/playlist.m3u", text)
        self.assertIn("/main/playlist-alternatives.m3u", text)
        self.assertIn("/main/playlist-backup.m3u", text)
        self.assertNotIn("localhost", text)


class LocalBotTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.telegram = Mock()
        self.github = Mock()
        self.github.latest_run.return_value = {
            "id": 12,
            "status": "completed",
            "conclusion": "success",
            "run_attempt": 1,
        }
        self.github.commits.return_value = [SHA_A]
        self.github.report.return_value = published()
        self.bot = Bot(
            Config(TOKEN, owner_chat_id=42),
            self.root,
            self.telegram,
            self.github,
            pairing_code="local-code",
        )

    def test_strangers_groups_and_sender_mismatch_are_ignored(self):
        for message in (
            update("/start", 99),
            update("/links", 42, "group"),
            update("/links", 42, user_id=99),
        ):
            self.bot.handle_update(message)
        self.telegram.send.assert_not_called()

    def test_pairing_requires_secret_console_code_and_is_persisted(self):
        self.bot.config = replace(self.bot.config, owner_chat_id=None)
        for message in (
            update("/start"),
            update("/start wrong"),
            update("/start 💥"),
            update("/start local-code", kind="group"),
        ):
            self.bot.handle_update(message)
        self.telegram.send.assert_not_called()
        self.bot.handle_update(update("/start local-code"))
        self.assertEqual(load_config(self.root / "config.json").owner_chat_id, 42)
        self.assertEqual(self.bot.pin, "")
        self.bot.handle_update(update("/start local-code", chat_id=99))
        self.assertEqual(self.telegram.send.call_count, 1)

    def test_commands_and_plain_search_use_cached_report(self):
        self.bot.report = compact_report(published())
        self.bot.state["report_sha"] = SHA_A
        for text in (
            "/start",
            "/links",
            "/stats",
            "/search bbc",
            "bbc",
            "/changes",
            "/profiles",
            "/dashboard",
            "/help",
            "/unknown",
        ):
            with self.subTest(text=text):
                self.bot.handle_update(update(text))
                self.assertTrue(self.telegram.send.called)
        self.github.report.assert_not_called()
        self.github.commits.assert_not_called()

    def test_status_failure_does_not_break_telegram_polling(self):
        self.github.latest_run.side_effect = ServiceError("GitHub", 403, 900)
        self.bot.handle_update(update("/status"))
        self.assertIn("دسترس نیست", self.telegram.send.call_args.args[1])

    def test_downloads_uses_live_release_assets_and_falls_back_on_error(self):
        self.bot.report = compact_report(published())
        self.bot.state["report_sha"] = SHA_A
        self.github.latest_release_assets.return_value = {
            "android": {"tag": "v9.9.9", "asset": "app-9.9.9-universal.apk"},
            "windows": {"tag": "desktop-v9.9.9", "asset": "Setup-9.9.9-Setup.exe"},
        }
        self.bot.handle_update(update("/downloads"))
        text = self.telegram.send.call_args.args[1]
        self.assertIn("releases/download/v9.9.9/app-9.9.9-universal.apk", text)
        self.assertIn("releases/download/desktop-v9.9.9/Setup-9.9.9-Setup.exe", text)
        self.github.latest_release_assets.side_effect = ServiceError("GitHub")
        self.bot.handle_update(update("/downloads"))
        text = self.telegram.send.call_args.args[1]
        self.assertIn("releases/download/v0.6.1/4kings-tv-0.6.1-universal.apk", text)
        self.assertIn("releases/download/desktop-v1.15.4/4KingsTV-Desktop-1.15.4-Setup.exe", text)

    def test_failed_send_does_not_discard_telegram_update(self):
        self.telegram.updates.return_value = [update("/links", update_id=5)]
        self.telegram.send.side_effect = ServiceError("Telegram", 500)
        with self.assertRaises(ServiceError):
            self.bot.process_updates()
        self.assertEqual(self.bot.state.get("offset", 0), 0)
        self.telegram.send.side_effect = None
        self.bot.process_updates()
        self.assertEqual(read_json(self.root / "state.json")["offset"], 6)

    def test_initial_snapshot_then_no_duplicate_after_restart(self):
        self.bot.check_publications(0)
        self.assertIn("شروع پایش", self.telegram.send.call_args.args[1])
        self.assertEqual(read_json(self.root / "state.json")["last_seen"], SHA_A)
        self.telegram.send.reset_mock()
        bot = Bot(self.bot.config, self.root, self.telegram, self.github)
        bot.check_publications(1000)
        self.telegram.send.assert_not_called()

    def test_corrupt_report_cache_reports_how_to_recover(self):
        atomic_json(self.root / "report.json", {"channels": 1})
        with self.assertRaisesRegex(ConfigurationError, "remove data/report.json"):
            Bot(self.bot.config, self.root, self.telegram, self.github)
        self.assertTrue((self.root / "report.json").exists())

    def test_deleted_search_cache_is_restored_without_duplicate_notification(self):
        self.bot.check_publications(0)
        (self.root / "report.json").unlink()
        self.telegram.send.reset_mock()
        bot = Bot(self.bot.config, self.root, self.telegram, self.github)
        bot.check_publications(300)
        self.telegram.send.assert_not_called()
        self.assertEqual(bot.report["publication_sha"], SHA_A)
        self.assertTrue((self.root / "report.json").is_file())

    def test_pairing_delivery_failure_does_not_claim_owner(self):
        self.bot.config = replace(self.bot.config, owner_chat_id=None)
        self.telegram.send.side_effect = ServiceError("Telegram", 500)
        with self.assertRaises(ServiceError):
            self.bot.handle_update(update("/start local-code"))
        self.assertIsNone(self.bot.config.owner_chat_id)
        self.assertFalse((self.root / "config.json").exists())

    def test_polling_conflict_stops_instead_of_fighting_other_bot(self):
        self.telegram.call.side_effect = [{"id": 1}, {"url": ""}, True]
        self.telegram.updates.side_effect = ServiceError("Telegram", 409)
        self.github.commits.return_value = []
        with self.assertRaisesRegex(ConfigurationError, "stop other instances"):
            self.bot.run()

    def test_new_publications_are_delivered_oldest_first(self):
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_C, SHA_B, SHA_A]
        self.bot.check_publications(0)
        self.assertEqual(self.bot.state["last_seen"], SHA_B)
        self.bot.check_publications(10)
        self.assertEqual(self.bot.state["last_seen"], SHA_C)
        self.assertEqual(
            [call.args[0] for call in self.github.report.call_args_list], [SHA_B, SHA_C]
        )

    def test_send_failure_retains_queue_and_last_publication(self):
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_B, SHA_A]
        self.telegram.send.side_effect = ServiceError("Telegram", 500)
        with self.assertRaises(ServiceError):
            self.bot.check_publications(0)
        stored = read_json(self.root / "state.json")
        self.assertEqual(stored["last_seen"], SHA_A)
        self.assertEqual(stored["pending"], [SHA_B])
        self.assertFalse((self.root / "report.json").exists())

    def test_invalid_download_does_not_replace_cached_report(self):
        self.bot.check_publications(0)
        old = (self.root / "report.json").read_bytes()
        self.github.commits.return_value = [SHA_B, SHA_A]
        self.github.report.return_value = {}
        with self.assertRaises(ConfigurationError):
            self.bot.check_publications(300)
        self.assertEqual((self.root / "report.json").read_bytes(), old)
        self.assertEqual(self.bot.state["last_seen"], SHA_A)

    def test_failed_workflow_alert_is_deduplicated(self):
        self.github.commits.return_value = []
        self.github.latest_run.return_value["conclusion"] = "failure"
        self.bot.check_publications(0)
        self.bot.check_publications(300)
        self.assertEqual(self.telegram.send.call_count, 1)

    def test_missing_history_has_explicit_gap_notice(self):
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_C, SHA_B]
        self.bot.check_publications(0)
        self.assertIn("۲۰", self.telegram.send.call_args_list[0].args[1])
        self.assertEqual(self.bot.state["last_seen"], SHA_B)

    def test_unpaired_bot_makes_no_github_requests(self):
        self.bot.config = replace(self.bot.config, owner_chat_id=None)
        self.bot.check_publications(0)
        self.github.latest_run.assert_not_called()
        self.github.commits.assert_not_called()

    def test_active_webhook_is_not_deleted(self):
        self.telegram.call.side_effect = [{"id": 1}, {"url": "https://hosted.example.test"}]
        with self.assertRaises(ConfigurationError):
            self.bot.run()
        self.assertNotIn(
            "deleteWebhook", [call.args[0] for call in self.telegram.call.call_args_list]
        )


class LocalPackageTests(unittest.TestCase):
    def test_zip_is_reproducible_and_excludes_private_runtime_data(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / "source"
            for name in FILES:
                destination = source / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                destination.write_bytes((ROOT / "local_bot" / name).read_bytes())
            (source / "data/config.json").write_text(TOKEN)
            (source / "data/state.json").write_text("private-state")
            first = root / "one.zip"
            second = root / "two.zip"
            digest = package(first, source)
            self.assertEqual(package(second, source), digest)
            with zipfile.ZipFile(first) as archive:
                self.assertEqual(len(archive.namelist()), len(FILES) + 1)
                self.assertNotIn("IPTV-Local-Bot/data/config.json", archive.namelist())
                manifest = archive.read("IPTV-Local-Bot/MANIFEST.sha256").decode()
                for line in manifest.splitlines():
                    expected, name = line.split("  ", 1)
                    self.assertEqual(
                        hashlib.sha256(archive.read("IPTV-Local-Bot/" + name)).hexdigest(), expected
                    )
                archive.extractall(root / "extracted")
            result = subprocess.run(
                [sys.executable, str(root / "extracted/IPTV-Local-Bot/bot_run.py"), "--help"],
                cwd=tmp,
                capture_output=True,
                text=True,
                timeout=10,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("--setup", result.stdout)
            self.assertNotIn(TOKEN, first.read_bytes().decode("latin1"))

    def test_checked_in_report_can_be_compacted_without_runtime_dependencies(self):
        report = compact_report(json.loads((ROOT / "build_summary.json").read_text(encoding="utf-8")))
        self.assertEqual(report["channels"], len(report["channel_catalog"]))
        self.assertLess(len(json.dumps(report)), 2 * 1024 * 1024)

    def test_probe_blocks_private_loopback_metadata_userinfo_and_dns_rebinding(self):
        import socket

        from local_bot.iptv_bot.probe import iter_m3u_channels, probe_stream, record_clip

        blocked_urls = [
            "http://127.0.0.1:8080/live.ts",
            "http://localhost/live.m3u8",
            "http://public.example:0/live.ts",
            "http://router.local/stream.m3u8",
            "http://app.internal/stream.m3u8",
            "http://intranet/stream.m3u8",
            "http://10.0.0.5/stream.ts",
            "http://172.16.0.10/stream.ts",
            "http://192.168.1.50:9197/live.ts",
            "http://100.64.0.1/live.ts",
            "http://169.254.169.254/latest/meta-data/",
            "http://0.0.0.0/live.ts",
            "http://[::1]:8080/live.ts",
            "http://[::ffff:127.0.0.1]/live.ts",
            "http://[fe80::1]/live.ts",
            "http://[fc00::1]/live.ts",
            "http://0177.0.0.1/live.ts",
            "https://user:pass@93.184.216.34/live.m3u8",
            "file:///etc/passwd",
        ]
        with (
            patch("local_bot.iptv_bot.probe.shutil.which", return_value="/usr/bin/ffmpeg"),
            patch("local_bot.iptv_bot.probe._run_tool") as run_mock,
        ):
            for bad in blocked_urls:
                res, img = probe_stream(bad)
                self.assertEqual(res["status"], "failed", bad)
                self.assertIsNone(img)
                cres, cbytes = record_clip(bad)
                self.assertEqual(cres["status"], "failed", bad)
                self.assertIsNone(cbytes)
            run_mock.assert_not_called()

        # DNS resolving to private IP or failing DNS must fail closed
        fake_private = [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.168.1.9", 0))]
        with (
            patch("local_bot.iptv_bot.probe.socket.getaddrinfo", return_value=fake_private),
            patch("local_bot.iptv_bot.probe.shutil.which", return_value="/usr/bin/ffmpeg"),
            patch("local_bot.iptv_bot.probe._run_tool") as run_mock,
        ):
            res, _ = probe_stream("https://rebind.example/live.m3u8")
            self.assertEqual(res["status"], "failed")
            run_mock.assert_not_called()

        with (
            patch("local_bot.iptv_bot.probe.socket.getaddrinfo", side_effect=socket.gaierror("nx")),
            patch("local_bot.iptv_bot.probe.shutil.which", return_value="/usr/bin/ffmpeg"),
            patch("local_bot.iptv_bot.probe._run_tool") as run_mock,
        ):
            res, _ = record_clip("https://missing.example/live.m3u8")
            self.assertEqual(res["status"], "failed")
            run_mock.assert_not_called()

        # M3U iteration strips private literal URLs offline while keeping public domains
        sample_m3u = (
            "#EXTM3U\n"
            "#EXTINF:-1,Bad Local\n"
            "http://127.0.0.1/secret.m3u8\n"
            "#EXTINF:-1,Good Public\n"
            "https://cdn.example/public.m3u8\n"
        )
        parsed = list(iter_m3u_channels(sample_m3u))
        self.assertEqual([c["name"] for c in parsed], ["Good Public"])


M3U_SAMPLE = (
    "#EXTM3U\n"
    '#EXTINF:-1 tvg-id="BBC.uk" tvg-chno="1" group-title="فارسی",BBC فارسی\n'
    "https://s.test/bbc\n"
    '#EXTINF:-1 tvg-id="guide9" x-original-tvg-id="IRIB1.ir" tvg-chno="2" group-title="کودک",IRIB 1\n'
    "https://s.test/irib1\n"
)
ALT_SAMPLE = (
    "#EXTM3U\n"
    '#EXTINF:-1 tvg-id="BBC.uk" group-title="فارسی",BBC فارسی\n'
    "https://s.test/bbc\n"
    '#EXTINF:-1 tvg-id="BBC.uk" group-title="فارسی",BBC فارسی [جایگزین]\n'
    "https://alt.test/bbc\n"
)


class LocalEnhancementConfigTests(unittest.TestCase):
    def test_new_hours_are_validated_and_round_trip(self):
        token = TOKEN
        with self.assertRaises(ConfigurationError):
            Config(token, digest_hour=24)
        with self.assertRaises(ConfigurationError):
            Config(token, quiet_start=7, quiet_end=7)
        with self.assertRaises(ConfigurationError):
            Config(token, quiet_start=-2)
        config = Config(token, digest_hour=21, quiet_start=22, quiet_end=7)
        data = config.data()
        self.assertEqual(data["digest_hour"], 21)
        self.assertEqual((data["quiet_start"], data["quiet_end"]), (22, 7))

    def test_quiet_active_wraps_midnight_and_ignores_disabled(self):
        from datetime import datetime, timezone

        from local_bot.iptv_bot.config import quiet_active

        config = Config(TOKEN, quiet_start=22, quiet_end=7)
        self.assertTrue(quiet_active(config, datetime(2026, 12, 20, 23, tzinfo=timezone.utc)))
        self.assertTrue(quiet_active(config, datetime(2026, 12, 20, 6, tzinfo=timezone.utc)))
        self.assertFalse(quiet_active(config, datetime(2026, 12, 20, 12, tzinfo=timezone.utc)))
        off = Config(TOKEN)
        self.assertFalse(quiet_active(off, datetime(2026, 12, 20, 23, tzinfo=timezone.utc)))


class LocalEnhancementNetworkTests(unittest.TestCase):
    def test_commits_with_messages_returns_clean_subjects(self):
        rows = [
            {"sha": SHA_A, "commit": {"message": 'Revert "Auto-update playlist 2026-12-20"\n\ndetails'}},
            {"sha": SHA_B, "commit": {"message": "Auto-update playlist 2026-12-19"}},
            {"sha": SHA_C},
        ]
        with patch("local_bot.iptv_bot.network.request_json", return_value=rows):
            out = GitHub(Config(TOKEN)).commits(with_messages=True)
        self.assertEqual(out[0]["subject"], 'Revert "Auto-update playlist 2026-12-20"')
        self.assertEqual(out[1]["subject"], "Auto-update playlist 2026-12-19")
        self.assertEqual(out[2]["subject"], "")
        with patch("local_bot.iptv_bot.network.request_json", return_value=[{"sha": None}]):
            with self.assertRaises(ServiceError):
                GitHub(Config(TOKEN)).commits(with_messages=True)

    @staticmethod
    def _releases_rows():
        return [
            {
                "tag_name": "desktop-v1.14.5-test",
                "prerelease": True,
                "assets": [
                    {"name": "4KingsTV-Desktop-1.14.5-Setup.exe"},
                    {"name": "4KingsTV-Desktop-1.14.5-win-x64-unpacked.zip"},
                ],
            },
            {
                "tag_name": "desktop-v1.14.4",
                "prerelease": False,
                "assets": [
                    {"name": "4KingsTV-Desktop-1.14.4-Setup.exe"},
                    {"name": "4KingsTV-Desktop-1.14.4-win-x64-unpacked.zip"},
                ],
            },
            {"tag_name": "v0.7.0", "draft": True, "assets": [{"name": "4kings-tv-0.7.0-universal.apk"}]},
            {
                "tag_name": "v0.6.1",
                "assets": [
                    {"name": "4kings-tv-0.6.1-arm64-v8a.apk"},
                    {"name": "4kings-tv-0.6.1-universal.apk"},
                    {"name": "4kings-tv-0.6.1-x86_64.apk"},
                ],
            },
        ]

    def test_latest_release_assets_pick_stable_universal_apk_and_setup(self):
        with patch(
            "local_bot.iptv_bot.network.request_json", return_value=self._releases_rows()
        ):
            out = GitHub(Config(TOKEN)).latest_release_assets()
        self.assertEqual(out["android"], {"tag": "v0.6.1", "asset": "4kings-tv-0.6.1-universal.apk"})
        self.assertEqual(
            out["windows"],
            {"tag": "desktop-v1.14.4", "asset": "4KingsTV-Desktop-1.14.4-Setup.exe"},
        )

    def test_latest_release_assets_pick_highest_version_not_first_listed(self):
        # Regression: the Releases API is not version-ordered; an old release can
        # be listed first. The bot must still offer the highest version.
        rows = [
            {"tag_name": "desktop-v1.7.1", "assets": [{"name": "4KingsTV-Desktop-1.7.1-Setup.exe"}]},
            {"tag_name": "desktop-v1.14.4", "assets": [{"name": "4KingsTV-Desktop-1.14.4-Setup.exe"}]},
        ]
        with patch("local_bot.iptv_bot.network.request_json", return_value=rows):
            out = GitHub(Config(TOKEN)).latest_release_assets()
        self.assertEqual(
            out["windows"],
            {"tag": "desktop-v1.14.4", "asset": "4KingsTV-Desktop-1.14.4-Setup.exe"},
        )

    def test_latest_release_assets_compare_versions_numerically_not_lexically(self):
        # Regression: "0.10.0" > "0.9.0" numerically but < as strings.
        rows = [
            {"tag_name": "v0.9.0", "assets": [{"name": "app-0.9.0-universal.apk"}]},
            {"tag_name": "v0.10.0", "assets": [{"name": "app-0.10.0-universal.apk"}]},
        ]
        with patch("local_bot.iptv_bot.network.request_json", return_value=rows):
            out = GitHub(Config(TOKEN)).latest_release_assets()
        self.assertEqual(out["android"], {"tag": "v0.10.0", "asset": "app-0.10.0-universal.apk"})

    def test_latest_release_assets_prefer_mainstream_universal_apk_over_foss(self):
        # Regression: the FOSS variant is listed before the mainstream universal
        # APK; the mainstream build must win.
        rows = [
            {
                "tag_name": "v0.6.1",
                "assets": [
                    {"name": "4kings-tv-0.6.1-foss-universal.apk"},
                    {"name": "4kings-tv-0.6.1-universal.apk"},
                ],
            }
        ]
        with patch("local_bot.iptv_bot.network.request_json", return_value=rows):
            out = GitHub(Config(TOKEN)).latest_release_assets()
        self.assertEqual(out["android"], {"tag": "v0.6.1", "asset": "4kings-tv-0.6.1-universal.apk"})

    def test_latest_release_assets_cache_avoids_repeat_calls(self):
        with patch(
            "local_bot.iptv_bot.network.request_json", return_value=self._releases_rows()
        ) as request:
            github = GitHub(Config(TOKEN))
            first = github.latest_release_assets()
            second = github.latest_release_assets()
        self.assertEqual(first, second)
        self.assertEqual(request.call_count, 1)

    def test_latest_release_assets_reject_malformed_payloads(self):
        for payload in ({"workflow_runs": []}, "nope", [5]):
            with self.subTest(payload=payload):
                with patch("local_bot.iptv_bot.network.request_json", return_value=payload):
                    with self.assertRaises(ServiceError):
                        GitHub(Config(TOKEN)).latest_release_assets()

    def test_latest_release_assets_skip_junk_rows(self):
        with patch(
            "local_bot.iptv_bot.network.request_json",
            return_value=[{"tag_name": 5, "assets": "bad"}, {"tag_name": "v1", "assets": "bad"}],
        ):
            self.assertEqual(GitHub(Config(TOKEN)).latest_release_assets(), {})

    def test_dispatch_workflow_sends_all_new_inputs(self):
        config = Config(TOKEN, allow_workflow_dispatch=True)
        with patch("local_bot.iptv_bot.network.request_bytes") as send:
            GitHub(config).dispatch_workflow(
                "token", force_check=True, playback_checks=False,
                mode="full", dry_run=True, skip_indian=True,
            )
        payload = json.loads(send.call_args.kwargs["body"])
        self.assertEqual(
            payload["inputs"],
            {
                "mode": "full",
                "force_check": True,
                "playback_checks": False,
                "dry_run": True,
                "skip_indian": True,
            },
        )
        with self.assertRaises(ServiceError):
            GitHub(config).dispatch_workflow("token", mode="nope")

    def test_run_jobs_and_bot_version_are_bounded_and_validated(self):
        jobs_payload = {
            "jobs": [
                {
                    "name": "update",
                    "conclusion": "success",
                    "steps": [{"name": "Preflight sources and decide whether to skip", "conclusion": "skipped"}],
                },
                {"name": "deploy-pages", "conclusion": None, "steps": []},
            ]
        }
        with patch("local_bot.iptv_bot.network.request_json", return_value=jobs_payload):
            jobs = GitHub(Config(TOKEN)).run_jobs(12)
        self.assertEqual(jobs[0]["steps"][0]["conclusion"], "skipped")
        with patch("local_bot.iptv_bot.network.request_json", return_value={"jobs": [{"name": 5}]}):
            with self.assertRaises(ServiceError):
                GitHub(Config(TOKEN)).run_jobs(12)
        with self.assertRaises(ServiceError):
            GitHub(Config(TOKEN)).run_jobs(0)
        with patch("local_bot.iptv_bot.network.request_bytes", return_value=b"2.1.0\n"):
            self.assertEqual(GitHub(Config(TOKEN)).bot_version(), "2.1.0")
        with patch("local_bot.iptv_bot.network.request_bytes", return_value=b"bad version!!"):
            with self.assertRaises(ServiceError):
                GitHub(Config(TOKEN)).bot_version()


class LocalEnhancementBotTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.telegram = Mock()
        self.github = Mock()
        self.github.latest_run.return_value = {
            "id": 12,
            "status": "completed",
            "conclusion": "success",
            "run_attempt": 1,
        }
        self.github.commits.return_value = [SHA_A]
        self.github.report.return_value = published()
        self.github.playlist_file.side_effect = lambda name, **kw: (
            ALT_SAMPLE.encode() if name.endswith("alternatives.m3u") else M3U_SAMPLE.encode()
        )
        self.bot = Bot(
            Config(TOKEN, owner_chat_id=42),
            self.root,
            self.telegram,
            self.github,
            pairing_code="local-code",
        )
        self.bot.report = compact_report(published())

    def _msg(self, text, uid=1, chat_id=42):
        return update(text, chat_id=chat_id, update_id=uid)

    def _callback(self, data, uid=1, msg_id=7):
        return {
            "update_id": uid,
            "callback_query": {
                "id": "cb",
                "from": {"id": 42},
                "message": {"chat": {"id": 42, "type": "private"}, "message_id": msg_id},
                "data": data,
            },
        }

    def test_favorite_add_prompt_remove_and_transition_push(self):
        self.bot.handle_update(self._msg("/fav add BBC"))
        self.assertIn("اضافه شد", self.telegram.send.call_args.args[1])
        self.assertEqual(self.bot.favorites["items"][0]["identity"], "id:bbc.uk")
        # list screen carries remove/add/test buttons
        self.bot.handle_update(self._msg("/fav", 2))
        keyboard = self.telegram.send.call_args.args[2]["inline_keyboard"]
        self.assertTrue(any("fav:del:" in row[0]["callback_data"] for row in keyboard[:1]))
        # plain-text prompt flow
        self.bot.state["awaiting"] = "favorite"
        self.bot.handle_update(self._msg("BBC", 3))
        self.assertIn("اضافه شد", self.telegram.send.call_args.args[1])
        self.assertEqual(len(self.bot.favorites["items"]), 1)
        # next publication flips the favorite to dead -> urgent push
        dead = published()
        dead["channel_catalog"] = [
            {"name": "BBC فارسی", "identity": "id:bbc.uk", "group": "فارسی", "status": "dead"}
        ]
        self.github.report.return_value = dead
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_B]
        self.telegram.send.reset_mock()
        self.bot.check_publications(0)
        messages = [call.args[1] for call in self.telegram.send.call_args_list]
        self.assertTrue(any("خراب شد" in text for text in messages))
        self.assertEqual(self.bot.favorites["status"]["id:bbc.uk"], "dead")

    def test_alert_probe_callback_uses_stored_target(self):
        self.bot.report = compact_report(published())
        self.bot.report["watched_failures"] = [{"name": "BBC فارسی", "status": "dead"}]
        self.bot.handle_update(self._msg("/alerts"))
        keyboard = self.telegram.send.call_args.args[2]["inline_keyboard"]
        token = keyboard[0][0]["callback_data"].split(":", 1)[1]
        with patch("local_bot.iptv_bot.app.probe_stream") as probe:
            probe.return_value = ({"status": "failed"}, None)
            self.bot.handle_update(self._callback(f"aprobe:{token}", uid=2))
        self.assertTrue(probe.called)
        self.assertTrue(self.telegram.answer_callback.called)

    def test_personal_playlist_matches_builder_identities(self):
        self.bot.handle_update(self._msg("/fav add BBC"))
        # identity from x-original-tvg-id (guide id differs from tvg-id)
        self.bot.favorites["items"].append(
            {"identity": "id:irib1.ir", "name": "IRIB 1", "group": "کودک"}
        )
        self.bot._save_favorites()
        self.bot.handle_update(self._msg("/get personal", 3))
        name, data = self.telegram.send_document.call_args.args[1:3]
        self.assertEqual(name, "personal.m3u")
        text = data.decode("utf-8")
        self.assertIn("https://s.test/bbc", text)
        self.assertIn("https://s.test/irib1", text)  # matched via x-original-tvg-id
        self.assertEqual(text.count("#EXTINF"), 2)

    def test_group_probe_runs_when_no_channel_matches(self):
        self.bot.handle_update(self._msg("/probe کودک"))
        text = self.telegram.send.call_args.args[1]
        self.assertIn("تست گروه", text)
        self.assertIn("IRIB 1", text)

    def test_best_compares_primary_and_alternative(self):
        with patch("local_bot.iptv_bot.app.probe_stream") as probe:
            probe.side_effect = [
                ({"status": "decoded", "resolution": 720, "fps": 25, "anomalies": []}, None),
                ({"status": "failed"}, None),
            ]
            self.bot.handle_update(self._msg("/best BBC"))
        text = self.telegram.send.call_args.args[1]
        self.assertIn("2 لینک", text)
        self.assertIn("🏆", text)
        self.assertEqual(probe.call_count, 2)

    def test_trigger_menu_dispatches_new_workflow_inputs(self):
        self.bot.config = replace(
            self.bot.config, allow_workflow_dispatch=True, github_token="secret"
        )
        self.bot.handle_update(self._msg("/trigger"))
        keyboard = self.telegram.send.call_args.args[2]["inline_keyboard"]
        self.assertTrue(any("trg:run" == row[0]["callback_data"] for row in keyboard))
        self.bot.handle_update(self._callback("trg:dry", uid=2))
        self.bot.handle_update(self._callback("trg:indian", uid=3))
        self.bot.handle_update(self._callback("trg:mode", uid=4))
        self.bot.handle_update(self._callback("trg:run", uid=5))
        kwargs = self.github.dispatch_workflow.call_args.kwargs
        self.assertTrue(kwargs["dry_run"])
        self.assertTrue(kwargs["skip_indian"])
        self.assertEqual(kwargs["mode"], "full")

    def test_trigger_text_arguments_keep_working(self):
        self.bot.config = replace(
            self.bot.config, allow_workflow_dispatch=True, github_token="secret"
        )
        self.bot.handle_update(self._msg("/trigger force dry quick"))
        kwargs = self.github.dispatch_workflow.call_args.kwargs
        self.assertTrue(kwargs["force_check"])
        self.assertTrue(kwargs["dry_run"])
        self.assertEqual(kwargs["mode"], "quick")

    def test_settings_menu_cycles_and_persists_config(self):
        self.bot.handle_update(self._msg("/settings"))
        self.bot.handle_update(self._callback("set:poll", uid=2))
        self.assertEqual(self.bot.config.poll_seconds, 600)
        self.assertEqual(load_config(self.root / "config.json").poll_seconds, 600)
        self.bot.handle_update(self._callback("set:quiet", uid=3))
        self.assertEqual((self.bot.config.quiet_start, self.bot.config.quiet_end), (22, 7))
        self.bot.handle_update(self._callback("set:dispatch", uid=4))
        self.assertFalse(self.bot.config.allow_workflow_dispatch)

    def test_trend_is_recorded_per_publication_and_rendered(self):
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_B]
        self.bot.check_publications(0)
        entries = self.bot._read_trend()
        self.assertEqual(len(entries), 1)
        self.assertEqual(entries[0]["sha"], SHA_B[:7])
        self.bot.handle_update(self._msg("/trend"))
        self.assertIn("روند انتشارها", self.telegram.send.call_args.args[1])

    def test_rollback_commit_adds_revert_note(self):
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [
            {"sha": SHA_B, "subject": 'Revert "Auto-update playlist 2026-12-20"'},
            {"sha": SHA_A, "subject": "Auto-update playlist 2026-12-20"},
        ]
        self.bot.check_publications(0)
        messages = [call.args[1] for call in self.telegram.send.call_args_list]
        self.assertTrue(any("بازگردانی" in text for text in messages))

    def test_quiet_hours_defer_publication_and_flush_later(self):
        # quiet_active uses the wall clock; 0..23 is inactive during hour 23,
        # so force quiet on/off instead of depending on the current UTC hour.
        self.bot.config = replace(self.bot.config, quiet_start=0, quiet_end=23)
        self.bot.state["last_seen"] = SHA_A
        self.github.commits.return_value = [SHA_B, SHA_A]
        with patch("local_bot.iptv_bot.app.quiet_active", return_value=True):
            self.bot.check_publications(0)
        self.assertEqual(self.telegram.send.call_count, 0)
        self.assertEqual(len(self.bot.state["deferred"]), 1)
        with patch("local_bot.iptv_bot.app.quiet_active", return_value=False):
            self.bot.flush_deferred()
        self.assertEqual(self.telegram.send.call_count, 1)
        self.assertNotIn("deferred", self.bot.state)

    def test_failed_run_alert_bypasses_quiet_hours(self):
        self.bot.config = replace(self.bot.config, quiet_start=0, quiet_end=23)
        self.github.commits.return_value = []
        self.github.latest_run.return_value["conclusion"] = "failure"
        with patch("local_bot.iptv_bot.app.quiet_active", return_value=True):
            self.bot.check_publications(0)
        self.assertEqual(self.telegram.send.call_count, 1)

    def test_full_deferred_queue_keeps_newest_and_never_silently_drops(self):
        with patch("local_bot.iptv_bot.app.quiet_active", return_value=True):
            for index in range(12):
                self.bot.push(f"msg-{index}")
        deferred = self.bot.state["deferred"]
        self.assertEqual(len(deferred), 10)
        self.assertEqual(deferred[0], "msg-2")
        self.assertEqual(deferred[-1], "msg-11")
        self.telegram.send.assert_not_called()

    def test_flush_deferred_keeps_unsent_messages_when_telegram_fails(self):
        self.bot.state["deferred"] = ["ok-1", "ok-2", "ok-3"]
        self.telegram.send.side_effect = [
            None,
            ServiceError("Telegram", 500),
        ]
        with patch("local_bot.iptv_bot.app.quiet_active", return_value=False):
            with self.assertRaises(ServiceError):
                self.bot.flush_deferred()
        self.assertEqual(self.telegram.send.call_count, 2)
        self.assertEqual(self.bot.state["deferred"], ["ok-2", "ok-3"])

    def test_digest_is_not_marked_sent_when_push_fails(self):
        from datetime import datetime, timezone

        self.bot.config = replace(self.bot.config, digest_hour=15)
        self.telegram.send.side_effect = ServiceError("Telegram", 500)
        with self.assertRaises(ServiceError):
            self.bot.check_digest(datetime(2026, 12, 20, 15, 5, tzinfo=timezone.utc))
        self.assertNotIn("last_digest_date", self.bot.state)
        self.telegram.send.side_effect = None
        self.assertTrue(
            self.bot.check_digest(datetime(2026, 12, 20, 15, 30, tzinfo=timezone.utc))
        )
        self.assertEqual(self.bot.state["last_digest_date"], "2026-12-20")

    def test_daily_digest_sent_once_at_configured_hour(self):
        from datetime import datetime, timezone

        self.bot.config = replace(self.bot.config, digest_hour=15)
        first = self.bot.check_digest(datetime(2026, 12, 20, 15, 5, tzinfo=timezone.utc))
        second = self.bot.check_digest(datetime(2026, 12, 20, 15, 30, tzinfo=timezone.utc))
        late_next_day = self.bot.check_digest(datetime(2026, 12, 21, 16, 0, tzinfo=timezone.utc))
        self.assertTrue(first)
        self.assertFalse(second)
        # A bot that was offline during the configured hour still catches up
        # once per day instead of silently skipping the digest.
        self.assertTrue(late_next_day)
        self.assertIn("دیجست روزانه", self.telegram.send.call_args.args[1])

    def test_daily_digest_not_sent_before_configured_hour(self):
        from datetime import datetime, timezone

        self.bot.config = replace(self.bot.config, digest_hour=15)
        early = self.bot.check_digest(datetime(2026, 12, 20, 14, 59, tzinfo=timezone.utc))
        self.assertFalse(early)
        self.assertNotIn("last_digest_date", self.bot.state)
        self.assertEqual(self.telegram.send.call_count, 0)

    def test_version_notice_is_sent_once_per_remote_version(self):
        from datetime import datetime, timezone

        self.github.bot_version.return_value = "9.9.9"
        first = self.bot.check_version(datetime(2026, 12, 20, 10, tzinfo=timezone.utc))
        self.assertTrue(first)
        self.assertIn("9.9.9", self.telegram.send.call_args.args[1])
        self.bot.state.pop("version_date")
        self.bot.save()
        again = self.bot.check_version(datetime(2026, 12, 21, 10, tzinfo=timezone.utc))
        self.assertFalse(again)

    def test_version_check_retries_after_transient_network_error(self):
        from datetime import datetime, timezone

        self.github.bot_version.side_effect = ServiceError("GitHub")
        first = self.bot.check_version(datetime(2026, 12, 20, 10, tzinfo=timezone.utc))
        self.assertFalse(first)
        # A transient failure must not mark the day as checked.
        self.assertNotIn("version_date", self.bot.state)
        self.github.bot_version.side_effect = None
        self.github.bot_version.return_value = "9.9.9"
        retry = self.bot.check_version(datetime(2026, 12, 20, 10, 30, tzinfo=timezone.utc))
        self.assertTrue(retry)
        self.assertIn("version_date", self.bot.state)

    def test_watch_reminder_fires_when_programme_starts(self):
        import time as _time
        from datetime import datetime, timezone

        now = _time.time()
        start = datetime.fromtimestamp(now - 60, timezone.utc).isoformat(timespec="seconds")
        stop = datetime.fromtimestamp(now + 3600, timezone.utc).isoformat(timespec="seconds")
        self.bot.handle_update(self._msg("/watch BBC"))
        identity = self.bot.state["watch"].keys().__iter__().__next__()
        self.bot.state["watch"][identity]["title"] = "برنامه قدیمی"
        self.bot.pages_cache = [
            {
                "identity": identity,
                "name": "BBC فارسی",
                "programmes": [{"title": "فیلم تازه", "start": start, "stop": stop}],
            }
        ]
        self.bot.pages_checked = _time.monotonic()
        self.bot.check_watch_reminders()
        text = self.telegram.send.call_args.args[1]
        self.assertIn("الان پخش می‌شود", text)
        self.assertIn("فیلم تازه", text)
        # no repeat while the same programme keeps airing
        self.telegram.send.reset_mock()
        self.bot.check_watch_reminders()
        self.telegram.send.assert_not_called()

    def test_random_suggests_healthy_channel_with_actions(self):
        self.bot.handle_update(self._msg("/random"))
        text = self.telegram.send.call_args.args[1]
        keyboard = self.telegram.send.call_args.args[2]["inline_keyboard"]
        self.assertIn("پیشنهاد تصادفی", text)
        self.assertTrue(any("rnd" == row[0]["callback_data"] for row in keyboard[-1:]))
        self.bot.handle_update(self._callback("rnd", uid=2))
        self.assertTrue(self.telegram.send.called)

    def test_status_includes_gate_and_deploy_outcomes(self):
        self.github.run_jobs.return_value = [
            {
                "name": "update",
                "conclusion": "success",
                "steps": [
                    {"name": "Preflight sources and decide whether to skip", "conclusion": "success"}
                ],
            },
            {"name": "deploy-pages", "conclusion": "success", "steps": []},
        ]
        self.bot.handle_update(self._msg("/status"))
        text = self.telegram.send.call_args.args[1]
        self.assertIn("گیت: عبور", text)
        self.assertIn("انتشار Pages: انجام شد", text)

    def test_invalid_favorites_file_stops_with_recovery_hint(self):
        atomic_json(self.root / "favorites.json", {"items": "nope"})
        with self.assertRaisesRegex(ConfigurationError, "favorites.json"):
            Bot(self.bot.config, self.root, self.telegram, self.github)
        self.assertTrue((self.root / "favorites.json").exists())

    def test_local_version_file_ships_in_package(self):
        from local_bot.iptv_bot.app import local_bot_version
        from tools.package_local_bot import FILES

        self.assertIn("VERSION", FILES)
        self.assertRegex(local_bot_version(), r"^[0-9A-Za-z][0-9A-Za-z._-]{0,31}$")


class DataVersionViewTests(unittest.TestCase):
    def _config(self):
        return Config(
            token="12345:abcdefghijklmnopqrstuvwxyzABCDEFG",
            repository="4kings6114/IPTV",
            branch="main",
        )

    def _report(self):
        return {
            "generated_at": "2026-12-22T20:45:47.972882+00:00",
            "channels": 4825,
            "alternatives": 10,
            "added": 1,
            "removed": 0,
            "changed_urls": 5,
            "recovered": 3,
            "upgraded": 2,
            "downgraded": 1,
            "retained_unverified": 0,
            "unavailable_count": 100,
            "publication_sha": "a8d15e3ff872a92db7c9c49e3a5982a600034433",
            "epg": {"enabled": False},
            "sources": {"total": 1},
        }

    def test_version_view_reports_dated_archive_and_commit(self):
        text = version_view(self._config(), self._report(), self._report()["publication_sha"])
        self.assertIn("archive/playlist-20261222-2045.m3u", text)
        self.assertIn("https://raw.githubusercontent.com/4kings6114/IPTV/main/archive/playlist-20261222-2045.m3u", text)
        self.assertIn("a8d15e3", text)
        self.assertIn("https://github.com/4kings6114/IPTV/commit/a8d15e3ff872a92db7c9c49e3a5982a600034433", text)

    def test_archive_view_links_latest_snapshot(self):
        text = archive_view(self._config(), self._report(), self._report()["publication_sha"])
        self.assertIn("archive/playlist-20261222-2045.m3u", text)
        self.assertIn("۳۰ نسخه", text)

    def test_summary_includes_data_version_line(self):
        text = summary(self._config(), self._report(), self._report()["publication_sha"], initial=False)
        self.assertIn("📦 نسخه داده: archive/playlist-20261222-2045.m3u · rev a8d15e3", text)


class DownloadsViewTests(unittest.TestCase):
    def _config(self):
        return Config(
            token="12345:abcdefghijklmnopqrstuvwxyzABCDEFG",
            repository="4kings6114/IPTV",
            branch="main",
        )

    def _report(self):
        return {
            "generated_at": "2026-12-22T20:45:47.972882+00:00",
            "channels": 4825,
            "publication_sha": "a8d15e3ff872a92db7c9c49e3a5982a600034433",
        }

    def test_downloads_view_lists_android_windows_and_m3u(self):
        from local_bot.iptv_bot.views import downloads_view

        text = downloads_view(self._config(), self._report(), self._report()["publication_sha"])
        self.assertIn("https://github.com/4kings6114/IPTV/releases", text)
        self.assertIn(
            "https://github.com/4kings6114/IPTV/releases/download/v0.6.1/4kings-tv-0.6.1-universal.apk",
            text,
        )
        self.assertIn(
            "https://github.com/4kings6114/IPTV/releases/download/desktop-v1.15.4/4KingsTV-Desktop-1.15.4-Setup.exe",
            text,
        )
        self.assertIn("https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u", text)
        self.assertIn("4825", text)
        self.assertIn("archive/playlist-20261222-2045.m3u", text)

    def test_downloads_view_prefers_live_release_assets_over_fallbacks(self):
        from local_bot.iptv_bot.views import downloads_view

        releases = {
            "android": {"tag": "v0.7.0", "asset": "4kings-tv-0.7.0-universal.apk"},
            "windows": {"tag": "desktop-v1.15.0", "asset": "4KingsTV-Desktop-1.15.0-Setup.exe"},
        }
        text = downloads_view(
            self._config(), self._report(), self._report()["publication_sha"], releases
        )
        self.assertIn(
            "https://github.com/4kings6114/IPTV/releases/download/v0.7.0/4kings-tv-0.7.0-universal.apk",
            text,
        )
        self.assertIn(
            "https://github.com/4kings6114/IPTV/releases/download/desktop-v1.15.0/4KingsTV-Desktop-1.15.0-Setup.exe",
            text,
        )
        self.assertIn("نسخه 0.7.0", text)
        self.assertIn("نسخه 1.15.0", text)
        self.assertNotIn("v0.6.1", text)

    def test_downloads_view_malformed_live_entries_fall_back(self):
        from local_bot.iptv_bot.views import downloads_view

        for releases in (
            {"android": {"tag": 5, "asset": None}, "windows": "bad"},
            {"android": {}, "windows": {}},
            "not-a-dict",
            None,
        ):
            with self.subTest(releases=releases):
                text = downloads_view(
                    self._config(), self._report(), self._report()["publication_sha"], releases
                )
                self.assertIn(
                    "https://github.com/4kings6114/IPTV/releases/download/v0.6.1/4kings-tv-0.6.1-universal.apk",
                    text,
                )
                self.assertIn(
                    "https://github.com/4kings6114/IPTV/releases/download/desktop-v1.15.4/4KingsTV-Desktop-1.15.4-Setup.exe",
                    text,
                )


class CompactUpdateDesignTests(unittest.TestCase):
    """Design review: compact update notifications, readable times, topic-focused /changes."""

    def _config(self):
        return Config(
            token="12345:abcdefghijklmnopqrstuvwxyzABCDEFG",
            repository="4kings6114/IPTV",
            branch="main",
        )

    def _report(self):
        return {
            "generated_at": "2026-12-22T20:45:47.972882+00:00",
            "channels": 4825,
            "added": 8,
            "removed": 61,
            "changed_urls": 253,
            "recovered": 49,
            "alternatives": {"channels_with_alternative": 978},
            "publication_sha": "a8d15e3ff872a92db7c9c49e3a5982a600034433",
        }

    def test_update_summary_is_compact_and_points_to_details(self):
        from local_bot.iptv_bot.views import update_summary

        text = update_summary(self._config(), self._report(), self._report()["publication_sha"])
        self.assertIn("✅ پلی‌لیست به‌روز شد", text)
        self.assertIn("🕒 2026-12-22 20:45 UTC · rev a8d15e3", text)
        self.assertIn("📺 4825 شبکه", text)
        self.assertIn("➕8 ➖61 🔗253 ♻️49", text)
        self.assertIn("https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u", text)
        self.assertIn("🗄 آرشیو: playlist-20261222-2045.m3u", text)
        self.assertIn("جزئیات: /stats · /changes · /health · /version", text)
        # No wall of technical details or per-channel names.
        for noise in (
            "پوشش EPG",
            "منابع:",
            "تست‌شده",
            "کش سالم",
            "تضمین پخش لحظه‌ای",
            "github.com/4kings6114/IPTV/commit",
            "• ",
        ):
            self.assertNotIn(noise, text)

    def test_update_summary_initial_and_no_changes(self):
        from local_bot.iptv_bot.views import update_summary

        text = update_summary(self._config(), self._report(), "a" * 40, initial=True)
        self.assertIn("📌 شروع پایش — آخرین انتشار", text)
        quiet = {"generated_at": "2026-12-22T20:45:47+00:00", "channels": 10}
        text = update_summary(self._config(), quiet, "a" * 40)
        self.assertIn("تغییرات: بدون تغییر", text)

    def test_changes_view_lists_channels_without_stats_dump(self):
        from local_bot.iptv_bot.views import changes_view

        report = self._report()
        report["changes"] = {
            "added_channels": ["Added One"],
            "removed_channels": ["Removed One"],
            "recovered_channels": ["Recovered One"],
        }
        text = changes_view(self._config(), report, report["publication_sha"])
        self.assertIn("🔄 آخرین تغییرات انتشار", text)
        self.assertIn("➕ اضافه: 8 | ♻️ بازیابی: 49 | ➖ حذف: 61 | 🔗 تغییر آدرس: 253", text)
        self.assertIn("• Added One", text)
        self.assertIn("• Removed One", text)
        self.assertIn("• Recovered One", text)
        self.assertIn("https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u", text)
        self.assertNotIn("پوشش EPG", text)
        self.assertNotIn("منابع:", text)
        self.assertNotIn("تست واقعی ffmpeg", text)

    def test_format_time_is_compact_utc(self):
        from local_bot.iptv_bot.views import format_time

        self.assertEqual(format_time("2026-12-22T20:45:47.972882+00:00"), "2026-12-22 20:45 UTC")
        self.assertEqual(format_time("2026-11-20T11:00:00Z"), "2026-11-20 11:00 UTC")
        self.assertEqual(format_time(None), "نامشخص")
        self.assertEqual(format_time(""), "نامشخص")
        self.assertEqual(format_time("not-a-date"), "not-a-date")

    def test_summary_and_stats_render_alternatives_dict_as_number(self):
        from local_bot.iptv_bot.views import stats

        report = self._report()
        text = summary(self._config(), report, report["publication_sha"])
        self.assertIn("دارای جایگزین: 978", text)
        self.assertNotIn("channels_with_alternative", text)
        st = stats(report)
        self.assertIn("دارای جایگزین: 978", st)
        self.assertNotIn("channels_with_alternative", st)

    def test_menu_layout_shorter_labels_keep_every_button(self):
        buttons = [button for row in MENU["keyboard"] for button in row]
        self.assertEqual(len(buttons), 32)
        for label in ("🚨 هشدارها", "🔁 با جایگزین", "📺 Smart TV", "❓ راهنما"):
            self.assertIn(label, buttons)
        for label in ("📲 دانلود (اندروید/ویندوز/m3u)", "📄 آخرین m3u", "🇮🇷 فارسی", "🇮🇳 هندی"):
            self.assertIn(label, buttons)

    def test_old_and_new_menu_labels_both_still_dispatch(self):
        with tempfile.TemporaryDirectory() as tmp:
            tg = Mock()
            gh = Mock()
            gh.latest_run.return_value = {"id": 1, "status": "completed", "conclusion": "success"}
            gh.commits.return_value = [SHA_A]
            gh.report.return_value = published()
            bot = Bot(Config(TOKEN, owner_chat_id=42), Path(tmp), tg, gh)
            bot.report = compact_report(published())
            bot.state["report_sha"] = SHA_A
            for label in ("⚙️ راهنما", "❓ راهنما"):
                with self.subTest(label=label):
                    tg.reset_mock()
                    bot.handle_update(update(label))
                    self.assertIn("راهنمای بات محلی", tg.send.call_args.args[1])
            for label in ("🔁 اصلی + جایگزین دستی", "🔁 با جایگزین"):
                with self.subTest(label=label):
                    tg.reset_mock()
                    bot.handle_update(update(label))
                    self.assertIn("playlist-alternatives.m3u", tg.send.call_args.args[1])
            for label in ("📺 تلویزیون هوشمند (Smart TV)", "📺 Smart TV"):
                with self.subTest(label=label):
                    tg.reset_mock()
                    bot.handle_update(update(label))
                    self.assertIn("profile-smart-tv.m3u", tg.send.call_args.args[1])
            for label in ("🚨 هشدار شبکه‌ها", "🚨 هشدارها"):
                with self.subTest(label=label):
                    tg.reset_mock()
                    bot.handle_update(update(label))
                    self.assertTrue(tg.send.called)
