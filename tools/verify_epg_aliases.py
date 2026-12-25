"""Verify alias coverage and explain EPG totals from the published build report.

Runs on a runner (full network). Reads the published build_report.json and
reports: (1) the EPG status of every channel whose tvg-id is one of the newly
added aliases, (2) the catalogue-wide epg status histogram, (3) covered counts
per group, so before/after totals can be explained exactly.
"""

import json
from pathlib import Path

REPORT_URL = "https://4kings6114.github.io/IPTV/build_report.json"
OUT = Path("epg/alias_verify.json")
ALIAS_TARGETS = [
    "Payam.TV.ae",
    "Al.Mahdi.TV.ae",
    "RTLZWEI.de",
    "LoveNature.ca@Czechia",
    "5f4d86f519358a00072b978e",
    "FailArmy.us",
    "ThePetCollective.us",
    "TheAsylum.us@US",
    "NOW.70s.uk",
    "NOW.80s.uk",
    "NowRock.uk",
    "BBCPersian.uk@SD",
]


def main() -> int:
    import urllib.request

    req = urllib.request.Request(REPORT_URL, headers={"User-Agent": "IPTV-alias-verify"})
    with urllib.request.urlopen(req, timeout=180) as r:
        report = json.load(r)
    out: dict = {"report_generated_at": report.get("generated_at", "")}
    # 1) status of alias-target channels in the catalogue
    targets = []
    for row in report.get("channel_catalog", []):
        if not isinstance(row, dict):
            continue
        tvg = str(row.get("tvg_id") or row.get("id") or "")
        if tvg in ALIAS_TARGETS or str(row.get("name", "")).startswith(("Payam", "Al-Mahdi", "BBC Persian", "RTL Zwei", "90s Throwback", "FailArmy", "The Pet Collective", "The Asylum", "Now 70s", "Now 80s", "NOW Rock", "Love Nature")):
            targets.append({k: row.get(k) for k in ("name", "group", "epg", "tvg_id", "id", "programmes")})
    out["alias_targets"] = targets
    # 2) catalogue epg histogram + covered per group
    hist: dict = {}
    groups: dict = {}
    for row in report.get("channel_catalog", []):
        if not isinstance(row, dict):
            continue
        st = str(row.get("epg"))
        hist[st] = hist.get(st, 0) + 1
        g = str(row.get("group", ""))
        groups.setdefault(g, {}).setdefault(st, 0)
        groups[g][st] += 1
    out["catalogue_epg_histogram"] = hist
    out["covered_per_group"] = {g: v.get("covered", 0) for g, v in groups.items()}
    out["catalogue_size"] = len(report.get("channel_catalog", []))
    out["report_epg"] = {k: v for k, v in (report.get("epg") or {}).items() if k in ("covered", "missing", "persian_covered", "persian_total", "name_matched", "important_coverage", "important_persian_coverage")}
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
