"""Stage an allowlisted Pages snapshot without modifying production files."""

import argparse
import re
from pathlib import Path

from .alternatives import ALTERNATIVES_FILE
from .compatibility_export import export as export_compatible
from .dashboard import render_dashboard
from .epg_gaps import gaps as epg_gaps_report
from .formats_export import export_all as export_formats
from .icons import write_icons
from .m3u import attributes, parse, render_m3u, validate_output
from .privacy import exportable_channel, public_data, sensitive_url
from .project_epg import file_digest
from .publication import write_manifest
from .simple_export import export as export_simple
from .site_extras import guide_programmes, stage_eastasia, stage_indian
from .storage import atomic_write, compact_json_text, json_text, read_json

BASE_PLAYLISTS = (
    "playlist.m3u",
    ALTERNATIVES_FILE,
    "persian.m3u",
    "news.m3u",
    "music.m3u",
    "sports.m3u",
    "gaming.m3u",
    "movies.m3u",
    "kids.m3u",
    "favorites.m3u",
)


def stage_site(root: Path, runtime_path: Path, destination: Path, preview: bool = False) -> dict:
    root, destination = root.resolve(), destination.resolve()
    if destination == root or destination in root.parents or (destination / ".git").exists():
        raise ValueError("Pages staging must be separate from the source/repository root")
    if destination.exists() and any(destination.iterdir()):
        raise ValueError("Use an empty Pages staging directory")
    snapshot, runtime = read_json(root / "build_report.json"), read_json(runtime_path)
    if not snapshot or runtime.get("status") not in {"published", "unchanged"}:
        raise ValueError(
            "Pages needs a successful build; dry-run, blocked and failed reports cannot deploy"
        )
    original = parse((root / "playlist.m3u").read_text(encoding="utf-8"))
    if len(original) != snapshot.get("channels") or runtime.get("channels") != snapshot.get(
        "channels"
    ):
        raise ValueError("Pages snapshot and successful runtime/playlist counts disagree")
    destination.mkdir(parents=True, exist_ok=True)
    report = public_data(dict(snapshot))
    # Update telemetry every successful build, even when the meaningful static
    # snapshot and its original publication timestamp intentionally did not churn.
    for key in (
        "channel_catalog",
        "alternatives",
        "segment_verification",
        "checked_links",
        "cached_links",
        "health",
        "metadata",
        "epg",
        "playback",
        "changes",
        "added",
        "removed",
        "changed_urls",
        "upgraded",
        "downgraded",
        "recovered",
        "retained_unverified",
        "editor",
    ):
        if key in runtime:
            report[key] = public_data(runtime[key])
    telemetry = public_data(
        {
            key: runtime[key]
            for key in (
                "generated_at",
                "status",
                "channels",
                "checked_links",
                "cached_links",
                "health",
                "segment_verification",
                "budget",
                "changed_files",
                "stage_seconds",
                "mode",
                "health_rechecked",
            )
            if key in runtime
        }
    )
    if "category_changes" in runtime:
        report["category_changes"] = public_data(runtime["category_changes"])
    report["last_run"] = telemetry
    report["site"] = {"preview": preview, "omitted_sensitive_streams": 0}
    names = list(BASE_PLAYLISTS)
    for name in snapshot.get("personalization", {}).get("managed_files", []):
        if not isinstance(name, str) or not re.fullmatch(
            r"profile-[a-z0-9][a-z0-9-]{0,39}\.m3u", name
        ):
            raise ValueError("Unsafe generated profile filename")
        names.append(name)
    for name in names:
        path = root / name
        if not path.is_file():
            continue
        if path.is_symlink():
            raise ValueError("Pages source files cannot be symbolic links")
        text = path.read_text(encoding="utf-8")
        channels = parse(text)
        public = [channel for channel in channels if exportable_channel(channel)]
        report["site"]["omitted_sensitive_streams"] += len(channels) - len(public)
        header = next(iter(text.splitlines()), "")
        guides = tuple(
            url
            for url in attributes(header).get("url-tvg", "").split(",")
            if url and not sensitive_url(url)
        )
        rendered = render_m3u(public, guides)
        validate_output(rendered, len(public))
        atomic_write(destination / name, rendered)
    # Dashboard enrichment is read-only and separate from the primary playlist.
    indian = stage_indian(root, destination)
    eastasia = stage_eastasia(root, destination)
    report["site"]["indian_category_playlists"] = [
        f"indian/{name}"
        for name in ("movies.m3u", "music.m3u", "favorites.m3u")
        if (destination / "indian" / name).is_file()
    ]
    # The one-guide variant only changes the header of already privacy-filtered
    # Pages exports. It never touches published source playlists or directives.
    compatible = []
    for source, target in (
        ("playlist.m3u", "playlist-compatible.m3u"),
        (ALTERNATIVES_FILE, "playlist-alternatives-compatible.m3u"),
        ("indian/playlist.m3u", "indian/playlist-compatible.m3u"),
        ("indian/playlist-alternatives.m3u", "indian/playlist-alternatives-compatible.m3u"),
    ):
        if (destination / source).is_file():
            try:
                export_compatible(destination / source, destination / target)
                compatible.append(target)
            except (OSError, UnicodeError, ValueError):
                # Optional compatibility variants must not block primary Pages.
                pass
    report["site"]["compatible_playlists"] = compatible
    # Simplified opt-in exports come only from already privacy-filtered Pages
    # inputs and stay separate for main and India. Never alter source playlists.
    simple_playlists = {}
    for source, alternate, target in (
        ("playlist.m3u", ALTERNATIVES_FILE, "playlist-simple.m3u"),
        ("indian/playlist.m3u", "indian/playlist-alternatives.m3u", "indian/playlist-simple.m3u"),
    ):
        if (destination / source).is_file():
            try:
                alternate_path = destination / alternate
                simple_playlists[target] = export_simple(
                    destination / source, destination / target,
                    alternate_path if alternate_path.is_file() else None,
                )
            except (OSError, UnicodeError, ValueError):
                pass
    report["site"]["simple_playlists"] = simple_playlists
    extra_formats: dict[str, int] = {}
    for source, target_dir, prefix, rows, title in (
        (
            "playlist.m3u",
            destination,
            "",
            report.get("channel_catalog"),
            "IPTV Playlist",
        ),
        (
            "indian/playlist.m3u",
            destination / "indian",
            "indian/",
            indian,
            "IPTV Indian Playlist",
        ),
    ):
        if (destination / source).is_file():
            try:
                extra_formats.update(
                    export_formats(
                        destination / source,
                        target_dir,
                        prefix=prefix,
                        catalog_rows=rows,
                        generated_at=str(report.get("generated_at", "")),
                        title=title,
                    )
                )
            except (OSError, UnicodeError, ValueError):
                pass
    report["site"]["extra_formats"] = extra_formats
    epg_dir = root / ".cache/iptv/project-epg"
    guide_file = epg_dir / "guide.xml.gz"
    coverage_file = epg_dir / "coverage.json"
    if (
        not guide_file.is_symlink()
        and guide_file.is_file()
        and not coverage_file.is_symlink()
        and coverage_file.is_file()
        and (destination / "playlist.m3u").is_file()
    ):
        try:
            cov = read_json(coverage_file)
            if cov.get("sha256") == file_digest(guide_file):
                gap_data = epg_gaps_report(destination / "playlist.m3u", coverage_file, "main")
                atomic_write(destination / "epg/gaps.json", json_text(public_data(gap_data)))
                report["site"]["epg_gaps_file"] = "epg/gaps.json"
                if (destination / "indian/playlist.m3u").is_file():
                    try:
                        indian_gaps = epg_gaps_report(
                            destination / "indian/playlist.m3u", coverage_file, "indian"
                        )
                        atomic_write(
                            destination / "indian/epg/gaps.json",
                            json_text(public_data(indian_gaps)),
                        )
                        report["site"]["indian_epg_gaps_file"] = "indian/epg/gaps.json"
                    except (OSError, UnicodeError, ValueError, TypeError):
                        pass
            indian_guide = epg_dir / "indian-guide.xml.gz"
            if (
                not indian_guide.is_symlink()
                and indian_guide.is_file()
                and cov.get("indian_sha256")
                and cov.get("indian_sha256") == file_digest(indian_guide)
            ):
                report["site"]["indian_guide_file"] = "indian/guide.xml.gz"
            eastasia_guide = epg_dir / "eastasia-guide.xml.gz"
            if (
                not eastasia_guide.is_symlink()
                and eastasia_guide.is_file()
                and cov.get("eastasia_sha256")
                and cov.get("eastasia_sha256") == file_digest(eastasia_guide)
                and (destination / "eastasia/playlist.m3u").is_file()
            ):
                report["site"]["eastasia_guide_file"] = "eastasia/guide.xml.gz"
        except (OSError, UnicodeError, ValueError, TypeError):
            pass
    report["indian_catalog"] = indian
    report["eastasia_catalog"] = eastasia
    report["site"]["eastasia_playlists"] = [
        f"eastasia/{name}"
        for name in ("playlist.m3u", "playlist-alternatives.m3u", "playlist-stable.m3u")
        if (destination / "eastasia" / name).is_file()
    ]
    report["site"]["indian_alternatives"] = (
        destination / "indian/playlist-alternatives.m3u"
    ).is_file()
    ids = {c.attrs.get("tvg-id", "") for c in original}
    ids.update(c.get("tvg_id", "") for c in indian)
    ids.update(c.get("tvg_id", "") for c in eastasia)
    programmes = guide_programmes(root / ".cache/iptv/project-epg", ids - {""})
    ids_by_identity = {c.identity: c.attrs.get("tvg-id", "") for c in original}
    for row in report.get("channel_catalog", []):
        shows = programmes.get(ids_by_identity.get(row.get("identity"), ""), [])
        if shows:
            row["programmes"] = shows
        else:
            row.pop("programmes", None)
    for row in indian:
        shows = programmes.get(row.get("tvg_id", ""), [])
        if shows:
            row["programmes"] = shows
        else:
            row.pop("programmes", None)
    for row in eastasia:
        shows = programmes.get(row.get("tvg_id", ""), [])
        if shows:
            row["programmes"] = shows
        else:
            row.pop("programmes", None)
    # Program titles and Indian metadata also come from third parties.
    report = public_data(report)
    stats = root / "build_stats.txt"
    if stats.is_file() and not stats.is_symlink():
        atomic_write(destination / stats.name, stats.read_text(encoding="utf-8"))
    indian_stats = root / "indian/build_stats.txt"
    if indian_stats.is_file() and not indian_stats.is_symlink():
        (destination / "indian").mkdir(parents=True, exist_ok=True)
        atomic_write(destination / "indian/build_stats.txt", indian_stats.read_text(encoding="utf-8"))
    # Pages M3Us are privacy-filtered and re-rendered, so their byte digests differ
    # from the source-checkout publication manifest. Publish manifests for the exact
    # files clients will fetch, keeping main and Indian bundles independently versioned.
    write_manifest(destination)
    indian_playlist = destination / "indian" / "playlist.m3u"
    if indian_playlist.is_file():
        write_manifest(indian_playlist.parent)

    report["site"]["icons"] = write_icons(destination / "icons")
    from .logo_mirror import copy_logo_mirror

    mirrored_count = copy_logo_mirror(root / ".cache/iptv/logo-mirror", destination / "logos")
    if mirrored_count:
        report["site"]["logo_mirror_count"] = mirrored_count
    # The opt-in playback preview loads this file same-origin, only after an
    # explicit user click; it is vendored (Apache-2.0, see hls_js_LICENSE.txt).
    hls_player = Path(__file__).with_name("hls.min.js")
    if hls_player.is_file():
        atomic_write(destination / "hls.min.js", hls_player.read_text(encoding="utf-8"))
        report["site"]["hls_player"] = True
    # Script-free Persian end-user guide (TiviMate/VLC/Smarters/Kodi/...).
    from .user_guide import render_user_guide

    report["site"]["user_guide"] = "guide.html"
    public_report = {key: value for key, value in report.items() if key != "editor"}
    atomic_write(destination / "build_report.json", compact_json_text(public_report))
    atomic_write(destination / "last_run.json", json_text(telemetry))
    atomic_write(destination / "index.html", render_dashboard(report))
    atomic_write(destination / "guide.html", render_user_guide(public_report))
    atomic_write(destination / ".nojekyll", "")
    atomic_write(
        destination / "robots.txt",
        "User-agent: *\nDisallow: /\n" if preview else "User-agent: *\nAllow: /\n",
    )
    return {
        "status": "staged",
        "preview": preview,
        "channels": snapshot["channels"],
        "last_meaningful_publication": snapshot.get("generated_at"),
        "latest_run": runtime.get("generated_at"),
        "omitted_sensitive_streams": report["site"]["omitted_sensitive_streams"],
    }


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--runtime", type=Path, default=Path(".cache/iptv/last_run.json"))
    parser.add_argument("--output", type=Path, default=Path(".cache/pages-site"))
    parser.add_argument("--preview", action="store_true")
    args = parser.parse_args(argv)
    try:
        print(json_text(stage_site(args.root, args.runtime, args.output, args.preview)))
        return 0
    except (OSError, ValueError, TypeError) as error:
        print(f"Pages staging failed: {type(error).__name__}: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
