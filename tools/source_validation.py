"""Bounded, read-only checks of three candidate playlists; no production output."""

import argparse
import json
import re
from collections import Counter
from dataclasses import replace
from pathlib import Path
from urllib.request import Request

from iptv_builder.classification import load_excludes, load_overrides, prepare_channels
from iptv_builder.config import Source, load_settings
from iptv_builder.health import check_candidates
from iptv_builder.m3u import base_name, parse, valid_source
from iptv_builder.network_safety import open_public_url
from iptv_builder.privacy import exportable_channel, public_data

SOURCES = {
    "persian": "https://raw.githubusercontent.com/Vidarco/IPTV/main/output/iran-persian.m3u",
    "german": "https://raw.githubusercontent.com/jnk22/kodinerds-iptv/master/iptv/clean/clean_tv.m3u",
    "india": "https://raw.githubusercontent.com/akumar36/freeiptv/main/india.m3u",
}
MAX_SOURCE = 2 * 1024 * 1024


def download(url):
    with open_public_url(
        Request(url, headers={"User-Agent": "IPTV-source-review/1.0"}), timeout=30
    ) as response:
        content = response.read(MAX_SOURCE + 1)
    if len(content) > MAX_SOURCE:
        raise ValueError("Candidate playlist exceeds size limit")
    text = content.decode("utf-8-sig")
    if not valid_source(text):
        raise ValueError("Candidate playlist is empty or invalid")
    return text


def indian_films_music(rows):
    # The source groups Indian channels as '<language> - Movies/Music'.
    # International groups contain '|' and are deliberately excluded.
    return [row for row in rows if re.fullmatch(r"[^|]+ - (?:Movies|Music)", row.group, re.I)]


def summarize(rows, baseline, results):
    known_ids = {c.identity for c in baseline}
    known_names = {base_name(c.name) for c in baseline}
    known_urls = {c.request_url for c in baseline}
    entries = []
    for c in rows:
        result = results[c.probe_key]
        entries.append({
            "name": c.name[:160], "group": c.group[:160],
            "status": result.status, "reason": result.reason,
            "existing_identity": c.identity in known_ids,
            "existing_name": base_name(c.name) in known_names,
            "existing_url": c.request_url in known_urls,
        })
    return {
        "entries_checked": len(entries),
        "requests_checked": len({c.probe_key for c in rows}),
        "statuses": dict(sorted(Counter(x["status"] for x in entries).items())),
        "healthy_entries": sum(x["status"] == "healthy" for x in entries),
        "existing_identity": sum(x["existing_identity"] for x in entries),
        "existing_url": sum(x["existing_url"] for x in entries),
        "healthy_new_identity": sum(x["status"] == "healthy" and not x["existing_identity"] for x in entries),
        "healthy_new_identity_and_name": sum(x["status"] == "healthy" and not x["existing_identity"] and not x["existing_name"] for x in entries),
        "entries": entries,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=Path(".cache/source-review/report.json"))
    args = parser.parse_args()
    root = Path.cwd()
    settings = load_settings(root / "config.json")
    # Bound total duration, rate and bytes; do not use production caches.
    settings = replace(settings, max_workers=12, timeout=7, link_attempts=1, check_segments=True)
    overrides = load_overrides(root / "overrides.json")
    excludes = load_excludes(root / "exclude.txt")
    baselines = {"main": parse((args.baseline / "playlist.m3u").read_text(encoding="utf-8")),
                 "india": parse((args.baseline / "indian/playlist.m3u").read_text(encoding="utf-8"))}
    if not all(baselines.values()):
        raise ValueError("Baseline playlists must both exist and be nonempty")
    report = {"sources": {}, "notes": ["This is a point-in-time HTTP/HLS check, not proof of sustained playback or redistribution rights.", "India is limited to source groups Movies and Music, excluding International groups.", "Identities and normalized names are heuristic; category and duplicate matches need review."]}
    for label, url in SOURCES.items():
        text = download(url)
        raw = parse(text)
        if label == "india":
            candidates = indian_films_music(raw)
        else:
            # Do not assign a blanket country: the German source includes other countries.
            candidates = prepare_channels(text, Source(url, allow_unknown_country=True), settings, overrides, excludes)
        safe = [c for c in candidates if exportable_channel(c)]
        results = check_candidates(safe, settings, {})
        data = summarize(safe, baselines["india" if label == "india" else "main"], results)
        data.update({"total_source_entries": len(raw), "selected_entries": len(candidates), "omitted_sensitive": len(candidates)-len(safe)})
        if label == "india":
            data["groups"] = dict(sorted(Counter(c.group for c in safe).items()))
        report["sources"][label] = data
        compact = {k:v for k,v in data.items() if k not in {"entries", "groups"}}
        # Only sanitized counts and names are exposed; never echo stream URLs or headers.
        print(f"::notice title=Candidate source {label}::{json.dumps(compact, ensure_ascii=False)}", flush=True)
        promising = [e for e in data["entries"] if e["status"] == "healthy" and not e["existing_identity"] and not e["existing_name"]]
        for group in range(0, min(len(promising), 100), 20):
            batch = [{"name":x["name"], "group":x["group"]} for x in promising[group:group+20]]
            message = json.dumps(public_data(batch), ensure_ascii=False).replace('%','%25').replace('\r','%0D').replace('\n','%0A')
            print(f"::notice title=Candidate {label} names {group//20+1}::{message}", flush=True)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(public_data(report), ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
