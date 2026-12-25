"""Export EPG name suggestions + Persian gaps from the live build report.

Runs inside the epg-suggestions-export workflow (runners have full network
access) and writes epg/suggestions.json so ambiguous name suggestions and
uncovered Persian channels can be reviewed and turned into epg_aliases.json
entries without digging through the huge build_report.json:

- suggestions:      epg.name_suggestions with scored candidates (from the report)
- persian_missing:  Persian channels whose EPG is not covered, with their
                    tvg-id taken from the checked-out playlist.m3u
- persian_guide_ids: covered guide ids that carry a Persian display-name,
                    so a sensible alias can be picked for each missing channel
"""

import json
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

REPORT_URL = "https://4kings6114.github.io/IPTV/build_report.json"
OUT_PATH = Path("epg/suggestions.json")


def is_persian_text(text: str) -> bool:
    return any("\u0600" <= ch <= "\u06ff" for ch in text)



GUIDE_URL = "https://4kings6114.github.io/IPTV/epg/guide.xml.gz"


def load_persian_guide_ids() -> list[dict]:
    """Channel ids in the published guide whose display-name is Persian."""
    import gzip
    import io
    import xml.etree.ElementTree as etree

    try:
        request = urllib.request.Request(GUIDE_URL, headers={"User-Agent": "IPTV-suggestions-export"})
        with urllib.request.urlopen(request, timeout=300) as response:
            blob = response.read()
    except Exception as exc:  # noqa: BLE001 - guide is optional context
        print(f"guide fetch failed ({exc}); continuing without Persian guide ids")
        return []
    try:
        data = gzip.decompress(blob)
    except Exception:  # noqa: BLE001 - not gzipped after all
        data = blob
    result: list[dict] = []
    try:
        for _, element in etree.iterparse(io.BytesIO(data), events=("end",)):
            tag = element.tag.rsplit("}", 1)[-1]
            if tag == "channel":
                cid = element.get("id", "")
                names = [
                    (child.text or "").strip()
                    for child in element
                    if child.tag.rsplit("}", 1)[-1] == "display-name"
                ]
                names = [n for n in names if n]
                if cid and any(is_persian_text(n) for n in names):
                    result.append({"id": cid, "names": names[:3]})
                element.clear()
            elif tag == "programme":
                element.clear()
    except etree.ParseError as exc:  # pragma: no cover - defensive
        print(f"guide parse failed ({exc}); keeping {len(result)} ids so far")
    return result


def main() -> int:
    request = urllib.request.Request(REPORT_URL, headers={"User-Agent": "IPTV-suggestions-export"})
    with urllib.request.urlopen(request, timeout=180) as response:
        report = json.load(response)
    epg = report.get("epg", {})

    suggestions = []
    for item in epg.get("name_suggestions", []):
        if not isinstance(item, dict) or not item.get("id"):
            continue
        suggestions.append(
            {
                "identity": item.get("identity", ""),
                "name": str(item.get("name", ""))[:120],
                "id": item.get("id", ""),
                "country": item.get("country", ""),
                "candidates": item.get("candidates", []),
                "scored": item.get("scored", []),
            }
        )

    # tvg-id per identity from the checked-out playlist (catalog rows lack it).
    tvg_id_by_identity: dict[str, str] = {}
    playlist_path = Path("playlist.m3u")
    if playlist_path.exists():
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
        from iptv_builder.m3u import parse

        for channel in parse(playlist_path.read_text(encoding="utf-8", errors="replace")):
            if channel.identity not in tvg_id_by_identity and channel.channel_id:
                tvg_id_by_identity[channel.identity] = channel.channel_id

    persian_missing = []
    for row in report.get("channel_catalog", []):
        if not isinstance(row, dict):
            continue
        group = str(row.get("group", ""))
        if "فارسی" not in group or row.get("epg") == "covered":
            continue
        identity = str(row.get("identity", ""))
        persian_missing.append(
            {
                "identity": identity,
                "name": str(row.get("name", ""))[:120],
                "group": group,
                "epg": row.get("epg", ""),
                "tvg_id": tvg_id_by_identity.get(identity, ""),
            }
        )

    # Covered guide ids with Persian display-names, read from the published
    # XMLTV guide (Pages) so a real xmltv_id can be picked per missing channel.
    persian_guide_ids = load_persian_guide_ids()
    aliases = epg.get("aliases", {}) if isinstance(epg.get("aliases"), dict) else {}
    out = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "report_generated_at": report.get("generated_at", ""),
        "epg_covered": epg.get("covered", 0),
        "epg_missing": epg.get("missing", 0),
        "suggestions": suggestions,
        "persian_missing": persian_missing,
        "persian_guide_ids": persian_guide_ids,
        "existing_aliases": dict(aliases),
    }
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(
        f"Wrote {OUT_PATH}: {len(suggestions)} suggestions, "
        f"{len(persian_missing)} Persian missing, {len(persian_guide_ids)} Persian guide ids"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
