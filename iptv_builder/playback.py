"""Optional short decoder samples. Diagnostic only, never a publication gate."""

import json
import re
import shutil
import subprocess
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

from . import budget
from .config import Settings
from .m3u import Channel

_STDERR_MARKER = b"\n\x1eIPTV_STDERR\n"
_STDERR_MAX_BYTES = 131072
_UNIVERSAL_VIDEO = frozenset({"h264", "mpeg2video", "mpeg4"})
_UNIVERSAL_AUDIO = frozenset({"aac", "mp3", "mp2"})
_INTERLACED_ORDERS = frozenset({"tt", "bb", "tb", "bt"})
_TEN_BIT_HINTS = ("10le", "10be", "p010", "12le", "12be", "p012")

_SPEED_RE = re.compile(r"^speed=\s*([0-9]+(?:\.[0-9]+)?)x", re.M)
_BLACK_START_RE = re.compile(r"black_start:\s*([0-9]+(?:\.[0-9]+)?)")
_BLACK_DUR_RE = re.compile(r"black_duration:\s*([0-9]+(?:\.[0-9]+)?)")
_FREEZE_START_RE = re.compile(r"freeze_start:\s*([0-9]+(?:\.[0-9]+)?)")
_FREEZE_DUR_RE = re.compile(r"freeze_duration:\s*([0-9]+(?:\.[0-9]+)?)")
_SILENCE_START_RE = re.compile(r"silence_start:\s*([0-9]+(?:\.[0-9]+)?)")
_SILENCE_DUR_RE = re.compile(r"silence_duration:\s*([0-9]+(?:\.[0-9]+)?)")


def _run(command: list[str], timeout: float, *, capture_stderr: bool = False) -> tuple[int, bytes]:
    # Files, not PIPEs: a broken tool/stream must not fill Python's RAM or block
    # on unread stderr. Only a bounded prefix/tail is read afterwards.
    with tempfile.TemporaryFile() as output, tempfile.TemporaryFile() as errors:
        process = subprocess.run(
            command,
            stdin=subprocess.DEVNULL,
            stdout=output,
            stderr=errors,
            timeout=budget.timeout(max(0.01, timeout)),
            check=False,
        )
        output.seek(0)
        stdout_bytes = output.read(65536)
        if not capture_stderr:
            return process.returncode, stdout_bytes
        errors.seek(0, 2)
        size = errors.tell()
        errors.seek(max(0, size - _STDERR_MAX_BYTES))
        stderr_bytes = errors.read(_STDERR_MAX_BYTES)
        return process.returncode, stdout_bytes + _STDERR_MARKER + stderr_bytes


def _parse_fps(raw: object) -> float:
    if not isinstance(raw, str) or not raw.strip():
        return 0.0
    text = raw.strip()
    try:
        if "/" in text:
            num_s, den_s = text.split("/", 1)
            num, den = float(num_s), float(den_s)
            if den <= 0:
                return 0.0
            fps = num / den
        else:
            fps = float(text)
    except ValueError:
        return 0.0
    if not (0.5 <= fps <= 240.0):
        return 0.0
    return round(fps, 2) if abs(fps - round(fps)) > 0.01 else float(round(fps))


def _parse_bitrate(raw: object) -> int:
    if type(raw) is int:
        val = raw
    elif isinstance(raw, str) and raw.strip().isdigit():
        val = int(raw.strip())
    else:
        return 0
    return val if 1_000 <= val <= 200_000_000 else 0


def _parse_ffprobe(data: dict) -> dict:
    streams = data.get("streams", [])
    if not isinstance(streams, list):
        raise ValueError("Invalid stream list")
    video = [
        item for item in streams if isinstance(item, dict) and item.get("codec_type") == "video"
    ]
    audio = [
        item for item in streams if isinstance(item, dict) and item.get("codec_type") == "audio"
    ]
    subs = [
        item for item in streams if isinstance(item, dict) and item.get("codec_type") == "subtitle"
    ]
    if not video and not audio:
        return {}
    v_codecs = {
        str(item.get("codec_name", "")).strip().lower()[:40]
        for item in video
        if item.get("codec_name")
    }
    a_codecs = {
        str(item.get("codec_name", "")).strip().lower()[:40]
        for item in audio
        if item.get("codec_name")
    }
    all_codecs = sorted({str(item.get("codec_name", "unknown"))[:40] for item in video + audio})
    details: dict = {
        "video": bool(video),
        "audio": bool(audio),
        "codecs": all_codecs,
        "resolution": max(
            (item.get("height", 0) for item in video if type(item.get("height")) is int),
            default=0,
        ),
    }
    max_width = max(
        (item.get("width", 0) for item in video if type(item.get("width")) is int),
        default=0,
    )
    if max_width > 0:
        details["width"] = max_width
    for item in video:
        fps = _parse_fps(item.get("avg_frame_rate")) or _parse_fps(item.get("r_frame_rate"))
        if fps > 0:
            details["fps"] = fps
            break
    pix_fmt = next(
        (
            str(item.get("pix_fmt", "")).strip().lower()[:24]
            for item in video
            if isinstance(item.get("pix_fmt"), str) and item.get("pix_fmt").strip()
        ),
        "",
    )
    hdr_or_10bit = bool(pix_fmt and any(hint in pix_fmt for hint in _TEN_BIT_HINTS))
    if pix_fmt:
        details["pix_fmt"] = pix_fmt
    if hdr_or_10bit:
        details["hdr_or_10bit"] = True
    if any(
        str(item.get("field_order", "")).strip().lower() in _INTERLACED_ORDERS for item in video
    ):
        details["interlaced"] = True
    fmt = data.get("format") if isinstance(data.get("format"), dict) else {}
    bitrate = _parse_bitrate(fmt.get("bit_rate"))
    if not bitrate:
        video_brs = [_parse_bitrate(item.get("bit_rate")) for item in video]
        audio_brs = [_parse_bitrate(item.get("bit_rate")) for item in audio]
        # Avoid storing audio-only bitrate as total stream bitrate when HLS/DASH omits video bitrate.
        if (not video) or any(video_brs):
            stream_sum = sum(video_brs) + sum(audio_brs)
            if 1_000 <= stream_sum <= 200_000_000:
                bitrate = stream_sum
    if bitrate:
        details["bitrate"] = bitrate
    audio_ch = max(
        (item.get("channels", 0) for item in audio if type(item.get("channels")) is int),
        default=0,
    )
    if audio_ch > 0:
        details["audio_channels"] = audio_ch
    langs = sorted(
        {
            str(item["tags"].get("language", "")).strip().lower()[:12]
            for item in audio
            if isinstance(item.get("tags"), dict)
            and isinstance(item["tags"].get("language"), str)
            and item["tags"].get("language").strip().lower() not in {"", "und", "unk"}
        }
    )
    if langs:
        details["audio_languages"] = langs[:8]
    if subs:
        details["subtitles"] = len(subs)
    if v_codecs or a_codecs:
        universal = (
            not hdr_or_10bit
            and (not v_codecs or v_codecs <= _UNIVERSAL_VIDEO)
            and (not a_codecs or a_codecs <= _UNIVERSAL_AUDIO)
        )
        details["tv_compat"] = "universal" if universal else "modern"
    return details


def _max_event_duration(
    text: str, start_re: re.Pattern[str], dur_re: re.Pattern[str], total_s: float
) -> float:
    durs = [float(m.group(1)) for m in dur_re.finditer(text)]
    starts = [float(m.group(1)) for m in start_re.finditer(text)]
    best = sum(durs)
    # Handle events still active when `-t` stops ffmpeg (no closing end/duration line).
    if len(starts) > len(durs) and total_s > 0:
        tail = max(0.0, total_s - starts[-1])
        best = max(best, sum(durs) + tail)
    return best


def _parse_anomalies(
    stderr_text: str, decoded_seconds: float, *, has_video: bool, has_audio: bool
) -> list[str]:
    found: list[str] = []
    if has_video and not has_audio:
        found.append("no_audio")
    if not stderr_text or decoded_seconds <= 0:
        return sorted(found)
    if has_video:
        black_s = _max_event_duration(stderr_text, _BLACK_START_RE, _BLACK_DUR_RE, decoded_seconds)
        if black_s >= max(0.25, decoded_seconds * 0.75):
            found.append("black")
        freeze_s = _max_event_duration(
            stderr_text, _FREEZE_START_RE, _FREEZE_DUR_RE, decoded_seconds
        )
        if freeze_s >= max(0.25, decoded_seconds * 0.80):
            found.append("frozen")
    if has_audio:
        silence_s = _max_event_duration(
            stderr_text, _SILENCE_START_RE, _SILENCE_DUR_RE, decoded_seconds
        )
        if silence_s >= max(0.25, decoded_seconds * 0.80):
            found.append("silent")
    return sorted(found)


def sample(channel: Channel, settings: Settings) -> dict:
    options = settings.playback
    ffmpeg = shutil.which(options.ffmpeg)
    ffprobe = shutil.which(options.ffprobe) if options.ffprobe else None
    if not ffmpeg:
        return {"status": "unavailable", "reason": "ffmpeg is not installed"}
    # Only network transports needed by HTTP/HLS/DASH; never local files,
    # concat/subfile/data URLs embedded in an untrusted remote manifest.
    network = [
        "-protocol_whitelist",
        "http,https,tcp,tls,crypto,httpproxy",
        "-rw_timeout",
        str(int(min(settings.timeout, options.timeout) * 1000000)),
        "-analyzeduration",
        str(int(options.seconds * 1000000)),
        "-probesize",
        "1048576",
    ]
    if channel.headers:
        network += [
            "-headers",
            "".join(f"{key}: {value}\r\n" for key, value in sorted(channel.headers.items())),
        ]
    started = time.monotonic()
    deadline = started + options.timeout
    details: dict = {}
    try:
        if ffprobe:
            code, body = _run(
                [
                    ffprobe,
                    "-v",
                    "fatal",
                    *network,
                    "-read_intervals",
                    f"%+{options.seconds}",
                    "-show_entries",
                    "stream=codec_type,codec_name,height,width,avg_frame_rate,r_frame_rate,"
                    "bit_rate,pix_fmt,channels,field_order:stream_tags=language:format=bit_rate",
                    "-of",
                    "json",
                    channel.request_url,
                ],
                deadline - time.monotonic(),
            )
            if code:
                return {"status": "failed", "reason": "ffprobe could not inspect the stream"}
            data = json.loads(body)
            if not isinstance(data, dict):
                raise ValueError("Invalid ffprobe payload")
            details = _parse_ffprobe(data)
            if not details:
                return {"status": "failed", "reason": "No audio or video streams found"}

        filters: list[str] = []
        want_anomalies = bool(options.detect_anomalies and details)
        if want_anomalies:
            black_d = max(0.25, round(min(2.25, options.seconds * 0.70), 2))
            freeze_d = max(0.25, round(min(2.40, options.seconds * 0.75), 2))
            silence_d = max(0.25, round(min(2.40, options.seconds * 0.75), 2))
            if details.get("video"):
                filters += [
                    "-vf",
                    f"blackdetect=d={black_d}:pix_th=0.10,freezedetect=n=0.003:d={freeze_d}",
                ]
            if details.get("audio"):
                filters += ["-af", f"silencedetect=n=-55dB:d={silence_d}"]

        cmd = [
            ffmpeg,
            "-nostdin",
            "-hide_banner",
            "-v",
            "info" if filters else "fatal",
            "-xerror",
            "-threads",
            "1",
            *network,
            "-i",
            channel.request_url,
            "-t",
            str(options.seconds),
            "-map",
            "0:v:0?",
            "-map",
            "0:a:0?",
            *filters,
            "-threads",
            "1",
            "-progress",
            "pipe:1",
            "-nostats",
            "-f",
            "null",
            "-",
        ]
        code, raw_out = (
            _run(cmd, deadline - time.monotonic(), capture_stderr=True)
            if filters
            else _run(cmd, deadline - time.monotonic())
        )
        if _STDERR_MARKER in raw_out:
            stdout_raw, _, stderr_raw = raw_out.partition(_STDERR_MARKER)
            stderr_text = stderr_raw.decode("utf-8", "replace")
        else:
            stdout_raw = raw_out
            stderr_text = ""

        # Exit zero on an empty input is not a successful playback sample.
        progress_text = stdout_raw.decode("utf-8", "replace")
        us_values = [
            int(value)
            for line in progress_text.splitlines()
            if line.startswith("out_time_us=")
            for value in (line.partition("=")[2].strip(),)
            if value.lstrip("-").isdigit() and int(value) > 0
        ]
        decoded = bool(us_values)
        probe_ms = max(0, int((time.monotonic() - started) * 1000))
        if code or not decoded:
            return {
                **details,
                "status": "failed",
                "probe_ms": probe_ms,
                "reason": "Decoder failed or produced no audio/video",
            }
        decoded_s = max(us_values) / 1_000_000.0
        result: dict = {
            **details,
            "status": "decoded",
            "seconds": options.seconds,
            "probe_ms": probe_ms,
        }
        speeds = _SPEED_RE.findall(progress_text)
        if speeds:
            try:
                spd = float(speeds[-1])
                if 0 < spd <= 1000:
                    result["speed"] = round(spd, 2)
            except ValueError:
                pass
        anomalies = (
            _parse_anomalies(
                stderr_text,
                decoded_s,
                has_video=bool(details.get("video")),
                has_audio=bool(details.get("audio")),
            )
            if want_anomalies
            else []
        )
        if anomalies:
            result["anomalies"] = anomalies
        reason = "Short audio/video decode succeeded"
        if not ffprobe:
            reason += " (ffprobe unavailable)"
        if anomalies:
            reason += f" (anomalies: {', '.join(anomalies)})"
        result["reason"] = reason
        return result
    except subprocess.TimeoutExpired:
        return {
            **details,
            "status": "timeout",
            "probe_ms": max(0, int((time.monotonic() - started) * 1000)),
            "reason": "Playback sample exceeded its wall-clock limit",
        }
    except (OSError, ValueError, TypeError):
        return {
            **details,
            "status": "failed",
            "reason": "Playback tool returned invalid data or could not run",
        }


def _is_persian(channel: Channel) -> bool:
    return channel.group.startswith("فارسی") or channel.group == "اخبار - فارسی"


def summarize_playback(samples: list[dict]) -> dict[str, int]:
    counts = {
        "decoded": 0,
        "timeout": 0,
        "failed": 0,
        "unavailable": 0,
        "black": 0,
        "frozen": 0,
        "silent": 0,
        "no_audio": 0,
        "repeated_issues": 0,
    }
    for item in samples:
        if not isinstance(item, dict):
            continue
        status = item.get("status")
        if status in ("decoded", "timeout", "failed", "unavailable"):
            counts[status] += 1
        anomalies = item.get("anomalies")
        if isinstance(anomalies, list):
            for flag in anomalies:
                if flag in ("black", "frozen", "silent", "no_audio"):
                    counts[flag] += 1
        if item.get("repeated_issue"):
            counts["repeated_issues"] += 1
    return counts


def sample_channels(
    channels: list[Channel],
    settings: Settings,
    previous: dict,
    priority_ids: set[str] | None = None,
    alternatives: dict[str, Channel] | None = None,
) -> tuple[dict, dict]:
    if not settings.playback.enabled:
        return {"enabled": False}, previous
    known = {channel.probe_key: channel for channel in channels}
    watched = priority_ids or set()

    # Important/watched channels first, then Persian rotation, then oldest observations first.
    def order(item: Channel):
        old = previous.get(item.probe_key, {})
        checked_at = old.get("checked_at", "") if isinstance(old, dict) else ""
        return (
            item.identity not in watched,
            not _is_persian(item),
            checked_at if isinstance(checked_at, str) else "",
            item.identity,
        )

    ordered = sorted(known.values(), key=order)
    watch_budget = max(0, int(getattr(settings.playback, "watch_max_channels", 0)))
    if watch_budget > 0 and watched:
        watched_sorted = [ch for ch in ordered if ch.identity in watched][:watch_budget]
        others = [ch for ch in ordered if ch.identity not in watched]
        remaining = max(0, settings.playback.max_channels - len(watched_sorted))
        selected = watched_sorted + others[:remaining]
    else:
        selected = ordered[: settings.playback.max_channels]
    state = {
        key: value for key, value in previous.items() if key in known and isinstance(value, dict)
    }
    workers = max(1, min(8, int(getattr(settings.playback, "workers", 1))))

    def _run_one(channel: Channel) -> tuple[Channel, dict, str]:
        budget.check()
        res = sample(channel, settings)
        ts = datetime.now(timezone.utc).isoformat()
        return channel, res, ts

    if workers > 1 and len(selected) > 1:
        budget.check()
        with ThreadPoolExecutor(max_workers=workers) as pool:
            raw_results = list(pool.map(_run_one, selected))
    else:
        raw_results = [_run_one(channel) for channel in selected]

    records: list[dict] = []
    backup_probes = 0
    alt_map = alternatives or {}
    for channel, result, checked_at in raw_results:
        entry = {**result}
        has_issue = entry.get("status") in {"failed", "timeout"} or bool(entry.get("anomalies"))
        prior = previous.get(channel.probe_key, {})
        prev_streak = prior.get("issue_streak", 0) if isinstance(prior, dict) else 0
        if type(prev_streak) is not int or prev_streak < 0:
            prev_streak = 0
        streak = prev_streak + 1 if has_issue else 0
        if streak:
            entry["issue_streak"] = streak
        if streak >= 2:
            entry["repeated_issue"] = True
        # Consecutive hard decode failures only (timeouts/anomalies do not
        # count): three strikes across separate runs quarantine the channel.
        prev_fail = prior.get("fail_streak", 0) if isinstance(prior, dict) else 0
        if type(prev_fail) is not int or prev_fail < 0:
            prev_fail = 0
        fail_streak = prev_fail + 1 if entry.get("status") == "failed" else 0
        if fail_streak:
            entry["fail_streak"] = fail_streak
        if (
            has_issue
            and channel.identity in watched
            and channel.identity in alt_map
            and backup_probes < 3
        ):
            backup_ch = alt_map[channel.identity]
            if backup_ch.probe_key != channel.probe_key:
                budget.check()
                backup_probes += 1
                backup_res = sample(backup_ch, settings)
                entry["backup_status"] = str(backup_res.get("status", "unknown"))
        records.append(
            {"identity": channel.identity, "name": channel.name, **entry, "checked_at": checked_at}
        )
        state[channel.probe_key] = {**entry, "checked_at": checked_at}

    return {
        "enabled": True,
        "sampled": len(records),
        "total_channels": len(channels),
        "summary": summarize_playback(records),
        "samples": records,
    }, state


# ---------------------------------------------------------------------------
# Background playback prefetch.
#
# Bounded ffmpeg sampling used to run inside the build job after link health,
# which made the Sunday/Wednesday runs the longest of the week. The workflow
# now launches ``python -m tools.playback_prefetch`` in the background right
# after checkout: it samples the previously published playlist with the same
# rotation policy and writes ``playback-prefetch.json`` into the build cache.
# When the build reaches its playback phase it consumes those samples instead
# of sampling inline. Candidates come from the previous publication, so a
# channel added by the current build is first sampled on a later run — the
# same trade-off the rotation already makes for every unsampled channel.
# Diagnostic only, exactly like inline sampling; any missing, stale or broken
# prefetch file simply falls back to the existing inline path.
# ---------------------------------------------------------------------------

PREFETCH_FILE = "playback-prefetch.json"
PREFETCH_RUNNING_FILE = "playback-prefetch.running.json"
PREFETCH_SCHEMA = 1
PREFETCH_MAX_AGE_SECONDS = 3 * 3600
PREFETCH_RUNNING_MAX_SECONDS = 45 * 60
PREFETCH_WAIT_SECONDS = 300.0
PREFETCH_POLL_SECONDS = 5.0


def _prefetch_age_seconds(stamp: object) -> float | None:
    if not isinstance(stamp, str):
        return None
    try:
        moment = datetime.fromisoformat(stamp)
    except ValueError:
        return None
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return (datetime.now(timezone.utc) - moment).total_seconds()


def _pid_alive(pid: object) -> bool:
    import os

    if type(pid) is not int or pid <= 0:
        return False
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    except OSError:
        return False
    return True


def prefetch_samples(
    settings: Settings,
    input_dir,
    output_dir,
    cache_dir,
) -> dict:
    """Sample the previously published playlist and persist the result.

    Published files (playlist.m3u, playlist-alternatives.m3u) are read from
    ``output_dir``; favourites/important lists from ``input_dir``, matching
    the builder. Runs standalone inside ``tools.playback_prefetch``; never
    raises for per-channel problems, only for unreadable input files.
    """
    from pathlib import Path

    from .alerts import load_watch_ids
    from .alternatives import ALTERNATIVES_FILE
    from .m3u import parse
    from .personalization import load_personalization
    from .storage import atomic_write, json_text, read_json

    input_dir = Path(input_dir)
    output_dir = Path(output_dir)
    cache_dir = Path(cache_dir)
    playlist_path = output_dir / "playlist.m3u"
    channels = parse(playlist_path.read_text(encoding="utf-8", errors="replace"))
    previous = read_json(cache_dir / "playback.json")
    if not isinstance(previous, dict):
        previous = {}
    favorites, _profiles = load_personalization(settings, input_dir)
    important = load_watch_ids(input_dir / settings.personalization.important_file)
    watched = favorites | important
    primary_keys = {channel.identity: channel.probe_key for channel in channels}
    backup_by_id: dict[str, Channel] = {}
    alternatives_path = output_dir / ALTERNATIVES_FILE
    if alternatives_path.exists():
        alternatives = parse(alternatives_path.read_text(encoding="utf-8", errors="replace"))
        for entry in alternatives:
            if entry.identity not in backup_by_id and entry.probe_key != primary_keys.get(
                entry.identity
            ):
                backup_by_id[entry.identity] = entry
    report, state = sample_channels(
        channels,
        settings,
        previous,
        priority_ids=watched,
        alternatives=backup_by_id,
    )
    watch_guard = {"enabled": False, "dead": []}
    if watched:
        watch_guard = update_watch_guard(
            watched,
            channels,
            state,
            backup_by_id,
            cache_dir,
            datetime.now(timezone.utc).date(),
        )
    state_updates = {
        key: value
        for key, value in state.items()
        if isinstance(value, dict) and previous.get(key) != value
    }
    result = {
        "schema": PREFETCH_SCHEMA,
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "candidates": len(channels),
        "sampled": report.get("sampled", 0),
        "records": report.get("samples", []),
        "state_updates": state_updates,
        "watch_guard": watch_guard,
    }
    atomic_write(cache_dir / PREFETCH_FILE, json_text(result))
    return result


WATCH_GUARD_FILE = "watch-guard.json"
WATCH_GUARD_DAYS = 3


def update_watch_guard(
    watched: set,
    channels: list[Channel],
    state: dict,
    backup_by_id: dict,
    cache_dir,
    today,
) -> dict:
    """Track consecutive dead days for watched (favorites + important) channels.

    A channel is dead when it is absent from the published playlist or its
    latest decode sample is not "decoded". After WATCH_GUARD_DAYS consecutive
    days the channel is reported together with its healthy alternative (from
    playlist-alternatives) so the Telegram warning can suggest it.
    """
    from urllib.parse import urlsplit

    from .storage import atomic_write, json_text, read_json

    raw = read_json(cache_dir / WATCH_GUARD_FILE)
    guard = raw if isinstance(raw, dict) else {}
    rows = guard.get("channels") if isinstance(guard.get("channels"), dict) else {}
    by_identity: dict[str, Channel] = {}
    for channel in channels:
        if channel.identity not in by_identity:
            by_identity[channel.identity] = channel
    today_iso = today.isoformat()
    yesterday_iso = (today - timedelta(days=1)).isoformat()
    for identity in sorted(watched):
        channel = by_identity.get(identity)
        entry = rows.get(identity) if isinstance(rows.get(identity), dict) else {}
        name = channel.name if channel is not None else str(entry.get("name", identity))
        if channel is None:
            healthy = False
        else:
            sample_row = state.get(channel.probe_key)
            healthy = isinstance(sample_row, dict) and sample_row.get("status") == "decoded"
        if healthy:
            rows.pop(identity, None)
            continue
        last_day = str(entry.get("last_day", ""))
        if last_day == today_iso:
            days = int(entry.get("days", 1))
        elif last_day == yesterday_iso:
            days = int(entry.get("days", 0)) + 1
        else:
            days = 1
        alternative_host = ""
        backup = backup_by_id.get(identity)
        if backup is not None:
            alternative_host = urlsplit(backup.url).netloc or ""
        rows[identity] = {
            "name": name,
            "days": days,
            "first_day": str(entry.get("first_day", today_iso)) if last_day in (today_iso, yesterday_iso) else today_iso,
            "last_day": today_iso,
            "alternative_host": alternative_host,
        }
    # Watched ids removed from favorites/important lose their guard rows.
    for identity in list(rows):
        if identity not in watched:
            del rows[identity]
    payload = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "channels": rows,
    }
    atomic_write(cache_dir / WATCH_GUARD_FILE, json_text(payload))
    dead = sorted(
        (
            {
                "identity": identity,
                "name": str(row.get("name", identity)),
                "days": int(row.get("days", 0)),
                "alternative_host": str(row.get("alternative_host", "")),
            }
            for identity, row in rows.items()
            if isinstance(row, dict) and int(row.get("days", 0)) >= WATCH_GUARD_DAYS
        ),
        key=lambda item: (-item["days"], item["name"]),
    )
    return {"enabled": True, "generated_at": payload["generated_at"], "dead": dead}


def read_watch_guard_report(cache_dir) -> dict:
    """Read the persisted guard state for the build report (never raises)."""
    from .storage import read_json

    raw = read_json(cache_dir / WATCH_GUARD_FILE)
    if not isinstance(raw, dict) or not isinstance(raw.get("channels"), dict):
        return {"enabled": False, "dead": []}
    dead = sorted(
        (
            {
                "identity": identity,
                "name": str(row.get("name", identity)),
                "days": int(row.get("days", 0)),
                "alternative_host": str(row.get("alternative_host", "")),
            }
            for identity, row in raw["channels"].items()
            if isinstance(row, dict) and int(row.get("days", 0)) >= WATCH_GUARD_DAYS
        ),
        key=lambda item: (-item["days"], item["name"]),
    )
    return {
        "enabled": True,
        "generated_at": str(raw.get("generated_at", "")),
        "dead": dead,
    }


def _fresh_prefetch(cache_dir):
    from .storage import read_json

    data = read_json(cache_dir / PREFETCH_FILE)
    if not isinstance(data, dict) or data.get("schema") != PREFETCH_SCHEMA:
        return None
    age = _prefetch_age_seconds(data.get("generated_at"))
    if age is None or not 0 <= age <= PREFETCH_MAX_AGE_SECONDS:
        return None
    if not isinstance(data.get("records"), list) or not isinstance(data.get("state_updates"), dict):
        return None
    return data


def _prefetch_running(cache_dir) -> bool:
    from .storage import read_json

    marker = read_json(cache_dir / PREFETCH_RUNNING_FILE)
    if not isinstance(marker, dict):
        return False
    age = _prefetch_age_seconds(marker.get("started_at"))
    return (
        age is not None
        and 0 <= age <= PREFETCH_RUNNING_MAX_SECONDS
        and _pid_alive(marker.get("pid"))
    )


def load_prefetch(cache_dir) -> dict | None:
    """Return a fresh prefetch result, briefly waiting for a running prefetch.

    Returns ``None`` whenever the caller should fall back to inline sampling.
    """
    from pathlib import Path

    cache_dir = Path(cache_dir)
    data = _fresh_prefetch(cache_dir)
    if data is not None:
        return data
    if not _prefetch_running(cache_dir):
        return None
    deadline = time.monotonic() + PREFETCH_WAIT_SECONDS
    while time.monotonic() < deadline:
        try:
            budget.check()
        except budget.BudgetExceeded:
            return None
        time.sleep(PREFETCH_POLL_SECONDS)
        data = _fresh_prefetch(cache_dir)
        if data is not None:
            return data
        if not _prefetch_running(cache_dir):
            return None
    return None


def consume_prefetch(
    cache_dir,
    channels: list[Channel],
    previous: dict,
) -> tuple[dict, dict] | None:
    """Turn a fresh prefetch file into this run's playback report and state.

    Mirrors the inline ``sample_channels`` contract: the returned state keeps
    only entries for channels that exist in this build, and report records are
    filtered to those channels. ``None`` means "sample inline instead".
    """
    data = load_prefetch(cache_dir)
    if data is None:
        return None
    known_keys = {channel.probe_key for channel in channels}
    known_ids = {channel.identity for channel in channels}
    state = {
        key: value
        for key, value in previous.items()
        if key in known_keys and isinstance(value, dict)
    }
    for key, value in data["state_updates"].items():
        if key in known_keys and isinstance(value, dict):
            state[key] = value
    records = [
        item
        for item in data["records"]
        if isinstance(item, dict) and item.get("identity") in known_ids
    ]
    return {
        "enabled": True,
        "prefetched": True,
        "prefetch_generated_at": data.get("generated_at", ""),
        "sampled": len(records),
        "total_channels": len(channels),
        "summary": summarize_playback(records),
        "samples": records,
    }, state
