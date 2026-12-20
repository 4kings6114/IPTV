"""Local-only configuration, atomic state, and a cross-platform process lock."""

import json
import os
import re
import tempfile
from contextlib import contextmanager
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

DEFAULT_REPOSITORY = "4kings6114/IPTV"
POLL_CYCLE = (300, 600, 900, 1200, 1800, 3600)
HOUR_CYCLE = (-1, 9, 12, 17, 21)
QUIET_ON = (22, 7)


class ConfigurationError(ValueError):
    pass


@dataclass(frozen=True)
class Config:
    token: str = field(repr=False)
    repository: str = DEFAULT_REPOSITORY
    branch: str = "main"
    owner_chat_id: int | None = None
    poll_seconds: int = 300
    allow_workflow_dispatch: bool = False
    github_token: str = field(default="", repr=False)
    daily_important_check_hour: int = -1
    digest_hour: int = -1
    quiet_start: int = -1
    quiet_end: int = -1

    def __post_init__(self):
        if not re.fullmatch(r"\d{5,20}:[A-Za-z0-9_-]{20,200}", self.token):
            raise ConfigurationError(
                "Bot token format is invalid; enter it locally, never in chat."
            )
        if not re.fullmatch(r"[A-Za-z0-9-]+/[A-Za-z0-9_.-]+", self.repository):
            raise ConfigurationError("Repository must be owner/repository.")
        if self.repository.split("/")[1] in {".", ".."}:
            raise ConfigurationError("Invalid repository name.")
        if (
            not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,99}", self.branch)
            or ".." in self.branch
            or "//" in self.branch
            or self.branch.endswith("/")
        ):
            raise ConfigurationError("Invalid branch name.")
        if self.owner_chat_id is not None and (
            type(self.owner_chat_id) is not int or self.owner_chat_id <= 0
        ):
            raise ConfigurationError("Owner must be a positive private-chat ID.")
        if type(self.poll_seconds) is not int or not 120 <= self.poll_seconds <= 3600:
            raise ConfigurationError("poll_seconds must be between 120 and 3600 (default 300).")
        if type(self.allow_workflow_dispatch) is not bool:
            raise ConfigurationError("allow_workflow_dispatch must be boolean.")
        if not isinstance(self.github_token, str) or any(
            ord(char) < 32 for char in self.github_token
        ):
            raise ConfigurationError("github_token must be a clean string.")
        if type(self.daily_important_check_hour) is not int or not (
            -1 <= self.daily_important_check_hour <= 23
        ):
            raise ConfigurationError(
                "daily_important_check_hour must be -1 (disabled) or 0..23 (UTC)."
            )
        for name in ("digest_hour", "quiet_start", "quiet_end"):
            value = getattr(self, name)
            if type(value) is not int or not -1 <= value <= 23:
                raise ConfigurationError(f"{name} must be -1 (disabled) or 0..23 (UTC).")
        if self.quiet_start >= 0 and self.quiet_start == self.quiet_end:
            raise ConfigurationError("quiet_start and quiet_end must differ when enabled.")

    def data(self):
        out = {
            "token": self.token,
            "repository": self.repository,
            "branch": self.branch,
            "owner_chat_id": self.owner_chat_id,
            "poll_seconds": self.poll_seconds,
        }
        if self.allow_workflow_dispatch:
            out["allow_workflow_dispatch"] = True
        if self.github_token:
            out["github_token"] = self.github_token
        if self.daily_important_check_hour >= 0:
            out["daily_important_check_hour"] = self.daily_important_check_hour
        if self.digest_hour >= 0:
            out["digest_hour"] = self.digest_hour
        if self.quiet_start >= 0 and self.quiet_end >= 0:
            out["quiet_start"] = self.quiet_start
            out["quiet_end"] = self.quiet_end
        return out


def quiet_active(config, now_utc=None):
    """True when non-urgent automation pushes must be deferred."""
    start, end = config.quiet_start, config.quiet_end
    if start < 0 or end < 0 or start == end:
        return False
    hour = (now_utc or datetime.now(timezone.utc)).hour
    if start < end:
        return start <= hour < end
    return hour >= start or hour < end


def read_json(path: Path, default=None, maximum=8 * 1024 * 1024):
    if not path.exists():
        return {} if default is None else default
    if path.stat().st_size > maximum:
        raise ConfigurationError("Local data file is too large.")
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise ConfigurationError(
            "Cannot read local JSON; keep a backup before resetting data."
        ) from error
    if not isinstance(value, dict):
        raise ConfigurationError("Local JSON must be an object.")
    return value


def atomic_json(path: Path, data: dict):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    descriptor, temporary = tempfile.mkstemp(prefix=".write-", dir=path.parent)
    try:
        with os.fdopen(descriptor, "w", encoding="utf-8") as handle:
            json.dump(data, handle, ensure_ascii=False, separators=(",", ":"))
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(temporary, path)
        if os.name != "nt":
            path.chmod(0o600)
    finally:
        Path(temporary).unlink(missing_ok=True)


def load_config(path: Path) -> Config:
    data = read_json(path, maximum=16384)
    if set(data) - {
        "token",
        "repository",
        "branch",
        "owner_chat_id",
        "poll_seconds",
        "allow_workflow_dispatch",
        "github_token",
        "daily_important_check_hour",
        "digest_hour",
        "quiet_start",
        "quiet_end",
    }:
        raise ConfigurationError("Unknown configuration key.")
    try:
        return Config(**data)
    except TypeError as error:
        raise ConfigurationError(
            "Configuration is missing a required field or has invalid types."
        ) from error


@contextmanager
def instance_lock(path: Path):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with path.open("a+b") as handle:
        if path.stat().st_size == 0:
            handle.write(b"0")
            handle.flush()
        handle.seek(0)
        try:
            if os.name == "nt":
                import msvcrt

                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl

                fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            raise ConfigurationError(
                "Another local bot is already using this data folder."
            ) from error
        try:
            yield
        finally:
            handle.seek(0)
            if os.name == "nt":
                msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(handle, fcntl.LOCK_UN)
