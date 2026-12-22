import socket
import unittest
from unittest.mock import patch
from urllib.error import URLError
from urllib.request import Request

from iptv_builder import network_safety


def _addr(address, family=None):
    family = family or (socket.AF_INET6 if ":" in address else socket.AF_INET)
    sockaddr = (address, 443, 0, 0) if family == socket.AF_INET6 else (address, 443)
    return (family, socket.SOCK_STREAM, socket.IPPROTO_TCP, "", sockaddr)


class NetworkSafetyTests(unittest.TestCase):
    def test_rejects_private_special_and_ambiguous_targets(self):
        for url in (
            "http://127.0.0.1/",
            "http://10.0.0.4/",
            "http://169.254.169.254/latest/meta-data/",
            "http://100.64.0.1/",
            "http://[::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://localhost/",
            "http://router.local/",
            "http://2130706433/",
            "http://user:secret@example.com/",
            "file:///etc/passwd",
        ):
            with self.subTest(url=url):
                self.assertFalse(network_safety.is_public_http_url(url))

    def test_public_literal_and_all_public_dns_answers_are_accepted(self):
        self.assertEqual(
            network_safety.resolve_public_target("https://93.184.216.34/live"),
            "93.184.216.34",
        )

    def test_explicit_zero_port_is_rejected_instead_of_silently_defaulted(self):
        for url in (
            "http://93.184.216.34:0/live",
            "https://[2606:4700:4700::1111]:0/live",
        ):
            with self.subTest(url=url), self.assertRaises(network_safety.NetworkPolicyError):
                network_safety.resolve_public_target(url)
        answers = [_addr("93.184.216.34"), _addr("2606:4700:4700::1111")]
        with patch.object(network_safety.socket, "getaddrinfo", return_value=answers) as lookup:
            self.assertEqual(
                network_safety.resolve_public_target("https://guide.example/path"),
                "93.184.216.34",
            )
        lookup.assert_called_once_with("guide.example", 443, type=socket.SOCK_STREAM)

    def test_mixed_public_and_private_dns_answers_are_rejected(self):
        answers = [_addr("93.184.216.34"), _addr("192.168.1.12")]
        with patch.object(network_safety.socket, "getaddrinfo", return_value=answers):
            with self.assertRaises(network_safety.NetworkPolicyError):
                network_safety.resolve_public_target("https://rebinding.example/stream")

    def test_redirect_is_revalidated_and_sensitive_headers_are_removed_cross_origin(self):
        handler = network_safety._PublicRedirect()
        request = Request(
            "https://public.example/stream",
            headers={
                "authorization": "Bearer private-value",
                "cookie": "sid=private-value",
                "proxy-authorization": "Basic proxy-private-value",
                "user-agent": "IPTV-test",
            },
        )
        with self.assertRaises(URLError):
            handler.redirect_request(
                request,
                None,
                302,
                "Found",
                {},
                "http://169.254.169.254/latest/meta-data/",
            )
        with self.assertRaises(URLError):
            handler.redirect_request(request, None, 302, "Found", {}, "file:///etc/passwd")
        next_request = handler.redirect_request(
            request,
            None,
            302,
            "Found",
            {},
            "https://93.184.216.34/final",
        )
        self.assertIsNotNone(next_request)
        remaining_headers = {key.casefold() for key, _ in next_request.header_items()}
        self.assertFalse(
            remaining_headers & {"authorization", "cookie", "proxy-authorization"}
        )
        self.assertIn("user-agent", remaining_headers)
        self.assertEqual(next_request._iptv_connect_ip, "93.184.216.34")
        request._iptv_redirect_hops = network_safety._MAX_REDIRECTS
        with self.assertRaises(URLError):
            handler.redirect_request(
                request, None, 302, "Found", {}, "https://93.184.216.34/too-many"
            )

    def test_open_pins_a_resolved_address_and_never_uses_environment_proxy(self):
        class FakeOpener:
            def open(self, request, timeout):
                self.request = request
                self.timeout = timeout
                return "response"

        fake = FakeOpener()
        with patch.object(
            network_safety, "resolve_public_target", return_value="93.184.216.34"
        ), patch.object(network_safety, "build_opener", return_value=fake) as build:
            response = network_safety.open_public_url(
                Request("https://guide.example/guide.xml"), timeout=4
            )
        self.assertEqual(response, "response")
        self.assertEqual(fake.request._iptv_connect_ip, "93.184.216.34")
        self.assertEqual(fake.timeout, 4)
        handlers = build.call_args.args
        self.assertTrue(any(isinstance(item, network_safety.ProxyHandler) for item in handlers))
        proxy_handler = next(
            item for item in handlers if isinstance(item, network_safety.ProxyHandler)
        )
        self.assertEqual(proxy_handler.proxies, {})

    def test_private_network_override_is_explicit_and_only_for_test_fixtures(self):
        self.assertIsNone(
            network_safety.resolve_public_target(
                "http://playlist.test/fixture", allow_private_for_tests=True
            )
        )
        with self.assertRaises(network_safety.NetworkPolicyError):
            network_safety.resolve_public_target("http://playlist.test/fixture")


if __name__ == "__main__":
    unittest.main()
