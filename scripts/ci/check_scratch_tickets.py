#!/usr/bin/env python3
"""Validate the local Markdown issue tracker under .scratch/.

Executable form of the tracker conventions: the numbering scheme, the single
`Status:` line, its vocabulary, and `Blocked by:` syntax. Run from the repo
root (`python3 scripts/ci/check_scratch_tickets.py`); CI cannot check .scratch
(it is untracked), so pre-PR local runs are the gate.

Hard errors (fail the run):
- Each ticket has at most one `Status:` line in its first 15 lines; its first
  word is one of the canonical triage roles / wayfinding states (a trailing
  annotation after the token is free-form).
- `Blocked by:` lists `NN` numbers (comma-separated) or an explicit
  none-marker (`—`, `-`, `none`).
- Ticket files in `issues/` are named `NN-<slug>.md` and numbering starts at
  01.

Warnings (exit stays 0 — pre-convention backlog is grandfathered):
- tickets without a `Status:` line
- numbering gaps (deleted tickets)
"""

from __future__ import annotations

import pathlib
import re
import sys

VALID_STATUS = {
    # triage roles
    "needs-triage",
    "needs-info",
    "ready-for-agent",
    "ready-for-human",
    "wontfix",
    # wayfinding workflow states
    "open",
    "claimed",
    "resolved",
    "done",  # observed alias; keep vocabulary closed but honest
}

TICKET_NAME = re.compile(r"^(\d{2,3})-[A-Za-z0-9._-]+\.md$")
STATUS_ANY = re.compile(r"^Status:\s*(\S+)")
BLOCKED_LINE = re.compile(r"^Blocked by:\s*(.+)$")
BLOCKED_NONE = re.compile(r"^(?:—|none|n/?a|-[\s(]|-$)", re.I)


def check_feature(issues_dir: pathlib.Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    warnings: list[str] = []
    files = sorted(issues_dir.glob("*.md"))
    if not files:
        return errors, warnings

    numbers: list[int] = []
    for f in files:
        m = TICKET_NAME.match(f.name)
        if not m:
            errors.append(
                f"{f}: ticket files must be named NN-<slug>.md (numbered from 01, "
                "one ticket per file)"
            )
            continue
        numbers.append(int(m.group(1)))

        head = f.read_text(errors="replace").splitlines()[:15]
        statuses = [m for line in head if (m := STATUS_ANY.match(line))]
        if not statuses:
            warnings.append(f"{f}: no `Status:` line in the first 15 lines")
        elif len(statuses) > 1:
            errors.append(f"{f}: {len(statuses)} `Status:` lines in the head — exactly one")
        elif statuses[0].group(1) not in VALID_STATUS:
            errors.append(
                f"{f}: status {statuses[0].group(1)!r} not in "
                f"{sorted(VALID_STATUS)}"
            )

        for l in head:
            b = BLOCKED_LINE.match(l)
            if b and not BLOCKED_NONE.fullmatch(b.group(1).strip()) and not re.fullmatch(
                r"\d{2,3}(?:\s*,\s*\d{2,3})*", b.group(1).strip()
            ):
                errors.append(
                    f"{f}: `Blocked by:` must list comma-separated NN numbers or — : {b.group(1)!r}"
                )

    numbers.sort()  # filename order is lexicographic; gaps are numeric
    if numbers and numbers[0] not in (0, 1):
        errors.append(f"{issues_dir}: numbering must start at 00/01; found {numbers[0]} first")
    expected = list(range(numbers[0], numbers[-1] + 1)) if numbers else []
    if numbers != expected:
        warnings.append(f"{issues_dir}: numbering gaps: {numbers}")
    return errors, warnings


def main() -> int:
    root = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else pathlib.Path.cwd()
    scratch = root / ".scratch"
    if not scratch.is_dir():
        print("no .scratch/ — nothing to check")
        return 0
    all_errors: list[str] = []
    all_warnings: list[str] = []
    for d in sorted(scratch.glob("*/issues")):
        if d.is_dir():
            e, w = check_feature(d)
            all_errors += e
            all_warnings += w
    for w in all_warnings:
        print(f"warning: {w}", file=sys.stderr)
    if all_errors:
        print("scratch ticket layout violations:", file=sys.stderr)
        for e in all_errors:
            print(f"  - {e}", file=sys.stderr)
        return 1
    print(f"scratch tickets valid ({len(all_warnings)} grandfathered warnings)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
