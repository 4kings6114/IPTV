"""One-off network diagnostic (workflow_dispatch only): probe candidate EPG
endpoints from a GitHub Actions runner and print what exists. Never part of
the normal build."""

import datetime
import gzip
import io
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126 Safari/537.36"}


def fetch(url, data=None, headers=None, timeout=25, max_bytes=3_000_000):
    hdrs = dict(UA)
    hdrs.update(headers or {})
    req = urllib.request.Request(url, data=data, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read(max_bytes)
            if r.headers.get("Content-Encoding", "").lower() == "gzip" or raw[:2] == b"\x1f\x8b":
                raw = gzip.decompress(raw)
            return r.status, raw.decode("utf-8", errors="replace")
    except urllib.error.HTTPError as e:
        return e.code, (e.read(2000).decode("utf-8", errors="replace") if e.fp else "")
    except Exception as e:  # noqa: BLE001
        return None, f"{type(e).__name__}: {e}"


def sepehr_probe():
    sys.path.insert(0, ".")
    from iptv_builder import sepehr_epg

    today = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    print("\n=== SEPEHR channel id probe (30..80) ===")
    for cid in range(30, 81):
        try:
            items = sepehr_epg._api_json(cid, today)
        except Exception as e:  # noqa: BLE001
            print(f"  id={cid}: ERROR {type(e).__name__}: {str(e)[:120]}")
            continue
        titles = [str(i.get("title"))[:40] for i in items[:4] if isinstance(i, dict)]
        if items:
            print(f"  id={cid}: {len(items)} items | {titles}")


def bbc_probe():
    print("\n=== BBC schedules probe ===")
    today = datetime.datetime.now(datetime.timezone.utc).date()
    for sid in ("p00fzl6g",):
        url = f"https://www.bbc.co.uk/schedules/{sid}/{today:%Y}/{today:%m}/{today:%d}"
        status, body = fetch(url)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            blocks = re.findall(r'<script[^>]*type=["\']application/ld\+json["\'][^>]*>(.*?)</script>', body, re.S)
            print("    json-ld blocks:", len(blocks))
    # BBC Persian TV page: does it link a schedule service id?
    for url in ("https://www.bbc.com/persian/tv", "https://www.bbc.com/persian"):
        status, body = fetch(url)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            ids = sorted(set(re.findall(r"/schedules/(p0[a-z0-9]+)", body)))
            print("    schedule ids on page:", ids[:10])
            names = sorted(set(re.findall(r"[Bb][Bb][Cc]\s+[Pp]ersian", body)))[:3]
            print("    persian mentions:", names)
    # direct guesses for the Persian TV schedule page
    for url in (
        f"https://www.bbc.co.uk/persian/tv/programmes/schedules/{today:%Y}/{today:%m}/{today:%d}",
        "https://www.bbc.com/persian/tv/programmes/schedules",
    ):
        status, body = fetch(url)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            blocks = re.findall(r'<script[^>]*type=["\']application/ld\+json["\'][^>]*>(.*?)</script>', body, re.S)
            print("    json-ld blocks:", len(blocks))


def farda_avang_probe():
    print("\n=== Radio Farda / Avang probes ===")
    for url in ("https://www.radiofarda.com/", "https://www.avangtv.com/"):
        status, body = fetch(url)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            links = sorted(set(re.findall(r'href="([^"]*(?:schedule|program|guide|epg)[^"]*)"', body, re.I)))
            print("    schedule-ish links:", links[:8])
    # sat.tv: does it carry BBC Persian / Radio Farda / Avang in any lineup?
    print("\n=== SAT.TV lineup scan (titles only) ===")
    today = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    lineups = [(2, n) for n in (53, 54, 55, 56, 57, 58)] + [(1, n) for n in (33, 35, 37, 39, 41, 43, 45, 47, 49)] + [(8, n) for n in (62, 64, 66)]
    targets = ("persian", "farda", "avang", "bbc")
    for sat, lineup in lineups:
        data = urllib.parse.urlencode({
            "dateFiltre": today, "hoursFiltre": "0", "satLineup": lineup,
            "satSatellite": sat, "userDateTime": "0", "userTimezone": "Europe/London",
        }).encode()
        status, body = fetch(
            "https://www.sat.tv/wp-content/themes/twentytwenty-child/ajax_chaines.php",
            data=data,
            headers={"Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                     "Cookie": "pll_language=en"},
            timeout=40, max_bytes=6_000_000,
        )
        if status != 200:
            print(f"  {sat}#{lineup} -> {status}")
            continue
        titles = re.findall(r"class='channel-title'[^>]*>([^<]*)<", body)
        hits = sorted({t.strip() for t in titles if any(p in t.casefold() for p in targets)})
        print(f"  {sat}#{lineup} -> {len(body)}B, {len(titles)} channels | hits: {hits}")


def coverage_probe():
    """Persian EPG coverage audit: what is missing and what Sepehr can serve.

    Fetches the project's own published report and playlist from Pages
    (reachable from runners), lists every Persian channel without EPG, then
    walks the full Sepehr /channels/tv census and checks which ids return
    real schedules (placeholder rows are flagged, never counted as real).
    """
    import json as _json

    sys.path.insert(0, ".")
    print("\n=== Persian EPG coverage audit ===")
    status, body = fetch("https://4kings6114.github.io/IPTV/build_report.json", max_bytes=30_000_000)
    if status != 200:
        print("  report fetch failed:", status, body[:200])
        return
    report = _json.loads(body)
    epg = report.get("epg", {}) if isinstance(report.get("epg"), dict) else {}
    print("  generated_at:", report.get("generated_at"))
    print("  persian:", epg.get("persian_covered"), "/", epg.get("persian_total"))
    guides = epg.get("guides", []) if isinstance(epg.get("guides"), list) else []
    print("  -- guides not fresh/cached-live or with 0 covered (persian-relevant hosts) --")
    for g in guides:
        if not isinstance(g, dict):
            continue
        url = str(g.get("url", ""))
        cov = g.get("coverage", {}) if isinstance(g.get("coverage"), dict) else {}
        flag = g.get("status") not in ("cached", "live") or not cov.get("covered")
        if flag and any(k in url for k in ("persiana", "IRIB", "iranintl", "sepehr", "telewebion", "voa", "farda", "4kings6114")):
            print(f"    {g.get('status')} | covered={cov.get('covered', 0)} ch={g.get('channels')} | {url[:110]}")
    groups, names = {}, {}
    catalog = report.get("channel_catalog", [])
    for row in catalog if isinstance(catalog, list) else []:
        if isinstance(row, dict):
            groups[row.get("identity", "")] = str(row.get("group", ""))
            names[row.get("identity", "")] = str(row.get("name", ""))

    def is_fa(identity):
        grp = groups.get(identity, "")
        return grp.startswith("فارسی") or grp == "اخبار - فارسی"

    missing = epg.get("missing_channels", []) if isinstance(epg.get("missing_channels"), list) else []
    fa_missing = [m for m in missing if isinstance(m, dict) and is_fa(str(m.get("identity", "")))]
    print(f"  -- Persian missing ({len(fa_missing)}) --")
    for m in sorted(fa_missing, key=lambda m: (groups.get(str(m.get("identity", "")), ""), str(m.get("id", "")))):
        print(
            f"    {groups.get(str(m.get('identity', '')), '')} | id={m.get('id', '')} | "
            f"target={m.get('target', '')} | {m.get('status', '')} | {str(m.get('name', ''))[:40]}"
        )
    fa_covered = [
        row for row in (catalog if isinstance(catalog, list) else [])
        if isinstance(row, dict) and is_fa(str(row.get("identity", ""))) and row.get("epg") == "covered"
    ]
    print(f"  -- Persian covered ({len(fa_covered)}) --")
    for row in fa_covered:
        print(f"    COV {row.get('identity', '')} | {str(row.get('name', ''))[:40]}")

    # identity -> current published tvg-id (including x-original rewrites).
    print("  -- published playlist tvg-ids for persian channels --")
    status, body = fetch("https://4kings6114.github.io/IPTV/playlist.m3u", max_bytes=10_000_000)
    if status == 200:
        from iptv_builder.m3u import parse as parse_m3u

        try:
            for channel in parse_m3u(body):
                if is_fa(channel.identity):
                    tvg = channel.attrs.get("tvg-id", "")
                    orig = channel.attrs.get("x-original-tvg-id", "")
                    print(f"    {channel.identity} | tvg-id={tvg} | orig={orig}")
        except Exception as e:  # noqa: BLE001
            print("    playlist parse failed:", type(e).__name__, e)
    else:
        print("  playlist fetch failed:", status)

    # Full Sepehr census + real-schedule check for every id.
    from concurrent.futures import ThreadPoolExecutor

    from iptv_builder import sepehr_epg

    print("  -- Sepehr /channels/tv census --")
    try:
        url = sepehr_epg.API_BASE + "/channels/tv"
        request = urllib.request.Request(url, headers={
            "Authorization": sepehr_epg._oauth_header("GET", url),
            "User-Agent": "okhttp/4.9.3",
        })
        with urllib.request.urlopen(request, timeout=25) as resp:
            data = _json.loads(resp.read(2_000_000).decode("utf-8", "replace"))
        rows = data.get("list") or data
        rows = rows if isinstance(rows, list) else []
        print("  total channels:", len(rows))
        for r in rows:
            if isinstance(r, dict):
                print(f"    id={r.get('id')} uid={r.get('uid')} name={r.get('name')}")
    except Exception as e:  # noqa: BLE001
        print("  census ERROR:", type(e).__name__, e)
        rows = []

    print("  -- Sepehr tvprogram today, per census id (R=real, P=placeholder, 0=empty) --")
    today = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    ids = [r.get("id") for r in rows if isinstance(r, dict) and isinstance(r.get("id"), int)]

    def check(cid):
        try:
            items = sepehr_epg._api_json(cid, today)
        except Exception as e:  # noqa: BLE001
            return cid, "ERR", [f"{type(e).__name__}"]
        titles = [str(i.get("title", ""))[:38] for i in items if isinstance(i, dict)]
        real = [t for t in titles if not re.fullmatch(r"[0-9: -]+", t)]
        kind = "R" if real else ("P" if titles else "0")
        return cid, kind, (real or titles)[:2]

    with ThreadPoolExecutor(max_workers=8) as pool:
        for cid, kind, sample in pool.map(check, ids):
            print(f"    id={cid} {kind} {sample}")


def evidence_probe():
    """Second-round evidence hunt: exact display-name matches in covered guides.

    For every Persian channel missing from EPG, look for *exact* (normalized)
    display-name matches in the project's own published guide and in the
    persiana/kgkaku feeds, and list per-id programme counts. Evidence only —
    nothing here writes an alias.
    """
    import json as _json

    sys.path.insert(0, ".")
    from iptv_builder import project_epg
    from iptv_builder.epg import guide_name_key

    print("\n=== Persian EPG evidence hunt ===")
    status, body = fetch("https://4kings6114.github.io/IPTV/build_report.json", max_bytes=30_000_000)
    if status != 200:
        print("  report fetch failed:", status)
        return
    report = _json.loads(body)
    epg = report.get("epg", {}) if isinstance(report.get("epg"), dict) else {}
    catalog = report.get("channel_catalog", []) if isinstance(report.get("channel_catalog"), list) else []
    groups = {r.get("identity", ""): str(r.get("group", "")) for r in catalog if isinstance(r, dict)}
    fa_ids = {i for i, g in groups.items() if g.startswith("فارسی") or g == "اخبار - فارسی"}
    missing = epg.get("missing_channels", []) if isinstance(epg.get("missing_channels"), list) else []
    fa_missing = [m for m in missing if isinstance(m, dict) and str(m.get("identity", "")) in fa_ids]
    print(f"  missing persian: {len(fa_missing)}")

    print("  -- guides with status not in (cached, live) --")
    for g in epg.get("guides", []) if isinstance(epg.get("guides"), list) else []:
        if isinstance(g, dict) and g.get("status") not in ("cached", "live"):
            print(f"    {g.get('status')} {g.get('error', '')} | {str(g.get('url', ''))[:100]}")

    print("  -- persian entries in report name_suggestions --")
    sugg = epg.get("name_suggestions", []) if isinstance(epg.get("name_suggestions"), list) else []
    hit = [s for s in sugg if isinstance(s, dict) and str(s.get("identity", "")) in fa_ids]
    print(f"  total suggestions: {len(sugg)}, persian: {len(hit)}")
    for s in hit:
        print(f"    {s.get('id', '')} | {s.get('name', '')} | candidates={s.get('candidates')}")

    # Published guide channel index: exact normalized display-name hits.
    print("  -- exact display-name hits in published guide.xml.gz --")
    import gzip as _gzip
    import tempfile as _tempfile

    with _tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "guide.xml.gz"
        try:
            project_epg.download("https://4kings6114.github.io/IPTV/epg/guide.xml.gz", path)
        except Exception as e:  # noqa: BLE001
            print("  guide download failed:", type(e).__name__, e)
            return
        try:
            from iptv_builder.epg import parse_xmltv_stream

            with _gzip.open(path, "rb") as stream:
                data = parse_xmltv_stream(stream, 512 * 1024 * 1024)
        except Exception as e:  # noqa: BLE001
            print("  guide parse failed:", type(e).__name__, e)
            return
    channels = data.get("channels", {})
    covered = {
        cid for cid, item in channels.items()
        if isinstance(item, dict) and item.get("count") and item.get("windows")
    }
    print(f"  guide channels: {len(channels)}, with programmes: {len(covered)}")
    name_index = {}
    for cid in covered:
        item = channels.get(cid) or {}
        for nm in item.get("names", []) if isinstance(item.get("names"), list) else []:
            key = guide_name_key(nm)
            if key:
                name_index.setdefault(key, set()).add(cid)
    for m in sorted(fa_missing, key=lambda m: str(m.get("id", ""))):
        nm = str(m.get("name", ""))
        base = nm.split("|")[0].strip()
        key = guide_name_key(base)
        cand = sorted(name_index.get(key, ()))
        if cand:
            print(f"    HIT {m.get('id', '')} | {base[:40]} -> {cand[:6]}")

    # persiana + kgkaku feeds: per-id programme counts.
    print("  -- persiana feeds per-id counts --")
    for url in (
        "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/persiana.xml.gz",
        "https://raw.githubusercontent.com/Nimd809/Persiana_epg/main/epg.xml.gz",
    ):
        with _tempfile.TemporaryDirectory() as tmp:
            p2 = Path(tmp) / "f"
            try:
                project_epg.download(url, p2)
                with _gzip.open(p2, "rb") as stream:
                    d2 = parse_xmltv_stream(stream, 256 * 1024 * 1024)
            except Exception as e:  # noqa: BLE001
                print(f"    {url[:70]} ERROR {type(e).__name__}")
                continue
        chans = d2.get("channels", {})
        print(f"    {url[:80]} -> {len(chans)} channels")
        for cid, item in sorted(chans.items()):
            if not isinstance(item, dict):
                continue
            nms = item.get("names", [])
            cnt = item.get("count", 0)
            print(f"      id={cid} count={cnt} names={nms[:2]}")
    print("  -- kgkaku declared ids --")
    with _tempfile.TemporaryDirectory() as tmp:
        p3 = Path(tmp) / "k"
        try:
            project_epg.download("https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml", p3)
            with open(p3, "rb") as raw:
                d3 = parse_xmltv_stream(raw, 64 * 1024 * 1024)
        except Exception as e:  # noqa: BLE001
            print("    kgkaku ERROR", type(e).__name__, e)
            d3 = {}
    chans = d3.get("channels", {})
    print(f"    channels: {len(chans)}")
    for cid, item in sorted(chans.items()):
        if isinstance(item, dict):
            print(f"      id={cid} count={item.get('count', 0)} names={item.get('names', [])[:1]}")


def sources_probe():
    """Third round: verify concrete candidate sources for missing Persian channels.

    1) backend.roya.tv schedule API (Roya Media Group, official) — does it
       carry the Persian/IR feed that playlist id RoyaTV.ir refers to?
    2) Country-code IR guides from the big XMLTV aggregators — if one exists
       it will use exact iptv-org ids like MihanTV.ir@SD.
    3) Quick look at rta.af and mazandaran.irib.ir official schedule pages.
    """
    import json as _json
    from collections import Counter

    print("\n=== Roya backend schedule API ===")
    for day in (0, 1, 2):
        url = f"https://backend.roya.tv/api/v01/channels/schedule-pagination?day_number={day}"
        status, body = fetch(url, max_bytes=3_000_000, headers={"Accept": "application/json", "Referer": "https://roya.tv/"})
        print(f"  day={day} -> {status}, {len(body)} bytes")
        if status != 200:
            print("    body head:", body[:150])
            continue
        try:
            data = _json.loads(body)
            days = data.get("data") or []
            for day_obj in days if isinstance(days, list) else []:
                date_str = day_obj.get("date")
                chans = day_obj.get("channel") or []
                print(f"    date={date_str} channels={len(chans)}")
                for ch in chans:
                    if not isinstance(ch, dict):
                        continue
                    progs = ch.get("programs") or []
                    titles = [str(p.get("name", ""))[:36] for p in progs[:3] if isinstance(p, dict)]
                    print(f"      ch id={ch.get('id')} title={ch.get('title')} progs={len(progs)} {titles}")
        except Exception as e:  # noqa: BLE001
            print("    parse error:", type(e).__name__, e)

    print("\n=== IR country guides from aggregators ===")
    sys.path.insert(0, ".")
    from iptv_builder import project_epg
    from iptv_builder.epg import parse_xmltv_stream

    candidates = (
        "https://epg.pw/xmltv/epg_IR.xml",
        "https://epgshare01.online/epgshare01/epg_ripper_IR1.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_IR2.xml.gz",
        "https://epg.lat/files/ir.xml.gz",
        "https://www.open-epg.com/files/iran.xml.gz",
        "https://iptv-epg.org/files/epg-ir.xml.gz",
    )
    import tempfile as _tempfile

    for url in candidates:
        with _tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "g"
            try:
                project_epg.download(url, path)
            except Exception as e:  # noqa: BLE001
                print(f"  {url} -> {type(e).__name__}: {str(e)[:80]}")
                continue
            try:
                raw = path.read_bytes()
                import gzip as _g

                if raw[:2] == b"\x1f\x8b":
                    raw = _g.decompress(raw)
                data = parse_xmltv_stream(io.BytesIO(raw), 256 * 1024 * 1024)
            except Exception as e:  # noqa: BLE001
                print(f"  {url} -> parse {type(e).__name__}")
                continue
        chans = data.get("channels", {})
        counts = Counter()
        for cid, item in chans.items():
            if isinstance(item, dict) and item.get("count"):
                counts[cid] = item["count"]
        irish = {cid: n for cid, n in counts.items() if cid.endswith(".ir") or "iran" in cid.lower()}
        print(f"  {url} -> {len(chans)} channels, {len(counts)} with programmes, {len(irish)} ir-ish")
        for cid, n in sorted(irish.items())[:130]:
            print(f"    {cid} count={n} names={chans[cid].get('names', [])[:1]}")

    print("\n=== rta.af schedule look ===")
    for url in ("https://rta.af/", "https://rta.af/schedule", "https://rta.af/programme-schedule"):
        status, body = fetch(url, max_bytes=800_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            links = sorted(set(re.findall(r'href="([^"]*(?:schedule|program|epg)[^"]*)"', body, re.I)))[:10]
            print("    links:", links)

    print("\n=== mazandaran.irib.ir schedule look ===")
    for url in ("http://mazandaran.irib.ir/", "http://mazandaran.irib.ir/program"):
        status, body = fetch(url, max_bytes=800_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            links = sorted(set(re.findall(r'href="([^"]*(?:schedule|program|epg)[^"]*)"', body, re.I)))[:10]
            print("    links:", links)


def countrysweep_probe():
    """Fourth round: sweep unused iptv-epg.org country guides for exact id hits.

    Downloads each candidate country guide that is NOT already wired into the
    build and greps every currently-missing Persian channel id (exact and
    case-insensitive). Evidence only.
    """
    import json as _json

    print("\n=== iptv-epg.org country sweep for missing persian ids ===")
    sys.path.insert(0, ".")
    from iptv_builder import project_epg
    from iptv_builder.epg import parse_xmltv_stream

    status, body = fetch("https://4kings6114.github.io/IPTV/build_report.json", max_bytes=30_000_000)
    if status != 200:
        print("  report fetch failed:", status)
        return
    report = _json.loads(body)
    epg = report.get("epg", {}) if isinstance(report.get("epg"), dict) else {}
    catalog = report.get("channel_catalog", []) if isinstance(report.get("channel_catalog"), list) else []
    groups = {r.get("identity", ""): str(r.get("group", "")) for r in catalog if isinstance(r, dict)}
    fa_ids = {i for i, g in groups.items() if g.startswith("فارسی") or g == "اخبار - فارسی"}
    missing = epg.get("missing_channels", []) if isinstance(epg.get("missing_channels"), list) else []
    fa_missing = {str(m.get("id", "")) for m in missing if isinstance(m, dict) and str(m.get("identity", "")) in fa_ids}
    print(f"  missing persian ids: {len(fa_missing)}")

    import tempfile as _tempfile

    for code in ("tr", "gb", "af", "fr", "ae", "de", "se", "nl", "pt", "ch", "be", "ie", "no", "sk", "cz", "au", "nz", "in", "pl", "dk", "ar", "cl", "co", "pe"):
        url = f"https://iptv-epg.org/files/epg-{code}.xml.gz"
        with _tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "g"
            try:
                project_epg.download(url, path)
                raw = path.read_bytes()
                if raw[:2] == b"\x1f\x8b":
                    import gzip as _g

                    raw = _g.decompress(raw)
                data = parse_xmltv_stream(io.BytesIO(raw), 256 * 1024 * 1024)
            except Exception as e:  # noqa: BLE001
                print(f"  epg-{code}: {type(e).__name__}")
                continue
        chans = data.get("channels", {})
        hits = []
        for cid, item in chans.items():
            if not (isinstance(item, dict) and item.get("count")):
                continue
            low = cid.lower()
            for m in fa_missing:
                if low == m.lower() or low == m.split("@")[0].lower():
                    hits.append((cid, m, item["count"], item.get("names", [])[:1]))
        print(f"  epg-{code}: {len(chans)} channels, hits={len(hits)}")
        for cid, m, n, nms in hits:
            print(f"    HIT {m} -> {cid} count={n} names={nms}")


def notice(line):
    """Emit a GitHub Actions workflow notice so results are readable through
    the check-runs annotations API (job log blobs are not reachable)."""
    line = str(line).replace("\r", " ").replace("\n", " ")
    print(f"::notice::{line}")
    print(line)


def deep_probe():
    print("\n=== BBC deep: roots, landings, json ===")
    today = datetime.datetime.now(datetime.timezone.utc).date()
    urls = (
        "https://www.bbc.co.uk/schedules",
        "https://www.bbc.co.uk/schedules/p00fzl9m",
        f"https://www.bbc.co.uk/schedules/p00fzl9m/{today:%Y}/{today:%m}/{today:%d}.json",
        "https://www.bbc.co.uk/schedules.json",
    )
    for url in urls:
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "(json/none)")
            ids = sorted(set(re.findall(r"/schedules/(p0[a-z0-9]+)", body)))
            print("    schedule ids:", ids[:25])
            if body.lstrip().startswith("{"):
                print("    json head:", body[:200].replace("\n", " "))

    print("\n=== BBC Persian TV page deep ===")
    status, body = fetch("https://www.bbc.com/persian/tv", max_bytes=1_500_000)
    print(f"  page -> {status}, {len(body)} bytes")
    if status == 200:
        hrefs = sorted(set(re.findall(r'href="([^"]+)"', body)))
        interesting = [h for h in hrefs if re.search(r"programme|program|tv|schedule", h, re.I)][:25]
        print("    interesting hrefs:", interesting)
        pids = sorted(set(re.findall(r"/(p0[0-9a-z]{6,})", body)))[:25]
        print("    pids:", pids)

    print("\n=== Radio Farda schedule pages ===")
    for url in ("https://www.radiofarda.com/schedule/", "https://www.radiofarda.com/schedule/radio.html",
                "https://www.radiofarda.com/schedule/tv.html", "https://www.radiofarda.com/tv"):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            hrefs = sorted(set(re.findall(r'href="([^"]*(?:schedule|program|tv)[^"]*)"', body, re.I)))[:15]
            print("    links:", hrefs)
            spans = re.findall(r"<script[^>]*type=[\"']application/ld\+json[\"'][^>]*>(.*?)</script>", body, re.S)
            print("    ld+json:", len(spans))
            # snippet around programme listing
            i = body.find("programme")
            if i > 0:
                print("    snippet:", body[max(0, i - 200):i + 400].replace("\n", " ")[:600])

    print("\n=== Avang site structure ===")
    status, body = fetch("https://www.avangtv.com/", max_bytes=1_500_000)
    if status == 200:
        hrefs = sorted(set(re.findall(r'href="([^"]+)"', body)))
        print("    all hrefs sample:", hrefs[:40])

    print("\n=== VOA Persian ===")
    for url in ("https://www.voanews.com/persian", "https://www.voanews.com/z/3521", "https://ir.voanews.com/"):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            hrefs = sorted(set(re.findall(r'href="([^"]*(?:schedule|program|tv|guide)[^"]*)"', body, re.I)))[:15]
            print("    links:", hrefs)

    print("\n=== Sepehr full-day titles for ids 41/54/55/62 ===")
    sys.path.insert(0, ".")
    from iptv_builder import sepehr_epg
    today_s = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    for cid in (41, 54, 55, 62):
        try:
            items = sepehr_epg._api_json(cid, today_s)
        except Exception as e:  # noqa: BLE001
            print(f"  id={cid}: ERROR {e}")
            continue
        titles = [str(i.get("title"))[:50] for i in items if isinstance(i, dict)]
        uniq = []
        for t_ in titles:
            if t_ not in uniq:
                uniq.append(t_)
        print(f"  id={cid}: {len(items)} items, {len(uniq)} unique")
        for t_ in uniq[:30]:
            print(f"    - {t_}")


def round3_probe():
    print("\n=== BBC root: service names + ids ===")
    status, body = fetch("https://www.bbc.co.uk/schedules", max_bytes=2_000_000)
    if status == 200:
        # لینک‌های /schedules/p0... با متن لینک (نام سرویس)
        pairs = re.findall(r'href="(/schedules/(p0[a-z0-9]+))"[^>]*>([^<]*)<', body)
        print("  service links with names:", len(pairs))
        seen = set()
        for path, sid, name in pairs:
            key = sid
            if key not in seen:
                seen.add(key)
                print(f"    {sid}: {name.strip()}")
        # هر اشاره‌ای به Persian در کل صفحه
        for m in re.finditer(r"[Pp]ersian", body):
            i = m.start()
            print("  PERSIAN CONTEXT:", body[max(0, i - 150):i + 150].replace("\n", " "))
            break
        ids = sorted(set(re.findall(r"/schedules/(p0[a-z0-9]+)", body)))
        print("  total unique ids:", len(ids))

    print("\n=== VOA Persian TV schedule structure ===")
    for url in ("https://ir.voanews.com/schedule/tv.html", "https://ir.voanews.com/programs/tv"):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            spans = re.findall("<script[^>]*type=.application/ld\\+json.[^>]*>(.*?)</script>", body, re.S)
            print("    ld+json blocks:", len(spans))
            i = body.find("live-now")
            if i > 0:
                print("    around live-now:", body[max(0, i - 400):i + 800].replace("\n", " ")[:1200])
            # لینک‌های schedule در صفحه
            hrefs = sorted(set(re.findall(r'href="([^"]*(?:schedule|program)[^"]*)"', body, re.I)))[:20]
            print("    links:", hrefs)

    print("\n=== Radio Farda TV schedule structure ===")
    today = datetime.datetime.now(datetime.timezone.utc).date()
    for url in (f"https://www.radiofarda.com/schedule/tv/97/{today:%Y}/{today:%-m}/{today:%-d}",
                "https://www.radiofarda.com/schedule/tv/97"):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            i = body.find("live-now")
            if i < 0:
                i = body.find("برنامه")
            if i > 0:
                print("    snippet:", body[max(0, i - 300):i + 1500].replace("\n", " ")[:1600])

    print("\n=== Sepehr channel-list endpoint guesses ===")
    sys.path.insert(0, ".")
    from iptv_builder import sepehr_epg
    for path in ("/tv/channels", "/channels", "/epg/channels", "/tvchannels", "/tv/channel/list",
                 "/epg/channel/list", "/tv/channels/list", "/channels/tv", "/tv"):
        try:
            url = sepehr_epg.API_BASE + path
            request = urllib.request.Request(url, headers={
                "Authorization": sepehr_epg._oauth_header("GET", url),
                "User-Agent": "okhttp/4.9.3",
            })
            with urllib.request.urlopen(request, timeout=15) as resp:
                raw = resp.read(2000).decode("utf-8", "replace")
            print(f"  {path} -> {resp.status} {raw[:180]}")
        except Exception as e:  # noqa: BLE001
            print(f"  {path} -> {type(e).__name__}: {str(e)[:100]}")

    print("\n=== Avang alternate domains ===")
    for url in ("https://www.avang.tv/", "https://avangtv.net/", "https://www.avangtv.org/", "https://avangtv.ir/"):
        status, body = fetch(url, max_bytes=400_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip()[:120] if m else "-")


def round4_probe():
    print("\n=== SEPEHR /channels/tv FULL LIST ===")
    sys.path.insert(0, ".")
    from iptv_builder import sepehr_epg
    try:
        url = sepehr_epg.API_BASE + "/channels/tv"
        request = urllib.request.Request(url, headers={
            "Authorization": sepehr_epg._oauth_header("GET", url),
            "User-Agent": "okhttp/4.9.3",
        })
        with urllib.request.urlopen(request, timeout=20) as resp:
            raw = resp.read(400_000).decode("utf-8", "replace")
        import json as _json
        data = _json.loads(raw)
        rows = data.get("list") or data
        print("  total channels:", len(rows))
        for r in rows:
            print(f"    id={r.get('id')} uid={r.get('uid')} name={r.get('name')}")
    except Exception as e:  # noqa: BLE001
        print(f"  ERROR {type(e).__name__}: {e}")

    print("\n=== VOA schedule page body (programme listing) ===")
    today = datetime.datetime.now(datetime.timezone.utc).date()
    for url in (f"https://ir.voanews.com/schedule/tv/86/{today:%Y}/{today:%-m}/{today:%-d}",
                "https://ir.voanews.com/schedule/tv/86"):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            times = re.findall(r"[0-9۰-۹]{1,2}:[0-9۰-۹]{2}", body)
            print("    time-like tokens:", len(times), times[:12])
            i = body.find("برنامه")
            # بدنهٔ اصلی را با حذف nav پیدا کن — دنبال الگوی ساعت:عنوان بگرد
            m2 = re.search(r".{400}[0-9۰-۹]{1,2}:[0-9۰-۹]{2}.{800}", body, re.S)
            if m2:
                print("    LISTING SNIPPET:", m2.group(0).replace("\n", " ").replace("\r", " ")[:1200])

    print("\n=== Farda schedule page body (programme listing) ===")
    for url in (f"https://www.radiofarda.com/schedule/tv/97/{today:%Y}/{today:%-m}/{today:%-d}",):
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  {url} -> {status}, {len(body)} bytes")
        if status == 200:
            m = re.search(r"<title[^>]*>([^<]*)", body)
            print("    title:", m.group(1).strip() if m else "-")
            times = re.findall(r"[0-9۰-۹]{1,2}:[0-9۰-۹]{2}", body)
            print("    time-like tokens:", len(times), times[:12])
            m2 = re.search(r".{400}[0-9۰-۹]{1,2}:[0-9۰-۹]{2}.{800}", body, re.S)
            if m2:
                print("    LISTING SNIPPET:", m2.group(0).replace("\n", " ").replace("\r", " ")[:1200])

    print("\n=== BBC root link markup sample + Persian search ===")
    status, body = fetch("https://www.bbc.co.uk/schedules", max_bytes=2_000_000)
    if status == 200:
        i = body.find("/schedules/p00fzl6h")
        print("    markup around first link:", body[max(0, i - 300):i + 300].replace("\n", " ").replace("\r", " "))
        n = len(re.findall(r"[Pp]ersian", body))
        print("    persian occurrences:", n)
        for m in re.finditer(r"[Pp]ersian", body):
            j = m.start()
            print("    CTX:", body[max(0, j - 200):j + 200].replace("\n", " "))
            break
        # متن لینک‌ها با الگوی spans تو در تو
        pairs = re.findall(r'href="/schedules/(p0[a-z0-9]+)"[^>]*>\s*(?:<[^>]*>\s*)*([^<]{2,60})\s*<', body)
        named = [(sid, name.strip()) for sid, name in pairs if name.strip()]
        print("    named services:", len(named))
        for sid, name in named:
            if re.search(r"persian|farsi|iran|arabic", name, re.I):
                print(f"    MATCH {sid}: {name}")


def round5_probe():
    today = datetime.datetime.now(datetime.timezone.utc).date()
    tomorrow = today + datetime.timedelta(days=1)

    print("\n=== VOA listing markup (around real times) ===")
    for label, d in (("today", today), ("tomorrow", tomorrow)):
        url = f"https://ir.voanews.com/schedule/tv/86/{d:%Y}/{d:%-m}/{d:%-d}"
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  [{label}] {url} -> {status}, {len(body)} bytes")
        if status != 200:
            continue
        # زمان‌های فارسی واقعی — بعد از analytics script بگرد (دومی)
        for m in re.finditer(r"[۰-۹]{2}:[۰-۹]{2}", body):
            i = m.start()
            ctx = body[max(0, i - 250):i + 600].replace("\n", " ").replace("\r", " ")
            if "analytics" in ctx or "dataLayer" in ctx:
                continue
            print("  CTX:", ctx[:900])
            break
        # همهٔ زمان‌های واقعی و عناوین
        times = [m.group(0) for m in re.finditer(r"[۰-۹]{2}:[۰-۹]{2}", body)]
        print("  all persian times:", times[:30])
        # نشانه‌های منطقهٔ زمانی
        for kw in ("تهران", "گرینویچ", "UTC", "وقت", "EST", "timezone"):
            for m in re.finditer(re.escape(kw), body):
                i = m.start()
                print(f"  TZ[{kw}]:", body[max(0, i - 120):i + 120].replace("\n", " ").replace("\r", " ")[:250])
                break

    print("\n=== Farda listing markup (around real times) ===")
    for label, d in (("today", today), ("tomorrow", tomorrow)):
        url = f"https://www.radiofarda.com/schedule/tv/97/{d:%Y}/{d:%-m}/{d:%-d}"
        status, body = fetch(url, max_bytes=1_500_000)
        print(f"  [{label}] {url} -> {status}, {len(body)} bytes")
        if status != 200:
            continue
        shown = 0
        for m in re.finditer(r"[۰-۹]{2}:[۰-۹]{2}", body):
            i = m.start()
            ctx = body[max(0, i - 300):i + 500].replace("\n", " ").replace("\r", " ")
            if "analytics" in ctx or "dataLayer" in ctx:
                continue
            print("  CTX:", ctx[:800])
            shown += 1
            if shown >= 2:
                break
        for kw in ("تهران", "گرینویچ", "UTC", "وقت"):
            for m in re.finditer(re.escape(kw), body):
                i = m.start()
                print(f"  TZ[{kw}]:", body[max(0, i - 120):i + 120].replace("\n", " ").replace("\r", " ")[:250])
                break

    print("\n=== BBC Persian programme page ===")
    status, body = fetch("https://www.bbc.com/persian/bbc_persian_tv/tv/n12t27kdf", max_bytes=1_500_000)
    print(f"  programme page -> {status}, {len(body)} bytes")
    if status == 200:
        m = re.search(r"<title[^>]*>([^<]*)", body)
        print("  title:", m.group(1).strip() if m else "-")
        for kw in ("schedule", "broadcast", "پخش", "schedules/p0"):
            hits = [m.start() for m in re.finditer(re.escape(kw), body, re.I)][:2]
            for i in hits:
                print(f"  [{kw}]:", body[max(0, i - 150):i + 250].replace("\n", " ").replace("\r", " ")[:400])


EASTASIA_COUNTRIES = ("kr", "tw", "th", "hk", "cn", "jp", "mn")


def eastasia_probe():
    """Verify candidate East Asia playlist sources and regional EPG guides."""
    print("== iptv-org country playlists ==")
    for cc in EASTASIA_COUNTRIES:
        url = f"https://iptv-org.github.io/iptv/countries/{cc}.m3u"
        status, body = fetch(url, max_bytes=4_000_000)
        if status == 200 and "#EXTINF" in body:
            count = body.count("#EXTINF")
            sample = re.findall(r"#EXTINF[^,]*,(.+)", body)[:4]
            print(f"{cc}: {status} channels={count} sample={sample}")
        else:
            print(f"{cc}: {status} body[:80]={body[:80]!r}")
    print("== epgshare01 ripper candidates ==")
    for suffix in ("KR1", "KR2", "JP1", "JP2", "TW1", "TW2", "HK1", "TH1", "CN1", "MN1"):
        url = f"https://epgshare01.online/epgshare01/epg_ripper_{suffix}.xml.gz"
        status, body = fetch(url, max_bytes=1_500_000)
        if status == 200:
            channels = body.count("<channel ")
            progs = body.count("<programme ")
            print(f"{suffix}: {status} channels~{channels} programmes~{progs}")
        else:
            print(f"{suffix}: {status} {body[:60]!r}")
    print("== iptv-epg.org country guides ==")
    for cc in EASTASIA_COUNTRIES:
        url = f"https://iptv-epg.org/files/epg-{cc}.xml.gz"
        status, body = fetch(url, max_bytes=3_000_000)
        if status == 200:
            channels = body.count("<channel ")
            ids = re.findall(r'<channel id="([^"]+)"', body)[:6]
            print(f"{cc}: {status} channels~{channels} ids={ids}")
        else:
            print(f"{cc}: {status} {body[:60]!r}")


def round6_probe():
    today = datetime.datetime.now(datetime.timezone.utc).date()
    print("\n=== VOA full schedule item markup ===")
    url = f"https://ir.voanews.com/schedule/tv/86/{today:%Y}/{today:%-m}/{today:%-d}"
    status, body = fetch(url, max_bytes=1_500_000)
    if status == 200:
        i = body.find("schedule__item-time")
        print("  VOA ITEM:", body[max(0, i - 300):i + 1600].replace("\n", " ").replace("\r", " ")[:1900])
        n = body.count("schedule__item-time")
        print("  item count:", n)
    print("\n=== Farda full schedule item markup ===")
    url = f"https://www.radiofarda.com/schedule/tv/97/{today:%Y}/{today:%-m}/{today:%-d}"
    status, body = fetch(url, max_bytes=1_500_000)
    if status == 200:
        i = body.find("schedule__item-time")
        print("  FARDA ITEM:", body[max(0, i - 300):i + 1600].replace("\n", " ").replace("\r", " ")[:1900])
        n = body.count("schedule__item-time")
        print("  item count:", n)
    print("\n=== BBC Persian live page (now/next?) ===")
    status, body = fetch("https://www.bbc.com/persian/watch/bbc_persian_tv/live", max_bytes=1_500_000)
    print(f"  live page -> {status}, {len(body)} bytes")
    if status == 200:
        for kw in ("on-air", "now", "next", "schedule", "live"):
            for m in re.finditer(re.escape(kw), body, re.I):
                i = m.start()
                ctx = body[max(0, i - 100):i + 200].replace("\n", " ").replace("\r", " ")
                if "css-" in ctx and "config" in ctx:
                    continue
                print(f"  [{kw}]:", ctx[:280])
                break


if __name__ == "__main__":
    # Collect every output line and emit them as a single workflow notice so
    # the results are readable through the check-runs annotations API (job log
    # blob storage is not reachable from the sandbox).
    import traceback

    lines = []
    _real_print = print

    def _print(*args, **kwargs):
        text = " ".join(str(a) for a in args)
        lines.append(text)
        _real_print(text)

    globals()["print"] = _print
    which = sys.argv[1] if len(sys.argv) > 1 else "all"
    try:
        if which == "all":
            sepehr_probe()
            coverage_probe()
            evidence_probe()
            sources_probe()
        if which == "sepehr":
            sources_probe()
            countrysweep_probe()
        if which == "sweep":
            countrysweep_probe()
        if which == "coverage":
            coverage_probe()
            evidence_probe()
        if which == "sources":
            sources_probe()
        if which in ("all", "bbc"):
            bbc_probe()
        if which in ("all", "farda"):
            farda_avang_probe()
        if which in ("all", "deep"):
            deep_probe()
        if which in ("all", "round3"):
            round3_probe()
        if which in ("all", "round4"):
            round4_probe()
        if which in ("all", "round5"):
            round5_probe()
        if which in ("all", "round6"):
            round6_probe()
        if which == "eastasia":
            eastasia_probe()
    except Exception:  # noqa: BLE001
        lines.append("PROBE CRASH: " + traceback.format_exc())
    finally:
        body = "\n".join(lines)
        # Write the full output into the GitHub Actions job summary; the run
        # page is public so the sandbox can read it without log-blob access.
        import os
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as fh:
                fh.write("```\n" + body + "\n```\n")
        out_path = os.environ.get("PROBE_OUT", "probe_results.md")
        with open(out_path, "w", encoding="utf-8") as fh:
            fh.write("# EPG probe results\n\n```\n" + body + "\n```\n")
        _real_print(body)


