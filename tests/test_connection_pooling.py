"""Offline keep-alive pooling tests for the link-health probe hot path."""

import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError
from urllib.request import Request

from iptv_builder import health
from iptv_builder.network_safety import (
    NetworkPolicyError,
    close_idle_connections,
    network_test_mode,
    open_pooled_url,
)


class _KeepAliveHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    requests_seen = []

    def log_message(self, *_args):
        pass

    def do_GET(self):
        type(self).requests_seen.append((self.path, self.client_address))
        if self.path == "/redirect":
            body = b"moved"
            self.send_response(302)
            self.send_header("Location", "/ok")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if self.path == "/missing":
            body = b"not here"
            self.send_response(404)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if self.path == "/close-delimited":
            self.close_connection = True
            self.send_response(200)
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(b"streaming-ish")
            return
        if self.path == "/large":
            body = b"x" * 65536
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        body = b"ok-" + str(len(type(self).requests_seen)).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class ConnectionPoolingTests(unittest.TestCase):
    def setUp(self):
        close_idle_connections()
        _KeepAliveHandler.requests_seen = []
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), _KeepAliveHandler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.port = self.server.server_address[1]

    def tearDown(self):
        close_idle_connections()
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)

    def url(self, path):
        return f"http://127.0.0.1:{self.port}{path}"

    def _get(self, path, timeout=5):
        with network_test_mode(True):
            return open_pooled_url(Request(self.url(path)), timeout)

    def test_keep_alive_connection_is_reused_for_the_same_origin(self):
        with self._get("/ok") as response:
            first = response.read()
        with self._get("/ok") as response:
            second = response.read()
        self.assertTrue(first.startswith(b"ok-"))
        self.assertTrue(second.startswith(b"ok-"))
        addrs = [addr for _path, addr in _KeepAliveHandler.requests_seen]
        self.assertEqual(len(addrs), 2)
        self.assertEqual(addrs[0], addrs[1], "second request must reuse the pooled socket")

    def test_redirect_and_error_statuses_raise_http_error_with_headers(self):
        with network_test_mode(True):
            with self.assertRaises(HTTPError) as caught:
                open_pooled_url(Request(self.url("/redirect")), 5)
            error = caught.exception
            self.assertEqual(error.code, 302)
            self.assertEqual(error.headers.get("Location"), "/ok")
            self.assertEqual(error.url, self.url("/redirect"))
            error.close()
            with self.assertRaises(HTTPError) as caught:
                open_pooled_url(Request(self.url("/missing")), 5)
            self.assertEqual(caught.exception.code, 404)
            caught.exception.close()

    def test_truncated_body_never_leaks_into_the_next_response(self):
        with self._get("/large") as response:
            partial = response.read(1024)  # never reaches EOF: no pool return
        self.assertEqual(len(partial), 1024)
        with self._get("/ok") as response:
            body = response.read()
        self.assertTrue(body.startswith(b"ok-"), body)
        self.assertNotIn(b"x", body)

    def test_close_delimited_response_is_never_pooled(self):
        with self._get("/close-delimited") as response:
            got = b""
            while True:
                chunk = response.read(4)
                if not chunk:
                    break
                got += chunk
        self.assertEqual(got, b"streaming-ish")
        with self._get("/ok") as response:
            response.read()
        addrs = [addr for _path, addr in _KeepAliveHandler.requests_seen]
        self.assertNotEqual(addrs[0], addrs[-1], "close-delimited socket must not be reused")

    def test_stale_pooled_connection_is_replaced_without_failing_the_request(self):
        with self._get("/ok") as response:
            response.read()  # leaves one idle connection in the pool
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)
        _KeepAliveHandler.requests_seen = []
        self.server = ThreadingHTTPServer(("127.0.0.1", self.port), _KeepAliveHandler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        with self._get("/ok") as response:
            body = response.read()
        self.assertTrue(body.startswith(b"ok-"))

    def test_private_targets_are_still_blocked_without_the_test_override(self):
        with network_test_mode(False):
            with self.assertRaises(NetworkPolicyError):
                open_pooled_url(Request(self.url("/ok")), 5)

    def test_health_urlopen_delegates_to_the_pooled_opener(self):
        sentinel = object()
        captured = {}

        def fake_open(request, timeout):
            captured["request"] = request
            captured["timeout"] = timeout
            return sentinel

        original = health.open_pooled_url
        health.open_pooled_url = fake_open
        try:
            request = Request("https://example.com/x")
            self.assertIs(health.urlopen(request, 3.5), sentinel)
        finally:
            health.open_pooled_url = original
        self.assertIs(captured["request"], request)
        self.assertEqual(captured["timeout"], 3.5)


if __name__ == "__main__":
    unittest.main()
