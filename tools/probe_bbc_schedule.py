"""Extract the GraphQL schedule queries from the BBC Partners SPA bundle.

Runs on a runner (full network). Finds the GraphQL query documents (names like
SchedulesDay / schedulesDay) inside the bundle, prints them, and tries the
/graphql endpoint with the discovered query for bbc_persian_tv on 2026-12-25.
"""

import json
import re
from pathlib import Path

BUNDLE = "https://static.files.bbci.co.uk/wspartners/react/v1.1.46-dev.26/assets/index-KjoeVi3d.js"
GQL = "https://wspartners.bbc.com/graphql"
OUT = Path("epg/bbc_schedule_probe.json")


def fetch(url: str, data: bytes | None = None, headers: dict | None = None) -> str:
    import urllib.request

    req = urllib.request.Request(
        url,
        data=data,
        headers=headers
        or {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"},
    )
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read().decode("utf-8", "replace")


def main() -> int:
    js = fetch(BUNDLE)
    out: dict = {}
    # GraphQL query/mutation documents embedded as template strings
    docs = re.findall(r"(?:query|mutation)\s+\w+\s*[({][^\"`]{0,3000}", js)
    sched_docs = [d for d in docs if re.search(r"schedul", d, re.I)]
    out["graphql_doc_count"] = len(docs)
    out["schedule_docs"] = [d[:2500] for d in sched_docs][:6]
    # also try to find operation names near schedules-day
    ops = sorted(set(re.findall(r"[A-Za-z]*[Ss]chedules?[A-Za-z]*", js)))
    out["operation_names"] = ops[:60]
    # try the GraphQL endpoint with a simple introspection-ish probe
    probes = {}
    for body in [
        {"query": "{__typename}"},
        {"operationName": "SchedulesDay", "variables": {}, "query": "query SchedulesDay{__typename}"},
    ]:
        try:
            resp = fetch(
                GQL,
                data=json.dumps(body).encode(),
                headers={
                    "Content-Type": "application/json",
                    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36",
                },
            )
            probes[json.dumps(body)[:80]] = resp[:500]
        except Exception as exc:  # noqa: BLE001 - probing
            probes[json.dumps(body)[:80]] = f"error: {str(exc)[:150]}"
    out["graphql_probes"] = probes
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "| docs", len(docs), "| sched_docs", len(sched_docs))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
