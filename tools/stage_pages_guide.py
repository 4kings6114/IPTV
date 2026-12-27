"""Copy the last valid project guide and coverage report into the Pages site."""

from __future__ import annotations

import gzip
import shutil
import sys
from pathlib import Path

from iptv_builder.project_epg import file_digest, split_xmltv_by_day
from iptv_builder.publication import refresh_manifest_artifacts
from iptv_builder.storage import read_json


def valid_gzip(path: Path) -> bool:
    try:
        with gzip.open(path, "rb") as handle:
            while handle.read(1 << 20):
                pass
        return True
    except (OSError, EOFError):
        return False


def stage_day_files(guide_path: Path, dest_dir: Path) -> int:
    """Write guide-YYYY-MM-DD.xml.gz siblings next to a staged full guide."""
    try:
        text = gzip.decompress(guide_path.read_bytes()).decode("utf-8")
    except (OSError, EOFError, UnicodeDecodeError):
        print(f"::warning::Could not split guide by day: {guide_path}")
        return 0
    days = split_xmltv_by_day(text)
    for day, xml_text in days.items():
        payload = gzip.compress(xml_text.encode("utf-8"), compresslevel=6, mtime=0)
        (dest_dir / f"guide-{day}.xml.gz").write_bytes(payload)
    return len(days)


def stage(root: Path) -> bool:
    source = root / ".cache/iptv/project-epg"
    site = root / ".cache/pages-site"
    guide = source / "guide.xml.gz"
    if not (guide.is_file() and valid_gzip(guide)):
        print("::warning::No valid project EPG is available yet; playlists remain usable.")
        return False
    (site / "epg").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(guide, site / "epg/guide.xml.gz")
    main_days = stage_day_files(site / "epg/guide.xml.gz", site / "epg")
    report = read_json(source / "coverage.json")
    if report.get("sha256") == file_digest(guide):
        shutil.copyfile(source / "coverage.json", site / "epg/coverage.json")
    else:
        print("::warning::EPG coverage report does not match the guide; omitting report.")
    indian_days = 0
    indian_guide = source / "indian-guide.xml.gz"
    if (
        indian_guide.is_file()
        and report.get("indian_sha256")
        and report.get("indian_sha256") == file_digest(indian_guide)
    ):
        (site / "indian").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(indian_guide, site / "indian/guide.xml.gz")
        indian_days = stage_day_files(site / "indian/guide.xml.gz", site / "indian")
    eastasia_days = 0
    eastasia_guide = source / "eastasia-guide.xml.gz"
    if (
        eastasia_guide.is_file()
        and report.get("eastasia_sha256")
        and report.get("eastasia_sha256") == file_digest(eastasia_guide)
    ):
        (site / "eastasia").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(eastasia_guide, site / "eastasia/guide.xml.gz")
        eastasia_days = stage_day_files(site / "eastasia/guide.xml.gz", site / "eastasia")
    refreshed = refresh_manifest_artifacts(site)
    indian_manifest = site / "indian" / "publication.json"
    if indian_manifest.is_file():
        refresh_manifest_artifacts(site / "indian")
    print(
        f"Staged EPG day files (main={main_days}, indian={indian_days}, "
        f"eastasia={eastasia_days}); manifest artifacts refreshed: {refreshed is not None}"
    )
    return True


def main() -> int:
    stage(Path("."))
    return 0


if __name__ == "__main__":
    sys.exit(main())
