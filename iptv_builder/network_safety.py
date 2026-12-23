"""Public-only HTTP(S) access with DNS pinning and redirect revalidation.

The playlist build consumes URLs from remote M3U files and configuration. A
hostname is resolved once per HTTP hop, every resolved address must be globally
routable, and the connection is pinned to one validated address while the
original hostname remains in the Host header and TLS SNI. Proxy environment
variables are intentionally ignored so a proxy cannot bypass this check.
"""

import http.client
import io
import ipaddress
import socket
import ssl
import threading
import time
from contextlib import contextmanager
from contextvars import ContextVar
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit, urlunsplit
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


# ---------------------------------------------------------------------------
# Keep-alive connection pooling for the link-health probe hot path.
#
# The health checker issues thousands of small GETs per build, many of them to
# the same origins. ``open_public_url`` deliberately creates a fresh opener,
# DNS resolution, TCP handshake and TLS session for every request; the pooled
# variant below keeps the exact same policy (public-only targets, DNS pinning,
# no proxies) but reuses already-validated connections with HTTP keep-alive.
# DNS is resolved and pinned whenever a NEW connection is created; a reused
# connection still talks to the address that was validated and pinned when it
# was opened, so pooling can never widen the set of reachable targets.
# ---------------------------------------------------------------------------

_POOL_LOCK = threading.Lock()
_POOL_IDLE: dict[tuple[str, str, int], list[tuple[object, float]]] = {}
_POOL_MAX_IDLE_PER_ORIGIN = 4
_POOL_MAX_IDLE_SECONDS = 45.0
_POOL_MAX_ORIGINS = 256
_POOL_DRAIN_BYTES = 65536


def _pool_discard_expired(now: float) -> None:
    """Drop idle connections older than the keep-alive window. Caller holds the lock."""
    for key in list(_POOL_IDLE):
        kept = [
            (conn, stamp)
            for conn, stamp in _POOL_IDLE[key]
            if now - stamp <= _POOL_MAX_IDLE_SECONDS and conn.sock is not None
        ]
        for conn, _stamp in _POOL_IDLE[key]:
            if not any(conn is item for item, _s in kept):
                try:
                    conn.close()
                except Exception:
                    pass
        if kept:
            _POOL_IDLE[key] = kept
        else:
            del _POOL_IDLE[key]
    while len(_POOL_IDLE) > _POOL_MAX_ORIGINS:
        oldest = min(_POOL_IDLE, key=lambda key: _POOL_IDLE[key][0][1])
        for conn, _stamp in _POOL_IDLE.pop(oldest):
            try:
                conn.close()
            except Exception:
                pass


def _pool_acquire(key: tuple[str, str, int]):
    now = time.monotonic()
    with _POOL_LOCK:
        _pool_discard_expired(now)
        entries = _POOL_IDLE.get(key)
        if not entries:
            return None
        conn, _stamp = entries.pop()
        if not entries:
            _POOL_IDLE.pop(key, None)
        return conn


def _pool_release(key: tuple[str, str, int], conn) -> None:
    now = time.monotonic()
    with _POOL_LOCK:
        if conn.sock is None:
            try:
                conn.close()
            except Exception:
                pass
            return
        entries = _POOL_IDLE.setdefault(key, [])
        if len(entries) >= _POOL_MAX_IDLE_PER_ORIGIN:
            try:
                conn.close()
            except Exception:
                pass
            return
        entries.append((conn, now))
        _pool_discard_expired(now)


def close_idle_connections() -> None:
    """Close every pooled connection; used by tests and orderly shutdowns."""
    with _POOL_LOCK:
        for entries in _POOL_IDLE.values():
            for conn, _stamp in entries:
                try:
                    conn.close()
                except Exception:
                    pass
        _POOL_IDLE.clear()


class _PooledResponse:
    """http.client response wrapper that returns its connection to the pool.

    A connection is only reused after the body was read to its end and the
    server did not announce ``Connection: close``. Truncated reads (byte
    limits), errors and interrupted bodies close the socket instead, so a
    later request can never observe leftover bytes from an earlier response.
    """

    def __init__(self, response, conn, key):
        self._response = response
        self._conn = conn
        self._key = key
        self._eof = False
        self._closed = False
        self.url = getattr(response, "url", "")

    def read(self, amt: int | None = None) -> bytes:
        data = self._response.read(amt)
        if data == b"":
            self._eof = True
        else:
            self._note_consumption()
        return data

    def read1(self, amt: int | None = -1) -> bytes:
        data = self._response.read1(amt)
        if data == b"":
            self._eof = True
        else:
            self._note_consumption()
        return data

    def _note_consumption(self) -> None:
        # http.client tracks the remaining Content-Length; reaching zero means
        # the body was fully consumed even if no explicit empty read happened.
        if getattr(self._response, "length", None) == 0:
            self._eof = True

    def geturl(self) -> str:
        return self.url

    def getcode(self):
        return getattr(self._response, "status", None)

    def __getattr__(self, name):
        return getattr(self._response, name)

    def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        reusable = (
            self._eof
            and not getattr(self._response, "will_close", True)
            and self._conn.sock is not None
        )
        try:
            self._response.close()
        except Exception:
            reusable = False
        if reusable:
            _pool_release(self._key, self._conn)
        else:
            try:
                self._conn.close()
            except Exception:
                pass

    def __enter__(self):
        return self

    def __exit__(self, *exc_info):
        self.close()
        return False


def _new_pinned_connection(scheme: str, host: str, port: int, timeout: float, connect_ip):
    if scheme == "https":
        return _PinnedHTTPSConnection(
            host,
            port,
            timeout=timeout,
            connect_ip=connect_ip,
            context=ssl.create_default_context(),
        )
    return _PinnedHTTPConnection(host, port, timeout=timeout, connect_ip=connect_ip)


def _send_over_connection(conn, method: str, target: str, headers: dict, timeout: float):
    conn.timeout = timeout
    if conn.sock is not None:
        try:
            conn.sock.settimeout(timeout)
        except OSError:
            pass
    # Skip http.client defaults so the caller's headers win verbatim; Host is
    # still derived from the connection hostname for correct SNI/vhost.
    lowered = {name.lower() for name in headers}
    conn.putrequest(
        method,
        target,
        skip_accept_encoding=True,
        skip_host="host" in lowered,
    )
    for name, value in headers.items():
        conn.putheader(name, str(value))
    conn.endheaders()
    return conn.getresponse()


def _drain_or_close(response, conn, key) -> None:
    """Consume a small body so error/redirect connections stay reusable."""
    reusable = not getattr(response, "will_close", True)
    if reusable:
        try:
            remaining = _POOL_DRAIN_BYTES
            while remaining > 0:
                chunk = response.read(min(65536, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
            else:
                reusable = False  # oversized error body: never reuse
        except Exception:
            reusable = False
    try:
        response.close()
    except Exception:
        reusable = False
    if reusable and conn.sock is not None:
        _pool_release(key, conn)
    else:
        try:
            conn.close()
        except Exception:
            pass


def open_pooled_url(
    request: Request | str,
    timeout: float = 30,
    *,
    allow_private_for_tests: bool | None = None,
):
    """Open a validated URL over a keep-alive pinned connection from the pool.

    Redirects are never followed here: statuses >= 300 raise
    ``urllib.error.HTTPError`` carrying ``.code``, ``.headers`` and ``.url``
    exactly like ``open_public_url(..., follow_redirects=False)``, so callers
    keep full control over redirect policy and host limits.
    """
    if allow_private_for_tests is None:
        allow_private_for_tests = _TEST_ALLOW_PRIVATE_NETWORK.get()
    request = request if isinstance(request, Request) else Request(request)
    url = request.full_url
    parsed = urlsplit(url)
    scheme = parsed.scheme.casefold()
    if scheme not in {"http", "https"}:
        raise NetworkPolicyError("Invalid HTTP URL")
    host = (parsed.hostname or "").strip().rstrip(".").casefold()
    port = parsed.port or (443 if scheme == "https" else 80)
    target = urlunsplit(("", "", parsed.path or "/", parsed.query, ""))
    method = request.get_method()
    headers = dict(getattr(request, "unredirected_hdrs", {}) or {})
    headers.update(dict(request.headers))
    headers.setdefault("Connection", "keep-alive")
    key = (scheme, host, port)

    conn = _pool_acquire(key)
    reused = conn is not None
    if not reused:
        connect_ip = resolve_public_target(
            url, allow_private_for_tests=allow_private_for_tests
        )
        conn = _new_pinned_connection(scheme, host, port, timeout, connect_ip)
    try:
        response = _send_over_connection(conn, method, target, headers, timeout)
    except (http.client.HTTPException, OSError):
        if not reused:
            try:
                conn.close()
            except Exception:
                pass
            raise
        # The server closed an idle keep-alive connection; retry once on a
        # fresh, newly validated and pinned connection. Only idempotent
        # probes reach this path (the health checker sends GET requests).
        try:
            conn.close()
        except Exception:
            pass
        connect_ip = resolve_public_target(
            url, allow_private_for_tests=allow_private_for_tests
        )
        conn = _new_pinned_connection(scheme, host, port, timeout, connect_ip)
        try:
            response = _send_over_connection(conn, method, target, headers, timeout)
        except Exception:
            try:
                conn.close()
            except Exception:
                pass
            raise
    response.url = url
    status = getattr(response, "status", 0)
    if status >= 300:
        reason = getattr(response, "reason", "") or ""
        error_headers = response.headers
        _drain_or_close(response, conn, key)
        raise HTTPError(url, status, reason, error_headers, io.BytesIO(b""))
    return _PooledResponse(response, conn, key)
