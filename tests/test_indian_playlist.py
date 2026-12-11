"""Isolated Indian publication: dedup, guards, privacy and bot links."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import build_indian
from build_indian import build
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import parse, valid_source
from iptv_builder.privacy import public_channel
from iptv_builder.publication import verify_manifest
from local_bot.iptv_bot.config import Config
from local_bot.iptv_bot.views import LINKS, MENU, links_text
from tests.helpers import ROOT


class IndianBuildTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path = Path(self.tmp.name)
        self.input = self.path / "input"
        self.output = self.path / "output"
        self.input.mkdir()
        self.config = self.input / "config.json"
        cfg_data = json.loads((ROOT / "indian/config.json").read_text(encoding="utf-8"))
        cfg_data.pop("metadata", None)
        cfg_data.pop("epg", None)
        self.config.write_text(json.dumps(cfg_data), encoding="utf-8")
        self.source = self.input / "channels.m3u"
        self.source.write_text(
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="Example.in" group-title="فیلم هندی",Example (720p)\nhttps://one.test/live\n'
            '#EXTINF:-1 tvg-id="Example.in" group-title="فیلم هندی",Example (480p)\nhttps://two.test/live\n'
            '#EXTINF:-1 tvg-id="Music.in" group-title="موزیک هندی",Music\nhttps://three.test/live\n',
            encoding="utf-8",
        )

    def fake_results(self, channels, settings, history):
        return {c.probe_key: ProbeResult("healthy", "offline synthetic") for c in channels}

    def run_build(self, **kwargs):
        with patch("iptv_builder.builder.check_candidates", side_effect=self.fake_results):
            with redirect_stdout(io.StringIO()):
                return build(self.config, self.output, **kwargs)

    def test_india_only_build_deduplicates_and_preserves_manual_alternatives(self):
        result = self.run_build()
        primary = parse((self.output / "playlist.m3u").read_text())
        alternatives = parse((self.output / "playlist-alternatives.m3u").read_text())
        movies = parse((self.output / "movies.m3u").read_text())
        music = parse((self.output / "music.m3u").read_text())
        favorites = parse((self.output / "favorites.m3u").read_text())
        self.assertEqual(result["status"], "published")
        self.assertEqual(result["mode"], "normal")
        self.assertEqual(len(primary), 2)
        self.assertEqual(len({c.identity for c in primary}), len(primary))
        self.assertEqual(len({c.request_url for c in primary}), len(primary))
        self.assertEqual(len(alternatives), 3)
        self.assertEqual({channel.group for channel in movies}, {"فیلم هندی"})
        self.assertEqual({channel.group for channel in music}, {"موزیک هندی"})
        self.assertEqual(favorites, [])
        self.assertFalse((self.output / "persian.m3u").exists())
        guide = "https://4kings6114.github.io/IPTV/indian/guide.xml.gz"
        self.assertIn(guide, (self.output / "playlist.m3u").read_text().splitlines()[0])
        self.assertIn(
            guide, (self.output / "playlist-alternatives.m3u").read_text().splitlines()[0]
        )
        self.assertTrue(any("[جایگزین]" in c.name for c in alternatives))
        self.assertEqual({c.group for c in primary}, {"فیلم هندی", "موزیک هندی"})
        self.assertFalse((self.path / "playlist.m3u").exists())
        self.assertTrue((self.output / ".cache/iptv/link-health.json").exists())

    def test_full_mode_forces_fresh_health_and_enables_optional_playback_checks(self):
        with patch("build_indian.run_build", return_value={"status": "dry_run"}) as engine:
            result = build(
                self.config,
                self.output,
                dry_run=True,
                mode="full",
                playback_checks=True,
                allow_large_drop=True,
            )
        settings = engine.call_args.args[0]
        self.assertEqual(result["status"], "dry_run")
        self.assertEqual(engine.call_args.kwargs["mode"], "full")
        self.assertEqual(engine.call_args.kwargs["split_map"], build_indian.INDIAN_SPLIT)
        self.assertEqual(settings.health_cache.hours, 0)
        self.assertEqual(settings.health_cache.dead_hours, 0)
        self.assertEqual(settings.health_cache.restricted_hours, 0)
        self.assertTrue(settings.playback.enabled)
        self.assertEqual(settings.max_drop_ratio, 1)

    def test_quick_mode_publishes_indian_splits_manifest_and_preserves_source(self):
        output = self.input
        playlist = (
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="Movie.in" group-title="Indian Movies",Movie\n'
            "https://movie.test/live.m3u8\n"
        )
        (output / "playlist.m3u").write_text(playlist, encoding="utf-8")
        (output / "playlist-alternatives.m3u").write_text(playlist, encoding="utf-8")
        (output / "build_report.json").write_text(
            json.dumps({"generated_at": "2026-01-01T00:00:00Z", "channels": 1}),
            encoding="utf-8",
        )
        source_before = self.source.read_bytes()
        result = build(self.config, output, mode="quick")
        self.assertEqual(result["status"], "published")
        self.assertEqual(result["mode"], "quick")
        self.assertFalse(result["health_rechecked"])
        self.assertEqual(self.source.read_bytes(), source_before)
        self.assertEqual((output / "movies.m3u").read_text().count("#EXTINF:"), 1)
        self.assertEqual((output / "music.m3u").read_text().count("#EXTINF:"), 0)
        self.assertTrue((output / "favorites.m3u").is_file())
        verify_manifest(output)
        runtime = json.loads((output / ".cache/iptv/last_run.json").read_text())
        self.assertEqual(runtime["mode"], "quick")
        self.assertEqual(runtime["status"], "published")

    def test_sensitive_or_malformed_input_never_replaces_output(self):
        self.run_build()
        before = (self.output / "playlist.m3u").read_bytes()
        for invalid in (
            '#EXTM3U\n#EXTINF:-1 tvg-id="X.in",X\nhttps://s.test/live?token=private\n',
            "#EXTM3U\n#EXTINF:-1,missing\n",
            "bad html",
        ):
            with self.subTest(invalid=invalid[:20]):
                self.source.write_text(invalid, encoding="utf-8")
                with self.assertRaises(ValueError):
                    self.run_build()
                self.assertEqual((self.output / "playlist.m3u").read_bytes(), before)

    def test_empty_result_is_guarded_and_previous_output_kept(self):
        self.run_build()
        before = (self.output / "playlist.m3u").read_bytes()

        def unhealthy(channels, settings, history):
            return {c.probe_key: ProbeResult("http_error", "offline synthetic") for c in channels}

        # Existing healthy links have a one-failure grace period. Use two failed builds.
        with (
            patch("iptv_builder.builder.check_candidates", side_effect=unhealthy),
            redirect_stdout(io.StringIO()),
        ):
            self.run_without_patched_health()
            with self.assertRaises(RuntimeError):
                self.run_without_patched_health()
        # First failure may retain the list, second cannot publish an empty result.
        self.assertEqual((self.output / "playlist.m3u").read_bytes(), before)

    def run_without_patched_health(self):
        return build(self.config, self.output)

    def test_dry_run_does_not_publish(self):
        self.run_build(dry_run=True)
        self.assertFalse((self.output / "playlist.m3u").exists())

    def test_repository_indian_source_and_public_outputs_are_sanitized(self):
        text = (ROOT / "indian/channels.m3u").read_text(encoding="utf-8")
        self.assertTrue(valid_source(text))
        entries = parse(text)
        self.assertLess(len(entries), 183)
        self.assertEqual(len({channel.request_url for channel in entries}), len(entries))
        self.assertEqual(
            {channel.group for channel in entries},
            {"فیلم هندی و بالیوود", "موزیک هندی"},
        )
        self.assertTrue(all(public_channel(channel) == channel for channel in entries))
        for filename in ("playlist.m3u", "playlist-alternatives.m3u", "playlist-backup.m3u"):
            with self.subTest(filename=filename):
                published = parse((ROOT / "indian" / filename).read_text(encoding="utf-8"))
                self.assertTrue(published)
                self.assertTrue(all(public_channel(channel) == channel for channel in published))
        self.assertEqual(
            json.loads((ROOT / "config.json").read_text())["blocked_countries"].count("in"), 1
        )

    def test_bot_link_and_menu_point_to_separate_playlist(self):
        token = "123456789:" + "synthetic_test_token_not_for_telegram"
        text = links_text(Config(token))
        self.assertIn("/main/indian/playlist.m3u", text)
        self.assertIn("/main/indian/playlist-alternatives.m3u", text)
        self.assertIn(("🇮🇳 هندی", "indian/playlist.m3u"), LINKS)
        self.assertIn("🇮🇳 هندی", [button for row in MENU["keyboard"] for button in row])
