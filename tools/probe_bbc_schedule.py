"""Find the GraphQL query that returns schedule broadcasts in the BBC Partners bundle.

Runs on a runner (full network). Prints the text of every GraphQL operation
whose body mentions 'broadcast', plus contexts around 'broadcasts' usages.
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
    ops = []
    for m in re.finditer(r"query\s*[({]", js):
        chunk = js[m.start() : m.start() + 3500]
        if "broadcast" in chunk.lower():
            ops.append(chunk)
        if len(ops) >= 6:
            break
    out["broadcast_ops"] = ops
    # every occurrence context of broadcasts (non-op)
    ctxs = []
    for m in re.finditer(r"broadcasts", js):
        s = max(0, m.start() - 400)
        ctxs.append(js[s : m.start() + 600])
        if len(ctxs) >= 15:
            break
    out["broadcasts_contexts"] = ctxs
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "| ops", len(ops), "| ctxs", len(ctxs))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
