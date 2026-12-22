import gzip
import io
import unittest
from dataclasses import replace
from datetime import datetime, timezone
from unittest.mock import patch
from urllib.error import HTTPError, URLError

from iptv_builder.config import HealthCacheOptions
from iptv_builder.health import ProbeResult, check_candidates, probe
from tests.helpers import HLS, TS, Response, channel, settings


def http_error(code):
    return HTTPError("https://streams.test/live.m3u8", code, "fixture", {}, io.BytesIO())


class HealthTests(unittest.TestCase):
    @patch("iptv_builder.health.urlopen")
    def test_html_200_is_not_accepted_and_only_get_is_used(self, opened):
        opened.return_value = Response(b"<!doctype html><html>Error</html>", "text/html")
        result = probe(channel(), settings())
        self.assertEqual(result.status, "invalid")
        self.assertEqual(opened.call_count, 1)
        self.assertEqual(opened.call_args.args[0].method, "GET")

    @patch("iptv_builder.health.urlopen")
    def test_html_disguised_as_video_json_and_empty_are_rejected(self, opened):
        for body in (b"<html>Denied</html>", b'{"error": "denied"}', b""):
            with self.subTest(body=body):
                opened.return_value = Response(body, "video/mp2t")
                self.assertEqual(probe(channel(), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_valid_hls_requires_segments_not_just_a_header(self, opened):
        opened.return_value = Response(HLS, "text/plain")
        self.assertTrue(probe(channel(), settings()).healthy)
        opened.return_value = Response(b"#EXTM3U\n", "application/vnd.apple.mpegurl")
        self.assertFalse(probe(channel(), settings()).healthy)

    @patch("iptv_builder.health.urlopen")
    def test_401_403_are_restricted_not_healthy(self, opened):
        for code in (401, 403):
            with self.subTest(code=code):
                opened.reset_mock()
                opened.side_effect = http_error(code)
                result = probe(channel(), settings())
                self.assertEqual(result.status, "restricted")
                self.assertEqual(result.reason, f"HTTP {code}")
                # One retry with a same-origin Referer before giving up.
                self.assertEqual(opened.call_count, 2)
                second = {
                    key.lower(): value
                    for key, value in opened.call_args_list[1].args[0].header_items()
                }
                self.assertEqual(second.get("referer"), "https://streams.test/")

    @patch("iptv_builder.health.urlopen")
    def test_restricted_retries_with_same_origin_referer_and_records_it(self, opened):
        opened.side_effect = [
            HTTPError("https://cdn.example.test/live.m3u8", 403, "fixture", {}, io.BytesIO()),
            Response(HLS, "application/vnd.apple.mpegurl"),
        ]
        result = probe(channel(url="https://cdn.example.test/live.m3u8"), settings())
        self.assertTrue(result.healthy)
        self.assertEqual(result.referer, "https://cdn.example.test/")
        second = {
            key.lower(): value
            for key, value in opened.call_args_list[1].args[0].header_items()
        }
        self.assertEqual(second.get("referer"), "https://cdn.example.test/")
        self.assertEqual(
            second.get("user-agent"), "Mozilla/5.0 (compatible; playlist-bot/6.0)"
        )

    @patch("iptv_builder.health.urlopen")
    def test_restricted_keeps_an_existing_referer_without_extra_attempt(self, opened):
        opened.side_effect = http_error(403)
        item = channel(
            url="https://streams.test/live.m3u8",
            directives=("#EXTVLCOPT:http-referrer=https://player.test/",),
        )
        result = probe(item, settings())
        self.assertEqual(result.status, "restricted")
        self.assertEqual(opened.call_count, 1)
        self.assertEqual(result.referer, "")

    @patch("iptv_builder.health.urlopen")
    def test_probe_user_agent_setting_is_sent(self, opened):
        opened.return_value = Response(HLS, "application/vnd.apple.mpegurl")
        result = probe(channel(), settings(probe_user_agent="CustomAgent/9.9"))
        self.assertTrue(result.healthy)
        first = {
            key.lower(): value for key, value in opened.call_args_list[0].args[0].header_items()
        }
        self.assertEqual(first.get("user-agent"), "CustomAgent/9.9")

    @patch("iptv_builder.health.urlopen")
    def test_hls_define_variables_expand_before_child_fetch(self, opened):
        opened.side_effect = [
            Response(
                b"#EXTM3U\n"
                b'#EXT-X-DEFINE:NAME="path" VALUE="/live"\n'
                b"#EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=1280x720\n"
                b"${path}/index.m3u8\n",
                "application/vnd.apple.mpegurl",
            ),
            Response(HLS, "application/vnd.apple.mpegurl"),
        ]
        result = probe(channel(url="https://streams.test/master.m3u8"), settings())
        self.assertTrue(result.healthy)
        child = opened.call_args_list[1].args[0]
        self.assertEqual(child.full_url, "https://streams.test/live/index.m3u8")

    @patch("iptv_builder.health.urlopen")
    def test_iframe_only_master_is_healthy(self, opened):
        opened.side_effect = [
            Response(
                b"#EXTM3U\n"
                b'#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=500000,RESOLUTION=640x360,URI="iframe.m3u8"\n',
                "application/vnd.apple.mpegurl",
            ),
            Response(HLS, "application/vnd.apple.mpegurl", "https://streams.test/iframe.m3u8"),
        ]
        result = probe(channel(url="https://streams.test/master.m3u8"), settings())
        self.assertTrue(result.healthy)
        self.assertEqual(result.protocol, "hls")
        self.assertEqual(
            [variant.url for variant in result.variants],
            ["https://streams.test/iframe.m3u8"],
        )

    @patch("iptv_builder.health.urlopen")
    def test_transient_503_is_retried_before_success(self, opened):
        opened.side_effect = [http_error(503), Response(HLS)]
        self.assertTrue(probe(channel(), settings()).healthy)
        self.assertEqual(opened.call_count, 2)

    @patch("iptv_builder.health.urlopen")
    def test_404_is_not_retried(self, opened):
        opened.side_effect = http_error(404)
        self.assertEqual(probe(channel(), settings()).reason, "HTTP 404")
        self.assertEqual(opened.call_count, 1)

    @patch("iptv_builder.health.urlopen")
    def test_timeout_and_dns_have_distinct_statuses(self, opened):
        for error, status in (
            (TimeoutError(), "timeout"),
            (URLError(TimeoutError()), "timeout"),
            (URLError("DNS"), "network_error"),
        ):
            opened.reset_mock()
            opened.side_effect = error
            self.assertEqual(probe(channel(), settings()).status, status)
            self.assertEqual(opened.call_count, 2)

    @patch("iptv_builder.health.urlopen")
    def test_range_416_falls_back_to_bounded_get_without_range(self, opened):
        opened.side_effect = [http_error(416), Response(HLS)]
        self.assertTrue(probe(channel(), settings()).healthy)
        requests = [call.args[0] for call in opened.call_args_list]
        self.assertIn("Range", dict(requests[0].header_items()))
        self.assertNotIn("Range", dict(requests[1].header_items()))

    @patch("iptv_builder.health.urlopen")
    def test_master_checks_child_and_uses_healthy_lower_variant(self, opened):
        master = b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000,RESOLUTION=1920x1080\nhigh.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=1280x720\nlow.m3u8\n"
        opened.side_effect = [Response(master), http_error(404), Response(HLS)]
        result = probe(channel(), settings())
        self.assertTrue(result.healthy)
        self.assertEqual(result.resolution, 720)
        self.assertEqual(opened.call_args.args[0].full_url, "https://streams.test/low.m3u8")

    @patch("iptv_builder.health.urlopen")
    def test_segment_sampling_is_optional_and_forwards_headers(self, opened):
        item = channel(
            directives=(
                "#EXTVLCOPT:http-referrer=https://origin.test/",
                "#EXTVLCOPT:http-user-agent=Required Agent",
            )
        )
        opened.side_effect = [
            Response(HLS),
            Response(TS, "video/mp2t", "https://streams.test/segment.ts"),
        ]
        self.assertTrue(probe(item, settings(check_segments=True)).healthy)
        for call in opened.call_args_list:
            headers = {key.lower(): value for key, value in call.args[0].header_items()}
            self.assertEqual(headers["referer"], "https://origin.test/")
            self.assertEqual(headers["user-agent"], "Required Agent")

    @patch("iptv_builder.health.urlopen")
    def test_failed_sampled_segment_is_not_healthy(self, opened):
        # Bare probe, then the same failure again with the Referer fallback.
        opened.side_effect = [Response(HLS), http_error(403), Response(HLS), http_error(403)]
        self.assertEqual(probe(channel(), settings(check_segments=True)).status, "restricted")

    @patch("iptv_builder.health.urlopen")
    def test_cyclic_master_and_non_http_segments_are_invalid(self, opened):
        opened.return_value = Response(b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nlive.m3u8\n")
        self.assertEqual(probe(channel(), settings()).status, "invalid")
        opened.return_value = Response(b"#EXTM3U\n#EXTINF:6,\nfile:///etc/passwd\n")
        self.assertEqual(probe(channel(), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_oversized_manifest_is_not_silently_truncated(self, opened):
        opened.return_value = Response(HLS + b"# comment\n" * 100)
        self.assertEqual(probe(channel(), settings(probe_bytes=512)).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_transport_stream_mp4_and_dash(self, opened):
        for body, content_type in (
            (TS, "text/plain"),
            (b"\x00\x00\x00\x18ftypisom", "application/octet-stream"),
            (
                b'<MPD xmlns="urn:mpeg:dash:schema:mpd:2011"><Period><AdaptationSet><Representation id="video" bandwidth="1000"><BaseURL>video.mp4</BaseURL></Representation></AdaptationSet></Period></MPD>',
                "application/dash+xml",
            ),
        ):
            with self.subTest(body=body[:20]):
                opened.return_value = Response(body, content_type)
                self.assertTrue(probe(channel(), settings()).healthy)

    @patch("iptv_builder.health.urlopen")
    def test_empty_malformed_or_oversized_dash_is_invalid(self, opened):
        for body in (b"<MPD></MPD>", b"<MPD><Period></MPD>", b"<MPD>" + b" " * 1024 + b"</MPD>"):
            with self.subTest(body=body[:30]):
                opened.return_value = Response(body, "application/dash+xml")
                self.assertEqual(probe(channel(), settings(probe_bytes=512)).status, "invalid")

    @patch("iptv_builder.health.probe")
    def test_duplicate_requests_are_probed_once(self, mocked):
        from iptv_builder.health import ProbeResult

        mocked.return_value = ProbeResult("healthy", "fixture")
        first = channel()
        second = channel(tvg_id="Another.us")
        results = check_candidates([first, second], settings())
        self.assertEqual(len(results), 1)
        self.assertEqual(mocked.call_count, 1)

    @patch("iptv_builder.health.urlopen")
    def test_interrupted_http_body_is_retried(self, opened):
        from http.client import IncompleteRead

        opened.side_effect = [IncompleteRead(b"partial"), Response(HLS)]
        self.assertTrue(probe(channel(), settings()).healthy)
        self.assertEqual(opened.call_count, 2)

    @patch("iptv_builder.health.urlopen")
    def test_invalid_header_encoding_is_reported_not_raised(self, opened):
        opened.side_effect = UnicodeEncodeError("ascii", "فارسی", 0, 1, "fixture")
        self.assertEqual(probe(channel(), settings()).status, "invalid")
        self.assertEqual(opened.call_count, 1)

    @patch("iptv_builder.health.urlopen")
    def test_disabled_checks_do_not_make_network_requests(self, opened):
        self.assertEqual(probe(channel(), settings(check_links=False)).status, "unchecked")
        opened.assert_not_called()

    @patch("iptv_builder.health.urlopen")
    def test_manifest_bytes_refetches_oversized_hls_without_range_and_accepts_gzip(self, opened):
        large = HLS + b"# comment padding\n" * 60
        self.assertGreater(len(large), 512)
        opened.side_effect = [
            Response(large),
            Response(gzip.compress(large), headers={"Content-Encoding": "gzip"}),
        ]
        result = probe(channel(), settings(probe_bytes=512, manifest_bytes=4096))
        self.assertTrue(result.healthy)
        self.assertEqual(result.protocol, "hls")
        self.assertEqual(opened.call_count, 2)
        second_headers = {k.lower(): v for k, v in opened.call_args_list[1].args[0].header_items()}
        self.assertNotIn("range", second_headers)
        self.assertEqual(second_headers["accept-encoding"], "gzip")

    @patch("iptv_builder.health.urlopen")
    def test_manifest_exceeding_manifest_bytes_is_rejected(self, opened):
        huge = HLS + b"# comment padding\n" * 100
        opened.side_effect = [Response(huge), Response(huge)]
        result = probe(channel(), settings(probe_bytes=512, manifest_bytes=1024))
        self.assertEqual(result.status, "invalid")
        self.assertIn("manifest_bytes", result.reason)

    @patch("iptv_builder.health.urlopen")
    def test_gzip_bomb_and_corrupt_gzip_are_rejected(self, opened):
        bomb = gzip.compress(HLS + b"# " + b"A" * 4096 + b"\n")
        opened.side_effect = [
            Response(bomb, headers={"Content-Encoding": "gzip"}),
            Response(bomb, headers={"Content-Encoding": "gzip"}),
        ]
        result = probe(channel(), settings(probe_bytes=512, manifest_bytes=1024))
        self.assertEqual(result.status, "invalid")
        opened.reset_mock()
        opened.side_effect = None
        opened.return_value = Response(b"not-gzip", headers={"Content-Encoding": "gzip"})
        self.assertEqual(probe(channel(), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_large_binary_stream_and_html_do_not_trigger_manifest_refetch(self, opened):
        opened.return_value = Response(TS * 5, "video/mp2t")
        result = probe(channel(), settings(probe_bytes=512, manifest_bytes=4096))
        self.assertTrue(result.healthy)
        self.assertEqual(result.protocol, "mpegts")
        self.assertEqual(opened.call_count, 1)

        opened.reset_mock()
        opened.return_value = Response(b"<!doctype html>" + b"x" * 1024, "text/html")
        result = probe(channel(), settings(probe_bytes=512, manifest_bytes=4096))
        self.assertEqual(result.status, "invalid")
        self.assertEqual(opened.call_count, 1)

    @patch("iptv_builder.health.urlopen")
    def test_http_206_partial_content_truncation_is_detected(self, opened):
        partial = (HLS + b"# " + b"x" * 600)[:512]
        opened.return_value = Response(
            partial, status=206, headers={"Content-Range": "bytes 0-511/2048"}
        )
        self.assertEqual(probe(channel(), settings(probe_bytes=512)).status, "invalid")

        opened.return_value = Response(
            partial, status=206, headers={"Content-Range": "bytes 0-511/*"}
        )
        self.assertEqual(probe(channel(), settings(probe_bytes=512)).status, "invalid")

        opened.return_value = Response(
            HLS, status=206, headers={"Content-Range": f"bytes 0-{len(HLS) - 1}/{len(HLS)}"}
        )
        self.assertTrue(probe(channel(), settings(probe_bytes=512)).healthy)

        full = HLS + b"# pad\n" * 100
        opened.side_effect = [
            Response(full[:512], status=206, headers={"Content-Range": f"bytes 0-511/{len(full)}"}),
            Response(full, status=200),
        ]
        self.assertTrue(probe(channel(), settings(probe_bytes=512, manifest_bytes=4096)).healthy)

    @patch("iptv_builder.health.urlopen")
    def test_http_400_falls_back_without_range_and_451_408_semantics(self, opened):
        opened.side_effect = [http_error(400), Response(HLS)]
        self.assertTrue(probe(channel(), settings()).healthy)
        requests = [call.args[0] for call in opened.call_args_list]
        self.assertIn("Range", dict(requests[0].header_items()))
        self.assertNotIn("Range", dict(requests[1].header_items()))

        opened.reset_mock()
        opened.side_effect = http_error(451)
        result = probe(channel(), settings())
        self.assertEqual((result.status, result.reason), ("restricted", "HTTP 451"))
        # The Referer fallback strategy gets its own attempt.
        self.assertEqual(opened.call_count, 2)

        opened.reset_mock()
        opened.side_effect = [http_error(408), Response(HLS)]
        self.assertTrue(probe(channel(), settings()).healthy)
        self.assertEqual(opened.call_count, 2)

    @patch("iptv_builder.health.urlopen")
    def test_webpage_html_json_and_empty_reasons_are_distinct(self, opened):
        opened.return_value = Response(
            b"<!doctype html><html>YouTube</html>",
            "text/html",
            "https://www.youtube.com/watch?v=live",
        )
        yt = probe(channel(url="https://www.youtube.com/watch?v=live"), settings())
        self.assertEqual((yt.status, yt.reason), ("invalid", "Webpage URL, not a direct stream"))

        opened.return_value = Response(b"<html>Error</html>", "text/html")
        self.assertEqual(probe(channel(), settings()).reason, "HTML response instead of stream")

        opened.return_value = Response(b'{"error": true}', "application/json")
        self.assertEqual(probe(channel(), settings()).reason, "JSON response instead of stream")

        opened.return_value = Response(b"", "video/mp2t")
        self.assertEqual(probe(channel(), settings()).reason, "Empty stream response")

    @patch("iptv_builder.health.urlopen")
    def test_ll_hls_drm_and_vod_metadata(self, opened):
        ll_hls = (
            b'#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MAP:URI="init.mp4"\n'
            b'#EXT-X-PART:DURATION=0.5,URI="part0.m4s"\n'
        )
        opened.side_effect = [
            Response(ll_hls),
            Response(b"\x00\x00\x00\x18moofdata", "video/mp4", "https://streams.test/part0.m4s"),
        ]
        res = probe(channel(), settings(check_segments=True))
        self.assertTrue(res.healthy)
        self.assertEqual((res.protocol, res.drm, res.vod), ("hls", False, False))

        opened.side_effect = None
        aes_hls = b'#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="https://keys.test/k"\n#EXTINF:6,\ns.ts\n'
        opened.return_value = Response(aes_hls)
        aes_res = probe(channel(), settings())
        self.assertEqual((aes_res.healthy, aes_res.drm), (True, False))

        drm_vod = (
            b"#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n"
            b'#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://fairplay.test/key"\n'
            b"#EXTINF:6,\ns.ts\n#EXT-X-ENDLIST\n"
        )
        opened.return_value = Response(drm_vod)
        flagged = probe(channel(), settings())
        self.assertTrue(flagged.healthy)
        self.assertTrue(flagged.drm)
        self.assertTrue(flagged.vod)

        master = b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=1280x720\nchild.m3u8\n"
        opened.side_effect = [Response(master), Response(drm_vod)]
        master_res = probe(channel(), settings())
        self.assertTrue((master_res.healthy, master_res.drm, master_res.vod) == (True, True, True))
        opened.side_effect = None

        bad_key = b'#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="file:///etc/passwd"\n#EXTINF:6,\ns.ts\n'
        opened.return_value = Response(bad_key)
        self.assertEqual(probe(channel(), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_dash_extracts_quality_bitrate_drm_vod_and_rejects_dtd(self, opened):
        mpd = (
            b'<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">'
            b"<Period>"
            b'<AdaptationSet contentType="video" height="1080">'
            b'<ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011"/>'
            b'<Representation id="v1" bandwidth="3500000"/>'
            b'<Representation id="v2" height="720" bandwidth="1500000"/>'
            b"</AdaptationSet>"
            b'<AdaptationSet contentType="audio">'
            b'<Representation id="a1" bandwidth="128000"/>'
            b"</AdaptationSet>"
            b"</Period></MPD>"
        )
        opened.return_value = Response(mpd, "application/dash+xml")
        res = probe(channel(url="https://streams.test/live.mpd"), settings())
        self.assertTrue(res.healthy)
        self.assertEqual(res.protocol, "dash")
        self.assertEqual(res.resolution, 1080)
        self.assertEqual((res.bitrate, res.bitrate_source), (3500000, "dash_max"))
        self.assertTrue(res.drm)
        self.assertTrue(res.vod)

        huge = "9" * 5000
        opened.return_value = Response(
            f'<MPD><Period><AdaptationSet><Representation height="{huge}" bandwidth="{huge}"/></AdaptationSet></Period></MPD>'.encode(),
            "application/dash+xml",
        )
        safe = probe(channel(url="https://streams.test/live.mpd"), settings())
        self.assertTrue(safe.healthy)
        self.assertEqual((safe.resolution, safe.bitrate), (0, 0))

        dtd = b'<!DOCTYPE MPD [<!ENTITY x "boom">]><MPD><Period><Representation id="1"/></Period></MPD>'
        opened.return_value = Response(dtd, "application/dash+xml")
        self.assertEqual(probe(channel(url="https://streams.test/live.mpd"), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_hls_and_dash_manifest_children_reject_private_targets(self, opened):
        from urllib.parse import urlsplit

        from iptv_builder.health import ProbeFailure, _inspect, _validate_manifest_targets
        from iptv_builder.network_safety import NetworkPolicyError

        def resolve(url, *, allow_private_for_tests=False):
            if urlsplit(url).hostname == "127.0.0.1":
                raise NetworkPolicyError("Non-public network target")
            return "93.184.216.34"

        cfg = replace(settings(), _test_allow_private_network=False)
        opened.return_value = Response(
            b'#EXTM3U\n'
            b'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="audio",URI="http://127.0.0.1/private.m3u8"\n'
            b'#EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=1280x720\n'
            b'child.m3u8\n',
            "application/vnd.apple.mpegurl",
        )
        with patch("iptv_builder.health.resolve_public_target", side_effect=resolve):
            with self.assertRaises(ProbeFailure):
                _inspect("https://streams.test/master.m3u8", {}, cfg)
            opened.return_value = Response(
                b"#EXTM3U\n#EXTINF:6,\nhttp://127.0.0.1/private.ts\n",
                "application/vnd.apple.mpegurl",
            )
            with self.assertRaises(ProbeFailure):
                _inspect("https://streams.test/media.m3u8", {}, cfg)
            with self.assertRaises(ProbeFailure):
                _validate_manifest_targets(
                    b'<MPD><Period><BaseURL>http://127.0.0.1/private/</BaseURL>'
                    b'<AdaptationSet><Representation id="1"/></AdaptationSet></Period></MPD>',
                    "https://streams.test/manifest.mpd",
                    cfg,
                    "DASH",
                )

    @patch("iptv_builder.health.urlopen")
    def test_smooth_streaming_manifest_and_dtd_rejection(self, opened):
        ism = (
            b'<SmoothStreamingMedia MajorVersion="2" MinorVersion="2" IsLive="FALSE">'
            b"<Protection><ProtectionHeader/></Protection>"
            b'<StreamIndex Type="video">'
            b'<QualityLevel Bitrate="2400000" MaxWidth="1280" MaxHeight="720"/>'
            b"</StreamIndex>"
            b'<StreamIndex Type="audio">'
            b'<QualityLevel Bitrate="128000"/>'
            b"</StreamIndex>"
            b"</SmoothStreamingMedia>"
        )
        opened.return_value = Response(ism, "application/vnd.ms-sstr+xml")
        res = probe(channel(url="https://streams.test/live.ism/Manifest"), settings())
        self.assertTrue(res.healthy)
        self.assertEqual(res.protocol, "smooth")
        self.assertEqual(res.resolution, 720)
        self.assertEqual((res.bitrate, res.bitrate_source), (2400000, "smooth_max"))
        self.assertTrue(res.drm)
        self.assertTrue(res.vod)

        opened.return_value = Response(
            b'<!DOCTYPE SmoothStreamingMedia><SmoothStreamingMedia><StreamIndex><QualityLevel Bitrate="1000"/></StreamIndex></SmoothStreamingMedia>',
            "application/vnd.ms-sstr+xml",
        )
        self.assertEqual(probe(channel(), settings()).status, "invalid")

    @patch("iptv_builder.health.urlopen")
    def test_additional_binary_stream_signatures_and_icecast_headers(self, opened):
        adts_frame = bytes([0xFF, 0xF1, 0x50, 0x80, 0x02, 0x00, 0xFC]) + b"\x00" * 9
        adts_two = adts_frame + adts_frame
        # MPEG-1 Layer III 128 kbps @ 44100 Hz -> frame length = 417 bytes.
        mp3_hdr = bytes([0xFF, 0xFB, 0x90, 0x00])
        mp3_two = mp3_hdr + b"\x00" * 413 + mp3_hdr + b"\x00" * 16
        cases = [
            (b"FLV\x01\x05\x00\x00\x00\x09", "text/plain", {}, "flv"),
            (b"OggS\x00\x02" + b"\x00" * 20, "text/plain", {}, "ogg"),
            (b"\x1a\x45\xdf\xa3" + b"\x00" * 20, "text/plain", {}, "webm"),
            (adts_two, "text/plain", {}, "audio"),
            (mp3_two, "text/plain", {}, "audio"),
            (b"\x01\x02\x03\x04radio", "text/plain", {"icy-name": "Live Radio"}, "audio"),
        ]
        for body, ctype, extra, expected_proto in cases:
            with self.subTest(proto=expected_proto):
                opened.return_value = Response(body, ctype, headers=extra)
                res = probe(channel(), settings())
                self.assertTrue(res.healthy)
                self.assertEqual(res.protocol, expected_proto)

    @patch("iptv_builder.health.probe")
    def test_cache_supports_legacy_entries_and_new_protocol_flags(self, mocked):
        item = channel()
        now = datetime.now(timezone.utc).isoformat()
        legacy = {
            item.probe_key: {
                "status": "healthy",
                "reason": "legacy",
                "checked_at": now,
                "resolution": 720,
                "consecutive_successes": 1,
            }
        }
        cfg = settings(health_cache=HealthCacheOptions(hours=6))
        cached_legacy = check_candidates([item], cfg, legacy)[item.probe_key]
        self.assertTrue(cached_legacy.cached)
        self.assertEqual((cached_legacy.protocol, cached_legacy.drm, cached_legacy.vod), ("", False, False))

        rich = {
            item.probe_key: {
                **legacy[item.probe_key],
                "bitrate": 2000000,
                "bitrate_source": "dash_max",
                "protocol": "dash",
                "drm": True,
                "vod": True,
            }
        }
        cached_rich = check_candidates([item], cfg, rich)[item.probe_key]
        self.assertTrue(cached_rich.cached)
        self.assertEqual(
            (cached_rich.protocol, cached_rich.drm, cached_rich.vod, cached_rich.bitrate_source),
            ("dash", True, True, "dash_max"),
        )
        mocked.assert_not_called()

        corrupt = {item.probe_key: {**rich[item.probe_key], "drm": "yes"}}
        mocked.return_value = ProbeResult("healthy", "fresh")
        fresh = check_candidates([item], cfg, corrupt)[item.probe_key]
        self.assertFalse(fresh.cached)
        self.assertEqual(mocked.call_count, 1)

    @patch("iptv_builder.health.urlopen")
    def test_probe_captures_newest_segment_in_memory_only(self, opened):
        media = (
            b"#EXTM3U\n#EXT-X-VERSION:3\n"
            b"#EXTINF:4.0,\nseg-100.ts\n"
            b"#EXTINF:4.0,\nseg-101.ts\n"
            b"#EXTINF:4.0,\nseg-102.ts\n"
        )
        opened.return_value = Response(
            media, "application/vnd.apple.mpegurl", url="https://cdn.test/live/index.m3u8"
        )
        res = probe(channel(url="https://cdn.test/live/index.m3u8"), settings())
        self.assertTrue(res.healthy)
        self.assertEqual(res.segment_url, "https://cdn.test/live/seg-102.ts")
        self.assertEqual(res.segment_origin, "https://cdn.test/live/index.m3u8")
        self.assertNotIn("seg-102.ts", repr(res))

        master = b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\nhd/media.m3u8\n"

        def master_open(req, timeout):
            if req.full_url.endswith("master.m3u8"):
                return Response(master, "application/vnd.apple.mpegurl", url=req.full_url)
            return Response(media, "application/vnd.apple.mpegurl", url=req.full_url)

        opened.side_effect = master_open
        mres = probe(channel(url="https://cdn.test/live/master.m3u8"), settings())
        self.assertTrue(mres.healthy)
        self.assertEqual(mres.segment_url, "https://cdn.test/live/hd/seg-102.ts")
        self.assertEqual(mres.segment_origin, "https://cdn.test/live/hd/media.m3u8")

    @patch("iptv_builder.health.urlopen")
    def test_selected_segment_verification_fresh_range_and_cross_origin_header_strip(self, opened):
        from datetime import datetime, timezone

        from iptv_builder.health import probe_selected_segment

        seen_requests = []
        ts_bytes = b"\x47" + b"\x00" * 187 + b"\x47" + b"\x00" * 187

        def fake_open(req, timeout):
            seen_requests.append((req.full_url, {k.lower(): v for k, v in req.header_items()}))
            return Response(ts_bytes, "video/mp2t", status=206, headers={"Content-Range": "bytes 0-375/99999"})

        opened.side_effect = fake_open
        now = datetime.now(timezone.utc)
        item = channel(
            url="https://origin.test/live.m3u8|Authorization=secret&Cookie=sid&User-Agent=MyPlayer"
        )
        initial = ProbeResult(
            "healthy",
            "Valid HLS media playlist (segments not sampled)",
            checked_at=now.isoformat(),
            protocol="hls",
            segment_url="https://other-cdn.test/seg-102.ts",
            segment_origin="https://origin.test/live.m3u8",
        )
        cfg = settings(verify_selected_segments=True, segment_probe_bytes=4096)
        verified = probe_selected_segment(item, initial, cfg, now=now)
        self.assertTrue(verified.healthy)
        self.assertEqual(verified.segment_url, "")
        self.assertEqual(verified.segment_origin, "")
        self.assertEqual(len(seen_requests), 1)
        url, headers = seen_requests[0]
        self.assertEqual(url, "https://other-cdn.test/seg-102.ts")
        self.assertEqual(headers.get("range"), "bytes=0-4095")
        self.assertEqual(headers.get("user-agent"), "MyPlayer")
        self.assertNotIn("authorization", headers)
        self.assertNotIn("cookie", headers)

        cached = ProbeResult("healthy", "cached", cached=True, segment_url="https://other-cdn.test/seg-102.ts")
        self.assertIs(probe_selected_segment(item, cached, cfg, now=now), cached)
        self.assertEqual(len(seen_requests), 1)

    @patch("iptv_builder.health.urlopen")
    def test_selected_segment_verification_refreshes_stale_or_rotated_window(self, opened):
        from datetime import datetime, timedelta, timezone
        from urllib.error import HTTPError

        from iptv_builder.health import probe_selected_segment

        ts_bytes = b"\x47" + b"\x00" * 187 + b"\x47" + b"\x00" * 187
        refreshed_media = b"#EXTM3U\n#EXTINF:4.0,\nseg-205.ts\n"
        calls = []

        def stale_open(req, timeout):
            calls.append(req.full_url)
            if req.full_url.endswith("index.m3u8"):
                return Response(
                    refreshed_media, "application/vnd.apple.mpegurl", url=req.full_url
                )
            if req.full_url.endswith("seg-205.ts"):
                return Response(ts_bytes, "video/mp2t", url=req.full_url)
            raise HTTPError(req.full_url, 404, "Not Found", {}, io.BytesIO())

        opened.side_effect = stale_open
        now = datetime.now(timezone.utc)
        item = channel(url="https://cdn.test/live/index.m3u8")
        cfg = settings(verify_selected_segments=True, segment_probe_bytes=2048)

        # Case 1: aged > 15s refreshes playlist directly instead of hitting expired seg-100.ts
        aged = ProbeResult(
            "healthy",
            "ok",
            checked_at=(now - timedelta(seconds=45)).isoformat(),
            protocol="hls",
            segment_url="https://cdn.test/live/seg-100.ts",
            segment_origin="https://cdn.test/live/index.m3u8",
        )
        res_aged = probe_selected_segment(item, aged, cfg, now=now)
        self.assertTrue(res_aged.healthy)
        self.assertEqual(calls, ["https://cdn.test/live/index.m3u8", "https://cdn.test/live/seg-205.ts"])

        # Case 2: fresh segment returned 404 -> refreshes playlist and succeeds with seg-205.ts
        calls.clear()
        fresh_rotated = ProbeResult(
            "healthy",
            "ok",
            checked_at=(now - timedelta(seconds=2)).isoformat(),
            protocol="hls",
            segment_url="https://cdn.test/live/seg-100.ts",
            segment_origin="https://cdn.test/live/index.m3u8",
        )
        res_rot = probe_selected_segment(item, fresh_rotated, cfg, now=now)
        self.assertTrue(res_rot.healthy)
        self.assertEqual(
            calls,
            [
                "https://cdn.test/live/seg-100.ts",
                "https://cdn.test/live/index.m3u8",
                "https://cdn.test/live/seg-205.ts",
            ],
        )

        # Case 3: HTTP 403 on segment fails immediately without refreshing
        calls.clear()

        def forbidden_open(req, timeout):
            calls.append(req.full_url)
            raise HTTPError(req.full_url, 403, "Forbidden", {}, io.BytesIO())

        opened.side_effect = forbidden_open
        failed = probe_selected_segment(item, fresh_rotated, cfg, now=now)
        self.assertFalse(failed.healthy)
        self.assertEqual(failed.status, "restricted")
        self.assertIn("403", failed.reason)
        self.assertEqual(calls, ["https://cdn.test/live/seg-100.ts"])
