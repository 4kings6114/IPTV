#!/usr/bin/env python3
"""Turn cargo test output into GitHub workflow annotations.

Usage: report_cargo_errors.py <cargo-output-log>

Emits up to 25 ::error:: annotations parsed from rustc compile errors
(error[E...] blocks with --> locations) and from test panics
("panicked at <path>:<line>:<col>: <msg>"). This keeps failures visible
through the check-runs annotations API even when raw job logs cannot be
downloaded.
"""

import re
import sys

MAX_ANNOTATIONS = 25


def sanitize(value: str) -> str:
    value = value.replace("%", "%25").replace("\r", " ").replace("\n", " ")
    return value.strip()[:500]


def annotate(path: str, line: int, title: str, message: str) -> None:
    if path.startswith("crates/"):
        path = "desktop-rust/" + path
    print(
        f"::error file={path},line={line},title={sanitize(title)}::{sanitize(message)}"
    )


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: report_cargo_errors.py <cargo-log>", file=sys.stderr)
        return 2
    try:
        with open(sys.argv[1], encoding="utf-8", errors="replace") as fh:
            raw = fh.read()
        raw = re.sub(r"\x1b\[[0-9;]*m", "", raw)  # strip ANSI colour codes
        lines = raw.splitlines()
    except OSError as exc:
        print(f"::error title=Rust errors::cannot read cargo log: {sanitize(str(exc))}")
        return 0

    count = 0
    i = 0
    while i < len(lines) and count < MAX_ANNOTATIONS:
        line = lines[i]
        failed = re.match(r"test (\S+) \.\.\. FAILED$", line.strip())
        if failed:
            print(
                "::error title=Failing Rust test::"
                + sanitize(failed.group(1))
            )
            count += 1
            i += 1
            continue
        err = re.match(r"error(\[E\d+\])?:\s*(.*)", line)
        if err and (err.group(1) or any("-->" in follow for follow in lines[i + 1 : i + 5])):
            message = err.group(2).strip()
            path, lineno = "", 1
            notes = []
            for follow in lines[i + 1 : i + 8]:
                loc = re.search(r"-->\s*([^:\s]+):(\d+):\d+", follow)
                if loc and not path:
                    path, lineno = loc.group(1), int(loc.group(2))
                stripped = follow.strip()
                if stripped.startswith("=") and len(notes) < 3:
                    notes.append(stripped)
            full = message
            if notes:
                full += " | " + " | ".join(notes)
            if path:
                annotate(path, lineno, "Rust compile error", full)
            else:
                print(f"::error title=Rust compile error::{sanitize(full)}")
            count += 1
            i += 1
            continue

        panic = re.search(r"panicked at ([^:\s]+):(\d+):\d+:\s*(.*)", line)
        if panic:
            message = panic.group(3).strip()
            if not message and i + 1 < len(lines):
                message = lines[i + 1].strip()
            annotate(
                panic.group(1),
                int(panic.group(2)),
                "Rust test panic",
                message,
            )
            count += 1
        i += 1

    if count == 0:
        tail = " | ".join(l.strip() for l in lines[-5:] if l.strip())
        print(f"::error title=Rust test failure::no parseable error block; tail: {sanitize(tail)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
