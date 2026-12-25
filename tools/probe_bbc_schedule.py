"""Introspect the BBC Partners GraphQL schema and fetch the Persian TV day schedule.

Runs on a runner (full network). 1) introspects /graphql for the schedule query
fields, 2) calls SchedulesDetailDay (or the discovered equivalent) for
bbc_persian_tv on 2026-12-25, 3) saves everything to epg/bbc_schedule_probe.json.
"""

import json
from pathlib import Path

GQL = "https://wspartners.bbc.com/graphql"
OUT = Path("epg/bbc_schedule_probe.json")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"


def gql(payload: dict):
    import urllib.request

    req = urllib.request.Request(
        GQL,
        data=json.dumps(payload).encode(),
        headers={"Content-Type": "application/json", "User-Agent": UA},
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


def main() -> int:
    out: dict = {}
    # 1) introspection: query fields + their args
    intro = gql(
        {
            "query": "{__schema{queryType{fields{name args{name type{name kind ofType{name}}}}}}}"
        }
    )
    fields = (
        intro.get("data", {})
        .get("__schema", {})
        .get("queryType", {})
        .get("fields", [])
    )
    out["query_fields"] = [
        {
            "name": f["name"],
            "args": [
                {"name": a["name"], "type": a["type"]} for a in (f.get("args") or [])
            ],
        }
        for f in fields
    ]
    schedule_fields = [f for f in out["query_fields"] if "sched" in f["name"].lower()]
    out["schedule_fields"] = schedule_fields

    # 2) probe plausible calls for the Persian TV day schedule
    probes = {}
    candidates = [
        ("schedulesDay", {"channel": "bbc_persian_tv", "date": "2026-12-25"}),
        ("schedulesDetailDay", {"channel": "bbc_persian_tv", "date": "2026-12-25"}),
        ("scheduleDetailDay", {"channel": "bbc_persian_tv", "date": "2026-12-25"}),
    ]
    for name, variables in candidates:
        # build a query with the discovered arg names if present, else the guess
        args = schedule_fields[0]["args"] if schedule_fields else []
        argdecl = ",".join(f"${a['name']}:String" for a in args) if args else ""
        arguse = ",".join(f"{a['name']}:${a['name']}" for a in args) if args else ""
        q = (
            f"query({argdecl}){{{name}({arguse}){{__typename}}}}"
            if args
            else f"query{{{name}{{__typename}}}}"
        )
        try:
            probes[name] = gql({"operationName": name, "variables": variables, "query": q})
        except Exception as exc:  # noqa: BLE001 - probing
            probes[name] = f"error: {str(exc)[:200]}"
    out["call_probes"] = probes
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT, "| fields", len(fields), "| schedule_fields", len(schedule_fields))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
