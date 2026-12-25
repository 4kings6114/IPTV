"""Small, lossless-enough M3U parser and stable channel identities."""

import hashlib
import json
import re
import unicodedata
from dataclasses import dataclass, replace
from functools import cached_property
from urllib.parse import parse_qsl, urlencode

from .config import country_code, http_url
from .privacy import sensitive_url

_ATTRIBUTE = re.compile(r"([\w-]+)\s*=\s*([\"'])(.*?)\2")
_DISPLAY_SEPARATOR = re.compile(r'"[^"]*"|\'[^\']*\'|["\'].*$|(,)', re.S)
_HEADER_NAME = re.compile(r"[A-Za-z0-9-]+")
_QUALITY_SUFFIX = re.compile(r"(?:sd|hd|fhd|uhd|4k|\d{3,4}p)", re.I)
_TRAILING_QUALITY = re.compile(r"(?:hd|sd|fhd|uhd|4k|\d{3,4}p)$", re.I)
_SEP_QUALITY_SUFFIX = re.compile(r"(?:[._-]+(?:hd|sd|fhd|uhd|4k))+$", re.I)
_UNSEP_QUALITY_SUFFIX = re.compile(r"(?:hd|sd|fhd|uhd|4k)$", re.I)
_DUP_COUNTRY_SUFFIX = re.compile(r"^(.*)\.([a-z]{2})\.\2$", re.I)
_FCC_VARIANT = re.compile(r"^([KW][A-Z]{2,3})(?:TV|DT|CD|LP|LD)?$")
_OPENEPG_US_AFFILIATE = re.compile(
    r"^([A-Za-z0-9]+?)([KW][A-Z]{2,3})(?:DT1?)?([A-Z][a-z][A-Za-z]*)(?:AL|AK|AZ|AR|CA|CO|CT|DE|DC|FL|GA|HI|HL|ID|IL|IN|IA|KS|KY|LA|ME|MD|MA|MI|MN|MS|MO|MT|NE|NV|NH|NJ|NM|NY|NC|ND|OH|OK|OR|PA|PR|RI|SC|SD|TN|TX|UT|VT|VA|WA|WV|WI|WY)$"
)
_ISO_CC = re.compile(r"[a-z]{2}")
_ID_SEPARATORS = re.compile(r"[.\s_\-:/]+")
_ID_WORD = re.compile(r"[\w]+")
_SOURCE_COUNTRY_MAP = {"gb": "uk", "us2": "us", "ca2": "ca"}
_VARIANT_COUNTRY_MAP = {
    "ar": "ar", "argentina": "ar",
    "at": "at", "austria": "at",
    "au": "au", "australia": "au",
    "be": "be", "belgium": "be",
    "bg": "bg", "bulgaria": "bg",
    "br": "br", "brasil": "br", "brazil": "br",
    "ca": "ca", "canada": "ca",
    "ch": "ch", "switzerland": "ch",
    "cl": "cl", "chile": "cl",
    "co": "co", "colombia": "co",
    "cz": "cz", "czech": "cz", "czechia": "cz", "czechrepublic": "cz",
    "de": "de", "deutschland": "de", "germany": "de",
    "dk": "dk", "denmark": "dk",
    "es": "es", "espana": "es", "spain": "es",
    "fi": "fi", "finland": "fi",
    "fr": "fr", "france": "fr",
    "gb": "uk", "uk": "uk", "unitedkingdom": "uk",
    "gr": "gr", "greece": "gr",
    "hr": "hr", "croatia": "hr",
    "hu": "hu", "hungary": "hu", "magyar": "hu",
    "ie": "ie", "ireland": "ie",
    "in": "in", "india": "in",
    "ir": "ir", "iran": "ir",
    "it": "it", "italia": "it", "italy": "it",
    "mx": "mx", "mexico": "mx",
    "nl": "nl", "netherlands": "nl",
    "no": "no", "norway": "no",
    "nz": "nz", "newzealand": "nz",
    "pe": "pe", "peru": "pe",
    "pl": "pl", "poland": "pl", "polska": "pl",
    "pt": "pt", "portugal": "pt",
    "ro": "ro", "romania": "ro",
    "rs": "rs", "serbia": "rs",
    "ru": "ru", "russia": "ru",
    "se": "se", "sweden": "se",
    "sk": "sk", "slovakia": "sk",
    "tr": "tr", "turkey": "tr", "turkiye": "tr",
    "ua": "ua", "ukraine": "ua",
    "us": "us", "usa": "us", "unitedstates": "us",
}
_CANONICAL_TRANS = str.maketrans(
    {
        "ß": "ss",
        "ı": "i",
        "İ": "i",
        "ł": "l",
        "Ł": "l",
        "đ": "d",
        "Đ": "d",
        "ø": "o",
        "Ø": "o",
        "æ": "ae",
        "Æ": "ae",
        "œ": "oe",
        "Œ": "oe",
        "þ": "th",
        "Þ": "th",
        "ð": "d",
        "Ð": "d",
        "’": "",
        "'": "",
        "!": "",
        "¡": "",
    }
)


def attributes(line: str) -> dict[str, str]:
    separator = display_separator(line)
    header = line[:separator] if separator >= 0 else line
    return {match[1].lower(): match[3] for match in _ATTRIBUTE.finditer(header)}


_BASE_RES = re.compile(r"\s*\(?\d{3,4}\s*p\)?", re.I)
_BASE_BRACKET = re.compile(r"\s*\[.*?\]")
_BASE_TAG = re.compile(r"\b(?:FHD|UHD|HD|4K|SD)\b", re.I)
_WHITESPACE = re.compile(r"\s+")
_RES_P = re.compile(r"\b(\d{3,4})\s*p\b", re.I)


def display_separator(line: str) -> int:
    if '"' not in line and "'" not in line:
        return line.find(",")
    for match in _DISPLAY_SEPARATOR.finditer(line):
        if match.lastindex == 1:
            return match.start(1)
    return -1


def name_of(ext: tuple[str, ...] | list[str]) -> str:
    separator = display_separator(ext[0])
    return ext[0][separator + 1 :].strip() if separator >= 0 else ""


def base_name(name: str) -> str:
    name = _BASE_RES.sub("", name)
    name = _BASE_BRACKET.sub("", name)
    name = _BASE_TAG.sub("", name)
    return _WHITESPACE.sub(" ", name).strip().casefold()


def res_of(name: str) -> int:
    match = _RES_P.search(name)
    if match:
        return int(match[1])
    for pattern, height in (
        (r"\b(?:4k|uhd|2160)\b", 2160),
        (r"\b(?:fhd|full\s*hd)\b", 1080),
        (r"\bhd\b", 720),
        (r"\bsd\b", 480),
    ):
        if re.search(pattern, name, re.I):
            return height
    return 0


def country_from_tvg(tvg_id: str) -> str:
    match = re.search(r"\.([a-z]{2})(?:@|$)", tvg_id.lower())
    return country_code(match[1]) if match else ""


def stable_id(tvg_id: str) -> str:
    value = tvg_id.strip().casefold()
    stem, separator, variant = value.partition("@")
    stem = re.sub(r"\.gb$", ".uk", stem)
    # Resolution variants are alternatives; regional/time-shift feeds are not.
    return stem if not separator or _QUALITY_SUFFIX.fullmatch(variant) else f"{stem}@{variant}"


def _fold_xmltv_part(text: str) -> str:
    # Preserve '+' as 'plus' and '&' as 'and' so Canal+/+1 feeds never collapse to base channels.
    text = (
        text.replace("&amp;", "and")
        .replace("&", "and")
        .replace("+", "plus")
        .translate(_CANONICAL_TRANS)
    )
    decomposed = unicodedata.normalize("NFKD", text)
    stripped = "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn")
    folded = _ID_SEPARATORS.sub("", stripped).casefold()
    return folded if len(folded) >= 2 and _ID_WORD.fullmatch(folded) else ""


def canonical_xmltv_ids(
    tvg_id: str, *, allow_source_suffix: bool = False
) -> tuple[tuple[str, bool], ...]:
    """Strict same-country punctuation/diacritic keys for dotted `<name>.<cc>` XMLTV IDs.

    Returns ``(canonical_key, quality_stripped)`` pairs without fuzzy name matching:
    - Country suffix must stay identical (`.gb` -> `.uk`; source-only `.us2` -> `.us`, `.ca2` -> `.ca`).
    - Non-quality `@variant` (region/timeshift/language/affiliate) is never dropped; it also emits
      the concatenated `<name><variant>.<cc>` form used by Open-EPG/epgshare01 (e.g. `ABC.us@KGTV`
      <-> `abckgtv.us`, `BBCOne.uk@London` <-> `BBCOneLondon.uk`).
    - Digits, `plus`/`+1`, and non-separator punctuation (such as `(Pacific)`) are preserved.
    """
    value = tvg_id.strip()
    if not value or "." not in value:
        return ()
    stem, separator, variant = value.partition("@")
    variant = variant.strip()
    if allow_source_suffix:
        dup = _DUP_COUNTRY_SUFFIX.match(stem)
        if dup:
            stem = f"{dup.group(1)}.{dup.group(2)}"
    name, dot, raw_cc = stem.rpartition(".")
    if not dot or not name:
        return ()
    cc_low = raw_cc.casefold()
    if allow_source_suffix and cc_low in _SOURCE_COUNTRY_MAP:
        cc = _SOURCE_COUNTRY_MAP[cc_low]
    elif cc_low == "gb":
        cc = "uk"
    elif _ISO_CC.fullmatch(cc_low):
        cc = cc_low
    else:
        return ()
    variants: list[tuple[str, bool]] = []
    raw_folded = _fold_xmltv_part(name)
    if raw_folded:
        variants.append((raw_folded, False))
    if allow_source_suffix:
        cleaned = _SEP_QUALITY_SUFFIX.sub("", name)
        if cleaned and cleaned != name:
            cleaned_folded = _fold_xmltv_part(cleaned)
            if cleaned_folded and cleaned_folded != raw_folded:
                variants.append((cleaned_folded, True))
        elif raw_folded:
            unsep = _UNSEP_QUALITY_SUFFIX.sub("", raw_folded)
            if unsep != raw_folded and len(unsep) >= 4:
                variants.append((unsep, True))
    if not variants:
        return ()
    out: list[tuple[str, bool]] = []
    seen: set[str] = set()

    def add(key: str, q_stripped: bool) -> None:
        if key not in seen:
            seen.add(key)
            out.append((key, q_stripped))

    if separator and variant and not _QUALITY_SUFFIX.fullmatch(variant):
        folded_var = _fold_xmltv_part(variant)
        if not folded_var:
            return ()
        var_candidates: list[tuple[str, bool]] = [(folded_var, False)]
        var_no_q = _TRAILING_QUALITY.sub("", folded_var)
        if var_no_q != folded_var and len(var_no_q) >= 2:
            var_candidates.append((var_no_q, True))
        fcc = _FCC_VARIANT.fullmatch(variant) if cc == "us" else None
        if fcc:
            base_cs = fcc.group(1).casefold()
            if base_cs != folded_var:
                var_candidates.append((base_cs, False))
        for base_part, q_base in variants:
            for v_part, q_var in var_candidates:
                q_flag = q_base or q_var
                add(f"{base_part}@{v_part}.{cc}", q_flag)
                add(f"{base_part}{v_part}.{cc}", q_flag)
                mapped_cc = _VARIANT_COUNTRY_MAP.get(v_part)
                if mapped_cc:
                    add(f"{base_part}.{mapped_cc}", q_flag)
        return tuple(out)
    for base_part, q_stripped in variants:
        add(f"{base_part}.{cc}", q_stripped)
    if allow_source_suffix and cc == "us":
        aff = _OPENEPG_US_AFFILIATE.fullmatch(name)
        if aff and not re.search(r"DT[2-9]$", aff.group(2)):
            net_fold = _fold_xmltv_part(aff.group(1))
            cs_fold = aff.group(2).casefold()
            if net_fold and len(cs_fold) in (3, 4):
                add(f"{net_fold}@{cs_fold}.us", True)
    return tuple(out)


def set_attribute(line: str, key: str, value: str) -> str:
    if any(char in value for char in '\r\n"'):
        raise ValueError(f"Invalid value for {key}")
    pattern = re.compile(rf"(?<![\w-]){re.escape(key)}\s*=\s*([\"']).*?\1", re.I)
    separator = display_separator(line)
    if separator < 0:
        raise ValueError("EXTINF is missing its display-name separator")
    header, display = line[:separator], line[separator:]
    if pattern.search(header):
        return pattern.sub(lambda _: f'{key}="{value}"', header, count=1) + display
    return header + f' {key}="{value}"' + display


@dataclass(frozen=True)
class Channel:
    ext: tuple[str, ...]
    url: str
    source: str = ""
    manual: bool = False
    metadata_priority: int = 0

    @cached_property
    def name(self) -> str:
        return name_of(self.ext)

    @cached_property
    def attrs(self) -> dict[str, str]:
        return attributes(self.ext[0])

    @cached_property
    def group(self) -> str:
        return self.attrs.get("group-title", "")

    @cached_property
    def channel_id(self) -> str:
        # A guide-specific ID must not change the channel's stable identity.
        return self.attrs.get("x-original-tvg-id") or self.attrs.get("tvg-id", "")

    @cached_property
    def identity(self) -> str:
        tvg_id = self.channel_id
        if tvg_id:
            return "id:" + stable_id(tvg_id)
        code = country_code(self.attrs.get("tvg-country", ""))
        return f"name:{code}:{base_name(self.name)}"

    @cached_property
    def headers(self) -> dict[str, str]:
        headers = {}
        options = {
            "http-user-agent": "User-Agent",
            "http-referrer": "Referer",
            "http-origin": "Origin",
        }
        for line in self.ext[1:]:
            if line.upper().startswith("#EXTVLCOPT:"):
                key, _, value = line.split(":", 1)[1].partition("=")
                if key.lower() in options and value and not any(char in value for char in "\r\n"):
                    headers[options[key.lower()]] = value
            elif line.upper().startswith("#KODIPROP:"):
                key, _, value = line.split(":", 1)[1].partition("=")
                if key in {
                    "inputstream.adaptive.stream_headers",
                    "inputstream.adaptive.manifest_headers",
                }:
                    headers.update(parse_qsl(value))
        if "|" in self.url:
            headers.update(parse_qsl(self.url.split("|", 1)[1]))
        # Normalize names so equivalent directives share one probe/history key.
        return {
            key.lower(): value
            for key, value in headers.items()
            if _HEADER_NAME.fullmatch(key) and not any(char in value for char in "\r\n")
        }

    @cached_property
    def request_url(self) -> str:
        return self.url.split("|", 1)[0]

    @cached_property
    def probe_key(self) -> str:
        value = json.dumps([self.request_url, sorted(self.headers.items())], ensure_ascii=False)
        return hashlib.sha256(value.encode()).hexdigest()

    def with_group(self, group: str) -> "Channel":
        ext = (set_attribute(self.ext[0], "group-title", group),) + tuple(
            f"#EXTGRP:{group}" if line.upper().startswith("#EXTGRP:") else line
            for line in self.ext[1:]
        )
        return replace(self, ext=ext)

    def with_attribute(self, key: str, value: str) -> "Channel":
        return replace(self, ext=(set_attribute(self.ext[0], key, value), *self.ext[1:]))

    def renamed(self, name: str) -> "Channel":
        if not name.strip() or any(char in name for char in "\r\n"):
            raise ValueError("Invalid channel name")
        separator = display_separator(self.ext[0])
        return replace(self, ext=(self.ext[0][: separator + 1] + name, *self.ext[1:]))


def parse(text: str, source: str = "", manual: bool = False) -> list[Channel]:
    result = []
    pending: list[str] = []
    for raw_line in text.lstrip("\ufeff").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.upper().startswith("#EXTINF:"):
            pending = [line]
        elif line.startswith("#"):
            if pending and not line.upper().startswith("#EXTM3U"):
                pending.append(line)
        elif pending:
            if http_url(line.split("|", 1)[0]) and name_of(pending):
                result.append(Channel(tuple(pending), line, source, manual))
            pending = []
    return result


def valid_source(text: str) -> bool:
    header = text.lstrip("\ufeff \r\n\t")
    return bool(re.match(r"#EXTM3U(?:\s|$)", header, re.I)) and bool(parse(text))


_PIPE_HEADER_NAMES = {
    "user-agent": "User-Agent",
    "referer": "Referer",
    "origin": "Origin",
}


def _url_with_pipe_headers(channel: Channel) -> str:
    """Expose recognized headers as URL|Name=Value alongside EXTVLCOPT.

    Many players (TiviMate, Smarters, …) ignore #EXTVLCOPT directives but honor
    pipe headers on the URL line; emitting both keeps one behavior everywhere.
    """
    if "|" in channel.url or not channel.headers:
        return channel.url
    pipe = {
        _PIPE_HEADER_NAMES[key]: value
        for key, value in channel.headers.items()
        if key in _PIPE_HEADER_NAMES
    }
    if not pipe:
        return channel.url
    return f"{channel.request_url}|{urlencode(pipe)}"


GEO_BLOCKED_RE = re.compile(r"\[\s*geo[- ]?blocked\s*\]", re.IGNORECASE)
NOT_24X7_RE = re.compile(r"\[\s*not\s*24\s*/?\s*7\s*\]", re.IGNORECASE)


def name_flags(name: str) -> set[str]:
    """Structured flags hidden in plain channel names (geo-blocked, not 24/7)."""
    flags = set()
    if GEO_BLOCKED_RE.search(name or ""):
        flags.add("geo")
    if NOT_24X7_RE.search(name or ""):
        flags.add("not24x7")
    return flags


def render_m3u(
    channels: list[Channel],
    epg_urls: tuple[str, ...] = (),
    *,
    compatibility_header: bool = False,
) -> str:
    if compatibility_header:
        if len(epg_urls) > 1:
            raise ValueError("Compatibility M3U headers accept one aggregate EPG URL")
        header = "#EXTM3U"
        if epg_urls:
            guide = epg_urls[0]
            if (
                not http_url(guide)
                or sensitive_url(guide)
                or any(char in guide for char in '\",')
            ):
                raise ValueError("Compatibility M3U header requires a public, non-sensitive HTTP(S) URL")
            header += f' url-tvg="{guide}" x-tvg-url="{guide}"'
    else:
        header = '#EXTM3U url-tvg="' + ",".join(epg_urls) + '"' if epg_urls else "#EXTM3U"
    lines = [header]
    for channel in channels:
        lines.extend(channel.ext)
        lines.append(_url_with_pipe_headers(channel))
    return "\n".join(lines) + "\n"


def validate_output(text: str, expected_count: int) -> None:
    channels = parse(text)
    if not text.startswith("#EXTM3U") or len(channels) != expected_count:
        raise ValueError("Generated playlist failed its round-trip validation")
    if sum(line.upper().startswith("#EXTINF:") for line in text.splitlines()) != expected_count:
        raise ValueError("Generated playlist contains malformed entries")
    if len({channel.url for channel in channels}) != len(channels):
        raise ValueError("Generated playlist contains duplicate URLs")
