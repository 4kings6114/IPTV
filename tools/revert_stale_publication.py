"""Revert the auto-update commit when the live Pages playlist failed verification.

Raw GitHub links and the Pages site must stay consistent: if deployment
succeeded but the live checksum never matched, the freshly pushed auto-update
commit is reverted so both surfaces keep serving the last known-good state.
"""

from __future__ import annotations

import os
import re
import subprocess
import sys

AUTO_UPDATE_SUBJECT = re.compile(r"Auto-update playlist \d{4}-\d{2}-\d{2}")


def subject_matches(subject: str) -> bool:
    return bool(AUTO_UPDATE_SUBJECT.fullmatch(subject.strip()))


def decide_action(remote_head: str, expected: str, subject: str) -> str:
    """Return revert, superseded, or not-auto for the fetched main tip."""
    if not expected or remote_head != expected:
        return "superseded"
    if not subject_matches(subject):
        return "not-auto"
    return "revert"


def git(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["git", *args], capture_output=True, text=True, check=False
    )


def _fail(message: str) -> int:
    print(f"::error::{message}", file=sys.stderr)
    return 1


def notify(subject: str) -> None:
    token, chat = os.environ.get("TG_TOKEN"), os.environ.get("TG_CHAT")
    if not token or not chat:
        print("::warning::Telegram secrets are not configured; rollback not announced.")
        return
    from iptv_builder.telegram import send_message

    repository = os.environ.get("GITHUB_REPOSITORY", "")
    run_id = os.environ.get("GITHUB_RUN_ID", "")
    text = "\n".join(
        (
            "↩️ انتشار خودکار بازگردانی شد",
            "استقرار Pages انجام شد اما محتوای زنده تأیید نشد؛ آخرین به‌روزرسانی خودکار "
            "revert شد تا نسخهٔ خام و سایت همسو بمانند.",
            f"کامیت بازگردانی‌شده: {subject}",
            f"https://github.com/{repository}/actions/runs/{run_id}",
        )
    )
    send_message(token, chat, text)
    print("Rollback announcement accepted by the Telegram API.")


def main() -> int:
    expected = os.environ.get("EXPECTED_HEAD", "")
    if not expected:
        return _fail("EXPECTED_HEAD is not set; refusing to guess what to revert.")
    fetch = git("fetch", "origin", "main")
    if fetch.returncode != 0:
        return _fail(f"git fetch failed: {fetch.stderr.strip()[:300]}")
    remote_head = git("rev-parse", "FETCH_HEAD").stdout.strip()
    subject = git("log", "-1", "--format=%s", "FETCH_HEAD").stdout.strip()
    action = decide_action(remote_head, expected, subject)
    if action == "superseded":
        print("::notice::main moved past this run; nothing to revert.")
        return 0
    if action == "not-auto":
        return _fail(f"Refusing to revert a non auto-update commit: {subject!r}")
    checkout = git("checkout", "-B", "main", "FETCH_HEAD")
    if checkout.returncode != 0:
        return _fail(f"checkout failed: {checkout.stderr.strip()[:300]}")
    revert = git("revert", "--no-edit", "HEAD")
    if revert.returncode != 0:
        return _fail(f"git revert failed: {revert.stderr.strip()[:300]}")
    push = git("push", "origin", "HEAD:main")
    if push.returncode != 0:
        return _fail(f"push rejected: {push.stderr.strip()[:300]}")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write(f"## Rollback\nReverted `{subject}` ({remote_head[:10]}) on main.\n")
    print(f"::notice::Reverted {subject} ({remote_head[:10]}); main and Pages agree again.")
    try:
        notify(subject)
    except Exception as error:
        print(f"::warning::Rollback announcement failed ({type(error).__name__}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
