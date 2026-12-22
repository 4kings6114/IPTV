"""Public-only HTTP(S) access with DNS pinning and redirect revalidation.

The playlist build consumes URLs from remote M3U files and configuration. A
hostname is resolved once per HTTP hop, every resolved address must be globally
routable, and the connection is pinned to one validated address while the
original hostname remains in the Host header and TLS SNI. Proxy environment
variables are intentionally ignored so a proxy cannot bypass this check.
"""

import http.client
import ipaddress
import socket
import ssl
from contextlib import contextmanager
from contextvars import ContextVar
from urllib.error import URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import (
    HTTPHandler,
    HTTPRedirectHandler,
    HTTPSHandler,
    ProxyHandler,
    Request,
    build_opener,
)

_CGNAT = ipaddress.ip_network("100.64.0.0/10")
_BLOCKED_SUFFIXES = (".localhost", ".local", ".internal", ".home.arpa", ".localdomain")
_MAX_URL_LENGTH = 8192
_MAX_REDIRECTS = 5
_TEST_ALLOW_PRIVATE_NETWORK: ContextVar[bool] = ContextVar(
    "iptv_test_allow_private_network", default=False
)


@contextmanager
def network_test_mode(allow_private_for_tests: bool):
    """Temporarily allow local fixture URLs without widening public HTTP APIs."""
    token = _TEST_ALLOW_PRIVATE_NETWORK.set(bool(allow_private_for_tests))
    try:
        yield
    finally:
        _TEST_ALLOW_PRIVATE_NETWORK.reset(token)


class NetworkPolicyError(ValueError):
    """A URL was syntactically valid but outside the public-network policy."""


def _public_ip(value: str) -> ipaddress.IPv4Address | ipaddress.IPv6Address | None:
    try:
        address = ipaddress.ip_address(value.split("%", 1)[0])
    except ValueError:
        return None
    if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped is not None:
        address = address.ipv4_mapped
    if isinstance(address, ipaddress.IPv4Address) and address in _CGNAT:
        return None
    if not (
        address.is_global
        and not address.is_private
        and not address.is_loopback
        and not address.is_link_local
        and not address.is_multicast
        and not address.is_reserved
        and not address.is_unspecified
    ):
        return None
    return address


def _origin(url: str) -> tuple[str, str, int]:
    parsed = urlsplit(url)
    host = (parsed.hostname or "").casefold().rstrip(".")
    port = parsed.port or (443 if parsed.scheme.casefold() == "https" else 80)
    return parsed.scheme.casefold(), host, port


def resolve_public_target(url: str, *, allow_private_for_tests: bool = False) -> str | None:
    """Validate an HTTP(S) target and return a pinned IP address.

    ``None`` is returned only for a DNS hostname when the explicit test-only
    override is enabled. Production configuration cannot enable that override.
    """
    if (
        not isinstance(url, str)
        or not url
        or len(url) > _MAX_URL_LENGTH
        or any(ord(char) < 32 or char.isspace() for char in url)
    ):
        raise NetworkPolicyError("Invalid HTTP URL")
    try:
        parsed = urlsplit(url)
        port = parsed.port
    except ValueError as error:
        raise NetworkPolicyError("Invalid HTTP URL") from error
    scheme = parsed.scheme.casefold()
    host = (parsed.hostname or "").strip().rstrip(".").casefold()
    port = (443 if scheme == "https" else 80) if port is None else port
    if (
        scheme not in {"http", "https"}
        or not host
        or parsed.username is not None
        or parsed.password is not None
        or (port is not None and not 1 <= port <= 65535)
        or "%" in host
    ):
        raise NetworkPolicyError("Invalid HTTP URL")

    try:
        literal = ipaddress.ip_address(host)
    except ValueError:
        literal = None
    if literal is not None:
        if allow_private_for_tests:
            return literal.compressed
        address = _public_ip(host)
        if address is None:
            raise NetworkPolicyError("Non-public network target")
        return address.compressed

    if (
        host == "localhost"
        or host.endswith(_BLOCKED_SUFFIXES)
        or "." not in host
        or len(host) > 253
    ):
        if allow_private_for_tests:
            return None
        raise NetworkPolicyError("Non-public network target")
    try:
        ascii_host = host.encode("idna").decode("ascii")
    except UnicodeError as error:
        raise NetworkPolicyError("Invalid HTTP hostname") from error
    # Reject legacy integer/octal/hex forms which some clients interpret as IPs.
    if all(part.isdigit() or part.startswith("0x") for part in ascii_host.split(".")):
        raise NetworkPolicyError("Non-canonical IP hostname")
    if allow_private_for_tests:
        return None
    try:
        addresses = socket.getaddrinfo(ascii_host, port, type=socket.SOCK_STREAM)
    except OSError as error:
        raise NetworkPolicyError("Hostname did not resolve to a public address") from error
    resolved = []
    for info in addresses:
        address = _public_ip(info[4][0])
        if address is None:
            # Mixed public/private DNS answers are rejected, not partially trusted.
            raise NetworkPolicyError("Hostname resolves to a non-public address")
        resolved.append(address.compressed)
    if not resolved:
        raise NetworkPolicyError("Hostname did not resolve to a public address")
    # Pin one validated address for this request; a later DNS answer cannot rebind it.
    return resolved[0]


def is_public_http_url(url: str) -> bool:
    """Return whether all DNS/IP targets are globally routable; perform no request."""
    try:
        resolve_public_target(url)
        return True
    except NetworkPolicyError:
        return False


class _PinnedHTTPConnection(http.client.HTTPConnection):
    def __init__(self, host, *args, connect_ip=None, **kwargs):
        self._connect_ip = connect_ip
        super().__init__(host, *args, **kwargs)

    def connect(self):
        if not self._connect_ip:
            return super().connect()
        self.sock = socket.create_connection(
            (self._connect_ip, self.port), self.timeout, self.source_address
        )
        if self._tunnel_host:
            self._tunnel()


class _PinnedHTTPSConnection(http.client.HTTPSConnection):
    def __init__(self, host, *args, connect_ip=None, **kwargs):
        self._connect_ip = connect_ip
        super().__init__(host, *args, **kwargs)

    def connect(self):
        if not self._connect_ip:
            return super().connect()
        sock = socket.create_connection(
            (self._connect_ip, self.port), self.timeout, self.source_address
        )
        if self._tunnel_host:
            self._tunnel()
        self.sock = self._context.wrap_socket(sock, server_hostname=self.host)


class _PinnedHTTPHandler(HTTPHandler):
    def http_open(self, request):
        connect_ip = getattr(request, "_iptv_connect_ip", None)
        return self.do_open(
            lambda host, **kwargs: _PinnedHTTPConnection(
                host, connect_ip=connect_ip, **kwargs
            ),
            request,
        )


class _PinnedHTTPSHandler(HTTPSHandler):
    def https_open(self, request):
        connect_ip = getattr(request, "_iptv_connect_ip", None)
        return self.do_open(
            lambda host, **kwargs: _PinnedHTTPSConnection(
                host, connect_ip=connect_ip, **kwargs
            ),
            request,
        )


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        return None


class _PublicRedirect(HTTPRedirectHandler):
    max_redirections = _MAX_REDIRECTS
    max_repeats = 2

    def __init__(self, allow_private_for_tests: bool = False):
        self.allow_private_for_tests = allow_private_for_tests
        super().__init__()

    def redirect_request(self, request, fp, code, msg, headers, newurl):
        destination = urljoin(request.full_url, newurl)
        try:
            connect_ip = resolve_public_target(
                destination, allow_private_for_tests=self.allow_private_for_tests
            )
        except NetworkPolicyError as error:
            raise URLError("Blocked unsafe redirect destination") from error
        hops = getattr(request, "_iptv_redirect_hops", 0) + 1
        if hops > _MAX_REDIRECTS:
            raise URLError("Too many redirects")
        next_request = super().redirect_request(request, fp, code, msg, headers, destination)
        if next_request is None:
            return None
        if _origin(request.full_url) != _origin(destination):
            sensitive_headers = {"authorization", "cookie", "proxy-authorization"}
            # urllib normalizes hyphenated names with `str.capitalize()` (for
            # example, Proxy-Authorization becomes Proxy-authorization), so
            # remove by case-folded key rather than relying on exact spelling.
            for header_store in (next_request.headers, next_request.unredirected_hdrs):
                for name in tuple(header_store):
                    if name.casefold() in sensitive_headers:
                        del header_store[name]
        next_request._iptv_connect_ip = connect_ip
        next_request._iptv_redirect_hops = hops
        return next_request


def open_public_url(
    request: Request | str,
    timeout: float = 30,
    *,
    allow_private_for_tests: bool | None = None,
    follow_redirects: bool = True,
):
    """Open a validated URL with DNS pinning and safe cross-origin redirects."""
    if allow_private_for_tests is None:
        allow_private_for_tests = _TEST_ALLOW_PRIVATE_NETWORK.get()
    request = request if isinstance(request, Request) else Request(request)
    request._iptv_connect_ip = resolve_public_target(
        request.full_url, allow_private_for_tests=allow_private_for_tests
    )
    redirects = (
        _PublicRedirect(allow_private_for_tests)
        if follow_redirects
        else _NoRedirect()
    )
    # No environment/system proxy: the actual socket must be the pinned target.
    opener = build_opener(
        ProxyHandler({}),
        _PinnedHTTPHandler(),
        _PinnedHTTPSHandler(context=ssl.create_default_context()),
        redirects,
    )
    return opener.open(request, timeout=timeout)
