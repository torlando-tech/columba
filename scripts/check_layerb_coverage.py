#!/usr/bin/env python3
"""Ratchet: every public UI composable needs a Layer-B and a Layer-A harness test.

The UI extraction harness (`.scratch/ui-extraction-harness/plan-harness.md` §1) pins each
public composable with three layers; Layer B is the interaction contract in
`<Name>Test.kt` (state in -> UI out: clicks fire the right callback with the right
argument), and Layer A is the semantics snapshot in `<Name>SemanticsTest.kt` (the
accessibility tree as committed text, catching modifier/semantics regressions). Without
a gate, the coverage that campaign bought decays the moment a new composable lands —
PR #1464 shipped `FullScreenScreen.kt` with no Layer-A snapshot exactly this way — and
the `:ui` extraction in `plan-migration.md` would ship uncharacterized surfaces.

Rule: for every public composable declared at top level in a file under UI_SOURCE_ROOTS,
a file named `<Name>Test.kt` (Layer B, `--layer b`) or `<Name>SemanticsTest.kt`
(Layer A, `--layer a`) must exist under TEST_SOURCE_ROOTS. The composables that
lack one today are frozen in the baseline file, so the set may only shrink: any composable
outside the baseline with no test fails the check, and a baseline entry that has gained a
test (or disappeared) also fails, because an unpruned baseline would let the same gap
reopen unnoticed. `--write` regenerates the file from the tree and refuses to add a name,
so the only way to grow the baseline is to hand-edit it, where a reviewer can see it.

Layer C (`<Name>FontScaleTest.kt` / `<Name>LandscapeTest.kt`) deliberately does NOT
satisfy either check: it pins reachability, not the semantics tree or the interaction
contract.

Scope limits, on purpose: only public composables are gated (the harness plan's unit of
work; `private`/`internal`/`protected`/`@RestrictTo` count as non-public), only an exact
`<Name>Test.kt` counts as a match, and that file is checked for existence only — how
rigorous the test itself is stays the harness plan's job (its mutation-proof rule) and the
reviewer's.

Deterministic and offline: reads the checked-out tree only — no git, no network, no
Gradle. Same result on any machine at any commit.

Usage:
    check_layerb_coverage.py [--layer a|b] [--write] [--baseline PATH] [--root PATH] [--quiet]
Exit: 0 = no new gaps, 1 = new gap / stale baseline entry / a --write that would grow the
baseline, 2 = usage or IO error.
"""

import argparse
import re
import sys
from pathlib import Path

# UI source roots whose public composables are gated. `plan-migration.md` moves this tree
# into a `:ui` module; add its source root here when that lands.
UI_SOURCE_ROOTS = [
    "app/src/main/java/network/columba/app/ui",
    "ui/src/main/java/network/columba/app/ui",
]

# Where a Layer-A/B test may live: the Robolectric unit-test source sets, which is where the
# harness runs and where CI shards tests from (app/build.gradle.kts `testShard` block).
TEST_SOURCE_ROOTS = ["app/src/test", "app/src/testSentry", "app/src/testNoSentry", "ui/src/test"]

# Per-layer gate parameters: the required test-file suffix and that layer's baseline.
LAYERS = {
    "a": {"suffix": "SemanticsTest.kt", "baseline": "scripts/layera-coverage-baseline.txt"},
    "b": {"suffix": "Test.kt", "baseline": "scripts/layerb-coverage-baseline.txt"},
}
LAYER_ORDER = ["a", "b"]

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
# Layer-{layer_upper} coverage ratchet baseline: public composables under
# app/src/main/java/network/columba/app/ui/ that have no `<Name>{suffix}`.
#
# CI job `Code Quality` (step `Check Layer-{layer_upper} coverage ratchet`, running
# scripts/check_layerb_coverage.py --layer {layer}) fails when a public composable outside
# this list has no {layer_name} test, so this list may only SHRINK. Adding a name here to
# get a green check is the wrong fix: write the test instead (harness plan §1 Layer
# {layer_upper} — {layer_blurb}).
#
# After a test lands, shrink this file and commit it:
#     python3 scripts/check_layerb_coverage.py --layer {layer} --write
#
# One name per line (the composable, not the file: the test name derives from it, so
# moving or splitting the source file never re-opens a closed gap).
"""

LAYER_BLURBS = {
    "a": "render the real composable and pin the accessibility tree as committed text",
    "b": "render the real composable, assert the callbacks fire with the right arguments",
}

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
            # A module that has not been created yet contributes no composables
            # (e.g. :ui before its module lands); only a tree with NO UI source
            # root at all is a scanning error.
            if any((root / other).is_dir() for other in UI_SOURCE_ROOTS):
                continue
            raise OSError(f"UI source root missing: {rel_root}")
        for path in sorted(ui_root.rglob("*.kt")):
            rel = path.relative_to(root).as_posix()
            for name in composables_in(path.read_text(encoding="utf-8")):
                surfaces.setdefault(name, []).append(rel)
    return surfaces


def find_layer_tests(root, suffix):
    """Layer test file names available to the gate (e.g. `AttachmentPanelTest.kt`)."""
    names = set()
    for rel_root in TEST_SOURCE_ROOTS:
        test_root = root / rel_root
        if not test_root.is_dir():
            continue
        names.update(path.name for path in test_root.rglob(f"*{suffix}"))
    return names


def gaps_for(root, layer_tests, suffix):
    """sorted [(composable, [declaring paths])] with no `<composable><suffix>`."""
    return sorted(
        (name, paths)
        for name, paths in find_ui_composables(root).items()
        if f"{name}{suffix}" not in layer_tests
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


def write_baseline(path, layer, gaps):
    suffix = LAYERS[layer]["suffix"]
    header = BASELINE_HEADER.format(
        layer=layer,
        layer_upper=layer.upper(),
        layer_name=f"Layer-{layer.upper()}",
        layer_blurb=LAYER_BLURBS[layer],
        suffix=suffix,
    )
    lines = [header.rstrip("\n")]
    lines.extend(name for name, _ in gaps)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--layer",
        choices=LAYER_ORDER,
        default="b",
        help="which harness layer to gate: a = `<Name>SemanticsTest.kt` semantics "
        "snapshot, b = `<Name>Test.kt` interaction contract (default).",
    )
    parser.add_argument("--write", action="store_true", help="rewrite the baseline from the tree")
    parser.add_argument("--baseline", default=None, help="baseline file path")
    parser.add_argument("--root", default=".", help="repository root to scan")
    parser.add_argument("--quiet", action="store_true", help="print only the summary")
    args = parser.parse_args()

    layer = args.layer
    suffix = LAYERS[layer]["suffix"]
    root = Path(args.root).resolve()
    baseline_path = Path(args.baseline or LAYERS[layer]["baseline"])
    if not baseline_path.is_absolute():
        baseline_path = root / baseline_path

    try:
        gaps = gaps_for(root, find_layer_tests(root, suffix), suffix)
    except OSError as error:
        print(f"Layer-{layer.upper()} coverage check: cannot scan tree: {error}", file=sys.stderr)
        return 2

    frozen = read_baseline(baseline_path)

    if args.write:
        added = sorted({name for name, _ in gaps} - (frozen or set()))
        if frozen is not None and added:
            shown = "\n  ".join(added[:20])
            more = "" if len(added) <= 20 else f"\n  … and {len(added) - 20} more"
            print(
                f"Refusing to grow the baseline: {len(added)} composables would be added. A "
                f"baseline entry means 'shipped without a Layer-{layer.upper()} test', so freezing "
                f"a new miss here is the wrong fix — write the test. Offending names:\n  "
                f"{shown}{more}",
                file=sys.stderr,
            )
            return 1
        write_baseline(baseline_path, layer, gaps)
        was = "no file" if frozen is None else len(frozen)
        print(
            f"Wrote {len(gaps)} gap name(s) to {baseline_path} (was {was}); "
            "the baseline can only shrink."
        )
        return 0

    if frozen is None and gaps:
        print(
            f"Layer-{layer.upper()} coverage baseline is missing while gaps exist. Generate it "
            "once with `python3 scripts/check_layerb_coverage.py --layer "
            f"{layer} --write` and commit it.",
            file=sys.stderr,
        )
        return 2
    frozen = set() if frozen is None else frozen

    gap_names = {name for name, _ in gaps}
    new_gaps = [name for name, _ in gaps if name not in frozen]
    stale = sorted(frozen - gap_names)

    if not args.quiet:
        print(
            f"Layer-{layer.upper()} coverage: {len(gap_names)} public composables without a "
            f"`<Name>{suffix}`, baseline allows {len(frozen)}."
        )
        for name, paths in gaps:
            if name in frozen:
                continue
            print(f"  NEW GAP: {name}  ({', '.join(paths)})")
        for name in stale:
            print(f"  STALE BASELINE ENTRY: {name}")

    if new_gaps:
        print(
            f"{len(new_gaps)} new UI composable(s) have no Layer-{layer.upper()} "
            f"{LAYER_BLURBS[layer]} test. Add `<Name>{suffix}` under app/src/test "
            f"(harness plan §1 Layer {layer.upper()}: {LAYER_BLURBS[layer]}).",
            file=sys.stderr,
        )
    if stale:
        print(
            f"{len(stale)} baseline entry(ies) are no longer gaps. Prune them so the "
            "ratchet holds: `python3 scripts/check_layerb_coverage.py "
            f"--layer {layer} --write`.",
            file=sys.stderr,
        )
    if new_gaps or stale:
        return 1

    print(
        f"✓ Layer-{layer.upper()} coverage ratchet OK ({len(gap_names)} gaps, all frozen "
        "in baseline)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
