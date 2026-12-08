#!/usr/bin/env python3
"""Fail CI when Kotlin copy-paste exceeds the frozen budget.

`cpdCheck` is advisory (`ignoreFailures = true`) so the backlog is visible but not
blocking. This gate ratchets: the duplicated-line total may never grow, and must
shrink as the known copies are extracted. Run `./gradlew cpdCheck` first.

BUDGET rationale: 57 blocks / 1,659 duplicated lines measured on `github/main`
2026-11-30. Lower both constants when a cleanup lands.
"""

import pathlib
import re
import sys

REPORT = pathlib.Path("build/reports/cpd/cpdCheck.text")
BUDGET_LINES = 1610
BUDGET_BLOCKS = 56

FOUND = re.compile(r"Found a (\d+) line \((\d+) tokens\) duplication")


def summarize(text):
    """Return (duplicated lines, duplicate blocks) from a cpdCheck text report."""
    blocks = FOUND.findall(text)
    return sum(int(n) for n, _ in blocks), len(blocks)


def within_budget(lines, blocks, line_budget=BUDGET_LINES, block_budget=BUDGET_BLOCKS):
    return lines <= line_budget and blocks <= block_budget


def main() -> int:
    if not REPORT.is_file():
        print(f"::error::{REPORT} missing — run ./gradlew cpdCheck first")
        return 1

    lines, block_count = summarize(REPORT.read_text(encoding="utf-8", errors="replace"))
    print(f"CPD duplicated lines: {lines} (budget {BUDGET_LINES})")
    print(f"CPD duplicate blocks: {block_count} (budget {BUDGET_BLOCKS})")

    if within_budget(lines, block_count):
        print("✓ CPD duplication budget OK")
        return 0

    print("::error::CPD duplication grew past the frozen budget")
    print("Extract the duplicated block into one shared helper/composable instead of copying it.")
    print("Known targets: IncomingCallContent/call screens, AttachmentStorageManager, RNodeWizard, image pipeline.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
