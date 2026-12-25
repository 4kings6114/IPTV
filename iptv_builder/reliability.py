"""Bounded daily observations, not a claim of continuous uptime."""

import math
from datetime import datetime, timedelta, timezone


def daily_observation(old: dict, checked_at: str, healthy: bool, days: int = 30) -> list[dict]:
    try:
        now = datetime.fromisoformat(checked_at)
        if now.tzinfo is None:
            return []
        today = now.astimezone(timezone.utc).date()
    except (TypeError, ValueError):
        return []
    records = {}
    for item in old.get("daily", []) if isinstance(old.get("daily"), list) else []:
        try:
            day = datetime.strptime(item["date"], "%Y-%m-%d").date()
            ok, failed = item["ok"], item["failed"]
            if (
                today - timedelta(days=days - 1) <= day <= today
                and all(type(value) is int and 0 <= value <= 24 for value in (ok, failed))
                and 0 < ok + failed <= 24
            ):
                records[day.isoformat()] = {"date": day.isoformat(), "ok": ok, "failed": failed}
        except (KeyError, TypeError, ValueError):
            continue
    # Replayed/cached observations cannot increase confidence or daily totals.
    try:
        previous_time = datetime.fromisoformat(old.get("checked_at", ""))
        if previous_time.tzinfo is not None and previous_time >= now:
            return [records[key] for key in sorted(records)]
    except (TypeError, ValueError):
        pass
    item = records.setdefault(today.isoformat(), {"date": today.isoformat(), "ok": 0, "failed": 0})
    if item["ok"] + item["failed"] < 24:
        item["ok" if healthy else "failed"] += 1
    return [records[key] for key in sorted(records)]


def reliability(record: dict, now: str | None = None, days: int = 30) -> dict:
    try:
        stamp = datetime.fromisoformat(now) if now else datetime.now(timezone.utc)
        today = stamp.astimezone(timezone.utc).date()
    except (TypeError, ValueError):
        today = datetime.now(timezone.utc).date()
    good, weight, observations, observed_days = 1.0, 2.0, 0, 0
    seen_days = set()
    for item in (
        record.get("daily", [])
        if isinstance(record, dict) and isinstance(record.get("daily"), list)
        else []
    ):
        try:
            age = (today - datetime.strptime(item["date"], "%Y-%m-%d").date()).days
            ok, failed = item["ok"], item["failed"]
            if (
                not 0 <= age < days
                or not all(type(value) is int and 0 <= value <= 24 for value in (ok, failed))
                or not 0 < ok + failed <= 24
            ):
                continue
            if item["date"] in seen_days:
                continue
            seen_days.add(item["date"])
            importance = math.exp(-age * math.log(2) / 7)
            good += importance * ok / (ok + failed)
            weight += importance
            observations += ok + failed
            observed_days += 1
        except (KeyError, TypeError, ValueError):
            continue
    return {
        "score": round(100 * good / weight),
        "observed_days": observed_days,
        "observations": observations,
        "window_days": days,
    }


def uptime(record: dict, now: str | None = None, days: int = 30) -> dict:
    """Raw observed success ratio for one link (bounded daily buckets).

    Unlike `reliability()` there is no neutral prior or decay: this is the
    plain percentage of healthy checks among observations that actually
    happened in the window, and it stays `None` until anything was observed.
    """
    try:
        stamp = datetime.fromisoformat(now) if now else datetime.now(timezone.utc)
        today = stamp.astimezone(timezone.utc).date()
    except (TypeError, ValueError):
        today = datetime.now(timezone.utc).date()
    ok_total = total = observed_days = 0
    seen_days: set[str] = set()
    for item in (
        record.get("daily", [])
        if isinstance(record, dict) and isinstance(record.get("daily"), list)
        else []
    ):
        try:
            date_key = str(item.get("date", ""))
            age = (today - datetime.strptime(date_key, "%Y-%m-%d").date()).days
            ok, failed = item.get("ok"), item.get("failed")
            if (
                not 0 <= age < days
                or not all(type(value) is int and 0 <= value <= 24 for value in (ok, failed))
                or not 0 < ok + failed <= 24
                or date_key in seen_days
            ):
                continue
            seen_days.add(date_key)
            ok_total += ok
            total += ok + failed
            observed_days += 1
        except (KeyError, TypeError, ValueError):
            continue
    return {
        "percent": round(100 * ok_total / total) if total else None,
        "observed_days": observed_days,
        "observations": total,
        "window_days": days,
    }


def stability_rank(record: dict) -> int:
    score = reliability(record)
    # Neutral prior for unknown links; only three distinct observed UTC dates
    # may influence alternative selection. Five-point bands limit churn.
    return score["score"] // 5 if score["observed_days"] >= 3 else 10


def hourly_observation(
    old: dict, checked_at: str, healthy: bool, days: int = 30
) -> tuple[dict, str]:
    """Rolling per-UTC-hour [ok, failed] buckets for «best mirror at this hour».

    Returns (buckets, hourstamp). The buckets are re-based (dropped) when the
    hourstamp is older than `days`, keeping the field tiny and recent. Replayed
    observations never add counts nor refresh the hourstamp.
    """
    try:
        now = datetime.fromisoformat(checked_at)
        if now.tzinfo is None:
            raw = old.get("hourly")
            kept = raw if isinstance(raw, dict) else {}
            at = old.get("hourly_at")
            return kept, at if isinstance(at, str) else ""
        today = now.astimezone(timezone.utc).date()
    except (TypeError, ValueError):
        return {}, ""
    buckets: dict[str, list[int]] = {}
    raw = old.get("hourly")
    hourstamp = old.get("hourly_at") if isinstance(old.get("hourly_at"), str) else ""
    if isinstance(raw, dict) and hourstamp:
        try:
            stamp_day = datetime.strptime(hourstamp[:10], "%Y-%m-%d").date()
        except ValueError:
            stamp_day = None
        if stamp_day is not None and 0 <= (today - stamp_day).days < days:
            for key, value in raw.items():
                if (
                    isinstance(key, str)
                    and key.isdigit()
                    and 0 <= int(key) <= 23
                    and isinstance(value, list)
                    and len(value) == 2
                    and all(type(v) is int and 0 <= v <= 500 for v in value)
                ):
                    buckets[key] = list(value)
        else:
            hourstamp = ""
    # Replayed/cached observations cannot increase counts or refresh the stamp.
    try:
        previous_time = datetime.fromisoformat(old.get("checked_at", ""))
        if previous_time.tzinfo is not None and previous_time >= now:
            return buckets, hourstamp
    except (TypeError, ValueError):
        pass
    key = str(now.astimezone(timezone.utc).hour)
    slot = buckets.setdefault(key, [0, 0])
    if slot[0] + slot[1] < 500:
        slot[0 if healthy else 1] += 1
    return buckets, today.isoformat()


def _hour_slot(record: dict, hour: int) -> tuple[int, int] | None:
    raw = record.get("hourly") if isinstance(record, dict) else None
    if not isinstance(raw, dict):
        return None
    value = raw.get(str(hour))
    if (
        isinstance(value, list)
        and len(value) == 2
        and all(type(v) is int and v >= 0 for v in value)
    ):
        return value[0], value[1]
    return None


def hourly_rank(record: dict, hour: int) -> int | None:
    """Success percent for the given UTC hour; None until observed enough."""
    slot = _hour_slot(record, hour)
    if slot is None or slot[0] + slot[1] < 2:
        return None
    return round(100 * slot[0] / (slot[0] + slot[1]))


def hourly_sort_key(record: dict, hour: int) -> tuple[int, int]:
    """Sort key favouring links proven healthy at this hour; unknown sorts last."""
    pct = hourly_rank(record, hour)
    return (0, -pct) if pct is not None else (1, 0)


def best_hours(record: dict) -> dict:
    """Best/worst observed UTC hour for one link (needs >= 2 observations)."""
    raw = record.get("hourly") if isinstance(record, dict) else None
    best = worst = None
    if isinstance(raw, dict):
        for key, value in raw.items():
            if not (isinstance(key, str) and key.isdigit() and 0 <= int(key) <= 23):
                continue
            if not (
                isinstance(value, list)
                and len(value) == 2
                and all(type(v) is int and v >= 0 for v in value)
            ):
                continue
            total = value[0] + value[1]
            if total < 2:
                continue
            row = {
                "hour": int(key),
                "percent": round(100 * value[0] / total),
                "observations": total,
            }
            if best is None or (row["percent"], row["observations"]) > (
                best["percent"],
                best["observations"],
            ):
                best = row
            if worst is None or (row["percent"], -row["observations"]) < (
                worst["percent"],
                -worst["observations"],
            ):
                worst = row
    return {"best": best, "worst": worst}
