"""Unit tests for the CI backlog ratchets (stdlib unittest, no pytest needed).

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.
"""

import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import check_cancellation_budget as cancel
import check_cpd_budget as cpd


class CpdSummarizeTest(unittest.TestCase):
    def test_sums_lines_and_counts_blocks(self):
        report = (
            "Found a 10 line (100 tokens) duplication in:\n"
            "  a.kt\n"
            "Found a 20 line (200 tokens) duplication in:\n"
            "  b.kt\n"
        )
        self.assertEqual(cpd.summarize(report), (30, 2))

    def test_ignores_unrelated_lines(self):
        self.assertEqual(cpd.summarize("Starting at line 1 of /tmp/a.kt\n"), (0, 0))

    def test_budget_boundary_is_inclusive(self):
        self.assertTrue(cpd.within_budget(10, 2, line_budget=10, block_budget=2))
        self.assertFalse(cpd.within_budget(11, 2, line_budget=10, block_budget=2))
        self.assertFalse(cpd.within_budget(10, 3, line_budget=10, block_budget=2))


class CancellationAnalyzeTest(unittest.TestCase):
    def test_catch_without_rethrow_inside_suspend_fun_counts(self):
        lines = [
            "suspend fun load() {",
            "  try { work() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_catch_that_rethrows_cancellation_is_ignored(self):
        lines = [
            "suspend fun load() {",
            "  try { work() } catch (e: Exception) { if (e is CancellationException) throw e }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_generic_catch_after_dedicated_ce_rethrow_block_is_ignored(self):
        lines = [
            "suspend fun load() {",
            "  try {",
            "    work()",
            "  } catch (e: CancellationException) {",
            "    throw e",
            "  } catch (e: Exception) {",
            "    log(e)",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_generic_catch_before_dedicated_ce_block_still_counts(self):
        lines = [
            "suspend fun load() {",
            "  try {",
            "    work()",
            "  } catch (e: Exception) {",
            "    log(e)",
            "  } catch (e: CancellationException) {",
            "    throw e",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_catch_with_plain_throw_is_ignored(self):
        lines = [
            "suspend fun load() {",
            "  try { work() } catch (e: Exception) { throw IllegalStateException(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_specific_exception_catch_is_ignored(self):
        lines = [
            "suspend fun load() {",
            "  try { work() } catch (e: IOException) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_catch_outside_any_coroutine_scope_is_ignored(self):
        lines = [
            "fun load() {",
            "  try { work() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_runcatching_inside_launch_counts(self):
        lines = [
            "fun start() {",
            "  scope.launch {",
            "    runCatching { work() }",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 1))

    def test_runcatching_outside_scope_is_ignored(self):
        lines = ["fun start() {", "  runCatching { work() }", "}"]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_async_scope_and_nested_block(self):
        lines = [
            "val d = scope.async {",
            "  if (ready) {",
            "    runCatching { work() }",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 1))

    def test_without_any_scope_is_zero(self):
        self.assertEqual(cancel.analyze(["val x = 1"]), (0, 0))

    def test_budget_boundary_is_inclusive(self):
        self.assertTrue(cancel.within_budget(10, 3, 10, 3))
        self.assertFalse(cancel.within_budget(11, 3, 10, 3))
        self.assertFalse(cancel.within_budget(10, 4, 10, 3))


class KtFilesWalkTest(unittest.TestCase):
    def test_finds_kotlin_under_known_roots_and_skips_build_dirs(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp, "app", "src", "main")
            root.mkdir(parents=True)
            (root / "Good.kt").write_text("suspend fun x() {}", encoding="utf-8")
            build = Path(tmp, "app", "build")
            build.mkdir(parents=True)
            (build / "Skip.kt").write_text("suspend fun x() {}", encoding="utf-8")

            found = {p.name for p in cancel.kt_files(tmp)}
            self.assertEqual(found, {"Good.kt"})

    def test_scans_flavor_and_build_type_sets_skips_test_sets(self):
        with tempfile.TemporaryDirectory() as tmp:
            for source_set, name in (
                ("main", "Main.kt"),
                ("sentry", "Flavor.kt"),
                ("pythonBackend", "FlavorRns.kt"),
                ("debug", "DebugSet.kt"),
                ("test", "UnitTest.kt"),
                ("testSentry", "FlavorUnitTest.kt"),
                ("androidTest", "InstrTest.kt"),
            ):
                dirpath = Path(tmp, "app", "src", source_set)
                dirpath.mkdir(parents=True)
                (dirpath / name).write_text("suspend fun x() {}", encoding="utf-8")

            found = {p.name for p in cancel.kt_files(tmp)}
            self.assertEqual(
                found, {"Main.kt", "Flavor.kt", "FlavorRns.kt", "DebugSet.kt"}
            )


if __name__ == "__main__":
    unittest.main()
