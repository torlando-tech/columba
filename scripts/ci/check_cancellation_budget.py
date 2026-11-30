#!/usr/bin/env python3
"""Freeze the CancellationException-swallow backlog; fail when it grows.

Greptile's #1 recurring P1 in this repo is cancellation/lifecycle: a
`catch (e: Exception)` or `runCatching` inside a suspend/coroutine scope that
swallows `CancellationException` keeps work alive (or reports failure) after the
scope is cancelled. 335 such catch sites and 140 runCatching-in-scope uses
existed on `github/main` 2026-11-30.

This is a ratchet, not a detekt rule: the heuristic below is deliberately
conservative (it only counts, never auto-fails a specific line as "fixed"), so it
can land without a 300-entry baseline. The budget must only go DOWN — when a
cleanup lands, lower the constant in the same commit. A real
`CancellationRethrow` detekt rule can replace this once the backlog is small.

Fix shape: `if (e is CancellationException) throw e` before the error handling,
or catch only the specific exception types the call can throw.
"""

import os
import pathlib
import re
import sys

ROOTS = [
    "app/src/main",
    "data/src/main",
    "domain/src/main",
    "rns-api/src/main",
    "rns-host/src/main",
    "rns-ipc/src/main",
    "rns-stats/src/main",
    "rns-backend-kt/src/main",
    "rns-backend-py/src/main",
]

CATCH_BUDGET = int(os.environ.get("CATCH_BUDGET", "335"))
RUNCATCHING_BUDGET = int(os.environ.get("RUNCATCHING_BUDGET", "140"))

CATCH = re.compile(r"catch \(\s*(\w+)\s*:\s*(Exception|Throwable)\s*\)")
SCOPE = re.compile(r"suspend fun |\blaunch\s*[({]|\basync\s*[({]")
RUN_CATCHING = re.compile(r"\brunCatching\b")
LOOKAHEAD = 14


def kt_files():
    for root in ROOTS:
        for dirpath, _dirnames, filenames in os.walk(root):
            if "/build" in dirpath or "/generated" in dirpath:
                continue
            for name in filenames:
                if name.endswith(".kt"):
                    yield pathlib.Path(dirpath, name)


def scopes(lines):
    """Return (start, end) line ranges of suspend fun / launch / async blocks."""
    depth = []
    d = 0
    for line in lines:
        d += line.count("{") - line.count("}")
        depth.append(d)

    spans = []
    for i, line in enumerate(lines):
        if not SCOPE.search(line) or "{" not in line:
            continue
        base = depth[i] - 1
        end = next((j for j in range(i, len(lines)) if depth[j] == base), len(lines) - 1)
        spans.append((i, end))
    return spans


def main() -> int:
    catches = 0
    run_catching = 0
    catch_hotspots = []

    for path in kt_files():
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        spans = scopes(lines)
        if not spans:
            continue

        def in_scope(idx: int) -> bool:
            return any(a <= idx <= b for a, b in spans)

        hits = 0
        for i, line in enumerate(lines):
            if CATCH.search(line) and in_scope(i):
                window = "\n".join(lines[i : i + LOOKAHEAD])
                if "CancellationException" not in window and not re.search(r"\bthrow\b", window):
                    catches += 1
                    hits += 1

        for i, line in enumerate(lines):
            if RUN_CATCHING.search(line) and in_scope(i):
                run_catching += 1
                hits += 1

        if hits:
            catch_hotspots.append((hits, str(path)))

    print(f"cancellation-swallow catch sites: {catches} (budget {CATCH_BUDGET})")
    print(f"runCatching in coroutine scopes: {run_catching} (budget {RUNCATCHING_BUDGET})")
    print("worst files:")
    for hits, path in sorted(catch_hotspots, reverse=True)[:8]:
        print(f"  {hits:3d} {path}")

    grew = catches > CATCH_BUDGET or run_catching > RUNCATCHING_BUDGET
    if grew:
        print("::error::Cancellation-swallow backlog grew past the frozen budget")
        print("Rethrow CancellationException (or catch specific types) in new coroutine code.")
        return 1

    print("✓ cancellation-swallow budget OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
