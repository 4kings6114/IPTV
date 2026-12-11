"""Offline SSRF-regression tests for the local bot's FFmpeg egress proxy."""

import http.client
import socket
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch
from urllib.parse import urlsplit

from local_bot.iptv_bot import probe


class _OriginHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    requests_seen = []

    def log_message(self, *_args):
        pass

    def do_GET(self):
        type(self).requests_seen.append((self.path, self.headers.get("Host", "")))
        if self.path in {"/manifest.m3u8", "/manifest.mpd"}:
            if self.path.endswith(".mpd"):
                body = (
                    b'<MPD><BaseURL>http://private.example/segment.m4s</BaseURL></MPD>'
                )
                mime = "application/dash+xml"
            else:
                body = b"#EXTM3U\n#EXTINF:5,\nhttp://private.example/segment.ts\n"
                mime = "application/vnd.apple.mpegurl"
            self.send_response(200)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)
            return
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "http://private.example/next.m3u8")
            self.send_header("Content-Length", "0")
            self.send_header("Connection", "close")
            self.end_headers()
            return
        body = b"unexpected origin request"
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)


class ProbeNetworkSafetyTests(unittest.TestCase):
    def setUp(self):
        _OriginHandler.requests_seen = []
        self.origin = ThreadingHTTPServer(("127.0.0.1", 0), _OriginHandler)
        self.origin_thread = threading.Thread(target=self.origin.serve_forever, daemon=True)
        self.origin_thread.start()
        self.origin_port = self.origin.server_address[1]

    def tearDown(self):
        self.origin.shutdown()
        self.origin.server_close()
        self.origin_thread.join(timeout=2)

    @staticmethod
    def _get_through_proxy(proxy_url, target):
        proxy = urlsplit(proxy_url)
        conn = http.client.HTTPConnection(proxy.hostname, proxy.port, timeout=3)
        try:
            conn.request("GET", target, headers={"Connection": "close"})
            response = conn.getresponse()
            return response.status, response.read()
        finally:
            conn.close()

    def test_dns_pinning_fails_closed_on_mixed_public_and_private_answers(self):
        public = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("1.1.1.1", 80))
        private = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("10.0.0.7", 80))
        with patch("local_bot.iptv_bot.probe.socket.getaddrinfo", return_value=[public]):
            self.assertEqual(probe._resolve_public_ip("cdn.example", 80), "1.1.1.1")
        with patch("local_bot.iptv_bot.probe.socket.getaddrinfo", return_value=[public, private]):
            self.assertIsNone(probe._resolve_public_ip("cdn.example", 80))
        with patch("local_bot.iptv_bot.probe.socket.getaddrinfo", return_value=[private]):
            self.assertIsNone(probe._resolve_public_ip("cdn.example", 80))

    def test_hls_and_dash_child_destinations_are_revalidated(self):
        with probe._PinnedHTTPProxy() as proxy:
            def resolve(host, _port):
                return "127.0.0.1" if host == "public.example" else None

            with patch("local_bot.iptv_bot.probe._resolve_public_ip", side_effect=resolve):
                for manifest_path, child_url in (
                    ("/manifest.m3u8", "http://private.example/segment.ts"),
                    ("/manifest.mpd", "http://private.example/segment.m4s"),
                ):
                    status, manifest = self._get_through_proxy(
                        proxy,
                        f"http://public.example:{self.origin_port}{manifest_path}",
                    )
                    self.assertEqual(status, 200)
                    self.assertIn(child_url.encode(), manifest)
                    child_status, child_body = self._get_through_proxy(proxy, child_url)
                    self.assertEqual(child_status, 403)
                    self.assertNotIn("private.example", child_body.decode("utf-8", "replace"))

        self.assertEqual(
            _OriginHandler.requests_seen,
            [
                ("/manifest.m3u8", f"public.example:{self.origin_port}"),
                ("/manifest.mpd", f"public.example:{self.origin_port}"),
            ],
        )

    def test_redirect_destination_is_resolved_again_before_forwarding(self):
        with probe._PinnedHTTPProxy() as proxy:
            def resolve(host, _port):
                return "127.0.0.1" if host == "public.example" else None

            with patch("local_bot.iptv_bot.probe._resolve_public_ip", side_effect=resolve):
                status, _ = self._get_through_proxy(
                    proxy, f"http://public.example:{self.origin_port}/redirect"
                )
                redirected_status, body = self._get_through_proxy(
                    proxy, "http://private.example/next.m3u8"
                )

        self.assertEqual(status, 302)
        self.assertEqual(redirected_status, 403)
        self.assertNotIn("private.example", body.decode("utf-8", "replace"))
        self.assertEqual(len(_OriginHandler.requests_seen), 1)

    def test_https_connect_destination_is_checked_before_tunnel_creation(self):
        with probe._PinnedHTTPProxy() as proxy:
            parts = urlsplit(proxy)
            conn = http.client.HTTPConnection(parts.hostname, parts.port, timeout=3)
            try:
                conn.connect()
                with (
                    patch("local_bot.iptv_bot.probe._resolve_public_ip", return_value=None),
                    patch("local_bot.iptv_bot.probe.socket.create_connection") as connect,
                ):
                    conn.request("CONNECT", "private.example:443")
                    response = conn.getresponse()
                    body = response.read()
                self.assertEqual(response.status, 403)
                self.assertNotIn("private.example", body.decode("utf-8", "replace"))
                connect.assert_not_called()
            finally:
                conn.close()

    def test_https_connect_tunnels_to_the_pinned_ip(self):
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen(1)
        listener.settimeout(3)
        port = listener.getsockname()[1]
        received = []

        def serve_one_connection():
            try:
                upstream, _ = listener.accept()
                with upstream:
                    received.append(upstream.recv(4))
                    upstream.sendall(b"pong")
            finally:
                listener.close()

        origin_thread = threading.Thread(target=serve_one_connection, daemon=True)
        origin_thread.start()
        with probe._PinnedHTTPProxy() as proxy:
            parts = urlsplit(proxy)
            conn = http.client.HTTPConnection(parts.hostname, parts.port, timeout=3)
            conn.set_tunnel("public.example", port)
            try:
                with patch(
                    "local_bot.iptv_bot.probe._resolve_public_ip",
                    return_value="127.0.0.1",
                ):
                    conn.connect()
                conn.sock.sendall(b"ping")
                self.assertEqual(conn.sock.recv(4), b"pong")
            finally:
                conn.close()
        origin_thread.join(timeout=3)
        self.assertEqual(received, [b"ping"])

    def test_run_tool_forces_ffmpeg_through_the_private_proxy(self):
        completed = type("Completed", (), {"returncode": 0})()
        with patch("local_bot.iptv_bot.probe.subprocess.run", return_value=completed) as run:
            self.assertEqual(probe._run_tool(["/usr/bin/ffmpeg", "-version"], 2), (0, b"", b""))

        command = run.call_args.args[0]
        env = run.call_args.kwargs["env"]
        self.assertEqual(command[:3], ["/usr/bin/ffmpeg", "-http_proxy", env["http_proxy"]])
        self.assertEqual(env["HTTP_PROXY"], env["http_proxy"])
        self.assertEqual(env["HTTPS_PROXY"], env["https_proxy"])
        self.assertEqual(env["NO_PROXY"], "")
        self.assertEqual(env["no_proxy"], "")
        self.assertEqual(run.call_args.kwargs["stdin"], probe.subprocess.DEVNULL)


if __name__ == "__main__":
    unittest.main()
