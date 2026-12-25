"""Dump the raw HTML structure of the BBC Partners Persian TV schedule page.

Runs on a runner (full network). Saves the raw HTML and a compact structural
outline (tag paths of schedule items) to epg/bbc_schedule_probe.json so the
bbc_persian_epg scraper can be written against the real markup.
"""

import json
import re
import sys
from pathlib import Path

URL = "https://wspartners.bbc.com/schedules/bbc_persian_tv/day/2026-12-25"
OUT = Path("epg/bbc_schedule_probe.json")


def main() -> int:
    import urllib.request

    req = urllib.request.Request(URL, headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"})
    with urllib.request.urlopen(req, timeout=60) as r:
        raw = r.read().decode("utf-8", "replace")
    print("html bytes:", len(raw))
    # outline: find repeated list items
    items = re.findall(r"<li[^>]*>.*?</li>", raw, re.S)
    out = {"url": URL, "bytes": len(raw), "li_count": len(items), "first_li": items[0][:2000] if items else "", "html_head": raw[:3000]}
    # also capture any JSON payload in scripts
    scripts = re.findall(r"<script[^>]*>(.*?)</script>", raw, re.S)
    out["script_sizes"] = [len(s) for s in scripts]
    out["script_snippets"] = [s[:400] for s in scripts if "GMT" in s or "schedule" in s.lower()][:3]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
