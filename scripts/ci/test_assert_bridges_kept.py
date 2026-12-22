#!/usr/bin/env python3
"""Tests for scripts/assert_bridges_kept.py — the R8 mapping keep-check gate.

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'. Wired into CI
through the `budgetTests` finalizer of `cpdCheck`.

The gate is itself load-bearing: a bug in it (a profile that silently checks
nothing, a parser that misreads field lines) would green-light a broken
minified build. These tests pin the contract with synthetic mapping.txt
fixtures — both profiles' pass/fail semantics, identity-only field assertions
(class renames harmless), profile isolation, and exit codes.
"""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent.parent / "assert_bridges_kept.py"
sys.path.insert(0, str(SCRIPT.parent))

import assert_bridges_kept as gate  # noqa: E402  (scripts/ is not a package)


def run_gate(mapping_text, *extra_args):
    """Run the gate CLI against a synthetic mapping; return (code, stdout, stderr)."""
    with tempfile.TemporaryDirectory() as tmp:
        mapping = Path(tmp) / "mapping.txt"
        mapping.write_text(mapping_text, encoding="utf-8")
        proc = subprocess.run(
            [sys.executable, str(SCRIPT), str(mapping), *extra_args],
            capture_output=True,
            text=True,
            timeout=60,
        )
    return proc.returncode, proc.stdout, proc.stderr


def python_mapping_ok():
    """Synthetic pythonBackend mapping: every bridge class/method kept, SAMs alive."""
    lines = []
    for cls in gate.BRIDGE_CLASSES:
        lines.append(f"{cls} -> {cls}:")
        for method in sorted(gate.BRIDGE_METHODS.get(cls, ())):
            lines.append(f"    void {method}() -> {method}")
        if cls.endswith(".PyEventCallback"):
            lines.append("    java.lang.Void onEvent(com.chaquo.python.PyObject) -> onEvent")
        elif cls.endswith(".PyTwoArgCallback"):
            lines.append("    java.lang.Void onEvent(com.chaquo.python.PyObject,com.chaquo.python.PyObject) -> onEvent")
    return "\n".join(lines) + "\n"


def kotlin_mapping_ok(renamed_fields=(), renamed_classes=None):
    """Synthetic kotlinBackend mapping: probe fields identity-mapped unless listed.

    renamed_fields: (class, field) pairs R8 renamed. renamed_classes: original ->
    mapped class overrides (class renames are harmless to the probe).
    """
    renamed_classes = renamed_classes or {}
    lines = []
    for cls, fields in gate.REFLECTION_FIELD_KEEPS.items():
        lines.append(f"{cls} -> {renamed_classes.get(cls, cls)}:")
        for field in fields:
            mapped = "a" if (cls, field) in renamed_fields else field
            lines.append(f"    java.util.Vector {field} -> {mapped}")
    return "\n".join(lines) + "\n"


def stripped_lines(mapping_text, needle):
    return "".join(ln for ln in mapping_text.splitlines(keepends=True) if needle not in ln)


class KotlinProfileTests(unittest.TestCase):
    def test_passes_when_all_probe_fields_kept(self):
        code, out, _ = run_gate(kotlin_mapping_ok(), "--profile", "kotlin")
        self.assertEqual(code, 0, out)

    def test_class_rename_is_harmless(self):
        # The probe reflects on instance.javaClass — R8 renaming LXMRouter/Link
        # itself must NOT fail the gate; only field names matter.
        code, out, _ = run_gate(
            kotlin_mapping_ok(renamed_classes={"network.reticulum.lxmf.LXMRouter": "a.b.c"}),
            "--profile", "kotlin",
        )
        self.assertEqual(code, 0, out)

    def test_fails_on_renamed_field(self):
        # The pre-fix bug: R8 renamed pendingInbound, the getDeclaredField probe
        # threw NoSuchFieldException, and the LXMF activity probe silently died.
        mapping = kotlin_mapping_ok(renamed_fields=[("network.reticulum.lxmf.LXMRouter", "pendingInbound")])
        code, out, _ = run_gate(mapping, "--profile", "kotlin")
        self.assertEqual(code, 1)
        self.assertIn("pendingInbound", out)
        self.assertIn("network.reticulum.lxmf.LXMRouter", out)

    def test_fails_on_stripped_field(self):
        mapping = stripped_lines(kotlin_mapping_ok(), "outgoingResources")
        code, out, _ = run_gate(mapping, "--profile", "kotlin")
        self.assertEqual(code, 1)
        self.assertIn("outgoingResources", out)

    def test_fails_when_class_block_missing(self):
        mapping = kotlin_mapping_ok().split("network.reticulum.link.Link")[0]
        code, out, _ = run_gate(mapping, "--profile", "kotlin")
        self.assertEqual(code, 1)
        self.assertIn("network.reticulum.link.Link", out)


class PythonProfileTests(unittest.TestCase):
    def test_passes_when_bridges_kept(self):
        code, out, _ = run_gate(python_mapping_ok(), "--profile", "python")
        self.assertEqual(code, 0, out)

    def test_fails_on_renamed_bridge_class(self):
        mapping = python_mapping_ok().replace(
            "network.columba.app.rns.host.rnode.KotlinRNodeBridge -> network.columba.app.rns.host.rnode.KotlinRNodeBridge:",
            "network.columba.app.rns.host.rnode.KotlinRNodeBridge -> a.b.KotlinRNodeBridge:",
        )
        code, out, _ = run_gate(mapping, "--profile", "python")
        self.assertEqual(code, 1)
        self.assertIn("KotlinRNodeBridge", out)

    def test_fails_on_renamed_bridge_method(self):
        mapping = python_mapping_ok().replace("void connect() -> connect", "void connect() -> a", 1)
        code, out, _ = run_gate(mapping, "--profile", "python")
        self.assertEqual(code, 1)
        self.assertIn("connect", out)

    def test_fails_on_missing_sam(self):
        mapping = stripped_lines(python_mapping_ok(), "-> onEvent")
        code, out, _ = run_gate(mapping, "--profile", "python")
        self.assertEqual(code, 1)
        self.assertIn("SAM", out)


class ProfileIsolationTests(unittest.TestCase):
    def test_python_profile_ignores_probe_fields(self):
        # Renamed probe fields in a pythonBackend mapping must not fail the
        # python profile — :rns-backend-kt is not in that flavor at all.
        mapping = python_mapping_ok() + kotlin_mapping_ok(
            renamed_fields=[("network.reticulum.lxmf.LXMRouter", "directLinks")],
        )
        code, out, _ = run_gate(mapping, "--profile", "python")
        self.assertEqual(code, 0, out)

    def test_default_profile_is_python(self):
        # No --profile: python semantics — a kotlin-only mapping fails because
        # the bridge classes are absent.
        code, _, _ = run_gate(kotlin_mapping_ok())
        self.assertEqual(code, 1)


class ParserTests(unittest.TestCase):
    def test_kept_field_names_skips_method_lines(self):
        members = [
            "    java.util.Vector pendingInbound -> pendingInbound\n",
            "    void connect() -> a\n",
            "    int port -> port\n",
        ]
        self.assertEqual(gate.kept_field_names(members), {"pendingInbound", "port"})

    def test_kept_field_names_is_identity_only(self):
        members = [
            "    java.util.Vector renamed -> a\n",
            "    int kept -> kept\n",
        ]
        self.assertEqual(gate.kept_field_names(members), {"kept"})


class UsageTests(unittest.TestCase):
    def test_missing_mapping_file_exits_2(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = subprocess.run(
                [sys.executable, str(SCRIPT), str(Path(tmp) / "nope.txt"), "--profile", "kotlin"],
                capture_output=True,
                text=True,
                timeout=60,
            )
        self.assertEqual(proc.returncode, 2)

    def test_unknown_profile_exits_2(self):
        with tempfile.TemporaryDirectory() as tmp:
            mapping = Path(tmp) / "mapping.txt"
            mapping.write_text(kotlin_mapping_ok(), encoding="utf-8")
            proc = subprocess.run(
                [sys.executable, str(SCRIPT), str(mapping), "--profile", "java"],
                capture_output=True,
                text=True,
                timeout=60,
            )
        self.assertEqual(proc.returncode, 2)


if __name__ == "__main__":
    unittest.main()