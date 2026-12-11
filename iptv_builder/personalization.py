"""Explicit favorites and bounded, declarative personalized M3U profiles."""

import ipaddress
import json
import re
from dataclasses import replace
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit

from .catalog import normalize_group
from .classification import infer_language, language_code
from .config import Settings, country_code
from .health import KNOWN_PROTOCOLS, ProbeResult, child_request_headers
from .m3u import Channel, base_name, render_m3u, res_of, stable_id, validate_output
from .privacy import exportable_channel, public_channel, sensitive_query_parameter, sensitive_url
from .reliability import reliability


def _is_raw_ip(url: str) -> bool:
    host = (urlsplit(url).hostname or "").strip("[]")
    if not host:
        return False
    try:
        ipaddress.ip_address(host)
        return True
    except ValueError:
        return False


def _name_key(name: str) -> str:
    return "".join(ch for ch in base_name(name).casefold() if ch.isalnum())


def source_rank(channel: Channel, preferences: tuple[str, ...]) -> int:
    for rank, preference in enumerate(preferences):
        for value in (channel.source, channel.request_url):
            parsed = urlsplit(value)
            if "://" not in preference:
                matched = preference.casefold() in {
                    parsed.netloc.casefold(),
                    (parsed.hostname or "").casefold(),
                }
            else:
                prefix = urlsplit(preference)
                matched = (parsed.scheme, parsed.netloc) == (
                    prefix.scheme,
                    prefix.netloc,
                ) and parsed.path.startswith(prefix.path)
            if matched:
                return rank
    return len(preferences)


def channel_language(channel: Channel) -> str:
    return infer_language(channel.name, channel.attrs.get("tvg-language", ""))


def _read(path: Path, section: str):
    if not path.exists():
        return [] if section == "channels" else {}
    if path.stat().st_size > 1024 * 1024:
        raise ValueError(f"{path.name} exceeds 1 MiB")
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict) or set(data) != {section}:
        raise ValueError(f"{path.name} must contain only '{section}'")
    return data[section]


def load_personalization(settings: Settings, input_dir: Path) -> tuple[set[str], dict]:
    options = settings.personalization
    favorites = _read(input_dir / options.favorites_file, "channels")
    if not isinstance(favorites, list) or not all(
        isinstance(value, str) and value.strip() and not any(ord(char) < 32 for char in value)
        for value in favorites
    ):
        raise ValueError(
            "Favorites must be a list of channel IDs or name:country:base-name identities"
        )
    normalized_favorites = [value.strip().casefold() for value in favorites]
    favorites = {
        value if value.startswith("name:") else "id:" + stable_id(value.removeprefix("id:"))
        for value in normalized_favorites
    }
    profiles = _read(input_dir / options.profiles_file, "profiles")
    if not isinstance(profiles, dict) or len(profiles) > 20:
        raise ValueError("profiles must be an object with at most 20 profiles")
    validated = {}
    for name, item in profiles.items():
        if (
            not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,39}", name)
            or not isinstance(item, dict)
            or set(item)
            - {
                "languages",
                "countries",
                "groups",
                "max_resolution",
                "min_resolution",
                "include_unknown_resolution",
                "max_bitrate",
                "include_unknown_bitrate",
                "preferred_sources",
                "favorites_only",
                "exclude_drm",
                "live_only",
                "https_only",
                "exclude_raw_ip",
                "exclude_not_24_7",
                "dedupe_names",
                "prefer_high_fps",
                "protocols",
            }
        ):
            raise ValueError(f"Invalid profile: {name}")
        for key in ("languages", "countries", "groups", "preferred_sources", "protocols"):
            values = item.get(key, [])
            if not isinstance(values, list) or not all(
                isinstance(value, str)
                and value.strip()
                and not any(ord(char) < 32 for char in value)
                for value in values
            ):
                raise ValueError(f"Invalid profile {name}.{key}")
        for key in (
            "include_unknown_resolution",
            "include_unknown_bitrate",
            "favorites_only",
            "exclude_drm",
            "live_only",
            "https_only",
            "exclude_raw_ip",
            "exclude_not_24_7",
            "dedupe_names",
            "prefer_high_fps",
        ):
            if key in item and type(item[key]) is not bool:
                raise ValueError(f"{name}.{key} must be boolean")
        height = item.get("max_resolution", 0)
        if type(height) is not int or height < 0 or height > 4320:
            raise ValueError(f"{name}.max_resolution must be an integer from 0 to 4320")
        min_height = item.get("min_resolution", 0)
        if type(min_height) is not int or min_height < 0 or min_height > 4320:
            raise ValueError(f"{name}.min_resolution must be an integer from 0 to 4320")
        if height and min_height and min_height > height:
            raise ValueError(f"{name}.min_resolution cannot exceed max_resolution")
        bitrate = item.get("max_bitrate", 0)
        if type(bitrate) is not int or not 0 <= bitrate <= 1000000000:
            raise ValueError(f"{name}.max_bitrate must be an integer from 0 to 1000000000 bps")
        countries = {country_code(value) for value in item.get("countries", [])}
        if any(not re.fullmatch(r"[a-z]{2}", value) for value in countries):
            raise ValueError(f"{name}.countries must contain two-letter codes")
        groups = [value.strip() for value in item.get("groups", [])]
        protocols = sorted({value.strip().lower() for value in item.get("protocols", [])})
        if any(value not in KNOWN_PROTOCOLS for value in protocols):
            raise ValueError(f"{name}.protocols contains an unsupported protocol")
        validated[name] = {
            **item,
            "countries": sorted(countries),
            "languages": sorted({language_code(value) for value in item.get("languages", [])}),
            "max_resolution": height,
            **({"min_resolution": min_height} if "min_resolution" in item else {}),
            **({"groups": sorted(set(groups))} if "groups" in item else {}),
            "max_bitrate": bitrate,
            **({"protocols": protocols} if "protocols" in item else {}),
        }
    return favorites, validated


def personalized_outputs(
    settings: Settings,
    candidates: list[Channel],
    final: list[Channel],
    results: dict[str, ProbeResult],
    history: dict,
    previous: list[Channel],
    favorites: set[str],
    profiles: dict,
    epg_urls: tuple[str, ...],
    select,
    playback_fps: dict[str, float] | None = None,
    compatibility_header: bool = False,
) -> tuple[dict[str, str], dict]:
    # Profiles select from the full candidate pool, not only the already-clean
    # primary playlist. Sanitize at this export boundary so signed logo metadata
    # cannot re-enter a profile from a non-primary candidate.
    candidates = [
        safe
        for channel in candidates
        if (safe := public_channel(channel)) is not None
    ]
    final = [
        safe
        for channel in final
        if (safe := public_channel(channel)) is not None
    ]
    candidates, results, history = expand_variants(candidates, results, history)
    # HLS variant URLs come from remote manifests; apply the publication gate
    # again after expansion, before rendering any personal profile.
    candidates = [
        safe
        for channel in candidates
        if (safe := public_channel(channel)) is not None
    ]
    chosen_favorites = [channel for channel in final if channel.identity in favorites]
    chno_by_id = {
        ch.identity: ch.attrs["tvg-chno"] for ch in final if ch.attrs.get("tvg-chno")
    }
    chno_by_url: dict[str, str] = {}
    for ch in final:
        val = ch.attrs.get("tvg-chno")
        if val and ch.request_url not in chno_by_url:
            chno_by_url[ch.request_url] = val
    max_main_chno = max(
        (int(v) for v in chno_by_id.values() if str(v).isdigit()),
        default=0,
    )
    outputs = {
        "favorites.m3u": render_m3u(
            chosen_favorites, epg_urls, compatibility_header=compatibility_header
        )
    }
    report = {
        "favorites": len(chosen_favorites),
        "missing_favorites": sorted(favorites - {channel.identity for channel in chosen_favorites}),
        "profiles": {},
    }
    for name, options in sorted(profiles.items()):
        maximum = options["max_resolution"]
        minimum = options.get("min_resolution", 0)
        max_bitrate = options.get("max_bitrate", 0)
        exclude_drm = bool(options.get("exclude_drm", False))
        live_only = bool(options.get("live_only", False))
        https_only = bool(options.get("https_only", False))
        exclude_raw_ip = bool(options.get("exclude_raw_ip", False))
        exclude_not_24_7 = bool(options.get("exclude_not_24_7", False))
        dedupe_names = bool(options.get("dedupe_names", False))
        allowed_protocols = {p.lower() for p in options.get("protocols", [])}
        allowed_groups = {normalize_group(group).casefold() for group in options.get("groups", [])}
        filtered, unknown, too_high, too_low = [], set(), set(), set()
        unknown_bitrate, high_bitrate = set(), set()
        drm_omitted, vod_omitted, http_omitted, protocol_omitted = set(), set(), set(), set()
        raw_ip_omitted, part_time_omitted = set(), set()
        for channel in candidates:
            res = results[channel.probe_key]
            if exclude_drm and res.drm:
                drm_omitted.add(channel.identity)
                continue
            if live_only and res.vod:
                vod_omitted.add(channel.identity)
                continue
            if https_only and not channel.request_url.lower().startswith("https://"):
                http_omitted.add(channel.identity)
                continue
            if exclude_raw_ip and _is_raw_ip(channel.request_url):
                raw_ip_omitted.add(channel.identity)
                continue
            if exclude_not_24_7 and "not 24/7" in channel.name.casefold():
                part_time_omitted.add(channel.identity)
                continue
            if allowed_protocols and res.protocol.lower() not in allowed_protocols:
                protocol_omitted.add(channel.identity)
                continue
            bitrate = res.bitrate
            if max_bitrate and not bitrate and not options.get("include_unknown_bitrate", False):
                unknown_bitrate.add(channel.identity)
                continue
            if max_bitrate and bitrate > max_bitrate:
                high_bitrate.add(channel.identity)
                continue
            height = res.resolution or res_of(channel.name)
            if (maximum or minimum) and not height and not options.get("include_unknown_resolution", False):
                unknown.add(channel.identity)
                continue
            if maximum and height > maximum:
                too_high.add(channel.identity)
                continue
            if minimum and height and height < minimum:
                too_low.add(channel.identity)
                continue
            filtered.append(channel)
        profile_settings = replace(
            settings,
            preferred_sources=tuple(options.get("preferred_sources", settings.preferred_sources)),
        )
        selected = select(filtered, results, history, previous, profile_settings).channels
        subset = [
            channel
            for channel in selected
            if (not options.get("favorites_only") or channel.identity in favorites)
            and (
                not options["countries"]
                or country_code(channel.attrs.get("tvg-country", "")) in options["countries"]
            )
            and (not options["languages"] or channel_language(channel) in options["languages"])
            and (not allowed_groups or normalize_group(channel.group).casefold() in allowed_groups)
        ]
        if dedupe_names:
            seen_names: set[str] = set()
            deduped: list[Channel] = []
            for ch in subset:
                key = _name_key(ch.name)
                if key and key in seen_names:
                    continue
                if key:
                    seen_names.add(key)
                deduped.append(ch)
            subset = deduped
        if options.get("prefer_high_fps") and playback_fps:
            group_order: dict[str, int] = {}
            for ch in subset:
                group_order.setdefault(ch.group, len(group_order))
            subset.sort(
                key=lambda ch: (
                    group_order.get(ch.group, 0),
                    0 if (playback_fps.get(ch.probe_key, 0.0) >= 50.0) else 1,
                    -playback_fps.get(ch.probe_key, 0.0),
                )
            )
        used_chnos: set[str] = set()
        fallback_chno = max(9000, max_main_chno + 1)
        numbered: list[Channel] = []
        for ch in subset:
            assigned = chno_by_id.get(ch.identity) or chno_by_url.get(ch.request_url)
            if assigned and assigned not in used_chnos:
                used_chnos.add(assigned)
                numbered.append(ch.with_attribute("tvg-chno", assigned))
            elif chno_by_id:
                while str(fallback_chno) in used_chnos:
                    fallback_chno += 1
                num = str(fallback_chno)
                fallback_chno += 1
                used_chnos.add(num)
                numbered.append(ch.with_attribute("tvg-chno", num))
            else:
                numbered.append(ch)
        subset = numbered
        filename = f"profile-{name}.m3u"
        outputs[filename] = render_m3u(
            subset, epg_urls, compatibility_header=compatibility_header
        )
        validate_output(outputs[filename], len(subset))
        included = {channel.identity for channel in subset}
        report["profiles"][name] = {
            "file": filename,
            "channels": len(subset),
            "options": options,
            "unknown_quality_omitted": len(unknown - included),
            "over_limit_omitted": len(too_high - included),
            "under_limit_omitted": len(too_low - included),
            "unknown_bitrate_omitted": len(unknown_bitrate - included),
            "over_bitrate_omitted": len(high_bitrate - included),
            "drm_omitted": len(drm_omitted - included),
            "vod_omitted": len(vod_omitted - included),
            "http_omitted": len(http_omitted - included),
            "raw_ip_omitted": len(raw_ip_omitted - included),
            "part_time_omitted": len(part_time_omitted - included),
            "protocol_omitted": len(protocol_omitted - included),
            "unknown_bitrate_included": sum(
                not results[channel.probe_key].bitrate for channel in subset
            ),
        }
    validate_output(outputs["favorites.m3u"], len(chosen_favorites))
    return outputs, report


_EPHEMERAL_VARIANT_QUERY_KEYS = frozenset(
    {
        "jwt",
        "token",
        "access_token",
        "session",
        "sessionid",
        "session_id",
        "exp",
        "expires",
        "expiry",
        "hdnts",
        "hdnea",
        "wmsauthsign",
        "signature",
        "sig",
        "hmac",
        "auth",
        "policy",
        "key-pair-id",
        "x-amz-signature",
    }
)


def _has_new_ephemeral_token(parent_url: str, variant_url: str) -> bool:
    """Return True when an HLS sub-variant adds session/auth params minted at probe time.

    Expanding redirected session URLs (e.g. Pluto TV 24h IP-bound JWT URLs resolved
    from ``jmp2.uk/plu-*``) into static ``profile-*.m3u`` files causes HTTP 401/403/410
    playback errors once the build runner's session expires or is opened from another IP.
    """
    parent_keys = {
        key.casefold()
        for key, _ in parse_qsl(urlsplit(parent_url).query, keep_blank_values=True)
    }
    variant_pairs = parse_qsl(urlsplit(variant_url).query, keep_blank_values=True)
    variant_keys = {key.casefold() for key, _ in variant_pairs}
    added_keys = variant_keys - parent_keys
    return bool(
        added_keys & _EPHEMERAL_VARIANT_QUERY_KEYS
        or any(
            key.casefold() in added_keys and sensitive_query_parameter(key, value)
            for key, value in variant_pairs
        )
    )


def expand_variants(candidates: list[Channel], results: dict, history: dict):
    expanded, observations, records = list(candidates), dict(results), dict(history)
    seen = {(channel.identity, channel.probe_key) for channel in candidates}
    for channel in candidates:
        result = results[channel.probe_key]
        if not result.healthy:
            continue
        for variant in result.variants:
            if _has_new_ephemeral_token(channel.request_url, variant.url):
                continue
            headers = child_request_headers(channel.headers, channel.request_url, variant.url)
            url = variant.url + ("|" + urlencode(headers) if headers else "")
            # Re-encode supported request headers exactly once and do not
            # forward sensitive headers across origins.
            child = replace(
                channel,
                url=url,
                ext=tuple(
                    line
                    for line in channel.ext
                    if not line.lower().startswith(
                        (
                            "#extvlcopt:http-user-agent=",
                            "#extvlcopt:http-referrer=",
                            "#extvlcopt:http-origin=",
                            "#kodiprop:inputstream.adaptive.stream_headers=",
                            "#kodiprop:inputstream.adaptive.manifest_headers=",
                        )
                    )
                ),
            )
            if variant.resolution:
                name = re.sub(r"\s*\(?\d{3,4}\s*p\)?", "", channel.name, flags=re.I)
                name = re.sub(r"\b(?:FHD|UHD|HD|4K|SD)\b", "", name, flags=re.I)
                name = re.sub(r"\s+", " ", name).strip()
                child = child.renamed(f"{name} ({variant.resolution}p)")
            if (child.identity, child.probe_key) in seen:
                continue
            seen.add((child.identity, child.probe_key))
            expanded.append(child)
            if child.probe_key in observations:
                continue
            observations[child.probe_key] = ProbeResult(
                "healthy",
                "Verified HLS media variant",
                variant.resolution,
                result.cached,
                result.checked_at,
                variant.bitrate,
                variant.bitrate_source,
                protocol=result.protocol,
                drm=result.drm,
                vod=result.vod,
            )
            records[child.probe_key] = history.get(channel.probe_key, {})
    return expanded, observations, records


def editor_manifest(candidates, results, history, epg_urls, favorites, profiles):
    candidates, results, history = expand_variants(candidates, results, history)
    rows, seen, private = [], set(), set()
    for channel in sorted(candidates, key=lambda item: (item.identity, item.url)):
        result = results[channel.probe_key]
        if (
            result.status not in {"healthy", "unchecked"}
            or (channel.identity, channel.probe_key) in seen
        ):
            continue
        seen.add((channel.identity, channel.probe_key))
        if not exportable_channel(channel):
            private.add(channel.identity)
            continue
        # An allowlist avoids disclosing unrelated custom attributes, DRM
        # license properties or private extension directives in the public UI.
        safe_url = channel.request_url + (
            "|" + urlencode(channel.headers) if channel.headers else ""
        )
        safe = Channel((f"#EXTINF:-1,{channel.name}",), safe_url)
        for key in (
            "tvg-id",
            "x-original-tvg-id",
            "tvg-chno",
            "tvg-country",
            "tvg-language",
            "group-title",
            "tvg-logo",
        ):
            value = channel.attrs.get(key, "")
            if value and not (key == "tvg-logo" and sensitive_url(value)):
                safe = safe.with_attribute(key, value)
        quality = reliability(history.get(channel.probe_key, {}))
        rows.append(
            {
                "identity": channel.identity,
                "name": channel.name,
                "source": channel.source,
                "request_url": channel.request_url,
                "country": channel.attrs.get("tvg-country", ""),
                "language": channel_language(channel),
                "group": channel.group,
                "resolution": result.resolution or res_of(channel.name),
                "bitrate": result.bitrate,
                "bitrate_source": result.bitrate_source,
                "protocol": result.protocol,
                "drm": result.drm,
                "vod": result.vod,
                "status": result.status,
                "stability": quality["score"] // 5 if quality["observed_days"] >= 3 else 10,
                "m3u": "\n".join([*safe.ext, safe.url]) + "\n",
            }
        )
    return {
        "schema_version": 1,
        "channels": rows,
        "epg_urls": list(epg_urls),
        "favorites": sorted(favorites),
        "profiles": profiles,
        "private_identities_omitted": len(private),
    }
