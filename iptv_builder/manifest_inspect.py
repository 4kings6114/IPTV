"""XML manifest inspectors (MPEG-DASH MPD & Smooth Streaming).

Extracted from `iptv_builder/health.py` to keep HTTP fetching and XML manifest
inspection modular while preserving identical error semantics and outputs.
"""

from .hls_probe import _bounded_int, _local_tag
from .hls_probe import _parse_safe_xml as _parse_safe_xml_impl


def inspect_dash(data: bytes, result_cls, failure_cls):
    root = _parse_safe_xml_impl(data, "DASH", failure_cls)
    if _local_tag(root) != "MPD":
        raise failure_cls("invalid", "DASH manifest has no playable representations")
    has_period = False
    heights: list[int] = []
    bandwidths: list[int] = []
    all_bandwidths = True
    rep_count = 0
    drm = False
    for element in root.iter():
        tag = _local_tag(element)
        if tag == "Period":
            has_period = True
        elif tag == "ContentProtection":
            drm = True
        elif tag == "AdaptationSet":
            parent_type = (element.get("contentType") or element.get("mimeType") or "").lower()
            is_audio = parent_type.startswith("audio")
            parent_height = 0 if is_audio else _bounded_int(element.get("height"), 16384)
            for child in element:
                if _local_tag(child) != "Representation":
                    continue
                rep_count += 1
                child_type = (child.get("mimeType") or parent_type).lower()
                if not child_type.startswith("audio"):
                    h = _bounded_int(child.get("height"), 16384) or parent_height
                    if h:
                        heights.append(h)
                bw = _bounded_int(child.get("bandwidth"), 1000000000)
                if bw:
                    bandwidths.append(bw)
                else:
                    all_bandwidths = False
    if not rep_count:
        for element in root.iter():
            if _local_tag(element) == "Representation":
                rep_count += 1
                h = _bounded_int(element.get("height"), 16384)
                if h:
                    heights.append(h)
                bw = _bounded_int(element.get("bandwidth"), 1000000000)
                if bw:
                    bandwidths.append(bw)
                else:
                    all_bandwidths = False
    if not has_period or not rep_count:
        raise failure_cls("invalid", "DASH manifest has no playable representations")
    vod = (root.get("type") or "").strip().casefold() == "static"
    bitrate = max(bandwidths) if bandwidths and all_bandwidths else 0
    return result_cls(
        "healthy",
        "Valid DASH manifest (segments not sampled)",
        max(heights, default=0),
        bitrate=bitrate,
        bitrate_source="dash_max" if bitrate else "",
        protocol="dash",
        drm=drm,
        vod=vod,
    )


def inspect_smooth(data: bytes, result_cls, failure_cls):
    root = _parse_safe_xml_impl(data, "Smooth Streaming", failure_cls)
    if _local_tag(root) != "SmoothStreamingMedia":
        raise failure_cls("invalid", "Smooth Streaming manifest has no playable qualities")
    heights: list[int] = []
    bitrates: list[int] = []
    all_bitrates = True
    qualities = 0
    drm = any(_local_tag(el) == "Protection" for el in root.iter())
    for stream in root.iter():
        if _local_tag(stream) != "StreamIndex":
            continue
        is_audio = (stream.get("Type") or "").strip().casefold() == "audio"
        for child in stream:
            if _local_tag(child) != "QualityLevel":
                continue
            qualities += 1
            if not is_audio:
                h = _bounded_int(child.get("MaxHeight") or child.get("Height"), 16384)
                if h:
                    heights.append(h)
            bw = _bounded_int(child.get("Bitrate"), 1000000000)
            if bw:
                bitrates.append(bw)
            else:
                all_bitrates = False
    if not qualities:
        raise failure_cls("invalid", "Smooth Streaming manifest has no playable qualities")
    vod = (root.get("IsLive") or "").strip().casefold() == "false"
    bitrate = max(bitrates) if bitrates and all_bitrates else 0
    return result_cls(
        "healthy",
        "Valid Smooth Streaming manifest (segments not sampled)",
        max(heights, default=0),
        bitrate=bitrate,
        bitrate_source="smooth_max" if bitrate else "",
        protocol="smooth",
        drm=drm,
        vod=vod,
    )
