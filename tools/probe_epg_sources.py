"""Probe real EPG sources for uncovered channels, from a runner (full network).

Answers four questions that decide the next EPG work, and writes everything to
epg/source_probe.json so the parsers can be written against real payloads:

1. Why does the live Telewebion guide report 65 channels but 0 covered?
   (Builds the real XMLTV and classifies every requested id exactly the way
   ``validate_epg`` does, so the failing step is visible.)
2. Same for the live Sepehr guide.
3. Do the official schedule pages of Iran International and Manoto expose
   machine-readable programme data (HTML/JSON we can parse)?
4. Which playlist channels are still uncovered, and which of them are the
   important/watched ones?

Everything is best-effort per item; one failure never hides the rest.
"""

import json
import re
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

# The workflow runs this as `python tools/probe_epg_sources.py`, which puts
# tools/ (not the repo root) on sys.path — add the root so iptv_builder imports.
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

OUT = Path("epg/source_probe.json")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"
REPORT_URL = "https://4kings6114.github.io/IPTV/build_report.json"
TODAY = datetime.now(timezone.utc).strftime("%Y-%m-%d")


def _get(url, headers=None, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.status, dict(r.headers), r.read().decode("utf-8", errors="replace")


def _post(url, payload, headers=None, timeout=60):
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"User-Agent": UA, "Content-Type": "application/json", **(headers or {})},
    )
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.status, r.read().decode("utf-8", errors="replace")


def probe_live_guides(now):
    """Run the real live builders and classify every id like validate_epg does."""
    from iptv_builder import epg as epg_mod
    from iptv_builder import sepehr_epg, telewebion_epg

    result = {}
    wanted = set(telewebion_epg.TELEWEBION_IRIB_ALIASES.values())
    aliases = telewebion_epg.TELEWEBION_IRIB_ALIASES
    for label, module, builder_name in (
        ("telewebion", telewebion_epg, "xmltv"),
        ("sepehr", sepehr_epg, "xmltv"),
    ):
        entry = {}
        try:
            data = getattr(module, builder_name)(wanted, now, aliases)
            xml = data.decode("utf-8", errors="replace")
            entry["bytes"] = len(data)
            entry["first_400"] = xml[:400]
            parsed = epg_mod.parse_xmltv(data)
            records = parsed.get("channels", {})
            entry["channels"] = len(records)
            entry["invalid_programmes"] = parsed.get("invalid_programmes", 0)
            entry["orphan_programmes"] = parsed.get("orphan_programmes", 0)
            coverage = {
                key: epg_mod._coverage(item, now, 24)
                for key, item in records.items()
                if isinstance(item, dict)
            }
            hist = {}
            for status in coverage.values():
                hist[status] = hist.get(status, 0) + 1
            entry["coverage_histogram"] = hist
            entry["covered_ids"] = sorted(k for k, v in coverage.items() if v == "covered")[:80]
            entry["not_covered_sample"] = sorted(
                (k, v) for k, v in coverage.items() if v != "covered"
            )[:40]
            # Ids we asked for that the guide never emitted at all.
            emitted = set(records)
            entry["wanted_missing_from_guide"] = sorted(
                i for i in wanted if i not in emitted and i.casefold() not in {e.casefold() for e in emitted}
            )[:80]
            # A couple of raw windows for diagnosis.
            sample = {}
            for key in list(records)[:3]:
                sample[key] = records[key]
            entry["sample_records"] = sample
        except Exception as exc:  # noqa: BLE001 - probe must keep going
            entry["error"] = f"{type(exc).__name__}: {exc}"
        result[label] = entry
    return result


def probe_schedule_pages(now):
    out = {}
    pages = {
        "iranintl_tvschedule": "https://www.iranintl.com/tvschedule",
        "iranintl_live": "https://www.iranintl.com/live",
        "manoto_dayschedule": f"https://www.manototv.com/dayschedule?day={TODAY}",
        "manoto_schedule": "https://www.manototv.com/schedule",
        "manoto_apex": "https://manototv.com/schedule",
        "manoto_http": "http://www.manototv.com/schedule",
        "persiana_home": "https://www.persianagroup.tv/",
        "persiana_schedule_guess": "https://www.persianagroup.tv/schedule",
    }
    for name, url in pages.items():
        entry = {"url": url}
        try:
            status, headers, body = _get(url)
            entry["status"] = status
            entry["content_type"] = headers.get("Content-Type", "")
            entry["bytes"] = len(body)
            entry["first_1500"] = body[:1500]
            # Machine-readable hooks worth looking for.
            entry["json_scripts"] = re.findall(
                r'<script[^>]*type="application/(?:ld\+)?json"[^>]*>(.{0,400})', body
            )[:5]
            entry["next_data"] = "__NEXT_DATA__" in body
            entry["has_day_word"] = body.count("day") + body.count("schedule")
            entry["time_like"] = re.findall(r"\d{2}:\d{2}", body)[:12]
            entry["persian_titles"] = re.findall(r"###\s*([^\n]{2,60})", body)[:12]
        except Exception as exc:  # noqa: BLE001
            entry["error"] = f"{type(exc).__name__}: {exc}"
        out[name] = entry
    return out


def probe_uncovered(now):
    try:
        status, _h, body = _get(REPORT_URL, timeout=180)
        report = json.loads(body)
    except Exception as exc:  # noqa: BLE001
        return {"error": f"{type(exc).__name__}: {exc}"}
    try:
        if not isinstance(report, dict):
            return {"error": "report is not an object", "type": type(report).__name__}
        raw_catalog = report.get("channel_catalog")
        rows = [r for r in raw_catalog if isinstance(r, dict)] if isinstance(raw_catalog, list) else []
        if not rows:
            # Unknown shape: keep the top-level keys so the next run can adapt.
            return {
                "error": "no channel_catalog list",
                "top_level_keys": sorted(str(k) for k in report)[:60],
                "epg_section": report.get("epg"),
            }
        def row_epg(r):
            for key in ("epg", "epg_status", "guide"):
                if key in r:
                    return str(r.get(key))
            return ""
        uncovered = [r for r in rows if row_epg(r) != "covered"]
        fa_uncovered = [
            r for r in uncovered
            if "فارسی" in str(r.get("group", "")) or str(r.get("group")) == "اخبار - فارسی"
        ]
        prov_uncovered = [r for r in fa_uncovered if str(r.get("group")) == "فارسی - استانی و محلی"]
        persiana = [r for r in rows if "Persiana" in str(r.get("name", ""))]
        irib = [
            r for r in rows
            if str(r.get("name", "")).startswith(
                ("IRIB", "Tehran", "Yazd", "Sahand", "Fars", "Isfahan", "Kerman", "Zagros")
            )
        ]
        epg_section = report.get("epg") if isinstance(report.get("epg"), dict) else {}
        return {
            "report_generated_at": report.get("generated_at"),
            "catalog_row_keys": sorted(rows[0].keys())[:30] if rows else [],
            "total": len(rows),
            "uncovered_total": len(uncovered),
            "uncovered_histogram": {
                st: sum(1 for r in uncovered if row_epg(r) == st)
                for st in sorted({row_epg(r) for r in uncovered})
            },
            "uncovered_persian": [
                {"name": r.get("name"), "group": r.get("group"), "epg": row_epg(r)}
                for r in fa_uncovered
            ],
            "uncovered_provincial_count": len(prov_uncovered),
            "uncovered_sample": [
                {"name": r.get("name"), "group": r.get("group"), "epg": row_epg(r)}
                for r in uncovered[:40]
            ],
            "persiana_status": [{"name": r.get("name"), "epg": row_epg(r)} for r in persiana],
            "irib_status_sample": [{"name": r.get("name"), "epg": row_epg(r)} for r in irib[:40]],
            "important_coverage": epg_section.get("important_coverage"),
            "epg_section_keys": sorted(str(k) for k in epg_section)[:40],
        }
    except Exception as exc:  # noqa: BLE001
        return {"error": f"{type(exc).__name__}: {exc}", "report_type": type(report).__name__}



def _segments(body, needle, before=1000, after=1600, count=2):
    """HTML windows around the first occurrences of ``needle``."""
    out = []
    start = 0
    while len(out) < count:
        idx = body.find(needle, start)
        if idx < 0:
            break
        out.append(body[max(0, idx - before): idx + after])
        start = idx + len(needle)
    return out


def _page_probe(url):
    entry = {"url": url}
    try:
        status, headers, body = _get(url)
        entry["status"] = status
        entry["content_type"] = headers.get("Content-Type", "")
        entry["bytes"] = len(body)
        return entry, body
    except Exception as exc:  # noqa: BLE001
        entry["error"] = f"{type(exc).__name__}: {exc}"
        return entry, ""


def probe_intl_pages(now):
    """HTML structure of the Iran International / Afghanistan Intl schedules.

    Both broadcasters publish the same styled day grid (Tehran/Kabul and
    London clock times, programme title, duration). We need the raw markup
    windows to write a parser against the real thing, plus any JSON-ish
    title payloads the RSC streaming format embeds.
    """
    out = {}
    pages = {
        "iranintl_tvschedule": "https://www.iranintl.com/tvschedule",
        "afintl_tvschedule": "https://www.afintl.com/tvschedule",
        "afintl_live": "https://www.afintl.com/live",
    }
    for name, url in pages.items():
        entry, body = _page_probe(url)
        if body:
            entry["rsc_pushes"] = body.count("self.__next_f.push")
            entry["duration_hits"] = len(re.findall(r"\d{2}:\d{2}h", body))
            entry["heading_segments"] = _segments(body, "جدول پخش", count=1)
            entry["title_segments"] = _segments(body, "پوشش ویژه خبری", count=1) or _segments(
                body, "مدار", count=1
            )
            m = re.search(r"\d{2}:\d{2}h", body)
            if m:
                entry["duration_segment"] = body[max(0, m.start() - 1000): m.start() + 1600]
            entry["json_titles"] = re.findall(r'"(?:title|name)"\s*:\s*"([^"]{2,60})"', body)[:20]
            entry["hrefs_sample"] = re.findall(r'href="([^"]{1,120})"', body)[:25]
        out[name] = entry
    return out


def probe_persiana(now):
    """Official Persiana site + API shapes for the channels with no EPG."""
    out = {}
    # Homepage(s): collect schedule/channel links the site itself advertises.
    for name, url in (
        ("apex_home", "https://persianagroup.tv/"),
        ("apex_home_fa", "https://persianagroup.tv/?lang=fa"),
    ):
        entry, body = _page_probe(url)
        if body:
            hrefs = re.findall(r'href="([^"]{1,160})"', body)
            entry["interesting_hrefs"] = [
                h for h in hrefs
                if any(k in h.lower() for k in ("sched", "channel", "guide", "epg", "program"))
            ][:40]
            entry["all_hrefs_sample"] = hrefs[:25]
            entry["api_refs"] = sorted(
                set(re.findall(r"https?://[A-Za-z0-9.-]*api[A-Za-z0-9./_-]*", body))
            )[:15]
            entry["first_800"] = body[:800]
        out[name] = entry
    # API guesses: the community feeds read persianagroup.com/api/v1/home;
    # check what it returns today and whether the new .tv host mirrors it.
    for name, url in (
        ("api_com_home", "https://persianagroup.com/api/v1/home"),
        ("api_tv_home", "https://persianagroup.tv/api/v1/home"),
        ("api_tv_channels", "https://persianagroup.tv/api/v1/channels"),
    ):
        entry, body = _page_probe(url)
        if body:
            entry["first_2500"] = body[:2500]
            try:
                payload = json.loads(body)
                if isinstance(payload, dict):
                    entry["top_keys"] = sorted(str(k) for k in payload)[:30]
                elif isinstance(payload, list):
                    entry["list_len"] = len(payload)
                    entry["list_sample"] = payload[:3]
            except Exception as exc:  # noqa: BLE001
                entry["json_error"] = f"{type(exc).__name__}: {exc}"
        out[name] = entry
    return out



_TARGET_SLUGS = (
    "iranian", "nostalgia", "folk", "rap", "setmix", "fight",
    "travel", "podcast", "voyage", "china", "turkiye", "cinema",
)


def _compact_programme(item):
    if not isinstance(item, dict):
        return item
    keep = {}
    for key in ("channel", "time", "startsAt", "endsAt", "title", "programId"):
        if key in item:
            keep[key] = item[key]
    keep["_keys"] = sorted(item.keys())[:30]
    return keep


def probe_persiana_epg(now):
    """Structure of the official Persiana home payload and channel census.

    The community Persiana feeds declare several channels (iranian, nostalgia,
    folk, rap, setmix, fight, travel, podcast, voyage, china) but carry zero
    programmes for them. This probe reports exactly which channel slugs the
    official ``/api/v1/home`` payload carries programmes for, and the item
    shape, so a first-party builder can be written against real data.
    """
    out = {}
    _status, _h, body = _get("https://persianagroup.com/api/v1/home", timeout=120)
    home = json.loads(body)
    if isinstance(home, dict):
        out["builtAt"] = home.get("builtAt")
        out["date"] = home.get("date")
        out["stale"] = home.get("stale")
        channels = home.get("channels")
        if isinstance(channels, list):
            out["home_channels_len"] = len(channels)
            out["home_channels_sample"] = channels[:2]
        elif isinstance(channels, dict):
            out["home_channels_keys"] = sorted(str(k) for k in channels)[:60]
        epg = home.get("epg")
        if isinstance(epg, dict):
            counts = {}
            samples = {}
            for slug, items in epg.items():
                counts[str(slug)] = len(items) if isinstance(items, list) else type(items).__name__
                if (
                    isinstance(items, list)
                    and items
                    and any(t in str(slug).lower() for t in _TARGET_SLUGS)
                ):
                    samples[str(slug)] = _compact_programme(items[0])
            out["home_epg_counts"] = counts
            out["home_epg_target_samples"] = samples
        elif isinstance(epg, list):
            out["home_epg_len"] = len(epg)
            out["home_epg_sample"] = _compact_programme(epg[0]) if epg else None
        for field in ("programs", "livePrograms", "tonight", "coming"):
            value = home.get(field)
            if isinstance(value, list):
                out[f"home_{field}_len"] = len(value)
                out[f"home_{field}_sample"] = _compact_programme(value[0]) if value else None
    _status, _h, body = _get("https://persianagroup.tv/api/v1/channels", timeout=120)
    census = json.loads(body)
    rows = census.get("channels") if isinstance(census, dict) else census
    if isinstance(rows, list):
        out["census"] = [
            {
                "id": r.get("id"),
                "name": r.get("name"),
                "name_fa": r.get("name_fa"),
                "xcast_slug": r.get("xcast_slug"),
                "requires_plus": r.get("requires_plus"),
            }
            for r in rows
            if isinstance(r, dict)
        ]
    return out


def main() -> int:
    now = datetime.now(timezone.utc)
    out = {"probed_at": now.isoformat(), "today": TODAY}
    for name, fn in (
        ("live_guides", probe_live_guides),
        ("schedule_pages", probe_schedule_pages),
        ("intl_pages", probe_intl_pages),
        ("persiana", probe_persiana),
        ("persiana_epg", probe_persiana_epg),
        ("uncovered", probe_uncovered),
    ):
        try:
            out[name] = fn(now)
        except Exception as exc:  # noqa: BLE001 - one probe must not kill the rest
            out[name] = {"error": f"{type(exc).__name__}: {exc}"}
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=2, default=str) + "\n", encoding="utf-8")
    print("wrote", OUT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
