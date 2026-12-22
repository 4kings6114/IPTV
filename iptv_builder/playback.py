"""Optional short decoder samples. Diagnostic only, never a publication gate."""

import json
import re
import shutil
import subprocess
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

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

    selected = sorted(known.values(), key=order)[: settings.playback.max_channels]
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
