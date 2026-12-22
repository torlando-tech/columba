#!/usr/bin/env python3
"""Tests for scripts/assert_bridges_kept.py — the R8 keep-check gate.

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'. Wired into CI
through the `budgetTests` finalizer of `cpdCheck`.

The gate is load-bearing: a bug in it (a profile that silently checks nothing, a
parser that misreads field lines) would green-light a broken minified build. The
python profile is pinned with synthetic mapping.txt fixtures. The kotlin profile
is pinned with synthetic dexdump listings and field-name sets, because it
verifies the release DEX — mapping.txt structurally cannot see reflection-only
fields, so the old mapping-based kotlin assertions are gone.
"""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent.parent / "assert_bridges_kept.py"
sys.path.insert(0, str(SCRIPT.parent))

import assert_bridges_kept as gate  # noqa: E402  (scripts/ is not a package)


def run_gate(*args):
    """Run the gate CLI with arbitrary args; return (code, stdout, stderr)."""
    proc = subprocess.run(
        [sys.executable, str(SCRIPT), *args],
        capture_output=True,
        text=True,
        timeout=60,
    )
    return proc.returncode, proc.stdout, proc.stderr


def run_gate_python(mapping_text):
    """Run the gate CLI's python profile against a synthetic mapping.txt."""
    with tempfile.TemporaryDirectory() as tmp:
        mapping = Path(tmp) / "mapping.txt"
        mapping.write_text(mapping_text, encoding="utf-8")
        return run_gate(str(mapping), "--profile", "python")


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


def stripped_lines(text, needle):
    return "".join(ln for ln in text.splitlines(keepends=True) if needle not in ln)


def all_probe_fields():
    """Flat set of every reflection-read field name the kotlin gate protects."""
    return {field for fields in gate.REFLECTION_FIELD_KEEPS.values() for field in fields}


class DexParsingTests(unittest.TestCase):
    def test_collects_instance_and_static_field_names(self):
        lines = [
            "  Static fields     -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'pendingInbound'\n",
            "      type          : 'Ljava/util/Vector;'\n",
            "      access        : 0x001a (PRIVATE STATIC)\n",
            "  Instance fields   -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'directLinks'\n",
            "      type          : 'Ljava/util/Map;'\n",
            "      access        : 0x0002 (PRIVATE)\n",
            "  Direct methods    -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'connect'\n",
            "      type          : '()V'\n",
        ]
        self.assertEqual(
            gate.parse_dex_field_names(lines), {"pendingInbound", "directLinks"}
        )

    def test_method_names_are_not_fields(self):
        # A method whose name collides with a probe field must NOT count as one.
        lines = [
            "  Virtual methods   -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'pendingInbound'\n",
            "      type          : '()V'\n",
        ]
        self.assertEqual(gate.parse_dex_field_names(lines), set())

    def test_string_literals_are_not_fields(self):
        # Reflection literals surface as double-quoted const-string operands in
        # disassembly (-d, never passed here), never as single-quoted field names;
        # a name present only as a literal must not pass the gate.
        lines = [
            '      const-string v0, "pendingInbound"\n',
            "      invoke-virtual {v0}, Ljava/lang/Class;->getDeclaredField(...)\n",
        ]
        self.assertEqual(gate.parse_dex_field_names(lines), set())

    def test_field_section_tracking_resets_at_methods(self):
        lines = [
            "  Instance fields   -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'incomingResources'\n",
            "  Virtual methods   -\n",
            "    #0              : (in La/b;)\n",
            "      name          : 'outgoingResources'\n",
        ]
        # incomingResources is a field; outgoingResources here is only a method name.
        self.assertEqual(gate.parse_dex_field_names(lines), {"incomingResources"})


class KotlinProfileCheckTests(unittest.TestCase):
    def test_passes_when_all_probe_fields_present(self):
        self.assertEqual(gate.check_kotlin_profile(all_probe_fields()), [])

    def test_fails_when_a_field_is_stripped(self):
        fields = all_probe_fields()
        fields.discard("outgoingResources")
        failures = gate.check_kotlin_profile(fields)
        self.assertTrue(failures)
        self.assertTrue(any("outgoingResources" in f for f in failures))
        self.assertTrue(any("network.reticulum.link.Link" in f for f in failures))

    def test_fails_when_a_field_is_renamed(self):
        # The pre-fix bug: R8 renamed pendingInbound, so the original name is
        # absent from the DEX and getDeclaredField would throw.
        fields = all_probe_fields()
        fields.discard("pendingInbound")
        failures = gate.check_kotlin_profile(fields)
        self.assertTrue(any("pendingInbound" in f for f in failures))

    def test_fails_when_everything_is_stripped(self):
        failures = gate.check_kotlin_profile(set())
        self.assertEqual(len(failures), len(all_probe_fields()) + 1)


class KotlinCliTests(unittest.TestCase):
    def test_kotlin_without_apk_exits_2(self):
        code, _, err = run_gate("--profile", "kotlin")
        self.assertEqual(code, 2)
        self.assertIn("--apk", err)

    def test_kotlin_missing_apk_exits_2(self):
        code, _, _ = run_gate("--profile", "kotlin", "--apk", "/nonexistent/app.apk")
        self.assertEqual(code, 2)


class PythonProfileTests(unittest.TestCase):
    def test_passes_when_bridges_kept(self):
        code, out, _ = run_gate_python(python_mapping_ok())
        self.assertEqual(code, 0, out)

    def test_fails_on_renamed_bridge_class(self):
        mapping = python_mapping_ok().replace(
            "network.columba.app.rns.host.rnode.KotlinRNodeBridge -> network.columba.app.rns.host.rnode.KotlinRNodeBridge:",
            "network.columba.app.rns.host.rnode.KotlinRNodeBridge -> a.b.KotlinRNodeBridge:",
        )
        code, out, _ = run_gate_python(mapping)
        self.assertEqual(code, 1)
        self.assertIn("KotlinRNodeBridge", out)

    def test_fails_on_renamed_bridge_method(self):
        mapping = python_mapping_ok().replace("void connect() -> connect", "void connect() -> a", 1)
        code, out, _ = run_gate_python(mapping)
        self.assertEqual(code, 1)
        self.assertIn("connect", out)

    def test_fails_on_missing_sam(self):
        mapping = stripped_lines(python_mapping_ok(), "-> onEvent")
        code, out, _ = run_gate_python(mapping)
        self.assertEqual(code, 1)
        self.assertIn("SAM", out)


class ProfileIsolationTests(unittest.TestCase):
    def test_python_profile_ignores_probe_fields(self):
        # A mapping that also carries a renamed probe field must still pass the
        # python profile — :rns-backend-kt is not in that flavor at all.
        mapping = python_mapping_ok() + (
            "network.reticulum.lxmf.LXMRouter -> network.reticulum.lxmf.LXMRouter:\n"
            "    java.util.Vector pendingInbound -> a\n"
        )
        code, out, _ = run_gate_python(mapping)
        self.assertEqual(code, 0, out)

    def test_default_profile_is_python(self):
        # No --profile: python semantics — a mapping without the bridge classes
        # fails because pythonBackend loads them by name.
        code, _, _ = run_gate_python("network.reticulum.lxmf.LXMRouter -> a:\n")
        self.assertEqual(code, 1)


class UsageTests(unittest.TestCase):
    def test_python_missing_mapping_file_exits_2(self):
        missing = str(Path(tempfile.gettempdir()) / "no_such_mapping_xyz.txt")
        code, _, _ = run_gate(missing, "--profile", "python")
        self.assertEqual(code, 2)

    def test_unknown_profile_exits_2(self):
        code, _, _ = run_gate("--profile", "java")
        self.assertEqual(code, 2)


if __name__ == "__main__":
    unittest.main()