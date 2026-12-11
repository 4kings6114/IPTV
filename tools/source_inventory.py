"""Offline inventory of configured stream and EPG sources.

The report distinguishes exact duplicates within one fetch pipeline from URLs
intentionally reused by separate pipelines. It never contacts source hosts and
redacts credentials and query strings from generated reports.
"""

import argparse
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import urlsplit

from iptv_builder.config import Settings, load_settings
from iptv_builder.privacy import public_url
from iptv_builder.project_epg import SOURCES as PROJECT_EPG_SOURCES
from iptv_builder.storage import atomic_write, json_text


def source_record(
    url: str,
    *,
    pipeline: str,
    kind: str,
    origin: str,
    **metadata,
) -> dict:
    """Build an internal record; the raw URL is removed before serialization."""
    raw_url = str(url)
    try:
        host = (urlsplit(raw_url).hostname or "").casefold()
    except ValueError:
        host = ""
    record = {
        "pipeline": pipeline,
        "kind": kind,
        "origin": origin,
        "host": host,
        "url": public_url(raw_url),
        # Stable correlation/dedup key without exposing query credentials.
        "url_fingerprint": hashlib.sha256(raw_url.encode("utf-8")).hexdigest()[:16],
        "_raw_url": raw_url,
    }
    record.update({key: value for key, value in metadata.items() if value is not None})
    return record


def _settings_records(settings: Settings, label: str, config_name: str) -> list[dict]:
    records = []
    pipeline = f"{label}_streams"
    if settings.stream_template:
        for index, country in enumerate(
            sorted(set(settings.allowed_countries) - set(settings.blocked_countries))
        ):
            url = settings.stream_template.format(country=country)
            records.append(
                source_record(
                    url,
                    pipeline=pipeline,
                    kind="country_template",
                    origin=f"{config_name}:stream_template[{country}]",
                    country=country,
                    order=index,
                )
            )
    for index, source in enumerate(settings.extra_sources):
        records.append(
            source_record(
                source.url,
                pipeline=pipeline,
                kind="extra_source",
                origin=f"{config_name}:extra_sources[{index}]",
                country=source.country,
                language=source.language,
                allow_unknown_country=source.allow_unknown_country,
                order=index,
            )
        )
    for index, source in enumerate(settings.alternative_sources):
        records.append(
            source_record(
                source.url,
                pipeline=f"{label}_alternative_streams",
                kind="alternative_source",
                origin=f"{config_name}:alternative_sources[{index}]",
                country=source.country,
                language=source.language,
                allow_unknown_country=source.allow_unknown_country,
                order=index,
            )
        )
    for index, url in enumerate(settings.epg_urls):
        records.append(
            source_record(
                url,
                pipeline=f"{label}_epg_validation",
                kind="epg_feed",
                origin=f"{config_name}:epg_urls[{index}]",
                order=index,
            )
        )
    if settings.epg.header_url:
        records.append(
            source_record(
                settings.epg.header_url,
                pipeline=f"{label}_epg_header_reference",
                kind="header_reference",
                origin=f"{config_name}:epg.header_url",
            )
        )
    return records


def collect_records(root: Path, project_epg_sources=None) -> list[dict]:
    """Read both build configurations and the public-guide source registry."""
    root = Path(root).resolve()
    main = load_settings(root / "config.json")
    indian = load_settings(root / "indian/config.json")
    records = _settings_records(main, "main", "config.json")
    records.extend(_settings_records(indian, "indian", "indian/config.json"))
    project_sources = (
        PROJECT_EPG_SOURCES if project_epg_sources is None else project_epg_sources
    )
    for index, url in enumerate(project_sources):
        records.append(
            source_record(
                url,
                pipeline="project_epg_aggregation",
                kind="epg_feed",
                origin=f"iptv_builder/project_epg.py:SOURCES[{index}]",
                order=index,
            )
        )
    return records


def build_report(records: list[dict]) -> dict:
    """Summarize exact duplicates and cross-pipeline URL reuse.

    Header references are listed in the inventory but are not counted as
    network fetch sources, so a published M3U pointer cannot look like a
    duplicate feed.
    """
    fetch_records = [record for record in records if record["kind"] != "header_reference"]
    references = [record for record in records if record["kind"] == "header_reference"]
    by_pipeline_url = defaultdict(list)
    by_url = defaultdict(list)
    by_pipeline = defaultdict(list)
    hosts = Counter()
    for record in fetch_records:
        raw_url = record["_raw_url"]
        by_pipeline_url[(record["pipeline"], raw_url)].append(record)
        by_url[raw_url].append(record)
        by_pipeline[record["pipeline"]].append(record)
        if record["host"]:
            hosts[record["host"]] += 1

    def public_group(raw_url: str, members: list[dict]) -> dict:
        return {
            "url": members[0]["url"],
            "url_fingerprint": members[0]["url_fingerprint"],
            "count": len(members),
            "origins": sorted(record["origin"] for record in members),
        }

    duplicates = []
    for (pipeline, raw_url), members in sorted(by_pipeline_url.items()):
        if len(members) > 1:
            duplicates.append(
                {"pipeline": pipeline, **public_group(raw_url, members)}
            )

    shared = []
    for raw_url, members in sorted(by_url.items()):
        pipelines = sorted({record["pipeline"] for record in members})
        if len(pipelines) > 1:
            shared.append(
                {"pipelines": pipelines, **public_group(raw_url, members)}
            )

    counts = {}
    for pipeline, members in sorted(by_pipeline.items()):
        counts[pipeline] = {
            "entries": len(members),
            "unique_urls": len({record["_raw_url"] for record in members}),
            "hosts": len({record["host"] for record in members if record["host"]}),
        }

    sources = []
    for record in records:
        sources.append({key: value for key, value in record.items() if key != "_raw_url"})
    return {
        "schema_version": 1,
        "summary": {
            "source_entries": len(fetch_records),
            "reference_entries": len(references),
            "unique_urls": len(by_url),
            "unique_hosts": len(hosts),
            "duplicate_groups_within_pipeline": len(duplicates),
            "duplicate_entries_within_pipeline": sum(
                group["count"] - 1 for group in duplicates
            ),
            "urls_shared_across_pipelines": len(shared),
            "counts_by_pipeline": counts,
            "references_by_pipeline": dict(sorted(Counter(
                record["pipeline"] for record in references
            ).items())),
            "entries_by_host": dict(sorted(hosts.items())),
        },
        "duplicates_within_pipeline": duplicates,
        "shared_across_pipelines": shared,
        "sources": sources,
        "notes": [
            "Offline inventory only: no URL was fetched and no health, freshness, or license was inferred.",
            "A URL reused by separate fetch pipelines is reported as shared, not as a duplicate within one pipeline; header references are not fetches.",
            "URLs are redacted for output; url_fingerprint supports safe comparison without exposing query values.",
        ],
    }


def render_markdown(report: dict) -> str:
    """Render a portable, redacted human-readable inventory."""
    summary = report["summary"]
    lines = [
        "# Stream and EPG source inventory",
        "",
        "> Offline configuration audit only. It does not test availability, current programmes, or redistribution rights.",
        "",
        "## Summary",
        "",
        f"- Fetch-source entries: **{summary['source_entries']}**",
        f"- Header references: **{summary['reference_entries']}**",
        f"- Unique fetch URLs: **{summary['unique_urls']}**",
        f"- Unique fetch hosts: **{summary['unique_hosts']}**",
        f"- Exact duplicate groups within a pipeline: **{summary['duplicate_groups_within_pipeline']}**",
        f"- URLs shared across separate pipelines: **{summary['urls_shared_across_pipelines']}**",
        "",
        "| Pipeline | Entries | Unique URLs | Hosts |",
        "| --- | ---: | ---: | ---: |",
    ]
    for pipeline, counts in summary["counts_by_pipeline"].items():
        lines.append(
            f"| `{pipeline}` | {counts['entries']} | {counts['unique_urls']} | {counts['hosts']} |"
        )

    lines.extend(["", "## Exact duplicates within a pipeline", ""])
    if not report["duplicates_within_pipeline"]:
        lines.append("None.")
    else:
        lines.extend(
            ["| Pipeline | Count | URL | Origins |", "| --- | ---: | --- | --- |"]
        )
        for item in report["duplicates_within_pipeline"]:
            origins = ", ".join(f"`{origin}`" for origin in item["origins"])
            lines.append(
                f"| `{item['pipeline']}` | {item['count']} | `{item['url']}` | {origins} |"
            )

    lines.extend(["", "## URLs shared across pipelines", ""])
    if not report["shared_across_pipelines"]:
        lines.append("None.")
    else:
        lines.extend(["| Pipelines | URL | Origins |", "| --- | --- | --- |"])
        for item in report["shared_across_pipelines"]:
            pipelines = ", ".join(f"`{pipeline}`" for pipeline in item["pipelines"])
            origins = ", ".join(f"`{origin}`" for origin in item["origins"])
            lines.append(f"| {pipelines} | `{item['url']}` | {origins} |")

    lines.extend(["", "## Full inventory", "", "| Pipeline | Kind | Host | Country | Language | URL | Origin |", "| --- | --- | --- | --- | --- | --- | --- |"])
    for item in report["sources"]:
        url = str(item["url"]).replace("|", "%7C")
        lines.append(
            "| `{pipeline}` | `{kind}` | `{host}` | `{country}` | `{language}` | `{url}` | `{origin}` |".format(
                pipeline=item["pipeline"],
                kind=item["kind"],
                host=item.get("host", ""),
                country=item.get("country", ""),
                language=item.get("language", ""),
                url=url,
                origin=item["origin"],
            )
        )
    return "\n".join(lines) + "\n"


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="Repository root")
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path(".cache/source-audit"),
        help="Directory for redacted sources.json and sources.md",
    )
    parser.add_argument(
        "--fail-on-duplicates",
        action="store_true",
        help="Return exit code 1 when an exact URL repeats within one pipeline",
    )
    args = parser.parse_args(argv)
    root = args.root.resolve()
    output_dir = args.output_dir if args.output_dir.is_absolute() else root / args.output_dir
    report = build_report(collect_records(root))
    output_dir.mkdir(parents=True, exist_ok=True)
    atomic_write(output_dir / "sources.json", json_text(report))
    atomic_write(output_dir / "sources.md", render_markdown(report))
    print(json.dumps(report["summary"], ensure_ascii=False, sort_keys=True))
    if args.fail_on_duplicates and report["summary"]["duplicate_groups_within_pipeline"]:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
