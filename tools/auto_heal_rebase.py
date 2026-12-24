"""Recover when main moved during the build only by auto-update generated commits.

The publish pipeline builds for many minutes; a concurrent auto-update commit
on main used to fail the whole run even though our fresh output was perfectly
valid. This helper heals that case and refuses everything else:

* ``--mode staged``: the fresh generated output is staged but not committed.
  If every file changed between HEAD and the target is a generated allowlisted
  file, the branch is moved onto the target with ``git reset --mixed`` (the
  worktree keeps our fresh files) so staging can be rebuilt on top of it.
* ``--mode commit``: the auto-update commit exists but the push was rejected.
  If the same generated-only condition holds for ``HEAD~1..target``, the commit
  is rebased onto the target favouring our fresh generated files.

Any concurrent change to a non-generated file (code, config, inputs, docs) is
never healed: the caller must refuse the stale output instead.
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

from .stage_generated_files import (
    ARCHIVE_NAME,
    EASTASIA_NAMES,
    INDIAN_NAMES,
    PROFILE_NAME,
    ROOT_NAMES,
)

GENERATED_ROOT_NAMES = frozenset(ROOT_NAMES)
GENERATED_INDIAN_NAMES = frozenset(INDIAN_NAMES)
GENERATED_EASTASIA_NAMES = frozenset(EASTASIA_NAMES)


def is_generated_path(path: str) -> bool:
    """True only for paths the auto-update commit itself is allowed to touch."""
    if path in GENERATED_ROOT_NAMES:
        return True
    if PROFILE_NAME.fullmatch(path):
        return True
    if path.startswith("archive/") and ARCHIVE_NAME.fullmatch(path.split("/", 1)[1]):
        return True
    if path.startswith("indian/") and path.split("/", 1)[1] in GENERATED_INDIAN_NAMES:
        return True
    if path.startswith("eastasia/") and path.split("/", 1)[1] in GENERATED_EASTASIA_NAMES:
        return True
    return False


def generated_only(paths: list[str]) -> bool:
    return bool(paths) and all(is_generated_path(path) for path in paths)


def _git(*args: str, cwd: Path) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["git", *args], cwd=cwd, check=False, capture_output=True, text=True
    )


def changed_files(base: str, target: str, cwd: Path) -> list[str]:
    result = _git("diff", "--name-only", f"{base}..{target}", cwd=cwd)
    if result.returncode != 0:
        raise ValueError(f"git diff failed: {result.stderr.strip()}")
    return [line.strip() for line in result.stdout.splitlines() if line.strip()]


def heal(mode: str, target: str, cwd: Path) -> int:
    if mode == "staged":
        base = "HEAD"
    else:
        base = "HEAD~1"
    try:
        paths = changed_files(base, target, cwd)
    except ValueError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1
    if not generated_only(paths):
        listed = ", ".join(paths[:20]) or "(none)"
        print(
            f"::error::Concurrent non-generated changes ({listed}); refusing to heal.",
            file=sys.stderr,
        )
        return 1
    if mode == "staged":
        result = _git("reset", "--mixed", target, cwd=cwd)
    else:
        result = _git("rebase", "-X", "theirs", target, cwd=cwd)
        if result.returncode != 0:
            _git("rebase", "--abort", cwd=cwd)
    if result.returncode != 0:
        print(f"::error::git failed: {result.stderr.strip()}", file=sys.stderr)
        return 1
    print(f"Healed onto {target}: {len(paths)} generated file(s) moved concurrently.")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("staged", "commit"), required=True)
    parser.add_argument("--target", required=True)
    parser.add_argument("--root", type=Path, default=Path("."))
    args = parser.parse_args(argv)
    return heal(args.mode, args.target, args.root)


if __name__ == "__main__":
    raise SystemExit(main())
