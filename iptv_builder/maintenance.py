"""Promote independently produced, validated maintenance cache without publishing Git."""

import shutil
from pathlib import Path

from .logo_mirror import copy_logo_mirror
from .project_epg import file_digest
from .storage import read_json


def promote(root: Path) -> None:
    source = root / ".cache/maintenance"
    target = root / ".cache/iptv"
    guide = source / "project-epg/guide.xml.gz"
    report = read_json(source / "project-epg/coverage.json")
    old = read_json(target / "project-epg/coverage.json")
    if (
        guide.is_file()
        and report.get("sha256") == file_digest(guide)
        and str(report.get("generated_at", "")) >= str(old.get("generated_at", ""))
    ):
        destination = target / "project-epg"
        destination.mkdir(parents=True, exist_ok=True)
        for name in ["guide.xml.gz", "coverage.json"]:
            shutil.copyfile(source / "project-epg" / name, destination / name)
        indian = source / "project-epg/indian-guide.xml.gz"
        if indian.is_file() and report.get("indian_sha256") == file_digest(indian):
            shutil.copyfile(indian, destination / indian.name)
        eastasia = source / "project-epg/eastasia-guide.xml.gz"
        if eastasia.is_file() and report.get("eastasia_sha256") == file_digest(eastasia):
            shutil.copyfile(eastasia, destination / eastasia.name)
    manifest = source / "logo-mirror/manifest.json"
    existing = target / "logo-mirror/manifest.json"
    if manifest.is_file() and (
        not existing.is_file() or manifest.stat().st_mtime >= existing.stat().st_mtime
    ):
        # Existing sanitizer admits only known safe raster filenames and entries.
        copy_logo_mirror(source / "logo-mirror", target / "logo-mirror")


if __name__ == "__main__":
    promote(Path("."))
