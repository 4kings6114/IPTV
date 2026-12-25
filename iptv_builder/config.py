"""Validated configuration. Relative input paths belong to the config directory."""

import json
import re
from dataclasses import dataclass, field, fields
from functools import lru_cache
from pathlib import Path
from urllib.parse import urlsplit

from .catalog import ALLOWED_COUNTRIES, BLOCK_KEYWORDS, BLOCKED_COUNTRIES
from .privacy import sensitive_url


def country_code(value: str) -> str:
    code = value.strip().lower()
    return "uk" if code == "gb" else code


_BAD_URL_CHAR = re.compile(r"[\s\x00-\x1f]")


@lru_cache(maxsize=16384)
def http_url(value: str) -> bool:
    try:
        if _BAD_URL_CHAR.search(value):
            return False
        parsed = urlsplit(value)
        # Accessing .port also validates malformed/non-numeric port numbers.
        valid_port = parsed.port is None or 0 < parsed.port <= 65535
        return parsed.scheme.lower() in {"http", "https"} and bool(parsed.hostname) and valid_port
    except ValueError:
        return False


@dataclass(frozen=True)
class Source:
    url: str
    country: str = ""
    language: str = ""
    allow_unknown_country: bool = False


@dataclass(frozen=True)
class MetadataOptions:
    urls: tuple[str, ...] = ()
    file: str = ""
    cache_hours: float = 168
    refresh_hours: float = 24
    max_bytes: int = 33554432


@dataclass(frozen=True)
class EPGOptions:
    enabled: bool = False
    cache_hours: float = 24
    refresh_hours: float = 6
    freshness_hours: float = 24
    max_bytes: int = 33554432
    max_expanded_bytes: int = 536870912
    aliases_file: str = "epg_aliases.json"
    keep_unverified: bool = True
    header_url: str = ""
    # Fetch live IRIB schedules from the Telewebion/Sepehr APIs at build time.
    live_irib_epg: bool = False
    # Fetch live schedules for diaspora channels (VOA Persian, Radio Farda TV)
    # from their public schedule pages at build time.
    live_diaspora_epg: bool = False


@dataclass(frozen=True)
class PlaybackOptions:
    enabled: bool = False
    max_channels: int = 10
    seconds: float = 3
    timeout: float = 20
    workers: int = 1
    detect_anomalies: bool = True
    ffmpeg: str = "ffmpeg"
    ffprobe: str = "ffprobe"
    # Consecutive hard decode failures before a channel leaves the playlist,
    # and the per-run cap that keeps a bad night from emptying it.
    quarantine_after: int = 3
    quarantine_max: int = 40
    # Dedicated nightly decode budget for watched (favorites + important) channels,
    # on top of max_channels — so favourites are decoded every night regardless.
    watch_max_channels: int = 10


@dataclass(frozen=True)
class HealthCacheOptions:
    hours: float = 0
    max_hours: float = 24
    successes_per_step: int = 3
    dead_hours: float = 0
    dead_max_hours: float = 168
    dead_after_failures: int = 5
    restricted_hours: float = 0
    # Graduated backoff by dead-since age: long-dead links are probed weekly,
    # then monthly, instead of staying on the weekly cap forever.
    dead_weekly_days: float = 7
    dead_weekly_hours: float = 168
    dead_monthly_days: float = 30
    dead_monthly_hours: float = 720


@dataclass(frozen=True)
class HostLimitOptions:
    concurrent: int = 2
    interval: float = 0
    max_retry_after: float = 10


@dataclass(frozen=True)
class BudgetOptions:
    max_seconds: float = 6000
    max_http_bytes: int = 1073741824


@dataclass(frozen=True)
class PersonalizationOptions:
    favorites_file: str = "favorites.json"
    profiles_file: str = "profiles.json"
    important_file: str = "important_channels.json"


_OPTION_TYPES = {
    "metadata": MetadataOptions,
    "epg": EPGOptions,
    "playback": PlaybackOptions,
    "health_cache": HealthCacheOptions,
    "host_limit": HostLimitOptions,
    "personalization": PersonalizationOptions,
    "budget": BudgetOptions,
}


def _load_options(name: str, data: dict):
    cls = _OPTION_TYPES[name]
    if not isinstance(data, dict) or set(data) - {item.name for item in fields(cls)}:
        raise ValueError(f"Invalid {name} configuration keys")
    data = dict(data)
    for item in fields(cls):
        if item.name not in data:
            continue
        value = data[item.name]
        label = f"{name}.{item.name}"
        if item.type == tuple[str, ...]:
            if not isinstance(value, list) or not all(
                isinstance(part, str) and http_url(part) for part in value
            ):
                raise ValueError(f"{label} must be a list of HTTP(S) URLs")
            data[item.name] = tuple(value)
        elif item.type is bool:
            if type(value) is not bool:
                raise ValueError(f"{label} must be a boolean")
        elif item.type is str:
            if not isinstance(value, str) or any(char in value for char in "\r\n\x00"):
                raise ValueError(f"{label} must be a string without control characters")
            if not value.strip() and (name, item.name) not in {
                ("metadata", "file"),
                ("playback", "ffprobe"),
                ("epg", "header_url"),
            }:
                raise ValueError(f"{label} must not be empty")
        else:
            if type(value) not in (int, float) or not 0 <= value < float("inf"):
                raise ValueError(f"{label} must be a finite non-negative number")
            if item.type is int and type(value) is not int:
                raise ValueError(f"{label} must be an integer")
            if (
                item.name
                not in {"hours", "dead_hours", "restricted_hours", "interval", "max_retry_after"}
                and value <= 0
            ):
                raise ValueError(f"{label} must be positive")
    options = cls(**data)
    if name == "budget" and (options.max_seconds > 86400 or options.max_http_bytes > 4294967296):
        raise ValueError("budget limits: max_seconds <= 86400, max_http_bytes <= 4 GiB")
    if name == "health_cache":
        if options.hours > options.max_hours:
            raise ValueError("health_cache.hours must not exceed max_hours")
        if options.dead_hours > options.dead_max_hours:
            raise ValueError("health_cache.dead_hours must not exceed dead_max_hours")
        if options.restricted_hours > options.dead_max_hours:
            raise ValueError("health_cache.restricted_hours must not exceed dead_max_hours")
        if not 0 < options.dead_weekly_days <= options.dead_monthly_days:
            raise ValueError("health_cache.dead_weekly_days must be positive and <= dead_monthly_days")
        if not 0 < options.dead_weekly_hours <= options.dead_monthly_hours:
            raise ValueError("health_cache.dead_weekly_hours must be positive and <= dead_monthly_hours")
        if options.dead_max_hours > 720:
            raise ValueError("health_cache.dead_max_hours must not exceed 720")
        if not 2 <= options.dead_after_failures <= 50:
            raise ValueError("health_cache.dead_after_failures must be between 2 and 50")
    if name in {"metadata", "epg"} and options.refresh_hours > options.cache_hours:
        raise ValueError(f"{name}.refresh_hours must not exceed cache_hours")
    if name in {"epg", "metadata"} and not 512 <= options.max_bytes <= 67108864:
        raise ValueError(f"{name}.max_bytes must be between 512 and 64 MiB")
    if name == "epg" and not options.max_bytes <= options.max_expanded_bytes <= 536870912:
        raise ValueError("epg.max_expanded_bytes must be between max_bytes and 512 MiB")
    if name == "playback" and (
        options.seconds > 30
        or options.timeout > 120
        or options.max_channels > 100
        or options.workers > 8
        or options.quarantine_after > 10
        or options.quarantine_max > 200
        or options.watch_max_channels > 50
    ):
        raise ValueError(
            "Playback limits: seconds <= 30, timeout <= 120, max_channels <= 100, "
            "workers <= 8, quarantine_after <= 10, quarantine_max <= 200"
        )
    return options


@dataclass(frozen=True)
class Settings:
    allowed_countries: tuple[str, ...] = tuple(sorted(ALLOWED_COUNTRIES))
    blocked_countries: tuple[str, ...] = tuple(sorted(BLOCKED_COUNTRIES))
    # When set, channels from these countries get a per-country Persian group
    # label (see catalog.COUNTRY_GROUP_LABELS) instead of topic classification.
    country_groups: tuple[str, ...] = ()
    blocked_languages: tuple[str, ...] = ()
    blocked_keywords: tuple[str, ...] = tuple(BLOCK_KEYWORDS)
    stream_template: str = (
        "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/{country}.m3u"
    )
    extra_sources: tuple[Source, ...] = ()
    # Optional feeds used only to find healthy alternates for selected channels.
    alternative_sources: tuple[Source, ...] = ()
    epg_urls: tuple[str, ...] = ()
    check_links: bool = True
    drop_dead: bool = True
    max_workers: int = 20
    timeout: float = 7
    link_attempts: int = 2
    retry_delay: float = 0.5
    probe_bytes: int = 65536
    manifest_bytes: int = 0
    check_segments: bool = False
    verify_selected_segments: bool = False
    segment_probe_bytes: int = 4096
    probe_user_agent: str = "Mozilla/5.0 (compatible; playlist-bot/6.0)"
    failure_threshold: int = 2
    source_timeout: float = 30
    source_attempts: int = 3
    source_workers: int = 4
    source_cache_max_age_hours: float = 168
    min_available_source_ratio: float = 0.8
    min_channels: int = 1
    max_drop_ratio: float = 0.3
    new_channel_quarantine_days: int = 0
    new_channel_badge_days: int = 7
    auto_prune_sources: bool = False
    fix_claimed_quality: bool = False
    sync_iptv_org: bool = False
    source_prune_days: int = 5
    source_prune_max_per_run: int = 2
    source_reprobe_days: int = 7
    save_backup: bool = True
    backup_keep: int = 7
    cache_dir: str = ".cache/iptv"
    manual_file: str = "manual.m3u"
    exclude_file: str = "exclude.txt"
    overrides_file: str = "overrides.json"
    metadata: MetadataOptions = field(default_factory=MetadataOptions)
    epg: EPGOptions = field(default_factory=EPGOptions)
    playback: PlaybackOptions = field(default_factory=PlaybackOptions)
    health_cache: HealthCacheOptions = field(default_factory=HealthCacheOptions)
    host_limit: HostLimitOptions = field(default_factory=HostLimitOptions)
    personalization: PersonalizationOptions = field(default_factory=PersonalizationOptions)
    preferred_sources: tuple[str, ...] = ()
    dashboard: bool = True
    # Bounded, evidence-based link repair for watched/Persian channels that
    # selection would otherwise drop (see repair.py).
    repair_watched: bool = True
    # Try the https twin of published http:// links; adopt only when healthy
    # (see https_upgrade.py).
    upgrade_https: bool = True
    # Optional hard filter: drop non-manual candidates hosted on bare IP
    # addresses. Off by default; selection already demotes raw-IP endpoints.
    drop_raw_ip: bool = False
    budget: BudgetOptions = field(default_factory=BudgetOptions)
    # Test fixtures only. load_settings() rejects this key so public build config
    # can never disable the outbound public-IP policy.
    _test_allow_private_network: bool = field(default=False, repr=False, compare=False)

    def sources(self) -> tuple[Source, ...]:
        countries = ()
        if self.stream_template:
            countries = tuple(
                Source(self.stream_template.format(country=code), country=code)
                for code in sorted(set(self.allowed_countries) - set(self.blocked_countries))
            )
        # The same URL must not be counted twice by the availability guard/cache.
        unique = {source.url: source for source in (*countries, *self.extra_sources)}
        return tuple(unique.values())


def load_settings(path: Path) -> Settings:
    with path.open(encoding="utf-8") as handle:
        data = json.load(handle)
    if not isinstance(data, dict):
        raise ValueError("Configuration must be a JSON object")
    if "_test_allow_private_network" in data:
        raise ValueError("_test_allow_private_network is an internal test-only setting")
    unknown = set(data) - {field.name for field in fields(Settings)}
    if unknown:
        raise ValueError(f"Unknown configuration keys: {', '.join(sorted(unknown))}")

    for key in (
        "allowed_countries",
        "blocked_countries",
        "country_groups",
        "blocked_languages",
        "blocked_keywords",
        "epg_urls",
    ):
        if key not in data:
            continue
        if not isinstance(data[key], list) or not all(isinstance(item, str) for item in data[key]):
            raise ValueError(f"{key} must be a list of strings")
        data[key] = tuple(data[key])
    for key in ("allowed_countries", "blocked_countries", "country_groups"):
        if key in data:
            data[key] = tuple(sorted({country_code(code) for code in data[key]}))
            if any(not re.fullmatch(r"[a-z]{2}", code) for code in data[key]):
                raise ValueError(f"{key} must contain two-letter country codes")
    if "blocked_languages" in data:
        data["blocked_languages"] = tuple(
            sorted({code.strip().lower() for code in data["blocked_languages"]})
        )
        if any(not re.fullmatch(r"[a-z]{2,3}", code) for code in data["blocked_languages"]):
            raise ValueError("blocked_languages must contain 2- or 3-letter language codes")

    for source_key in ("extra_sources", "alternative_sources"):
        if source_key not in data:
            continue
        if not isinstance(data[source_key], list):
            raise ValueError(f"{source_key} must be a list")
        sources = []
        for item in data[source_key]:
            if isinstance(item, str):
                item = {"url": item}
            if not isinstance(item, dict) or set(item) - {field.name for field in fields(Source)}:
                raise ValueError(f"Invalid {source_key} entry")
            if not isinstance(item.get("url"), str) or not http_url(item["url"]):
                raise ValueError("Source URLs must use HTTP or HTTPS")
            for key in ("country", "language"):
                if key in item and not isinstance(item[key], str):
                    raise ValueError(f"Source {key} must be a string")
            if item.get("country"):
                item["country"] = country_code(item["country"])
                if not re.fullmatch(r"[a-z]{2}", item["country"]):
                    raise ValueError("Source country must be a two-letter code")
            if "allow_unknown_country" in item and type(item["allow_unknown_country"]) is not bool:
                raise ValueError("allow_unknown_country must be a boolean")
            sources.append(Source(**item))
        data[source_key] = tuple(sources)

    for name in _OPTION_TYPES:
        if name in data:
            data[name] = _load_options(name, data[name])
    if "preferred_sources" in data:
        if not isinstance(data["preferred_sources"], list) or not all(
            isinstance(item, str) and item.strip() and not any(char.isspace() for char in item)
            for item in data["preferred_sources"]
        ):
            raise ValueError("preferred_sources must be a list of URL prefixes or hostnames")
        data["preferred_sources"] = tuple(data["preferred_sources"])
    settings = Settings(**data)
    for key in (
        "check_links",
        "drop_dead",
        "check_segments",
        "verify_selected_segments",
        "save_backup",
        "dashboard",
        "repair_watched",
        "upgrade_https",
        "drop_raw_ip",
    ):
        if type(getattr(settings, key)) is not bool:
            raise ValueError(f"{key} must be a boolean")
    for key in (
        "max_workers",
        "link_attempts",
        "probe_bytes",
        "failure_threshold",
        "source_attempts",
        "source_workers",
        "min_channels",
        "backup_keep",
    ):
        value = getattr(settings, key)
        if type(value) is not int or value < 1:
            raise ValueError(f"{key} must be a positive integer")
    if not 512 <= settings.probe_bytes <= 1048576:
        raise ValueError("probe_bytes must be between 512 and 1 MiB")
    if type(settings.manifest_bytes) is not int or (
        settings.manifest_bytes != 0
        and not settings.probe_bytes <= settings.manifest_bytes <= 2097152
    ):
        raise ValueError("manifest_bytes must be 0 or between probe_bytes and 2 MiB")
    if (
        type(settings.segment_probe_bytes) is not int
        or not 512 <= settings.segment_probe_bytes <= settings.probe_bytes
    ):
        raise ValueError("segment_probe_bytes must be between 512 and probe_bytes")
    if (
        not isinstance(settings.probe_user_agent, str)
        or not settings.probe_user_agent.strip()
        or len(settings.probe_user_agent) > 512
        or any(char in settings.probe_user_agent for char in "\r\n")
    ):
        raise ValueError(
            "probe_user_agent must be a non-empty string of at most 512 characters without line breaks"
        )
    for key, maximum in (
        ("max_workers", 64),
        ("source_workers", 16),
        ("link_attempts", 5),
        ("source_attempts", 5),
    ):
        if getattr(settings, key) > maximum:
            raise ValueError(f"{key} must not exceed {maximum}")
    for key in ("timeout", "source_timeout", "source_cache_max_age_hours"):
        value = getattr(settings, key)
        if type(value) not in (int, float) or not 0 < value < float("inf"):
            raise ValueError(f"{key} must be a finite positive number")
    for key in ("new_channel_quarantine_days", "new_channel_badge_days"):
        value = getattr(settings, key)
        if type(value) is not int or not 0 <= value <= 30:
            raise ValueError(f"{key} must be an integer between 0 and 30")
    if (
        type(settings.auto_prune_sources) is not bool
        or type(settings.fix_claimed_quality) is not bool
        or type(settings.sync_iptv_org) is not bool
    ):
        raise ValueError("auto_prune_sources, fix_claimed_quality and sync_iptv_org must be booleans")
    for key, low, high in (
        ("source_prune_days", 1, 60),
        ("source_prune_max_per_run", 1, 10),
        ("source_reprobe_days", 1, 90),
    ):
        value = getattr(settings, key)
        if type(value) is not int or not low <= value <= high:
            raise ValueError(f"{key} must be an integer between {low} and {high}")
    for key in ("min_available_source_ratio", "max_drop_ratio"):
        value = getattr(settings, key)
        if type(value) not in (int, float) or not 0 <= value <= 1:
            raise ValueError(f"{key} must be between 0 and 1")
    if type(settings.retry_delay) not in (int, float) or not 0 <= settings.retry_delay < float(
        "inf"
    ):
        raise ValueError("retry_delay must be a finite non-negative number")
    for key in ("stream_template", "cache_dir", "manual_file", "exclude_file", "overrides_file"):
        value = getattr(settings, key)
        if not isinstance(value, str) or (key != "stream_template" and not value.strip()):
            raise ValueError(f"{key} must be a non-empty string")
    if settings.stream_template:
        if "{country}" not in settings.stream_template:
            raise ValueError(
                "stream_template must contain {country}, or be empty for manual-only builds"
            )
        try:
            valid = http_url(settings.stream_template.format(country="us"))
        except (KeyError, ValueError, IndexError, AttributeError) as error:
            raise ValueError("Invalid stream_template") from error
        if not valid:
            raise ValueError("stream_template must use HTTP or HTTPS")
    if any(not http_url(url) or any(char in url for char in '",') for url in settings.epg_urls):
        raise ValueError("EPG URLs must be HTTP(S) URLs without quotes, commas or whitespace")
    if settings.epg.header_url and (
        not http_url(settings.epg.header_url)
        or sensitive_url(settings.epg.header_url)
        or any(char in settings.epg.header_url for char in '\",')
    ):
        raise ValueError("epg.header_url must be an HTTP(S) URL without quotes or commas")
    return settings
