"""Call the BBC Partners GraphQL dayBroadcasts query for the Persian TV schedule.

Runs on a runner (full network). Executes the discovered dayBroadcasts query for
bbc_persian_tv on 2026-12-25 (and 2026-12-26) and saves the JSON to
epg/bbc_schedule_probe.json so the scraper can be written against real data.
"""

import json
from pathlib import Path

GQL = "https://wspartners.bbc.com/graphql"
OUT = Path("epg/bbc_schedule_probe.json")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"
QUERY = """query($channel: String!, $date: String!) {
    dayBroadcasts(channel: $channel, date: $date) {
        lastModified
        broadcasts {
            url
            brand
            start
            end
            duration
            offAir
            isUpdated
            title
            text
        }
    }
}"""


def gql(variables: dict) -> dict:
    import urllib.request

    req = urllib.request.Request(
        GQL,
        data=json.dumps({"query": QUERY, "variables": variables}).encode(),
        headers={"Content-Type": "application/json", "User-Agent": UA},
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


def main() -> int:
    out: dict = {}
    for date in ("2026-12-25", "2026-12-26"):
        try:
            out[date] = gql({"channel": "bbc_persian_tv", "date": date})
        except Exception as exc:  # noqa: BLE001 - probing
            out[date] = {"error": str(exc)[:300]}
    # also try the id used in URLs vs possible alternatives
    for ch in ("bbc_persian_tv", "bbc_persian", "bbc_persian_radio"):
        try:
            out[f"ch_{ch}"] = gql({"channel": ch, "date": "2026-12-25"})
        except Exception as exc:  # noqa: BLE001 - probing
            out[f"ch_{ch}"] = {"error": str(exc)[:200]}
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
