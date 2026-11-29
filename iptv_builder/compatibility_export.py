"""Create a non-destructive M3U variant with one XMLTV URL for wider client support.

This does not translate stream headers, strip DRM, or prove player compatibility.
"""

import argparse
import re
from pathlib import Path

from .config import http_url
from .m3u import parse, validate_output
from .privacy import sensitive_url
from .storage import atomic_write

PROJECT_GUIDE = "https://4kings6114.github.io/IPTV/epg/guide.xml.gz"
_GUIDE_ATTRIBUTE = re.compile(r"""\s+(?:url-tvg|x-tvg-url)\s*=\s*(["']).*?\1""", re.I)


def single_guide_playlist(text: str, guide: str = PROJECT_GUIDE) -> str:
    """Change only the playlist header, preserving each entry byte-for-byte."""
    if not http_url(guide) or sensitive_url(guide) or any(c in guide for c in "\"'\r\n"):
        raise ValueError("Expected a non-sensitive HTTP(S) XMLTV URL without quotes")
    channels = parse(text)
    if not channels:
        raise ValueError("Input playlist has no valid channels")
    validate_output(text, len(channels))
    header, separator, rest = text.partition("\n")
    if not separator or not re.match(r"^#EXTM3U(?:\s|$)", header, re.I):
        raise ValueError("Invalid playlist header")
    # All other header attributes and all entry lines must remain untouched.
    new_header = _GUIDE_ATTRIBUTE.sub("", header.rstrip("\r"))
    if re.search(r"(?<![\w-])(?:url-tvg|x-tvg-url)\s*=", new_header, re.I):
        raise ValueError("Unrecognized EPG header syntax; cannot safely replace it")
    output = f'{new_header} url-tvg="{guide}" x-tvg-url="{guide}"\n{rest}'
    validate_output(output, len(channels))
    rebuilt = parse(output)
    if [(c.ext, c.url) for c in channels] != [(c.ext, c.url) for c in rebuilt]:
        raise ValueError("Playlist entries changed during compatibility export")
    return output


def export(source: Path, destination: Path, guide: str = PROJECT_GUIDE) -> int:
    if source.resolve() == destination.resolve():
        raise ValueError("Output must differ from the original playlist")
    if destination.exists() or destination.is_symlink():
        raise ValueError("Output already exists; choose a new output path")
    text = source.read_text(encoding="utf-8-sig")
    output = single_guide_playlist(text, guide)
    atomic_write(destination, output)
    return len(parse(output))


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--guide", default=PROJECT_GUIDE)
    args = parser.parse_args(argv)
    try:
        count = export(args.source, args.destination, args.guide)
        print(f"Created {args.destination} with {count} entries; original preserved.")
        print("Not tested in specific players; add the guide manually if needed.")
        return 0
    except (OSError, UnicodeError, ValueError) as error:
        print(f"Compatibility export failed: {type(error).__name__}: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
