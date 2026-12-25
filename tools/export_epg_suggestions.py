"""Export EPG name suggestions + Persian gaps + safe alias candidates.

Runs inside the epg-suggestions-export workflow (runners have full network
access) and writes epg/suggestions.json so suggestions can be reviewed and
turned into epg_aliases.json entries without digging through the huge
build_report.json:

- suggestions:       epg.name_suggestions with scored candidates (from the report)
- persian_missing:   Persian channels whose EPG is not covered, with their
                     tvg-id taken from the checked-out playlist.m3u
- persian_guide_ids: covered guide ids that carry a Persian display-name
- missing_scored:    for EVERY uncovered channel, safe alias candidates ranked
                     against the published guide.xml.gz (includes @variant ids,
                     which the builder's own name_suggestions never considers):
                     exact base-id hits (X@Y -> X) and high display-name scores
"""

import json
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

REPORT_URL = "https://4kings6114.github.io/IPTV/build_report.json"
GUIDE_URL = "https://4kings6114.github.io/IPTV/epg/guide.xml.gz"
OUT_PATH = Path("epg/suggestions.json")


def is_persian_text(text: str) -> bool:
    return any("\u0600" <= ch <= "\u06ff" for ch in text)


def fetch(url: str, timeout: int) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "IPTV-suggestions-export"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def main() -> int:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    from iptv_builder.epg import _coverage, _score_name_candidates, guide_name_key, parse_xmltv
    from iptv_builder.m3u import parse

    report = json.loads(fetch(REPORT_URL, 180))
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
    playlist_channels = []
    if playlist_path.exists():
        playlist_channels = parse(playlist_path.read_text(encoding="utf-8", errors="replace"))
        for channel in playlist_channels:
            if channel.identity not in tvg_id_by_identity and channel.channel_id:
                tvg_id_by_identity[channel.identity] = channel.channel_id

    persian_missing = []
    missing_catalog: list[dict] = []
    for row in report.get("channel_catalog", []):
        if not isinstance(row, dict):
            continue
        identity = str(row.get("identity", ""))
        entry = {
            "identity": identity,
            "name": str(row.get("name", ""))[:120],
            "group": str(row.get("group", "")),
            "epg": row.get("epg", ""),
            "tvg_id": tvg_id_by_identity.get(identity, ""),
        }
        if entry["epg"] != "covered":
            missing_catalog.append(entry)
        if "فارسی" in entry["group"] and entry["epg"] != "covered":
            persian_missing.append(entry)

    # The published guide: every id in it is present in the delivered XMLTV.
    guide_ids: set[str] = set()
    guide_records: dict[str, dict] = {}
    try:
        guide_raw = fetch(GUIDE_URL, 300)
        try:
            import gzip

            guide_raw = gzip.decompress(guide_raw)
        except Exception:  # noqa: BLE001 - plain xml fallback
            pass
        parsed = parse_xmltv(guide_raw)
        for cid, item in (parsed.get("channels") or {}).items():
            if isinstance(item, dict):
                guide_ids.add(cid)
                guide_records[cid] = item
    except Exception as exc:  # noqa: BLE001 - guide is required only for scored output
        print(f"guide fetch/parse failed ({exc}); missing_scored will be empty")

    now = datetime.now(timezone.utc)

    def coverage_of(cid: str) -> str:
        try:
            return _coverage(guide_records.get(cid), now, 24.0)
        except Exception:  # noqa: BLE001 - defensive
            return "invalid"

    persian_guide_ids = [
        {"id": cid, "names": (item.get("names") or [])[:3]}
        for cid, item in guide_records.items()
        if any(is_persian_text(str(n)) for n in (item.get("names") or []))
    ]

    # Safe alias candidates for every uncovered channel, @variant ids included.
    missing_scored = []
    guide_name_index: dict[str, set[str]] = {}
    for cid, item in guide_records.items():
        for display in item.get("names") or []:
            key = guide_name_key(str(display))
            if key:
                guide_name_index.setdefault(key, set()).add(cid)
    for entry in missing_catalog:
        tvg_id = entry["tvg_id"]
        if not tvg_id:
            continue
        base = tvg_id.split("@", 1)[0]
        wanted = guide_name_key(entry["name"])
        exact_base = base in guide_ids and base != tvg_id
        name_hits = sorted(guide_name_index.get(wanted, ()))
        scored_pool: set[str] = set(name_hits) if wanted else set()
        scored = _score_name_candidates(scored_pool, guide_records, entry["name"], "") if scored_pool else []
        for candidate in scored:
            candidate["coverage"] = coverage_of(candidate["id"])
        missing_scored.append(
            {
                **entry,
                "exact_base_in_guide": exact_base,
                "exact_base_coverage": coverage_of(base) if exact_base else "",
                "exact_name_ids": name_hits[:5],
                "exact_name_coverage": {cid: coverage_of(cid) for cid in name_hits[:5]},
                "self_id_coverage": coverage_of(tvg_id) if tvg_id in guide_ids else "absent",
                "scored": scored,
            }
        )
    # Persian first, then everything else, so review starts where it matters.
    missing_scored.sort(key=lambda e: (0 if "فارسی" in e["group"] else 1, e["tvg_id"]))

    out = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "report_generated_at": report.get("generated_at", ""),
        "epg_covered": epg.get("covered", 0),
        "epg_missing": epg.get("missing", 0),
        "suggestions": suggestions,
        "persian_missing": persian_missing,
        "persian_guide_ids": persian_guide_ids,
        "missing_scored": missing_scored,
    }
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(
        f"Wrote {OUT_PATH}: {len(suggestions)} suggestions, {len(persian_missing)} Persian missing, "
        f"{len(persian_guide_ids)} Persian guide ids, {len(missing_scored)} scored missing"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
