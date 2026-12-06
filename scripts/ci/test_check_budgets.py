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
import check_pins as pins
import check_scratch_tickets as scratch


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



class CancellationChainTest(unittest.TestCase):
    def test_qualified_kotlinx_ce_rethrow_vouches_for_general_catch(self):
        lines = [
            "fun start() = launch {",
            "  try {",
            "    poll()",
            "  } catch (e: kotlinx.coroutines.CancellationException) {",
            "    throw e",
            "  } catch (e: Exception) {",
            "    log(e)",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_ce_rethrow_from_previous_try_does_not_vouch(self):
        lines = [
            "fun start() = launch {",
            "  try { a() } catch (e: CancellationException) { throw e }",
            "  try { b() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_ce_rethrow_from_enclosing_try_does_not_vouch(self):
        lines = [
            "suspend fun run() {",
            "  try {",
            "    inner()",
            "  } catch (e: CancellationException) {",
            "    throw e",
            "  }",
            "}",
            "",
            "fun other() = launch {",
            "  try { c() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_url_in_string_does_not_hide_swallowing_catch(self):
        lines = [
            "suspend fun fetch() {",
            '  try { get("https://example.com/x") } catch (e: Exception) { log(e) }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_comment_with_url_after_code_still_blanks(self):
        lines = [
            "suspend fun fetch() {",
            '  try {',
            "    get(url)",
            "  } catch (e: CancellationException) {",
            "    throw e",
            "  }",
            "  // see https://example.com/docs",
            "  catch (e: Exception) {",
            "    log(e)",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_comment_between_sibling_catches_keeps_chain(self):
        lines = [
            "fun start() = launch {",
            "  try {",
            "    poll()",
            "  } catch (e: CancellationException) {",
            "    throw e",
            "  }",
            "  // business failures are reported to the UI",
            "  catch (e: Exception) {",
            "    log(e)",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_nested_catch_inside_ce_block_does_not_split_chain(self):
        lines = [
            "fun start() = launch {",
            "  try {",
            "    poll()",
            "  } catch (e: CancellationException) {",
            "    try { trace() } catch (t: IllegalStateException) { }",
            "    throw e",
            "  } catch (e: Exception) {",
            "    log(e)",
            "  }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))


class CancellationTextGamingTest(unittest.TestCase):
    """Text in comments/literals must never vouch, block, or open a scope."""

    def test_comment_throwing_does_not_vouch(self):
        lines = [
            "suspend fun f() {",
            "  try { a() } catch (e: Exception) { /* TODO: throw better */ log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_string_mentioning_cancellation_does_not_vouch(self):
        lines = [
            "suspend fun f() {",
            '  try { a() } catch (e: Exception) { log("CancellationException seen") }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_string_containing_throw_does_not_vouch(self):
        lines = [
            "suspend fun f() {",
            '  try { a() } catch (e: Exception) { log("throw") }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_ce_block_whose_throw_is_a_comment_does_not_vouch(self):
        lines = [
            "suspend fun f() {",
            "  try { a() } catch (e: CancellationException) { /* throw */ log(e) } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_catch_head_inside_string_is_not_a_block(self):
        lines = [
            "suspend fun f() {",
            '  log("catch (e: Exception) { log(e) }")',
            '  val s = """ catch (e: Throwable) { } """',
            "  try { b() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_brace_in_literal_does_not_split_chain(self):
        lines = [
            "suspend fun f() {",
            '  try { a() } catch (e: CancellationException) { log("}"); throw e } catch (e: Exception) { log(e) }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_launch_in_string_does_not_open_scope(self):
        lines = [
            "fun f() {",
            '  val s = "launch { }"',
            "  try { a() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_runcatching_in_string_or_comment_is_not_counted(self):
        lines = [
            "suspend fun f() {",
            '  val s = "runCatching { x }"',
            "  // runCatching { y }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_runcatching_inside_template_is_counted(self):
        lines = [
            "suspend fun f() {",
            '  val r = "${runCatching { load() }.getOrNull()}"',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 1))

    def test_template_text_still_does_not_vouch(self):
        lines = [
            "suspend fun f() {",
            '  try { a() } catch (e: Exception) { log("${"throw CancellationException"}") }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_real_code_inside_template_vouches(self):
        lines = [
            "suspend fun f() {",
            '  try { a() } catch (e: Exception) { log("${ if (x) throw e else 0 }") }',
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (0, 0))

    def test_comment_brace_in_template_does_not_hide_later_catch(self):
        lines = [
            "suspend fun f() {",
            '  val s = "${value /* { */}"',
            "  try { b() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))

    def test_line_comment_brace_in_template_does_not_hide_later_catch(self):
        lines = [
            "suspend fun f() {",
            '  val s = "${value // { still open',
            '    + 1}"',
            "  try { b() } catch (e: Exception) { log(e) }",
            "}",
        ]
        self.assertEqual(cancel.analyze(lines), (1, 0))


class ScratchTicketsTest(unittest.TestCase):
    def _issues(self, tmp, files):
        d = Path(tmp) / ".scratch" / "feat" / "issues"
        d.mkdir(parents=True)
        for name, body in files.items():
            (d / name).write_text(body, encoding="utf-8")
        return d

    def test_malformed_status_is_error_not_missing_warning(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(tmp, {"01-x.md": "# t\nStatus: ready for agent\n"})
            errors, warnings = scratch.check_feature(d)
            self.assertTrue(any("'ready'" in m for m in errors))
            self.assertEqual(warnings, [])

    def test_status_annotation_after_token_is_allowed(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(
                tmp, {"01-x.md": "# t\nStatus: done (Wave, 2026-12-05) — notes\n"}
            )
            errors, warnings = scratch.check_feature(d)
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])

    def test_second_malformed_status_causes_duplicate_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(
                tmp, {"01-x.md": "# t\nStatus: open\nStatus: ready for agent\n"}
            )
            errors, _ = scratch.check_feature(d)
            self.assertTrue(any("exactly one" in m for m in errors))

    def test_three_digit_blocked_by_ref_and_numeric_gap_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(
                tmp,
                {
                    "01-a.md": "# a\nStatus: open\nBlocked by: 100\n",
                    "02-b.md": "# b\nStatus: open\n",
                    "100-c.md": "# c\nStatus: open\n",
                },
            )
            errors, _ = scratch.check_feature(d)
            self.assertEqual(errors, [])

    def test_absent_status_stays_grandfathered_warning(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(tmp, {"01-x.md": "# t\nno status here\n"})
            errors, warnings = scratch.check_feature(d)
            self.assertEqual(errors, [])
            self.assertTrue(any("no `Status:`" in w for w in warnings))

    def test_blocker_words_are_not_none_markers(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = self._issues(
                tmp,
                {
                    "01-a.md": "# a\nStatus: open\nBlocked by: name\n",
                    "02-b.md": "# b\nStatus: open\nBlocked by: none, 12\n",
                },
            )
            errors, _ = scratch.check_feature(d)
            self.assertEqual(len([e for e in errors if "Blocked by" in e]), 2)

class PinsTest(unittest.TestCase):
    TOML = 'reticulumKt = "v1.2.3"\nlxmfKt = "v1.0.0"\nlxstKt = "v0.1.0"\n'

    def _root(self, tmp, gradle, doc=""):
        root = Path(tmp)
        (root / "rns-backend-py").mkdir()
        (root / "gradle").mkdir()
        (root / "rns-backend-py/build.gradle.kts").write_text(gradle, encoding="utf-8")
        (root / "rns-backend-py/PINNED_VERSIONS.md").write_text(doc, encoding="utf-8")
        (root / "gradle/libs.versions.toml").write_text(self.TOML, encoding="utf-8")
        return root

    def test_branch_tip_ref_is_rejected_not_skipped(self):
        with tempfile.TemporaryDirectory() as tmp:
            gradle = (
                'install("git+https://github.com/torlando-tech/Reticulum@main")\n'
                'install("git+https://github.com/torlando-tech/LXMF@' + "a" * 40 + '")\n'
            )
            errors = pins.check(self._root(tmp, gradle, "a" * 40))
            self.assertTrue(any("@main" in e and "immutable" in e for e in errors))

    def test_undocumented_sha_still_errors(self):
        with tempfile.TemporaryDirectory() as tmp:
            gradle = (
                'install("git+https://github.com/torlando-tech/Reticulum@'
                + "b" * 40 + '")\n'
            )
            errors = pins.check(self._root(tmp, gradle, doc="nothing here"))
            self.assertTrue(any("b" * 40 in e for e in errors))

    def test_documented_immutable_pins_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            gradle = (
                'install("git+https://github.com/torlando-tech/Reticulum@'
                + "c" * 40 + '")\n'
            )
            errors = pins.check(self._root(tmp, gradle, doc="c" * 40))
            self.assertEqual(errors, [])


if __name__ == "__main__":
    unittest.main()
