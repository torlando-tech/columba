"""Regression tests for the UI-harness manifest gate (stdlib unittest, no pytest needed).

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.

Drives check_ui_manifest.main() against a small temporary tree so the gate's contract
is pinned independently of the repository's real manifest and waiver ledger: per-file
layer requirements (A/B for everything, C for screens only), coverage via any public
composable's name, exact-layer-set waiver matching, and stale-row rejection.
"""

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import check_ui_manifest as gate

SCREEN_SOURCE = """\
@Composable
fun ExampleScreen(name: String) {
}
"""

COMPONENT_SOURCE = """\
@Composable
fun ExampleChip(label: String) {
}
"""


class UiManifestGateTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tree = Path(self._tmp.name)
        screens = self.tree / "app/src/main/java/network/columba/app/ui/screens"
        components = self.tree / "app/src/main/java/network/columba/app/ui/components"
        screens.mkdir(parents=True)
        components.mkdir(parents=True)
        (screens / "ExampleScreen.kt").write_text(SCREEN_SOURCE, encoding="utf-8")
        (components / "ExampleChip.kt").write_text(COMPONENT_SOURCE, encoding="utf-8")
        (self.tree / "app/src/test").mkdir(parents=True)
        (self.tree / "scripts").mkdir()
        # The component is never the subject of these tests: give it its A/B
        # coverage up front so assertions can focus on the screen's layers.
        self.add_test_files("ExampleChipSemanticsTest.kt", "ExampleChipTest.kt")
        # The default waiver ledger must exist or the gate exits 2 (IO error).
        (self.tree / "scripts" / "ui-harness-waivers.txt").write_text(
            "# no waivers\n", encoding="utf-8"
        )

    def tearDown(self):
        self._tmp.cleanup()

    def add_test_files(self, *names):
        for name in names:
            (self.tree / "app/src/test" / name).write_text("class X\n", encoding="utf-8")

    def waiver(self, rows):
        path = self.tree / "scripts" / "waivers.txt"
        path.write_text("".join(f"{row}\n" for row in rows), encoding="utf-8")
        return path

    def check(self, waivers_path=None):
        out, err = io.StringIO(), io.StringIO()
        saved_argv = sys.argv
        argv = ["check_ui_manifest.py", "--root", str(self.tree)]
        if waivers_path is not None:
            argv += ["--waivers", str(waivers_path)]
        sys.argv = argv
        try:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = gate.main()
        finally:
            sys.argv = saved_argv
        return code, out.getvalue(), err.getvalue()

    def test_screens_require_both_layer_c_files(self):
        self.add_test_files(
            "ExampleScreenSemanticsTest.kt", "ExampleScreenTest.kt",
            "ExampleScreenFontScaleTest.kt", "ExampleScreenLandscapeTest.kt",
        )
        code, out, _ = self.check()
        self.assertEqual(code, 0, out)

        # Either half of layer C missing re-surfaces as a C gap.
        (self.tree / "app/src/test" / "ExampleScreenLandscapeTest.kt").unlink()
        code, out, _ = self.check()
        self.assertEqual(code, 1)
        self.assertIn("GAP     app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt  missing C", out)

    def test_components_are_exempt_from_layer_c(self):
        # Screen fully covered (A/B/C); the component only has its A/B tests
        # via setUp. Nothing may demand layer C for the component.
        self.add_test_files(
            "ExampleScreenSemanticsTest.kt", "ExampleScreenTest.kt",
            "ExampleScreenFontScaleTest.kt", "ExampleScreenLandscapeTest.kt",
        )
        code, out, _ = self.check()
        self.assertEqual(code, 0, out)
        self.assertNotIn("ExampleChip", out)

    def test_composable_name_covers_the_file(self):
        # The test is named after a public composable declared in the file,
        # not the file stem — one test file may cover a file either way.
        (self.tree / "app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt").write_text(
            SCREEN_SOURCE + "\n@Composable\nfun ExampleScreenHeader() {\n}\n", encoding="utf-8"
        )
        self.add_test_files(
            "ExampleScreenHeaderSemanticsTest.kt",  # covers A via the composable name
            "ExampleScreenTest.kt",
            "ExampleScreenFontScaleTest.kt", "ExampleScreenLandscapeTest.kt",
        )
        code, out, _ = self.check()
        self.assertEqual(code, 0, out)

        # The name rule needs an actual public composable declaration: a test
        # named after a composable that no manifest file declares is ignored.
        (self.tree / "app/src/test" / "ExampleScreenHeaderSemanticsTest.kt").rename(
            self.tree / "app/src/test" / "NoSuchThingSemanticsTest.kt"
        )
        code, out, _ = self.check()
        self.assertEqual(code, 1)
        self.assertIn("missing A", out)

    def test_matching_waiver_satisfies_the_gate(self):
        self.add_test_files("ExampleScreenSemanticsTest.kt")  # B and C missing
        path = self.waiver([
            "# scope row: screen has no interaction surface\n"
            "app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt\tB,C\t"
            "scope row: read-only screen, no interactions to pin\n",
        ])
        code, out, _ = self.check(path)
        self.assertEqual(code, 0, out)
        self.assertIn("waiver rows applied, 0 stale", out)

    def test_absent_root_is_tolerated_when_another_manifest_root_exists(self):
        # The :app components root disappears once its last files move to :ui;
        # the gate must still scan the remaining roots instead of exiting 2.
        components = self.tree / "app/src/main/java/network/columba/app/ui/components"
        (components / "ExampleChip.kt").unlink()
        components.rmdir()
        (self.tree / "app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt").unlink()
        self.add_test_files(
            "ExampleScreenSemanticsTest.kt",
            "ExampleScreenTest.kt",
            "ExampleScreenFontScaleTest.kt",
            "ExampleScreenLandscapeTest.kt",
        )
        code, out, err = self.check()
        self.assertEqual(0, code, err)
        self.assertIn("✓ UI manifest OK", out)

    def test_stale_waiver_fails_even_when_no_gap_exists(self):
        # Fully covered tree, but the ledger still claims a B,C gap.
        self.add_test_files(
            "ExampleScreenSemanticsTest.kt", "ExampleScreenTest.kt",
            "ExampleScreenFontScaleTest.kt", "ExampleScreenLandscapeTest.kt",
        )
        path = self.waiver([
            "app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt\tB,C\tprune me\n",
        ])
        code, out, _ = self.check(path)
        self.assertEqual(code, 1)
        self.assertIn("STALE", out)
        # The gap is fully closed, so the row has nothing left to match.
        self.assertIn("no longer in the manifest", out)

    def test_waiver_for_closed_subset_is_stale_not_partial(self):
        # Ledger says B,C but only C is missing: exact-set rule makes the row
        # stale instead of silently covering the C gap it no longer matches.
        self.add_test_files("ExampleScreenSemanticsTest.kt", "ExampleScreenTest.kt")
        path = self.waiver([
            "app/src/main/java/network/columba/app/ui/screens/ExampleScreen.kt\tB,C\told gap\n",
        ])
        code, out, _ = self.check(path)
        self.assertEqual(code, 1)
        self.assertIn("STALE", out)
        self.assertIn("now missing C", out)


if __name__ == "__main__":
    unittest.main()
