"""Optional sync with the iptv-org community database.

Fetches two small JSON documents from github.com/iptv-org/database through the
existing resource cache and network-safety layer:
- closed.json   -> ids of channels confirmed closed upstream, so a dead feed
                   can be removed immediately instead of waiting days
- channels.json -> official logo URLs, used only to enrich channels that have
                   no real logo (missing or project fallback artwork)
Everything is fail-open: a fetch/parse error leaves the playlist untouched.
"""

import json
from pathlib import Path

from .config import Settings
from .resources import fetch_resource

IPTV_ORG_BASE = "https://raw.githubusercontent.com/iptv-org/database/master/data"
CLOSED_URL = f"{IPTV_ORG_BASE}/closed.json"
CHANNELS_URL = f"{IPTV_ORG_BASE}/channels.json"
CLOSED_MAX_BYTES = 2 * 1024 * 1024
CHANNELS_MAX_BYTES = 12 * 1024 * 1024


def _parse_closed(body: bytes) -> dict:
    data = json.loads(body)
    if not isinstance(data, list):
        raise ValueError("iptv-org closed.json must be a list")
    ids = set()
    for item in data:
        if isinstance(item, dict):
            cid = str(item.get("id", "")).strip()
            if cid:
                ids.add(cid.casefold())
    return {"ids": sorted(ids)}


def _parse_channels(body: bytes) -> dict:
    data = json.loads(body)
    if not isinstance(data, list):
        raise ValueError("iptv-org channels.json must be a list")
    logos: dict[str, str] = {}
    for item in data:
        if not isinstance(item, dict):
            continue
        cid = str(item.get("id", "")).strip()
        logo = str(item.get("logo", "")).strip()
        if cid and logo.startswith("https://"):
            logos[cid.casefold()] = logo
    return {"logos": logos}


def sync_iptv_org(settings: Settings, cache_dir: Path) -> tuple[dict, set, dict]:
    """Fetch closed ids + official logos. Returns (report, closed_ids, logos).

    Never raises for network/parse problems: each document is optional and
    reported, and the caller treats empty results as "no changes".
    """
    report = {
        "enabled": bool(getattr(settings, "sync_iptv_org", False)),
        "fetched": [],
        "closed_removed": 0,
        "logos_added": 0,
    }
    if not report["enabled"]:
        return report, set(), {}
    closed_ids: set[str] = set()
    logos: dict[str, str] = {}
    try:
        closed_doc = fetch_resource(
            CLOSED_URL, "iptv-org-closed", settings, cache_dir, _parse_closed, CLOSED_MAX_BYTES
        )
        if isinstance(closed_doc, dict) and isinstance(closed_doc.get("ids"), list):
            closed_ids = {str(item) for item in closed_doc["ids"]}
            report["fetched"].append("closed")
    except Exception as exc:
        report["closed_error"] = str(exc)[:160]
    try:
        channels_doc = fetch_resource(
            CHANNELS_URL, "iptv-org-channels", settings, cache_dir, _parse_channels, CHANNELS_MAX_BYTES
        )
        if isinstance(channels_doc, dict) and isinstance(channels_doc.get("logos"), dict):
            logos = {str(k): str(v) for k, v in channels_doc["logos"].items()}
            report["fetched"].append("channels")
    except Exception as exc:
        report["channels_error"] = str(exc)[:160]
    return report, closed_ids, logos
