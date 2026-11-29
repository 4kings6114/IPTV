"""Offline playlist compatibility audit; does not claim to test actual players."""

import argparse
import json
from collections import Counter
from pathlib import Path

from .m3u import attributes, parse, validate_output


def audit(path: Path) -> dict:
    text = path.read_text(encoding="utf-8-sig")
    channels = parse(text)
    if not channels:
        raise ValueError("Playlist has no valid entries")
    validate_output(text, len(channels))
    header = next(iter(text.splitlines()), "")
    header_attrs = attributes(header)
    guides = [x for x in header_attrs.get("url-tvg", "").split(",") if x]
    x_guides = [x for x in header_attrs.get("x-tvg-url", "").split(",") if x]
    counts = Counter()
    for c in channels:
        counts["with_id"] += bool(c.attrs.get("tvg-id"))
        counts["with_logo"] += bool(c.attrs.get("tvg-logo"))
        counts["with_group"] += bool(c.group)
        counts["vlc_directives"] += any(x.upper().startswith("#EXTVLCOPT:") for x in c.ext)
        counts["kodi_directives"] += any(x.upper().startswith("#KODIPROP:") for x in c.ext)
        counts["pipe_headers"] += "|" in c.url
        counts["with_known_request_headers"] += bool(c.headers)
        counts["kodi_license_properties"] += any(
            line.lower().startswith("#kodiprop:inputstream.adaptive.license") for line in c.ext
        )
    warnings = []
    if len(guides) > 1:
        warnings.append(
            "Multiple EPG URLs in one attribute may not be supported; try the one-guide export or configure EPG manually."
        )
    if counts["with_known_request_headers"]:
        warnings.append(
            "Some streams require per-channel request headers; support varies and removing them can break playback."
        )
    if counts["kodi_license_properties"]:
        warnings.append(
            "Kodi-specific license properties require a compatible player and authorized DRM support."
        )
    return {
        "file": path.name,
        "entries": len(channels),
        "epg_urls": len(guides),
        "x_tvg_urls": len(x_guides),
        "features": dict(counts),
        "warnings": warnings,
        "structural_roundtrip": "passed",
        "note": "Offline structural audit only; device playback, codecs, headers and EPG support require real player tests.",
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paths", nargs="+", type=Path)
    args = parser.parse_args(argv)
    try:
        print(json.dumps([audit(path) for path in args.paths], ensure_ascii=False, indent=2))
        return 0
    except (OSError, UnicodeError, ValueError) as error:
        print(f"Compatibility audit failed: {type(error).__name__}: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
