#!/usr/bin/env python3
"""Fail when the fork/pip dependency pins drift from their documented record.

Two drift classes this catches (both have actually happened — the old
`columba-rns-fork-pin-matrix` skill carried stale SHAs it warned nobody about):

1. A `git+https://github.com/torlando-tech/<fork>@<sha>` pin in
   `rns-backend-py/build.gradle.kts` whose SHA is not recorded in
   `rns-backend-py/PINNED_VERSIONS.md` (doc drifts behind a bump).
2. A JitPack kt-library pin (`reticulumKt`, `lxmfKt`, `lxstKt` in
   `gradle/libs.versions.toml`) that is not an immutable tag-looking value —
   the "pin to commit SHA / tag, never a branch tip" rule of
   PINNED_VERSIONS.md applies to the Kotlin flavors too.

iOS-side pins (`Columba-iOS/support/fetch-wheels.sh`) live in the sibling repo
and are checked there.
"""

from __future__ import annotations

import pathlib
import re
import sys

PIP_DEP = re.compile(
    r'install\("git\+https://github\.com/torlando-tech/(?P<pkg>[^"@]+?)(?:\.git)?@(?P<ref>[^"]+)"\)'
)
SHA = re.compile(r"[0-9a-f]{7,40}")
KT_PIN = re.compile(r'^(?P<name>reticulumKt|lxmfKt|lxstKt)\s*=\s*"(?P<value>[^"]*)"', re.M)
TAG_SHAPE = re.compile(r"^v\d+\.\d+\.\d+[-.\w]*$")


def check(root: pathlib.Path) -> list[str]:
    errors: list[str] = []

    gradle = (root / "rns-backend-py/build.gradle.kts").read_text()
    doc = (root / "rns-backend-py/PINNED_VERSIONS.md").read_text()
    toml = (root / "gradle/libs.versions.toml").read_text()

    deps = PIP_DEP.findall(gradle)
    if not deps:
        errors.append(
            "no torlando-tech git+ pins parsed from rns-backend-py/build.gradle.kts "
            "— checker regex is stale, fix it (silently passing is worse than failing)"
        )
    for pkg, ref in deps:
        if not SHA.fullmatch(ref):
            errors.append(
                f"{pkg} pin @{ref} is not an immutable commit SHA — branch tips "
                "move silently; pin the rebased commit and record it in "
                "rns-backend-py/PINNED_VERSIONS.md"
            )
        elif ref not in doc:
            errors.append(
                f"{pkg} pin {ref} in build.gradle.kts is not recorded in "
                "rns-backend-py/PINNED_VERSIONS.md — update the doc in the same commit"
            )

    kt_pins = {m.group("name"): m.group("value") for m in KT_PIN.finditer(toml)}
    for name in ("reticulumKt", "lxmfKt", "lxstKt"):
        value = kt_pins.get(name)
        if value is None:
            errors.append(f"{name} missing from gradle/libs.versions.toml")
        elif not TAG_SHAPE.match(value):
            errors.append(
                f"{name} = \"{value}\" is not an immutable release tag (expected vX.Y.Z) — "
                "branch tips move; pin a tag (see rns-backend-py/PINNED_VERSIONS.md policy)"
            )

    return errors


def main() -> int:
    root = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else pathlib.Path.cwd()
    errors = check(root)
    if errors:
        print("pin drift detected:", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1
    print("pins consistent (pip SHAs recorded; kt pins are immutable tags)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
