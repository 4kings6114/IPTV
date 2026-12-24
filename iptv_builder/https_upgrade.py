"""Bounded, health-gated upgrade of published http:// links to https://.

Most remaining http:// entries exist because their sources only list the
http endpoint, not because the server lacks TLS. For channels that actually
get published, this module tries the https variant of the same URL and adopts
it only when the variant passes the exact same health gate as every other
link. Nothing is rewritten blindly: a failed variant keeps the original http
URL, and the observation is cached by the normal link-history machinery so
dead variants are not re-probed on every build.

Upgrades change only the scheme (and drop an explicit :80). URLs with other
explicit ports are left alone, the channel identity/name/group/logo are
untouched, and a variant whose URL already appears in the playlist is never
adopted, so the published output cannot gain duplicates.
"""

from dataclasses import replace
from urllib.parse import urlsplit, urlunsplit

from .health import ProbeResult
from .m3u import Channel
from .privacy import public_channel

MAX_UPGRADE_PROBES = 150


def https_variant(url: str) -> str:
    """https twin of an http URL (pipe headers preserved), or '' when inapplicable."""
    base, separator, pipe = url.partition("|")
    try:
        parsed = urlsplit(base)
        port = parsed.port
    except ValueError:
        return ""
    if parsed.scheme.lower() != "http" or not parsed.hostname:
        return ""
    if port not in (None, 80):
        return ""
    host = parsed.hostname
    netloc = f"[{host}]" if ":" in host else host
    upgraded = urlunsplit(("https", netloc, parsed.path, parsed.query, ""))
    return upgraded + (separator + pipe if separator else "")


def plan_upgrades(
    final: list[Channel],
    results: dict[str, ProbeResult],
    history: dict,
    watched: set[str],
    max_probes: int = MAX_UPGRADE_PROBES,
) -> tuple[list[Channel], int]:
    """https-variant channels worth probing now, plus the http channel count.

    Watched identities go first, then Persian groups, then the rest; within
    each tier the oldest observation rotates to the front so repeated builds
    eventually cover every http link instead of stalling on the first page.
    Variants already known healthy or dead in `results` are not planned; the
    caller applies healthy ones directly and skips dead ones.
    """
    from .repair import _is_persian

    http_channels = [
        channel for channel in final if channel.request_url.lower().startswith("http://")
    ]

    def tier(channel: Channel) -> tuple:
        prior = history.get(
            replace(channel, url=https_variant(channel.url)).probe_key, {}
        )
        checked_at = prior.get("checked_at", "") if isinstance(prior, dict) else ""
        return (
            channel.identity not in watched,
            not _is_persian(channel),
            checked_at if isinstance(checked_at, str) else "",
            channel.identity,
        )

    planned: list[Channel] = []
    seen_keys: set[str] = set()
    for channel in sorted(http_channels, key=tier):
        variant_url = https_variant(channel.url)
        if not variant_url:
            continue
        variant = replace(channel, url=variant_url)
        if variant.probe_key in seen_keys or variant.probe_key in results:
            continue
        seen_keys.add(variant.probe_key)
        planned.append(variant)
        if len(planned) >= max_probes:
            break
    return planned, len(http_channels)


def apply_upgrades(
    final: list[Channel],
    results: dict[str, ProbeResult],
) -> tuple[list[Channel], list[dict]]:
    """Swap healthy https variants in; report every adopted upgrade."""
    final_urls = {channel.request_url for channel in final}
    upgraded: list[dict] = []
    new_final: list[Channel] = []
    for channel in final:
        if not channel.request_url.lower().startswith("http://"):
            new_final.append(channel)
            continue
        variant_url = https_variant(channel.url)
        if not variant_url:
            new_final.append(channel)
            continue
        variant = replace(channel, url=variant_url)
        checked = results.get(variant.probe_key)
        if (
            checked is None
            or not checked.healthy
            or variant.request_url in final_urls
        ):
            new_final.append(channel)
            continue
        safe = public_channel(variant)
        if safe is None:
            new_final.append(channel)
            continue
        final_urls.discard(channel.request_url)
        final_urls.add(safe.request_url)
        new_final.append(safe)
        upgraded.append(
            {
                "identity": safe.identity,
                "name": safe.name,
                "host": (urlsplit(safe.request_url).hostname or "")[:120],
            }
        )
    return new_final, upgraded
