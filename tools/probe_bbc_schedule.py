"""Dump the BBC Partners Persian schedule page and discover its data API.

Runs on a runner (full network). Saves the raw HTML and probes a few likely
JSON API endpoints for the schedule so the bbc_persian_epg scraper can fetch
structured data instead of rendering the SPA.
"""

import json
import re
from pathlib import Path

URL = "https://wspartners.bbc.com/schedules/bbc_persian_tv/day/2026-12-25"
OUT = Path("epg/bbc_schedule_probe.json")
API_CANDIDATES = [
    "https://wspartners.bbc.com/api/schedules/bbc_persian_tv/day/2026-12-25",
    "https://wspartners.bbc.com/api/schedule/bbc_persian_tv/day/2026-12-25",
    "https://wspartners.bbc.com/schedules/bbc_persian_tv/day/2026-12-25.json",
    "https://wspartners.bbc.com/api/schedules/bbc_persian_tv/day/2026-12-25.json",
]


def fetch(url: str) -> str:
    import urllib.request

    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36",
            "Accept": "application/json,text/html",
        },
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8", "replace")


def main() -> int:
    raw = fetch(URL)
    scripts = re.findall(r"<script[^>]*>(.*?)</script>", raw, re.S)
    api_results = {}
    for url in API_CANDIDATES:
        try:
            body = fetch(url)
            api_results[url] = {"ok": True, "bytes": len(body), "head": body[:600]}
        except Exception as exc:  # noqa: BLE001 - probing
            api_results[url] = {"ok": False, "error": str(exc)[:120]}
    # find API hints inside scripts and asset names
    hints = re.findall(r"https?://[^\"'\\ ]*api[^\"'\\ ]*", raw)[:20]
    bundles = re.findall(r"static\.files\.bbci\.co\.uk[^\"'\\ ]+\.js", raw)[:10]
    out = {
        "url": URL,
        "bytes": len(raw),
        "scripts": [s[:800] for s in scripts],
        "api_hints": hints,
        "bundles": bundles,
        "api_results": api_results,
        "html_full": raw,
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "bytes:", len(raw))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
