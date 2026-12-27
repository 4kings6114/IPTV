"""Offline publication verification and reproducible content manifests."""

import hashlib
import re
from collections import Counter
from pathlib import Path

from .catalog import LEGACY_GROUPS
from .m3u import http_url, parse, validate_output
from .privacy import guide_urls, public_channel, sensitive_url
from .storage import atomic_write, compact_json_text, read_json

# Non-playlist files that clients may skip re-downloading when their digest
# is unchanged. They live in a separate top-level "artifacts" object so older
# clients (which strictly validate the "files" names as *.m3u) keep working.
ARTIFACT_FILES = (
    "build_summary.json",
    "playlist-version.json",
    "epg/coverage.json",
    "logos/manifest.json",
)
ARTIFACT_GLOBS = (
    "epg/guide*.xml.gz",
    "indian/guide*.xml.gz",
    "eastasia/guide*.xml.gz",
    "guide*.xml.gz",
)
_SAFE_ARTIFACT_PATH = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]*$")


def _collect_artifacts(root: Path) -> dict[str, dict]:
    """Digest/size for every known non-playlist artifact present under root."""
    candidates = set(ARTIFACT_FILES)
    for pattern in ARTIFACT_GLOBS:
        for path in root.glob(pattern):
            if path.is_file():
                candidates.add(path.relative_to(root).as_posix())
    artifacts = {}
    for relative in sorted(candidates):
        path = root / relative
        if not path.is_file() or path.is_symlink():
            continue
        body = path.read_bytes()
        artifacts[relative] = {
            "sha256": hashlib.sha256(body).hexdigest(),
            "bytes": len(body),
        }
    return artifacts


def verify_files(files: dict[str, str]) -> None:
    for name, text in files.items():
        if not name.endswith(".m3u"):
            continue
        channels = parse(text)
        validate_output(text, len(channels))
        header = next(
            (line for line in text.lstrip("\ufeff").splitlines() if line.strip()), ""
        )
        for url in guide_urls(header):
            if "|" in url or not http_url(url) or sensitive_url(url):
                raise ValueError(f"Potentially sensitive guide URL in {name}")
        if any(public_channel(channel) != channel for channel in channels):
            raise ValueError(f"Potentially sensitive channel metadata in {name}")
        if any(channel.group in LEGACY_GROUPS for channel in channels):
            raise ValueError(f"Legacy regional category in {name}")
        # Alternatives deliberately contain multiple variants of one identity.
        keys = [(channel.identity, channel.probe_key) for channel in channels]
        if len(keys) != len(set(keys)):
            raise ValueError(f"Duplicate channel/request in {name}")


def write_manifest(root: Path) -> dict:
    files = {}
    for path in sorted(root.glob("*.m3u")):
        body = path.read_bytes()
        files[path.name] = {
            "sha256": hashlib.sha256(body).hexdigest(),
            "bytes": len(body),
            "channels": len(parse(body.decode("utf-8"))),
        }
    manifest = {"schema_version": 1, "files": files}
    artifacts = _collect_artifacts(root)
    if artifacts:
        manifest["artifacts"] = artifacts
    manifest["revision"] = hashlib.sha256(compact_json_text(manifest).encode()).hexdigest()
    atomic_write(root / "publication.json", compact_json_text(manifest))
    return manifest


def refresh_manifest_artifacts(root: Path) -> dict | None:
    """Recompute only the artifacts section (and revision) of a written manifest.

    Pages staging adds guide files after the site manifest is first written;
    this refreshes their digests in place and leaves the playlist "files"
    section byte-identical. Returns None when there is no usable manifest.
    """
    path = root / "publication.json"
    if not path.is_file():
        return None
    manifest = read_json(path)
    if not isinstance(manifest, dict) or not isinstance(manifest.get("files"), dict):
        return None
    manifest.pop("revision", None)
    artifacts = _collect_artifacts(root)
    if artifacts:
        manifest["artifacts"] = artifacts
    else:
        manifest.pop("artifacts", None)
    manifest["revision"] = hashlib.sha256(compact_json_text(manifest).encode()).hexdigest()
    atomic_write(path, compact_json_text(manifest))
    return manifest


def verify_manifest(root: Path) -> None:
    manifest = read_json(root / "publication.json")
    if not isinstance(manifest.get("files"), dict) or "playlist.m3u" not in manifest["files"]:
        raise ValueError("Missing publication manifest")
    revision = manifest.pop("revision", None)
    if hashlib.sha256(compact_json_text(manifest).encode()).hexdigest() != revision:
        raise ValueError("Publication revision mismatch")
    for name, info in manifest["files"].items():
        if not re.fullmatch(r"[a-z0-9-]+\.m3u", name):
            raise ValueError("Unsafe manifest filename")
        if hashlib.sha256((root / name).read_bytes()).hexdigest() != info["sha256"]:
            raise ValueError(f"Publication checksum mismatch: {name}")
    artifacts = manifest.get("artifacts")
    if artifacts is not None:
        if not isinstance(artifacts, dict):
            raise ValueError("Invalid publication artifacts")
        for relative, info in artifacts.items():
            if not _SAFE_ARTIFACT_PATH.fullmatch(relative) or ".." in relative.split("/"):
                raise ValueError("Unsafe publication artifact path")
            if not isinstance(info, dict):
                raise ValueError(f"Invalid publication artifact metadata: {relative}")
            target = root / relative
            if not target.is_file():
                raise ValueError(f"Missing publication artifact: {relative}")
            body = target.read_bytes()
            if hashlib.sha256(body).hexdigest() != info.get("sha256") or len(body) != info.get("bytes"):
                raise ValueError(f"Publication artifact checksum mismatch: {relative}")


def category_changes(previous, current) -> dict:
    before = {channel.identity: channel.group for channel in previous}
    moves = Counter(
        (before[channel.identity], channel.group)
        for channel in current
        if channel.identity in before and before[channel.identity] != channel.group
    )
    return {
        "moved": sum(moves.values()),
        "routes": [
            {"from": old, "to": new, "count": count} for (old, new), count in sorted(moves.items())
        ],
    }


def archive_release(root: Path, keep: int = 7) -> Path:
    """Keep bounded coherent output bundles, not credentials or source caches."""
    import zipfile

    manifest = write_manifest(root)
    folder = root / ".cache/iptv/releases"
    folder.mkdir(parents=True, exist_ok=True)
    target = folder / (manifest["revision"] + ".zip")
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        for name in [
            *manifest["files"],
            "publication.json",
            "build_summary.json",
            "build_stats.txt",
        ]:
            path = root / name
            if path.is_file():
                archive.write(path, name)
    target.touch()
    for old in sorted(folder.glob("*.zip"), key=lambda path: path.stat().st_mtime, reverse=True)[
        keep:
    ]:
        old.unlink()
    return target


def restore_release(root: Path, snapshot: Path, dry_run: bool = True) -> list[str]:
    """Validate the complete bundle before touching any live files."""
    import tempfile
    import zipfile

    from .storage import build_lock, publish_files

    with build_lock(root), tempfile.TemporaryDirectory() as temp:
        stage = Path(temp)
        outputs = {}
        with zipfile.ZipFile(snapshot) as archive:
            if (
                len(archive.infolist()) > 200
                or sum(item.file_size for item in archive.infolist()) > 128 * 1024 * 1024
            ):
                raise ValueError("Snapshot exceeds limits")
            for item in archive.infolist():
                if not re.fullmatch(r"[a-z0-9-]+\.(?:m3u|json|txt)", item.filename):
                    raise ValueError("Unsafe snapshot entry")
                if item.filename in outputs:
                    raise ValueError("Duplicate snapshot entry")
                outputs[item.filename] = archive.read(item).decode("utf-8")
                (stage / item.filename).write_text(outputs[item.filename], encoding="utf-8")
        verify_manifest(stage)
        if not parse(outputs.get("playlist.m3u", "")):
            raise ValueError("Snapshot has no primary playlist")
        if not dry_run:
            archive_release(root)
            publish_files(root, outputs)
        return sorted(outputs)
