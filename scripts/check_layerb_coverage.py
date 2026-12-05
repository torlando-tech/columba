#!/usr/bin/env python3
"""Ratchet: every public UI composable needs a Layer-B interaction-contract test.

The UI extraction harness (`.scratch/ui-extraction-harness/plan-harness.md` §1) pins each
public composable with three layers; Layer B is the interaction contract in
`<Name>Test.kt` (state in -> UI out: clicks fire the right callback with the right
argument). Without a gate, the coverage that campaign bought decays the moment a new
composable lands, and the `:ui` extraction in `plan-migration.md` would ship
uncharacterized surfaces.

Rule: for every public composable declared at top level in a file under UI_SOURCE_ROOTS,
a file named `<Name>Test.kt` must exist under TEST_SOURCE_ROOTS. The composables that
lack one today are frozen in the baseline file, so the set may only shrink: any composable
outside the baseline with no test fails the check, and a baseline entry that has gained a
test (or disappeared) also fails, because an unpruned baseline would let the same gap
reopen unnoticed. `--write` regenerates the file from the tree and refuses to add a name,
so the only way to grow the baseline is to hand-edit it, where a reviewer can see it.

Layer A (`<Name>SemanticsTest.kt`) and Layer C (`<Name>FontScaleTest.kt` /
`<Name>LandscapeTest.kt`) deliberately do NOT satisfy the check: they pin the semantics
tree and reachability, not the interaction contract.

Scope limits, on purpose: only public composables are gated (the harness plan's unit of
work; `private`/`internal`/`protected`/`@RestrictTo` count as non-public), only an exact
`<Name>Test.kt` counts as a match, and that file is checked for existence only — how
rigorous the test itself is stays the harness plan's job (its mutation-proof rule) and the
reviewer's.

Deterministic and offline: reads the checked-out tree only — no git, no network, no
Gradle. Same result on any machine at any commit.

Usage:
    check_layerb_coverage.py [--write] [--baseline PATH] [--root PATH] [--quiet]
Exit: 0 = no new gaps, 1 = new gap / stale baseline entry / a --write that would grow the
baseline, 2 = usage or IO error.
"""

import argparse
import re
import sys
from pathlib import Path

# UI source roots whose public composables are gated. `plan-migration.md` moves this tree
# into a `:ui` module; add its source root here when that lands.
UI_SOURCE_ROOTS = ["app/src/main/java/network/columba/app/ui"]

# Where a Layer-B test may live: the Robolectric unit-test source sets, which is where the
# harness runs and where CI shards tests from (app/build.gradle.kts `testShard` block).
TEST_SOURCE_ROOTS = ["app/src/test", "app/src/testSentry", "app/src/testNoSentry"]

DEFAULT_BASELINE = "scripts/layerb-coverage-baseline.txt"

# Declaration modifiers that may precede `fun` at top level.
DECL_KEYWORDS = (
    "private",
    "internal",
    "protected",
    "public",
    "open",
    "abstract",
    "final",
    "suspend",
    "inline",
    "operator",
    "tailrec",
    "infix",
    "expect",
    "actual",
)

TOP_LEVEL_FUN = re.compile(
    r"^(?P<mods>(?:(?:%s)\s+)*?)fun\s+(?:<[^>]*>\s*)?(?P<name>[A-Za-z_]\w*)\s*[<(]"
    % "|".join(DECL_KEYWORDS)
)
NON_PUBLIC_MODIFIERS = ("private", "internal", "protected")
# One annotation opening a line: `@Composable`, `@Composable(...)`,
# `@androidx.compose.runtime.Composable`, `@Preview(name = "x")`.
LEADING_ANNOTATION = re.compile(r"@(?:[A-Za-z_]\w*\.)*(?P<name>[A-Za-z_]\w*)[ \t]*")
# Compose naming convention: composables start with an uppercase letter, so
# `@Composable fun textModifier(...)` helpers are out of scope.
COMPOSE_NAME = re.compile(r"^[A-Z]")
# Annotations that mark a composable as outside the public surface.
RESTRICTED_ANNOTATIONS = frozenset({"RestrictTo", "VisibleForTesting", "InternalApi"})

BASELINE_HEADER = """\
# Layer-B coverage ratchet baseline: public composables under
# app/src/main/java/network/columba/app/ui/ that have no `<Name>Test.kt`.
#
# CI job `Code Quality` (step `Check Layer-B coverage ratchet`, running
# scripts/check_layerb_coverage.py) fails when a public composable outside this list
# has no Layer-B test, so this list may only SHRINK. Adding a name here to get a green
# check is the wrong fix: write the test instead (harness plan §1 Layer B — render the
# real composable, assert the callbacks fire with the right arguments).
#
# After a test lands, shrink this file and commit it:
#     python3 scripts/check_layerb_coverage.py --write
#
# One name per line (the composable, not the file: the test name derives from it, so
# moving or splitting the source file never re-opens a closed gap).
"""

def strip_line_comment(line):
    """`line` with a trailing `//` comment removed, honoring string and char literals.

    `@Composable // wired from ViewModel.onSave` is still an annotation line; parsing the
    comment away first keeps such a line from being mistaken for a declaration (which
    would drop the annotation and let an untested composable escape the check).
    """
    quote = None
    pos = 0
    while pos < len(line):
        char = line[pos]
        if quote:
            if char == "\\":
                pos += 2
                continue
            if char == quote:
                quote = None
        elif char in "\"'":
            quote = char
        elif char == "/" and line[pos + 1 : pos + 2] == "/":
            return line[:pos].rstrip()
        pos += 1
    return line


def is_stateless_line(line):
    """Lines that never end an annotation block: blanks, comments, continuations.

    ktlint keeps top-level declarations and their annotations at column 0, so anything
    indented is a body line, a wrapped argument, or comment text — and a `)` closing
    annotation arguments that wrapped to column 0 must not drop the collected names.
    """
    if not line.strip() or line[0] in " \t":
        return True
    return line.startswith(("//", "/*", "*", "*/", ")"))


def leading_annotations(line):
    """(annotation simple names, remainder) for the annotations opening `line`.

    Consumes `@Name`, `@Name(args)`, the fully qualified `@a.b.c.Name` form (recorded
    under its simple name, which is how the checks below compare them), and several
    annotations on one line — `@Composable fun Foo()` is legal Kotlin. When an
    annotation's arguments wrap past the end of the line the remainder is empty, because
    the rest of the declaration arrives on later lines.
    """
    names = []
    pos = 0
    while True:
        match = LEADING_ANNOTATION.match(line, pos)
        if not match:
            return names, line[pos:]
        names.append(match.group("name").rsplit(".", 1)[-1])
        pos = match.end()
        if line[pos : pos + 1] != "(":
            continue
        depth = 0
        closed = False
        while pos < len(line):
            if line[pos] == "(":
                depth += 1
            elif line[pos] == ")":
                depth -= 1
                if depth == 0:
                    pos += 1
                    closed = True
                    break
            pos += 1
        if not closed:
            return names, ""
        while pos < len(line) and line[pos] in " \t":
            pos += 1


def composables_in(source):
    """Public top-level `@Composable` names in one .kt file, in declaration order.

    A declaration counts when it starts at column 0 (nested and class-member functions are
    indented), carries `@Composable` in its annotation block, is named like a composable
    (uppercase first letter), and is not `private`/`internal`/`protected` or restricted by
    `@RestrictTo`/`@VisibleForTesting`/`@InternalApi`. `@Preview` wrappers are skipped:
    they preview another composable, they are not a surface of their own. Trailing `//`
    comments are stripped before parsing, so they hide neither an annotation nor a `fun`.
    """
    found = []
    pending = []
    for raw_line in source.splitlines():
        if is_stateless_line(raw_line):
            continue
        line = strip_line_comment(raw_line)
        if not line:
            continue  # comment-only line: keeps the collected annotations
        names, remainder = leading_annotations(line)
        if not remainder:
            # Annotations only (or the head of a wrapped annotation): keep collecting.
            pending.extend(names)
            continue
        declared, pending = pending + names, []
        match = TOP_LEVEL_FUN.match(remainder)
        if not match:
            continue
        mods, name = match.group("mods"), match.group("name")
        if not COMPOSE_NAME.match(name) or "Composable" not in declared:
            continue
        if any(f"{kw} " in mods for kw in NON_PUBLIC_MODIFIERS):
            continue
        if RESTRICTED_ANNOTATIONS.intersection(declared) or "Preview" in declared:
            continue
        found.append(name)
    return found


def find_ui_composables(root):
    """composable name -> sorted repo-relative paths declaring it."""
    surfaces = {}
    for rel_root in UI_SOURCE_ROOTS:
        ui_root = root / rel_root
        if not ui_root.is_dir():
            raise OSError(f"UI source root missing: {rel_root}")
        for path in sorted(ui_root.rglob("*.kt")):
            rel = path.relative_to(root).as_posix()
            for name in composables_in(path.read_text(encoding="utf-8")):
                surfaces.setdefault(name, []).append(rel)
    return surfaces


def find_layerb_tests(root):
    """Layer-B test file names available to the gate (e.g. `AttachmentPanelTest.kt`)."""
    names = set()
    for rel_root in TEST_SOURCE_ROOTS:
        test_root = root / rel_root
        if not test_root.is_dir():
            continue
        names.update(path.name for path in test_root.rglob("*Test.kt"))
    return names


def gaps_for(root, layerb_tests):
    """sorted [(composable, [declaring paths])] with no `<composable>Test.kt`."""
    return sorted(
        (name, paths)
        for name, paths in find_ui_composables(root).items()
        if f"{name}Test.kt" not in layerb_tests
    )


def read_baseline(path):
    """Frozen gap names, or None when there is no baseline file to compare against.

    Comments and blanks are ignored. An existing file with no entries means "no gap is
    allowed" (the campaign finished), which is not the same as having no file at all.
    """
    if not path.is_file():
        return None
    return {
        entry
        for line in path.read_text(encoding="utf-8").splitlines()
        if (entry := line.strip()) and not entry.startswith("#")
    }


def write_baseline(path, gaps):
    lines = [BASELINE_HEADER.rstrip("\n")]
    lines.extend(name for name, _ in gaps)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write", action="store_true", help="rewrite the baseline from the tree")
    parser.add_argument("--baseline", default=DEFAULT_BASELINE, help="baseline file path")
    parser.add_argument("--root", default=".", help="repository root to scan")
    parser.add_argument("--quiet", action="store_true", help="print only the summary")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    baseline_path = Path(args.baseline)
    if not baseline_path.is_absolute():
        baseline_path = root / baseline_path

    try:
        gaps = gaps_for(root, find_layerb_tests(root))
    except OSError as error:
        print(f"Layer-B coverage check: cannot scan tree: {error}", file=sys.stderr)
        return 2

    frozen = read_baseline(baseline_path)

    if args.write:
        added = sorted({name for name, _ in gaps} - (frozen or set()))
        if frozen is not None and added:
            shown = "\n  ".join(added[:20])
            more = "" if len(added) <= 20 else f"\n  … and {len(added) - 20} more"
            print(
                f"Refusing to grow the baseline: {len(added)} composables would be added. A "
                "baseline entry means 'shipped without a Layer-B test', so freezing a new miss "
                f"here is the wrong fix — write the test. Offending names:\n  {shown}{more}",
                file=sys.stderr,
            )
            return 1
        write_baseline(baseline_path, gaps)
        was = "no file" if frozen is None else len(frozen)
        print(
            f"Wrote {len(gaps)} gap name(s) to {args.baseline} (was {was}); "
            "the baseline can only shrink."
        )
        return 0

    if frozen is None and gaps:
        print(
            "Layer-B coverage baseline is missing while gaps exist. Generate it once with "
            "`python3 scripts/check_layerb_coverage.py --write` and commit it.",
            file=sys.stderr,
        )
        return 2
    frozen = set() if frozen is None else frozen

    gap_names = {name for name, _ in gaps}
    new_gaps = [name for name, _ in gaps if name not in frozen]
    stale = sorted(frozen - gap_names)

    if not args.quiet:
        print(
            f"Layer-B coverage: {len(gap_names)} public composables without a "
            f"`<Name>Test.kt`, baseline allows {len(frozen)}."
        )
        for name, paths in gaps:
            if name in frozen:
                continue
            print(f"  NEW GAP: {name}  ({', '.join(paths)})")
        for name in stale:
            print(f"  STALE BASELINE ENTRY: {name}")

    if new_gaps:
        print(
            f"{len(new_gaps)} new UI composable(s) have no Layer-B interaction-contract "
            "test. Add `<Name>Test.kt` under app/src/test (harness plan §1 Layer B: render "
            "the real composable, assert the callbacks fire with the right arguments).",
            file=sys.stderr,
        )
    if stale:
        print(
            f"{len(stale)} baseline entry(ies) are no longer gaps. Prune them so the "
            "ratchet holds: `python3 scripts/check_layerb_coverage.py --write`.",
            file=sys.stderr,
        )
    if new_gaps or stale:
        return 1

    print(f"✓ Layer-B coverage ratchet OK ({len(gap_names)} gaps, all frozen in baseline)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
