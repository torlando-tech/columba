"""Regression tests for the Layer-A/B coverage ratchet (stdlib unittest, no pytest needed).

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.

Drives check_layerb_coverage.main() against a small temporary tree so the gate's contract
is pinned independently of the repository's real baselines: per-layer suffix and baseline
selection, new-gap rejection, stale-entry rejection, and --write growth refusal/shrink.
The tree is built so Panel has no test at all (a gap for both layers) while Card is
covered only by CardTest.kt (a Layer-B hit, still a Layer-A gap) — the same tree yields
different gap sets per layer, which is what layer selection must pin.
"""

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import check_layerb_coverage as coverage

# Public top-level composables; declarations stay at column 0 so the parser sees them
# (indented lines are body lines and are skipped).
PANEL_SOURCE = """\
@Composable
fun Panel(onClick: () -> Unit) {
}
"""

CARD_SOURCE = """\
@Composable
fun Card(title: String) {
}
"""


class LayerCoverageRatchetTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tree = Path(self._tmp.name)
        ui_root = self.tree / "app/src/main/java/network/columba/app/ui"
        ui_root.mkdir(parents=True)
        (ui_root / "Panel.kt").write_text(PANEL_SOURCE, encoding="utf-8")
        (ui_root / "Card.kt").write_text(CARD_SOURCE, encoding="utf-8")
        test_root = self.tree / "app/src/test"
        (self.tree / "scripts").mkdir()  # mirrors the repo layout so --write can land baselines
        test_root.mkdir(parents=True)
        # Panel: no test -> gap for both layers. Card: CardTest.kt covers Layer B only.
        (test_root / "CardTest.kt").write_text("class CardTest\n", encoding="utf-8")

    def tearDown(self):
        self._tmp.cleanup()

    def baseline_path(self, layer):
        return self.tree / coverage.LAYERS[layer]["baseline"]

    def freeze(self, layer, names):
        path = self.baseline_path(layer)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("# frozen gaps\n" + "".join(f"{name}\n" for name in names), encoding="utf-8")

    def check(self, *argv, root=None):
        out, err = io.StringIO(), io.StringIO()
        saved_argv = sys.argv
        sys.argv = ["check_layerb_coverage.py", "--root", str(root or self.tree), *argv]
        try:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = coverage.main()
        finally:
            sys.argv = saved_argv
        return code, out.getvalue(), err.getvalue()

    def test_layer_selection_picks_suffix_and_baseline_per_layer(self):
        # Each layer has its own committed baseline filename, not a shared file.
        self.assertEqual(coverage.LAYERS["a"]["baseline"], "scripts/layera-coverage-baseline.txt")
        self.assertEqual(coverage.LAYERS["b"]["baseline"], "scripts/layerb-coverage-baseline.txt")

        self.freeze("a", ["Panel", "Card"])  # both are Layer-A gaps
        self.freeze("b", ["Panel"])  # Panel is the only Layer-B gap; CardTest.kt covers Card
        code_a, out_a, _ = self.check("--layer", "a")
        code_b, out_b, _ = self.check("--layer", "b")
        self.assertEqual(code_a, 0)
        self.assertEqual(code_b, 0)
        self.assertIn("`<Name>SemanticsTest.kt`", out_a)
        self.assertIn("`<Name>Test.kt`", out_b)

        # Wrong-layer baseline content must fail: Card is a new Layer-A gap, and
        # freezing Panel for Layer B is stale once CardTest.kt covers nothing else.
        self.freeze("a", ["Panel"])
        code_a, out_a, _ = self.check("--layer", "a")
        self.assertEqual(code_a, 1)
        self.assertIn("NEW GAP: Card", out_a)
        self.freeze("b", ["Card"])
        code_b, out_b, _ = self.check("--layer", "b")
        self.assertEqual(code_b, 1)
        self.assertIn("NEW GAP: Panel", out_b)
        self.assertIn("STALE BASELINE ENTRY: Card", out_b)

    def test_new_gap_outside_baseline_fails_both_layers(self):
        self.freeze("a", [])
        self.freeze("b", [])
        code_a, out_a, err_a = self.check("--layer", "a")
        self.assertEqual(code_a, 1)
        self.assertIn("NEW GAP: Panel", out_a)
        self.assertIn("NEW GAP: Card", out_a)  # no SemanticsTest.kt for Card
        self.assertIn("Layer-A", err_a)
        code_b, out_b, err_b = self.check("--layer", "b")
        self.assertEqual(code_b, 1)
        self.assertIn("NEW GAP: Panel", out_b)
        self.assertNotIn("NEW GAP: Card", out_b)  # CardTest.kt covers Card for Layer B
        self.assertIn("Layer-B", err_b)

    def test_stale_baseline_entries_fail_both_layers(self):
        # Frozen names that are no longer gaps: "Ghost" is not a composable at all, and
        # Card is covered for Layer B by CardTest.kt.
        self.freeze("a", ["Ghost"])
        code_a, out_a, _ = self.check("--layer", "a")
        self.assertEqual(code_a, 1)
        self.assertIn("STALE BASELINE ENTRY: Ghost", out_a)
        self.freeze("b", ["Card", "Ghost"])
        code_b, out_b, _ = self.check("--layer", "b")
        self.assertEqual(code_b, 1)
        self.assertIn("STALE BASELINE ENTRY: Card", out_b)
        self.assertIn("STALE BASELINE ENTRY: Ghost", out_b)

    def test_write_refuses_to_grow_baseline_and_leaves_it_untouched(self):
        self.freeze("a", ["Panel"])  # Card is an unfrozen Layer-A gap
        self.freeze("b", [])  # Panel is an unfrozen Layer-B gap
        before_a = self.baseline_path("a").read_text(encoding="utf-8")
        before_b = self.baseline_path("b").read_text(encoding="utf-8")
        code_a, _, err_a = self.check("--layer", "a", "--write")
        code_b, _, err_b = self.check("--layer", "b", "--write")
        self.assertEqual(code_a, 1)
        self.assertEqual(code_b, 1)
        self.assertIn("Refusing to grow", err_a)
        self.assertIn("Refusing to grow", err_b)
        self.assertEqual(self.baseline_path("a").read_text(encoding="utf-8"), before_a)
        self.assertEqual(self.baseline_path("b").read_text(encoding="utf-8"), before_b)

    def test_write_shrinks_baseline_when_gaps_are_frozen(self):
        self.freeze("a", ["Panel", "Card", "Ghost"])
        self.freeze("b", ["Panel", "Ghost"])
        code_a, _, _ = self.check("--layer", "a", "--write")
        code_b, _, _ = self.check("--layer", "b", "--write")
        self.assertEqual(code_a, 0)
        self.assertEqual(code_b, 0)
        self.assertEqual(coverage.read_baseline(self.baseline_path("a")), {"Panel", "Card"})
        self.assertEqual(coverage.read_baseline(self.baseline_path("b")), {"Panel"})

    def test_write_generates_baseline_once_when_no_file_exists(self):
        code_a, _, _ = self.check("--layer", "a", "--write")
        self.assertEqual(code_a, 0)
        self.assertEqual(coverage.read_baseline(self.baseline_path("a")), {"Panel", "Card"})
        code_b, _, _ = self.check("--layer", "b", "--write")
        self.assertEqual(code_b, 0)
        self.assertEqual(coverage.read_baseline(self.baseline_path("b")), {"Panel"})

    def test_empty_baseline_forbids_gaps_but_missing_baseline_is_io_error(self):
        # An existing file with no entries means "no gap is allowed" -> exit 1.
        self.freeze("b", [])
        code, _, err = self.check("--layer", "b")
        self.assertEqual(code, 1)
        self.assertIn("new UI composable", err)
        # No file at all while gaps exist -> exit 2 (generate it once).
        self.baseline_path("b").unlink()
        code, _, err = self.check("--layer", "b")
        self.assertEqual(code, 2)
        self.assertIn("baseline is missing", err)

    def test_missing_ui_root_is_io_error(self):
        empty = self.tree / "empty"
        empty.mkdir()
        code, _, err = self.check(root=empty)
        self.assertEqual(code, 2)
        self.assertIn("cannot scan tree", err)


if __name__ == "__main__":
    unittest.main()