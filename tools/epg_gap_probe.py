"""Probe every configured guide for the ids of uncovered channels.

Runs on a runner (full network access). For each uncovered channel in the
published build report, searches every configured epg_url (plus a few known
candidate URLs) for channel ids whose id or display-name resembles the
channel, and reports what it finds: id, display-names, programme count and
live coverage status. This answers whether a missing channel exists in some
guide at all — and under which id — so real aliases can be written.
"""

import gzip
import io
import json
import sys
import xml.etree.ElementTree as etree
from datetime import datetime, timezone
from pathlib import Path

REPORT_URL = "https://4kings6114.github.io/IPTV/build_report.json"
OUT_PATH = Path("epg/gap_probe.json")
EXTRA_URLS = [
    "https://epgshare01.online/epgshare01/epg_ripper_IR1.xml.gz",
    "https://iptv-epg.org/files/epg-ir.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
    "https://epg.pw/xmltv/epg_GB.xml",
    "https://iptv-epg.org/files/epg-uk.xml.gz",
    "https://iptv-epg.org/files/epg-us.xml.gz",
]


def fetch(url: str, timeout: int) -> bytes:
    import urllib.request

    request = urllib.request.Request(url, headers={"User-Agent": "IPTV-gap-probe"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def parse_channels(blob: bytes) -> dict[str, dict]:
    from iptv_builder.epg import xmltv_time

    try:
        blob = gzip.decompress(blob)
    except Exception:  # noqa: BLE001 - plain xml fallback
        pass
    channels: dict[str, dict] = {}
    try:
        for _, element in etree.iterparse(io.BytesIO(blob), events=("end",)):
            tag = element.tag.rsplit("}", 1)[-1]
            if tag == "channel":
                cid = element.get("id", "")
                names = [
                    (c.text or "").strip()
                    for c in element
                    if c.tag.rsplit("}", 1)[-1] == "display-name"
                ]
                if cid:
                    channels[cid] = {"names": [n for n in names if n], "count": 0, "windows": []}
                element.clear()
            elif tag == "programme":
                cid = element.get("channel", "")
                item = channels.get(cid)
                if item is not None:
                    start = xmltv_time(element.get("start", ""))
                    stop = xmltv_time(element.get("stop", ""))
                    if start and stop and stop > start:
                        item["count"] += 1
                        item["windows"].append([start.isoformat(), stop.isoformat()])
                element.clear()
    except etree.ParseError:
        pass
    return channels


def main() -> int:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    from iptv_builder.epg import _coverage, guide_name_key

    now = datetime.now(timezone.utc)
    report = json.loads(fetch(REPORT_URL, 180))
    config = json.loads(Path("config.json").read_text(encoding="utf-8"))
    urls = list(dict.fromkeys(list(config.get("epg_urls", [])) + EXTRA_URLS))

    # Uncovered channels from the published report catalog.
    missing = []
    for row in report.get("channel_catalog", []):
        if isinstance(row, dict) and row.get("epg") not in (None, "covered"):
            missing.append(
                {
                    "identity": str(row.get("identity", "")),
                    "name": str(row.get("name", "")),
                    "group": str(row.get("group", "")),
                    "epg": row.get("epg", ""),
                }
            )
    # Only Persian and news-ish groups first; cap the total for runtime.
    def wanted(entry: dict) -> bool:
        group = entry["group"]
        return "فارسی" in group or "اخبار" in group

    targets = [e for e in missing if wanted(e)]
    print(f"targets: {len(targets)} (of {len(missing)} uncovered)")

    # name key -> target entries; token keys for fuzzy containment
    token_index: dict[str, list[dict]] = {}
    for entry in targets:
        key = guide_name_key(entry["name"])
        for token in key.split():
            if len(token) >= 3:
                token_index.setdefault(token, []).append(entry)

    findings: dict[str, list[dict]] = {}
    per_source_counts = {}
    for url in urls:
        try:
            blob = fetch(url, 120)
            channels = parse_channels(blob)
        except Exception as exc:  # noqa: BLE001 - best effort per source
            per_source_counts[url] = f"failed: {str(exc)[:80]}"
            continue
        per_source_counts[url] = f"{len(channels)} channels"
        for cid, item in channels.items():
            haystack = " ".join([cid] + item["names"]).lower()
            key = guide_name_key(" ".join([cid] + item["names"]))
            matched_entries: dict[str, dict] = {}
            for token in key.split():
                if len(token) < 3:
                    continue
                for entry in token_index.get(token, []):
                    matched_entries[entry["identity"]] = entry
            # direct containment for distinctive words
            for token, entries in token_index.items():
                if token in haystack.replace(" ", ""):
                    for entry in entries:
                        matched_entries[entry["identity"]] = entry
            for entry in matched_entries.values():
                findings.setdefault(entry["identity"], []).append(
                    {
                        "source": url,
                        "id": cid,
                        "names": item["names"][:3],
                        "count": item["count"],
                        "coverage": _coverage(item, now, 24.0),
                    }
                )

    out = []
    for entry in targets:
        hits = findings.get(entry["identity"], [])
        # dedupe: same id across sources -> keep covered first
        best = {}
        for hit in hits:
            key = hit["id"]
            cur = best.get(key)
            if cur is None or (hit["coverage"] == "covered" and cur["coverage"] != "covered") or hit["count"] > cur["count"]:
                best[key] = hit
        out.append({**entry, "hits": sorted(best.values(), key=lambda h: (h["coverage"] != "covered", -h["count"]))[:8]})
    out.sort(key=lambda e: (0 if "فارسی" in e["group"] else 1, -len(e["hits"])))
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text(
        json.dumps(
            {
                "generated_at": datetime.now(timezone.utc).isoformat(),
                "source_status": per_source_counts,
                "targets": out,
            },
            ensure_ascii=False,
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    print(f"Wrote {OUT_PATH}: {len(out)} targets, {sum(1 for e in out if e['hits'])} with hits")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
