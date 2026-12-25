"""Find the data API inside the BBC Partners SPA bundle.

Runs on a runner (full network). Downloads the wspartners JS bundle and greps
it for schedule API paths, then probes the discovered endpoints and prints a
compact report to epg/bbc_schedule_probe.json.
"""

import json
import re
from pathlib import Path

BUNDLE = "https://static.files.bbci.co.uk/wspartners/react/v1.1.46-dev.26/assets/index-KjoeVi3d.js"
OUT = Path("epg/bbc_schedule_probe.json")


def fetch(url: str) -> str:
    import urllib.request

    req = urllib.request.Request(
        url,
        headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"},
    )
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read().decode("utf-8", "replace")


def main() -> int:
    js = fetch(BUNDLE)
    out = {"bundle_bytes": len(js)}
    # every string literal containing schedule-ish or api-ish words
    lits = re.findall(r"[\"'`]([^\"'`\n]{3,200})[\"'`]", js)
    sched = [s for s in lits if re.search(r"schedul", s, re.I)]
    apis = [s for s in lits if re.search(r"/api|api\.|graphql|endpoint", s, re.I)]
    urls = [s for s in lits if re.search(r"^https?://", s)]
    out["schedule_literals"] = sorted(set(sched))[:80]
    out["api_literals"] = sorted(set(apis))[:80]
    out["url_literals"] = sorted(set(urls))[:120]
    # fetch( calls context
    fetch_ctx = []
    for m in re.finditer(r"fetch\(", js):
        s = max(0, m.start() - 200)
        fetch_ctx.append(js[s : m.start() + 300])
        if len(fetch_ctx) >= 25:
            break
    out["fetch_contexts"] = fetch_ctx
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "| bundle", len(js), "| sched", len(set(sched)), "| api", len(set(apis)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
