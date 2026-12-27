"""Safe XMLTV/gzip inspection and explicit, identity-preserving ID aliases."""

import codecs
import io
import json
import re
import unicodedata
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from types import SimpleNamespace

from . import bbc_persian_epg, budget, intl_epg, rferl_epg, sepehr_epg, telewebion_epg
from .classification import override_id
from .config import Settings, country_code, http_url
from .m3u import Channel, canonical_xmltv_ids, stable_id
from .privacy import sensitive_url
from .resources import ResourceValidationError, fetch_resource


def xmltv_time(value: str) -> datetime | None:
    match = re.fullmatch(r"(\d{12}|\d{14})(?:\s*([+-]\d{4}|Z))?", value.strip())
    if not match:
        return None
    stamp, offset = match.groups()
    try:
        result = datetime.strptime(stamp, "%Y%m%d%H%M%S" if len(stamp) == 14 else "%Y%m%d%H%M")
        zone = (
            timezone.utc if not offset or offset == "Z" else datetime.strptime(offset, "%z").tzinfo
        )
        return result.replace(tzinfo=zone).astimezone(timezone.utc)
    except ValueError:
        return None


_SAFE_XMLTV_DOCTYPE = re.compile(
    rb"^(?P<bom>\xef\xbb\xbf)?(?P<decl><\?xml[^?>]{0,120}\?>[ \t\r\n]*)?"
    rb'<!DOCTYPE[ \t\r\n]+tv[ \t\r\n]+SYSTEM[ \t\r\n]+"xmltv\.dtd">[ \t\r\n]*(?=<tv[\s>])'
)


class _XMLReader:
    def __init__(self, stream, maximum):
        self.stream, self.maximum, self.total = stream, maximum, 0
        self.decoder = codecs.getincrementaldecoder("utf-8-sig")()
        self.tail = ""
        self._prolog_checked = False

    def read(self, size=-1):
        budget.check()
        chunk_limit = min(65536, size) if size >= 0 else 65536
        body = self.stream.read(chunk_limit)
        self.total += len(body)
        if not self._prolog_checked:
            while len(body) < 256:
                more = self.stream.read(256 - len(body))
                if not more:
                    break
                body += more
                self.total += len(more)
            self._prolog_checked = True
            match = _SAFE_XMLTV_DOCTYPE.match(body)
            if match:
                body = (
                    (match.group("bom") or b"") + (match.group("decl") or b"") + body[match.end() :]
                )
        if self.total > self.maximum:
            raise ResourceValidationError("Expanded resource exceeds byte limit")
        try:
            text = self.decoder.decode(body, final=not body)
        except UnicodeError as error:
            raise ResourceValidationError("XMLTV must be UTF-8") from error
        # Bounded rolling detector even when whitespace/declarations cross a
        # chunk boundary; fail closed before ElementTree can expand entities.
        scan = self.tail + "".join(text.upper().split())
        if "<!DOCTYPE" in scan or "<!ENTITY" in scan:
            raise ResourceValidationError("DTD/entity declarations are not allowed")
        self.tail = scan[-16:]
        return body


def parse_xmltv(body: bytes) -> dict:
    return parse_xmltv_stream(io.BytesIO(body), max(1, len(body)))


def parse_xmltv_stream(stream, max_expanded_bytes: int) -> dict:
    channels, programmes = {}, {}
    invalid_times = 0
    programme_count, window_count = 0, 0
    try:
        parser = ET.iterparse(_XMLReader(stream, max_expanded_bytes), events=("start", "end"))
        _, root = next(parser)
        if root.tag != "tv":
            raise ResourceValidationError("Expected XMLTV tv root")
        for event, element in parser:
            if event != "end":
                continue
            if element.tag == "channel":
                identifier = element.get("id", "").strip()
                if (
                    identifier
                    and len(identifier) <= 256
                    and not any(char in identifier for char in '\r\n\x00"')
                ):
                    icon_el = element.find("icon")
                    icon_src = (
                        icon_el.get("src", "").strip()
                        if icon_el is not None and isinstance(icon_el.get("src"), str)
                        else ""
                    )
                    if not (
                        icon_src.lower().startswith("https://")
                        and http_url(icon_src)
                        and '"' not in icon_src
                        and len(icon_src) <= 512
                    ):
                        icon_src = ""
                    record = {
                        "names": [
                            child.text.strip()[:160]
                            for child in element.findall("display-name")[:3]
                            if child.text and child.text.strip()
                        ]
                    }
                    if icon_src:
                        record["icon"] = icon_src
                    channels[identifier] = record
                if len(channels) > 50000:
                    raise ResourceValidationError("XMLTV channel count exceeds limit")
                element.clear()
                root.clear()
            elif element.tag == "programme":
                identifier = element.get("channel", "").strip()
                start = xmltv_time(element.get("start", ""))
                stop = xmltv_time(element.get("stop", ""))
                if identifier and len(identifier) <= 256 and start and stop and stop > start:
                    start_text, stop_text = start.isoformat(), stop.isoformat()
                    item = programmes.setdefault(identifier, {"count": 0, "windows": []})
                    item["count"] += 1
                    windows = item["windows"]
                    if windows and windows[-1][0] <= start_text <= windows[-1][1]:
                        windows[-1][1] = max(stop_text, windows[-1][1])
                    else:
                        windows.append([start_text, stop_text])
                        window_count += 1
                    programme_count += 1
                    if (
                        len(programmes) > 50000
                        or window_count > 250000
                        or programme_count > 2000000
                    ):
                        raise ResourceValidationError("XMLTV programme summary exceeds limit")
                else:
                    invalid_times += 1
                element.clear()
                root.clear()
    except (ET.ParseError, StopIteration) as error:
        raise ResourceValidationError("Malformed XMLTV") from error
    if not channels:
        raise ResourceValidationError("XMLTV has no declared channels")
    for identifier in channels:
        item = programmes.get(identifier, {})
        if item:
            windows = []
            for start, stop in sorted(item["windows"]):
                if windows and start <= windows[-1][1]:
                    windows[-1][1] = max(stop, windows[-1][1])
                else:
                    windows.append([start, stop])
            item["windows"] = windows
        channels[identifier].update(item)
    return {
        "schema_version": 1,
        "channels": channels,
        "invalid_programmes": invalid_times,
        "orphan_programmes": sum(
            item["count"] for key, item in programmes.items() if key not in channels
        ),
    }


def _read_alias_document(path: Path) -> dict:
    if not path.exists():
        return {"channels": {}}
    data = json.loads(path.read_text(encoding="utf-8"))
    if (
        not isinstance(data, dict)
        or set(data) - {"channels", "sources"}
        or not isinstance(data.get("channels"), dict)
        or ("sources" in data and not isinstance(data["sources"], dict))
    ):
        raise ValueError("EPG aliases must contain channels and optional source-scoped objects")
    return data


def load_aliases(path: Path) -> dict[str, str]:
    data = _read_alias_document(path)
    result = {}
    for key, value in data["channels"].items():
        if (
            not isinstance(key, str)
            or not key.strip()
            or not isinstance(value, str)
            or not value.strip()
            or any(char in key + value for char in '\r\n\x00"')
        ):
            raise ValueError("EPG aliases must map channel IDs to non-empty XMLTV IDs")
        normalized = override_id(key)
        if normalized in result:
            raise ValueError("Duplicate normalized EPG alias")
        result[normalized] = value.strip()
    return result


def load_source_aliases(path: Path) -> dict[str, dict[str, str]]:
    """Load exact source-URL-scoped XMLTV ID rewrites, preventing global slug guesses."""
    data = _read_alias_document(path)
    result: dict[str, dict[str, str]] = {}
    for source_url, mappings in data.get("sources", {}).items():
        if (
            not isinstance(source_url, str)
            or not http_url(source_url)
            or sensitive_url(source_url)
            or not isinstance(mappings, dict)
            or len(mappings) > 10000
        ):
            raise ValueError("Invalid source-scoped EPG alias mapping")
        normalized_source = source_url.strip()
        if normalized_source in result:
            raise ValueError("Duplicate source-scoped EPG alias URL")
        source_result: dict[str, str] = {}
        for source_id, channel_id in mappings.items():
            if (
                not isinstance(source_id, str)
                or not source_id.strip()
                or len(source_id) > 256
                or not isinstance(channel_id, str)
                or not channel_id.strip()
                or len(channel_id) > 256
                or any(char in source_id + channel_id for char in '\r\n\x00"')
            ):
                raise ValueError("Source-scoped aliases must map XMLTV IDs to channel IDs")
            if source_id in source_result:
                raise ValueError("Duplicate XMLTV ID in source-scoped aliases")
            source_result[source_id.strip()] = channel_id.strip()
        result[normalized_source] = source_result
    return result


def guide_name_key(name) -> str:
    """Conservative normalization for evidence-based display-name binding.

    Only ever matched against display-names of guides actually fetched and
    covered in this run, and only when the result is unambiguous — this is
    not slug guessing: the target XMLTV id must exist and be covered.
    """
    value = unicodedata.normalize("NFKD", str(name or ""))
    value = "".join(char for char in value if not unicodedata.combining(char))
    value = value.casefold()
    value = re.sub(r"\s*\([^)]*\)", " ", value)
    value = re.sub(r"\s*\[[^\]]*\]", " ", value)
    value = re.sub(r"\b\d{3,4}\s*p\b", " ", value)
    value = re.sub(r"\b(?:fhd|uhd|fullhd|hd|sd|4k)\b", " ", value)
    value = re.sub(r"[^\w]+", " ", value)
    return " ".join(value.replace("_", " ").split())


def _score_name_candidates(ids: set, records: dict, channel_name: str, country: str) -> list[dict]:
    """Rank ambiguous guide ids by display-name similarity and country agreement.

    Returns at most 5 dicts {id, name, score, country_match} sorted by score
    descending; `candidates` (plain sorted ids) stays for compatibility.
    """
    from difflib import SequenceMatcher

    wanted = guide_name_key(channel_name)
    scored = []
    for candidate in ids:
        item = records.get(candidate)
        display_names = item.get("names", []) if isinstance(item, dict) else []
        if not isinstance(display_names, list):
            display_names = []
        best = 0.0
        for display in display_names:
            key = guide_name_key(str(display))
            if key:
                best = max(best, SequenceMatcher(None, wanted, key).ratio())
        stem = candidate.split("@", 1)[0]
        stem_key = guide_name_key(stem.rpartition(".")[0] or stem)
        if stem_key:
            best = max(best, SequenceMatcher(None, wanted, stem_key).ratio())
        score = round(best * 100)
        cand_country = _id_country(candidate)
        country_match = bool(country and cand_country and cand_country == country)
        if country_match:
            score = min(100, score + 10)
        scored.append(
            {
                "id": candidate,
                "name": str(display_names[0])[:80] if display_names else "",
                "score": score,
                "country_match": country_match,
            }
        )
    scored.sort(key=lambda row: (-row["score"], row["id"]))
    return scored[:5]


def _id_country(identifier: str) -> str:
    """Country suffix of a dotted XMLTV id when it exposes one (else '')."""
    for key, _quality_stripped in canonical_xmltv_ids(identifier):
        _stem, dot, cc = key.rpartition(".")
        if dot and len(cc) == 2 and cc.isalpha():
            return cc
    return ""


def _resolve_name_match(ids, country: str) -> str:
    """Pick a covered guide id for a name only when it cannot be ambiguous.

    - A single candidate is accepted unless it exposes a different country
      than the channel declares.
    - Multiple candidates require an explicit country that narrows them to
      exactly one; ids without a country suffix (epgshare-style) can only
      win alone.
    """
    if not ids:
        return ""
    if len(ids) == 1:
        only = next(iter(ids))
        exposed = _id_country(only)
        if country and exposed and exposed != country:
            return ""
        return only
    if not country:
        return ""
    narrowed = sorted(item for item in ids if _id_country(item) == country)
    if len(narrowed) == 1:
        return narrowed[0]
    return ""


def _coverage(item: dict, now: datetime, freshness_hours: float) -> str:
    if not item or not item.get("count"):
        return "no_programmes"
    try:
        windows = [
            (datetime.fromisoformat(start), datetime.fromisoformat(stop))
            for start, stop in item["windows"]
        ]
        if not windows:
            return "no_programmes"
        if any(
            stop > now and start <= now + timedelta(hours=freshness_hours)
            for start, stop in windows
        ):
            return "covered"
        return "stale" if all(stop <= now for _, stop in windows) else "future"
    except (KeyError, TypeError, ValueError):
        return "invalid"


_LIVE_GUIDE_SOURCES = (
    ("telewebion://live/gateway.telewebion.net/kandoo", telewebion_epg, "xmltv"),
    ("sepehr://live/sepehrapi.sepehrtv.ir/beta/v0", sepehr_epg, "xmltv"),
)

# Diaspora broadcasters publish schedules on their own public pages instead of
# the IRIB APIs; each builder only fetches when its own ids are requested.
_LIVE_DIASPORA_SOURCES = (
    ("voa://live/ir.voanews.com/schedule/tv/86", rferl_epg, "voa_xmltv"),
    ("farda://live/radiofarda.com/schedule/tv/97", rferl_epg, "farda_xmltv"),
    (bbc_persian_epg.SOURCE_LABEL, bbc_persian_epg, "xmltv"),
    ("iranintl://live/iranintl.com/tvschedule", intl_epg, "iranintl_xmltv"),
    ("afintl://live/afintl.com/tvschedule", intl_epg, "afintl_xmltv"),
)


def _diaspora_source_ids(label, module):
    """Playlist ids one diaspora live source serves (empty when unknown)."""
    ids_fn = getattr(module, "source_ids", None)
    if callable(ids_fn):
        return set(ids_fn(label))
    by_label = {src.label: src for src in getattr(module, "SOURCES", ())}
    entry = by_label.get(label)
    return set(entry.ids) if entry is not None else set()


def _live_source_resource(label, builder, wanted, now, options, aliases):
    """Run one live-source builder; any failure becomes a contained entry."""
    try:
        data = builder(wanted, now, aliases)
        if len(data) > options.max_bytes:
            raise ValueError("Live guide exceeds max_bytes")
        value = parse_xmltv(data)
        return SimpleNamespace(url=label, status="live", error="", value=value)
    except Exception as exc:  # noqa: BLE001 - any live failure is contained
        return SimpleNamespace(url=label, status="failed", error=type(exc).__name__, value={})


def _live_guide_resources(options, channels, now):
    """Fetch live schedule guides directly from their public pages/APIs.

    URL-based guides go through the Actions cache and Pages publication, so a
    freshly built guide only reaches the *next* build ~13 hours later — far
    too late for same-day programme windows. When ``live_irib_epg`` is on,
    the builder asks Telewebion's anonymous gateway and the official Sepehr
    EPG API directly, at build time, for exactly the IRIB ids the playlist
    uses. ``live_diaspora_epg`` does the same for VOA Persian TV, Radio
    Farda TV, BBC Persian TV, Iran International and Afghanistan
    International from their own schedule pages/APIs. All sources are best-effort and
    bounded: a failing source just adds a failed guide entry, and no id is
    ever invented (the ids are the same verified ids used across the project).
    """
    wanted = set()
    for channel in channels:
        for value in (
            channel.attrs.get("tvg-id", ""),
            channel.attrs.get("x-original-tvg-id", ""),
            channel.channel_id,
        ):
            if value and value.strip():
                wanted.add(value.strip())
    aliases = telewebion_epg.TELEWEBION_IRIB_ALIASES
    resources = []
    if getattr(options, "live_irib_epg", False) and wanted & set(aliases.values()):
        for label, module, builder_name in _LIVE_GUIDE_SOURCES:
            resources.append(
                _live_source_resource(
                    label, getattr(module, builder_name), wanted, now, options, aliases
                )
            )
    if getattr(options, "live_diaspora_epg", False):
        for label, module, builder_name in _LIVE_DIASPORA_SOURCES:
            # Gate per source so a build without e.g. VOA ids never records a
            # bogus failed entry for it.
            if not wanted & _diaspora_source_ids(label, module):
                continue
            resources.append(
                _live_source_resource(
                    label, getattr(module, builder_name), wanted, now, options, aliases
                )
            )
    return resources


def validate_epg(
    settings: Settings,
    channels: list[Channel],
    cache_dir: Path,
    input_dir: Path,
    now: datetime | None = None,
) -> tuple[list[Channel], tuple[str, ...], dict, dict]:
    options = settings.epg
    if not options.enabled:
        return (
            channels,
            settings.epg_urls,
            {"enabled": False},
            {channel.identity: "unchecked" for channel in channels},
        )
    now = now or datetime.now(timezone.utc)
    alias_path = input_dir / options.aliases_file
    aliases = load_aliases(alias_path)
    source_aliases = load_source_aliases(alias_path)
    unconfigured_sources = set(source_aliases) - set(settings.epg_urls)
    if unconfigured_sources:
        raise ValueError("Source-scoped EPG aliases reference an unconfigured guide URL")

    def fetch(url):
        return fetch_resource(
            url,
            "xmltv-v3",
            settings,
            cache_dir,
            parse_xmltv,
            options.max_bytes,
            options.cache_hours,
            refresh_hours=options.refresh_hours,
            stream_parser=lambda stream: parse_xmltv_stream(stream, options.max_expanded_bytes),
        )

    # Guides live on a handful of distinct hosts (GitHub raw, epg.pw, epg.lat,
    # epgshare01); raising the cap from 6 to 12 lets a 64-guide refresh use the
    # configured source_workers fully instead of queuing behind six downloads.
    with ThreadPoolExecutor(max_workers=min(max(settings.source_workers, 6), 12)) as pool:
        resources = list(pool.map(fetch, dict.fromkeys(settings.epg_urls)))
    resources.extend(_live_guide_resources(options, channels, now))
    guides, mapping, icons_map, usable_urls = [], {}, {}, []
    name_index: dict[str, set[str]] = {}
    for resource in resources:
        value = resource.value or {}
        records = value.get("channels", {})
        if not isinstance(records, dict):
            records = {}
        coverage = {
            key: _coverage(item, now, options.freshness_hours)
            for key, item in records.items()
            if isinstance(item, dict)
        }
        counts = {
            status: sum(value == status for value in coverage.values())
            for status in sorted(set(coverage.values()))
        }
        guides.append(
            {
                "url": resource.url,
                "status": resource.status,
                "error": resource.error,
                "channels": len(records),
                "coverage": counts,
                "invalid_programmes": value.get("invalid_programmes", 0),
                "orphan_programmes": value.get("orphan_programmes", 0),
            }
        )
        if "covered" in coverage.values() and resource.url.startswith(("http://", "https://")):
            usable_urls.append(resource.url)
        source_mapping = source_aliases.get(resource.url, {})
        for key, status in coverage.items():
            item = records.get(key)
            mapped_ids = [key]
            if key in source_mapping:
                mapped_ids.append(source_mapping[key])
            for mapped_id in mapped_ids:
                if mapped_id not in mapping or status == "covered":
                    mapping[mapped_id] = status
            if isinstance(item, dict):
                if status == "covered":
                    for display_name in item.get("names", []):
                        name_key = guide_name_key(display_name)
                        if name_key:
                            bucket = name_index.setdefault(name_key, set())
                            bucket.add(key)
                            bucket.update(mapped_ids)
                icon = item.get("icon", "")
                if (
                    isinstance(icon, str)
                    and icon.lower().startswith("https://")
                    and http_url(icon)
                    and '"' not in icon
                ):
                    for mapped_id in mapped_ids:
                        icons_map.setdefault(mapped_id, icon)
    folded_mapping: dict[str, str] = {}
    canonical_mapping: dict[str, tuple[int, str]] = {}
    for key, status in mapping.items():
        folded = key.casefold()
        existing = folded_mapping.get(folded)
        if existing is None or (status == "covered" and mapping.get(existing) != "covered"):
            folded_mapping[folded] = key
        if status == "covered":
            for canon_key, quality_stripped in canonical_xmltv_ids(key, allow_source_suffix=True):
                rank = (1 if quality_stripped else 0, key)
                prev = canonical_mapping.get(canon_key)
                if prev is None or rank < prev:
                    canonical_mapping[canon_key] = rank
    rewritten, channel_status, missing, changed = [], {}, [], 0
    name_matched, name_suggestions = 0, []
    for channel in channels:
        original_id = channel.channel_id
        alias = aliases.get(override_id(original_id)) or aliases.get(stable_id(original_id))
        base_id = original_id.split("@", 1)[0]
        if alias:
            candidates = [alias, channel.attrs.get("tvg-id", ""), original_id, base_id]
        else:
            candidates = [channel.attrs.get("tvg-id", ""), original_id]
            if stable_id(original_id) == stable_id(base_id):
                candidates.append(base_id)
        matched = next((key for key in candidates if key and mapping.get(key) == "covered"), "")
        if not matched:
            matched = next((key for key in candidates if key and key in mapping), "")
        if not matched:
            matched = next(
                (
                    folded_mapping[key.casefold()]
                    for key in candidates
                    if key and key.casefold() in folded_mapping
                ),
                "",
            )
        if mapping.get(matched) != "covered" and original_id:
            best_canon: tuple[int, str] | None = None
            for key in candidates:
                if not key:
                    continue
                for canon_key, _ in canonical_xmltv_ids(key, allow_source_suffix=True):
                    hit = canonical_mapping.get(canon_key)
                    if hit is not None and (best_canon is None or hit < best_canon):
                        best_canon = hit
            if best_canon is not None:
                matched = best_canon[1]
        # Evidence-based name binding: only for ids no guide knows, never for
        # regional (@variant) feeds, only against covered display-names, and
        # only when unambiguous (country guard included).
        if not matched and "@" not in stable_id(original_id):
            country = country_code(channel.attrs.get("tvg-country", ""))
            lookups = [guide_name_key(channel.name)]
            extra_name = guide_name_key(channel.attrs.get("tvg-name", ""))
            if extra_name:
                lookups.append(extra_name)
            seen_ids: set[str] = set()
            for lookup in dict.fromkeys(key for key in lookups if key):
                ids = name_index.get(lookup)
                if not ids:
                    continue
                seen_ids.update(ids)
                resolved = _resolve_name_match(ids, country)
                if resolved:
                    matched = resolved
                    name_matched += 1
                    break
            if not matched and seen_ids and len(name_suggestions) < 150:
                name_suggestions.append(
                    {
                        "identity": channel.identity,
                        "name": channel.name[:120],
                        "id": original_id,
                        "country": country,
                        "candidates": sorted(seen_ids)[:5],
                        "scored": _score_name_candidates(
                            seen_ids, records, channel.name, country
                        ),
                    }
                )
        status = mapping.get(matched, "missing_id" if original_id else "no_id")
        if channel_status.get(channel.identity) != "covered":
            channel_status[channel.identity] = status
        if status != "covered" and channel_status[channel.identity] != "covered":
            missing.append(
                {
                    "identity": channel.identity,
                    "name": channel.name,
                    "id": original_id,
                    "target": alias or "",
                    "status": status,
                }
            )
        if matched and matched != channel.attrs.get("tvg-id"):
            if original_id:
                channel = channel.with_attribute("x-original-tvg-id", original_id)
            channel = channel.with_attribute("tvg-id", matched)
            changed += 1
        if matched and not channel.attrs.get("tvg-logo") and matched in icons_map:
            channel = channel.with_attribute("tvg-logo", icons_map[matched])
        rewritten.append(channel)
    dedup_missing = list(
        {
            item["identity"]: item
            for item in missing
            if channel_status.get(item["identity"]) != "covered"
        }.values()
    )
    report = {
        "enabled": True,
        "guides": guides,
        "covered": sum(status == "covered" for status in channel_status.values()),
        "missing": len(dedup_missing),
        "missing_channels": dedup_missing,
        "rewritten_ids": changed,
        "name_matched": name_matched,
        "name_suggestions": name_suggestions,
        "aliases": dict(list(aliases.items())[:500]) if isinstance(aliases, dict) else {},
        "header_policy": "keep_unverified" if options.keep_unverified else "verified_only",
    }
    header_urls = settings.epg_urls if options.keep_unverified else tuple(usable_urls)
    return rewritten, header_urls, report, channel_status
