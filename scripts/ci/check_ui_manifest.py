#!/usr/bin/env python3
"""Fail CI when a UI-harness manifest file has an unwaived harness gap.

This is the promoted, committed form of the UI-extraction harness's final
definition-of-done audit (`.scratch/ui-extraction-harness/capstone/audit_manifest.sh`
+ `waivers.txt`, 2026-12-06 closeout). The manifest of FILES is regenerated from
the tree here; the waiver LEDGER is the committed, reviewer-visible part:
`scripts/ui-harness-waivers.txt`.

Layers (plan-harness.md §1), per manifest file under `ui/components` + `ui/screens`:

    A  semantics snapshot    <Name>SemanticsTest.kt
    B  interaction contract  <Name>Test.kt
    C  config variants       <Name>FontScaleTest.kt AND <Name>LandscapeTest.kt
                               (required for screens only; components need A + B)

`<Name>` may be the manifest file's stem or any PUBLIC composable it declares —
one test file may cover a file under either name. Public-composable parsing and
the exact-name rule are shared with scripts/check_layerb_coverage.py, whose
layer-A/B ratchets govern per-composable gaps; names frozen in those ratchet
baselines are subtracted here too, so this gate adds exactly one thing: the
per-FILE layer-C and scope-row ledger that the ratchets do not express.

A ledger row applies only when the file is in the manifest AND its current
missing layer set EXACTLY equals the row's set; anything else re-surfaces as a
STALE row and fails the check, so a row must be pruned when its gap closes —
never silently dropped.

Deterministic and offline: reads the checked-out tree only — no git, no network,
no Gradle.

Usage:
    check_ui_manifest.py [--waivers PATH] [--root PATH] [--quiet]
Exit: 0 = no unwaived gaps and no stale ledger rows, 1 = gap or stale row,
2 = usage or IO error.
"""

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import check_layerb_coverage as lbc  # noqa: E402

WAIVERS = "scripts/ui-harness-waivers.txt"
MANIFEST_ROOTS = ["app/src/main/java/network/columba/app/ui/components",
                  "app/src/main/java/network/columba/app/ui/screens",
                  "ui/src/main/java/network/columba/app/ui/components",
                  "ui/src/main/java/network/columba/app/ui/screens"]
SCREENS_MARKERS = ["app/src/main/java/network/columba/app/ui/screens/",
                   "ui/src/main/java/network/columba/app/ui/screens/"]

# <Name> -> test-file suffix per layer; C demands BOTH of its suffixes.
LAYER_SUFFIXES = {
    "A": ["SemanticsTest.kt"],
    "B": ["Test.kt"],
    "C": ["FontScaleTest.kt", "LandscapeTest.kt"],
}
LAYER_ORDER = ["A", "B", "C"]


def manifest(root):
    """sorted [(rel path, [public composable names])] for every file with @Composable."""
    entries = []
    present_roots = 0
    for rel_root in MANIFEST_ROOTS:
        ui_root = root / rel_root
        if not ui_root.is_dir():
            # A root that has not been populated contributes no manifest files
            # (mirrors check_layerb_coverage's absent-root handling); the gate
            # still fails if NO manifest root exists at all. The :app components
            # root disappears once its last files move to :ui, so it is tolerated
            # alongside the :ui roots.
            if any((root / other).is_dir() for other in MANIFEST_ROOTS):
                continue
            raise OSError(f"UI source root missing: {rel_root}")
        present_roots += 1
        for path in sorted(ui_root.rglob("*.kt")):
            if "@Composable" not in path.read_text(encoding="utf-8"):
                continue
            rel = path.relative_to(root).as_posix()
            entries.append((rel, lbc.composables_in(path.read_text(encoding="utf-8"))))
    if present_roots == 0:
        raise OSError("no UI source root found: " + ", ".join(MANIFEST_ROOTS))
    return entries


def missing_layers(rel, stem, names, test_files):
    """sorted layer letters the file's own tests do not cover (C: screens only)."""
    candidates = {stem, *names}
    missing = []
    for layer in LAYER_ORDER:
        if layer == "C" and not any(marker in rel for marker in SCREENS_MARKERS):
            continue
        covered = all(
            any(f"{name}{suffix}" in test_files for name in candidates)
            for suffix in LAYER_SUFFIXES[layer]
        )
        if not covered:
            missing.append(layer)
    return missing


def read_waivers(path):
    """[(path, layers, reason)] from the committed ledger ('#' comments allowed)."""
    rows = []
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = line.split("\t", 2)
        if len(parts) != 3 or not parts[2].strip():
            raise ValueError(f"{path}:{line_no}: expected '<path>\\t<layers>\\t<reason>', got: {line!r}")
        layers = [layer.strip().upper() for layer in parts[1].split(",")]
        if sorted(layers) != sorted(set(layers)) or any(layer not in LAYER_ORDER for layer in layers):
            raise ValueError(f"{path}:{line_no}: bad layer set {parts[1]!r}")
        rows.append((parts[0].strip(), layers, parts[2].strip()))
    return rows


def read_baseline_names(path):
    """Composable names frozen in a Layer-A/B ratchet baseline, or an empty set."""
    if not path.is_file():
        return set()
    return {
        entry
        for line in path.read_text(encoding="utf-8").splitlines()
        if (entry := line.strip()) and not entry.startswith("#")
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--waivers", default=WAIVERS, help="committed waiver ledger path")
    parser.add_argument("--root", default=".", help="repository root to scan")
    parser.add_argument("--quiet", action="store_true", help="print only the summary")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    waivers_path = Path(args.waivers)
    if not waivers_path.is_absolute():
        waivers_path = root / waivers_path

    try:
        entries = manifest(root)
        rows = read_waivers(waivers_path)
    except (OSError, ValueError) as error:
        print(f"UI manifest check: {error}", file=sys.stderr)
        return 2

    test_files = set()
    for rel_root in lbc.TEST_SOURCE_ROOTS:
        test_root = root / rel_root
        if test_root.is_dir():
            test_files.update(path.name for path in test_root.rglob("*.kt"))

    # Gaps already frozen in the per-composable Layer-A/B ratchet baselines are that
    # ratchet's business; this gate only judges per-FILE gaps beyond them.
    excused = set()
    for layer in ("a", "b"):
        excused |= read_baseline_names(root / lbc.LAYERS[layer]["baseline"])

    gaps = {}
    for rel, names in entries:
        missing = missing_layers(rel, Path(rel).stem, names, test_files)
        missing = [
            layer for layer in missing
            # A Layer-A/B gap whose public composables are all frozen in that ratchet's
            # baseline is the ratchet's business; layer C has no baseline to excuse it.
            if layer == "C" or not (names and all(name in excused for name in names))
        ]
        if missing:
            gaps[rel] = missing

    waived, stale = [], []

    used = set()
    for path, layers, reason in rows:
        if gaps.get(path) == layers:
            waived.append((path, layers, reason))
            used.add(path)
        else:
            stale.append((path, layers, reason, gaps.get(path)))

    failures = [(path, layers) for path, layers in sorted(gaps.items()) if path not in used]

    if not args.quiet:
        print(f"UI manifest: {len(entries)} files, "
              f"{len(waived)} waiver rows applied, {len(stale)} stale")
        for path, layers, reason in waived:
            print(f"  waived  {path}  {','.join(layers)}  ({reason.splitlines()[0][:60]})")
        for path, layers, reason, current in stale:
            state = f"now missing {','.join(current)}" if current else "no longer in the manifest"
            print(f"  STALE   {path}  ledger says {','.join(layers)} — {state}")
        for path, layers in failures:
            print(f"  GAP     {path}  missing {','.join(layers)}")

    if not failures and not stale:
        print("✓ UI manifest OK")
        return 0

    print("::error::UI harness manifest has unwaived gaps or stale waiver rows")
    print("Close the gap with a harness test, or (only for scope rows / impossible")
    print("layers) record a waiver in scripts/ui-harness-waivers.txt with evidence;")
    print("prune a row whose gap changed instead of widening it.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
