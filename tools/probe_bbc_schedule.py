"""Extract the GraphQL schedule query text around SchedulesDetailDay in the bundle.

Runs on a runner (full network). Prints +-1500 chars around every occurrence of
SchedulesDetailDay / schedules-day in the wspartners bundle, plus any .gql-like
operation text found near 'query ' keywords mentioning schedule.
"""

import json
import re
from pathlib import Path

BUNDLE = "https://static.files.bbci.co.uk/wspartners/react/v1.1.46-dev.26/assets/index-KjoeVi3d.js"
OUT = Path("epg/bbc_schedule_probe.json")


def fetch(url: str) -> str:
    import urllib.request

    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read().decode("utf-8", "replace")


def main() -> int:
    js = fetch(BUNDLE)
    out: dict = {}
    windows = []
    for kw in ("SchedulesDetailDay", "schedules-day", "SchedulesDay", "scheduleDetail"):
        for m in re.finditer(re.escape(kw), js):
            s = max(0, m.start() - 1500)
            windows.append({"kw": kw, "context": js[s : m.start() + 1500]})
            if len(windows) >= 12:
                break
    out["keyword_windows"] = windows
    # operation texts: find 'query X(' or 'query X {' substrings containing schedule words
    ops = []
    for m in re.finditer(r"query\s+[A-Za-z0-9_]*\s*[({]", js):
        chunk = js[m.start() : m.start() + 2500]
        if re.search(r"schedul|episode|brand|channel", chunk, re.I):
            ops.append(chunk)
        if len(ops) >= 8:
            break
    out["operation_texts"] = ops
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "| windows", len(windows), "| ops", len(ops))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
