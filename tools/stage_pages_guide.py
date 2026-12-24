"""Copy the last valid project guide and coverage report into the Pages site."""

from __future__ import annotations

import gzip
import shutil
import sys
from pathlib import Path

from iptv_builder.project_epg import file_digest
from iptv_builder.storage import read_json


def valid_gzip(path: Path) -> bool:
    try:
        with gzip.open(path, "rb") as handle:
            while handle.read(1 << 20):
                pass
        return True
    except (OSError, EOFError):
        return False


def stage(root: Path) -> bool:
    source = root / ".cache/iptv/project-epg"
    site = root / ".cache/pages-site"
    guide = source / "guide.xml.gz"
    if not (guide.is_file() and valid_gzip(guide)):
        print("::warning::No valid project EPG is available yet; playlists remain usable.")
        return False
    (site / "epg").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(guide, site / "epg/guide.xml.gz")
    report = read_json(source / "coverage.json")
    if report.get("sha256") == file_digest(guide):
        shutil.copyfile(source / "coverage.json", site / "epg/coverage.json")
    else:
        print("::warning::EPG coverage report does not match the guide; omitting report.")
    indian_guide = source / "indian-guide.xml.gz"
    if (
        indian_guide.is_file()
        and report.get("indian_sha256")
        and report.get("indian_sha256") == file_digest(indian_guide)
    ):
        (site / "indian").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(indian_guide, site / "indian/guide.xml.gz")
    eastasia_guide = source / "eastasia-guide.xml.gz"
    if (
        eastasia_guide.is_file()
        and report.get("eastasia_sha256")
        and report.get("eastasia_sha256") == file_digest(eastasia_guide)
    ):
        (site / "eastasia").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(eastasia_guide, site / "eastasia/guide.xml.gz")
    return True


def main() -> int:
    stage(Path("."))
    return 0


if __name__ == "__main__":
    sys.exit(main())
