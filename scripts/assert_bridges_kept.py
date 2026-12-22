#!/usr/bin/env python3
"""Assert reflectively-consumed members survived R8 minification.

R8's mapping.txt is the authoritative rename table for members that code
references directly. This gate fails the build if a member resolved *by name*
was renamed or stripped. Two profiles, selected with --profile:

python (default) — the Chaquopy Python<->Kotlin bridge surface, checked against
    mapping.txt. Chaquopy resolves bridge classes/methods by name from Python,
    so obfuscation silently breaks the pythonBackend release at runtime. These
    members are referenced by kept code, so mapping.txt enumerates them and an
    identity mapping proves they survived. Asserts bridge classes un-renamed
    (@ReflectivelyKept), host-bridge methods Python calls un-renamed, and
    callback SAM (`onEvent`) implementations alive.
    Mapping source: :app:assembleNoSentryPythonBackendRelease.

kotlin — the private LXMF-kt / reticulum-kt field names that
    NativeRnsBackendImpl.hasActiveLxmfResourceWork() probes via getDeclaredField,
    checked against the release DEX with dexdump (NOT mapping.txt). These fields
    are reflection-only: R8 never lists them in mapping.txt (there is no code
    reference it can see), even when the -keepclassmembers rules keep them in the
    DEX. The DEX is the only ground truth, so this profile unzips classes*.dex
    and asserts each field name is a real field entry. Only field *names* are
    asserted, not class names: the probe reflects on `instance.javaClass`, so R8
    may rename the classes harmlessly.
    APK source: :app:assembleNoSentryKotlinBackendRelease.

Usage:
    assert_bridges_kept.py <mapping.txt> --profile python
    assert_bridges_kept.py --profile kotlin --apk <release.apk>
Exit: 0 = all kept, 1 = something obfuscated, 2 = usage/IO error.
"""
import argparse
import glob
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

# Every bridge class Chaquopy touches must keep its name (proves @ReflectivelyKept fired).
BRIDGE_CLASSES = [
    "network.columba.app.rns.host.rnode.KotlinRNodeBridge",
    "network.columba.app.rns.host.ble.bridge.KotlinBLEBridge",
    "network.columba.app.rns.host.usb.KotlinUSBBridge",
    "network.columba.app.rns.backend.py.PythonEventBridge",
    "network.columba.app.rns.backend.py.PyEventCallback",
    "network.columba.app.rns.backend.py.PyTwoArgCallback",
]

# Method names Python calls on each host bridge (from the call sites in
# rns-backend-py/src/main/python). Asserted per class so a name stripped from one
# bridge isn't masked by the same name surviving on another.
BRIDGE_METHODS = {
    "network.columba.app.rns.host.rnode.KotlinRNodeBridge": {
        "connect", "disconnect", "getConnectedDeviceName", "isConnected",
        "notifyOnlineStatusChanged", "read", "setOnConnectionStateChanged",
    },
    "network.columba.app.rns.host.ble.bridge.KotlinBLEBridge": {
        "configurePower", "connect", "connectAsync", "disconnect", "disconnectAsync",
        "disconnectCentralAsync", "disconnectPeripheralAsync", "ensureAdvertising",
        "getPeerRssi", "requestIdentityResync", "sendAsync", "setIdentity",
        "setOnAddressChanged", "setOnConnected", "setOnDataReceived", "setOnDeviceDiscovered",
        "setOnDisconnected", "setOnDuplicateIdentityDetected", "setOnIdentityReceived",
        "setOnMtuNegotiated", "shouldConnect", "startAdvertisingAsync", "startAsync",
        "startScanningAsync", "stopAdvertisingAsync", "stopAsync", "stopScanningAsync",
    },
    "network.columba.app.rns.host.usb.KotlinUSBBridge": {
        "connect", "disconnect", "findDeviceByVidPid", "isConnected", "notifyBluetoothPin", "read",
    },
}

# Chaquopy callback SAMs Python invokes by name:
#   PyEventCallback.onEvent(PyObject)             — 1 arg (register_callbacks sinks)
#   PyTwoArgCallback.onEvent(PyObject, PyObject)  — 2 args (set_remote_identified_callback)
# Abstract interface methods get no mapping line, so we match a surviving
# *implementation* mapped to `onEvent` that carries that many PyObject params.
# Supplementary to the class-level checks above (which, with the
# `-keep @ReflectivelyKept class * { *; }` rule, already keep these members).
SAM_PATTERNS = {
    "PyEventCallback.onEvent(PyObject)":
        # Anchor the open paren so a single-PyObject signature can't be matched by
        # a two-PyObject line (which also ends `…PyObject) -> onEvent`) — otherwise
        # a stripped PyEventCallback could pass on a surviving PyTwoArgCallback line.
        re.compile(r"\(com\.chaquo\.python\.PyObject\).* -> onEvent$"),
    "PyTwoArgCallback.onEvent(PyObject, PyObject)":
        re.compile(r"com\.chaquo\.python\.PyObject,com\.chaquo\.python\.PyObject\).* -> onEvent$"),
}

# Field names NativeRnsBackendImpl.hasActiveLxmfResourceWork() probes via
# getDeclaredField — kotlinBackend flavor only (:rns-backend-kt is not on the
# pythonBackend classpath, so the python profile cannot cover this code). Kept by
# the -keepclassmembers rules in app/proguard-rules.pro; this is the regression
# gate that proves R8 honored them (a probe miss degrades to "unknown work" and
# silently defers restarts). Verified against the release DEX, not mapping.txt:
# R8 never enumerates reflection-only fields there. Class names are deliberately
# NOT asserted: the probe reflects on `instance.javaClass`, so R8 renaming
# LXMRouter/Link itself is harmless.
REFLECTION_FIELD_KEEPS = {
    "network.reticulum.lxmf.LXMRouter": [
        "pendingInbound",
        "pendingResources",
        "pendingLinkEstablishments",
        "directLinks",
        "backchannelLinks",
    ],
    "network.reticulum.link.Link": [
        "incomingResources",
        "outgoingResources",
    ],
}

PROFILES = ("python", "kotlin")


def parse_blocks(lines):
    """original_class -> {'mapped': str, 'members': [str]}."""
    blocks = {}
    cur = None
    for ln in lines:
        if ln and not ln[0].isspace() and " -> " in ln and ln.rstrip().endswith(":"):
            left, right = ln.split(" -> ", 1)
            cur = left.strip()
            blocks[cur] = {"mapped": right.rstrip()[:-1], "members": []}
        elif cur is not None and ln[:1].isspace():
            blocks[cur]["members"].append(ln)
    return blocks


def kept_method_names(members):
    """Method names in a class block that R8 left un-renamed (mapped == original)."""
    kept = set()
    for ln in members:
        if " -> " not in ln or "(" not in ln:
            continue  # field or non-method line
        left, mapped = ln.rsplit(" -> ", 1)
        name = left.split("(", 1)[0].split()[-1].split(".")[-1]
        if name == mapped.strip():
            kept.add(name)
    return kept


def check_python_profile(blocks, lines):
    """Chaquopy bridge surface: classes un-renamed, Python-called methods kept, SAMs alive."""
    failures = []

    for cls in BRIDGE_CLASSES:
        b = blocks.get(cls)
        if b is None:
            failures.append(f"class stripped entirely (not in mapping): {cls}")
        elif b["mapped"] != cls:
            failures.append(f"class RENAMED by R8: {cls} -> {b['mapped']}  (add @ReflectivelyKept)")

    for cls, expected in BRIDGE_METHODS.items():
        b = blocks.get(cls)
        if b is None:
            continue  # already reported as stripped
        missing = expected - kept_method_names(b["members"])
        if missing:
            failures.append(f"methods renamed/stripped on {cls}: {sorted(missing)}  (ensure @ReflectivelyKept)")

    for label, sam_re in SAM_PATTERNS.items():
        if not any(sam_re.search(ln) for ln in lines):
            failures.append(
                f"{label} SAM was renamed/stripped  "
                "(ensure @ReflectivelyKept on the SAM — Python calls it by name)",
            )

    return failures


# --- DEX parsing (kotlin profile) -----------------------------------------
#
# R8's mapping.txt never lists reflection-only fields, even when the
# -keepclassmembers rules keep them in the DEX — there is no code reference R8
# can see to associate the field with a rename. The DEX is the only ground
# truth for the kotlin profile, so we dexdump the release APK's classes*.dex
# and assert each probe field name is a real field entry.
#
# dexdump -n (no debug info) output, per class:
#
#     Instance fields   -
#       #0              : (in Lnetwork/reticulum/link/Link;)
#         name          : 'incomingResources'
#         type          : 'Ljava/util/List;'
#         access        : 0x0012 (PRIVATE FINAL)
#     ...
#     Virtual methods   -
#       #0              : (in Lnetwork/reticulum/link/Link;)
#         name          : 'connect'
#         type          : '()V'
#
# Field names are single-quoted under "Static/Instance fields" section headers.
# Reflection string literals only ever appear as double-quoted const-string
# operands under -d (which we never pass), and method names live under
# "Direct/Virtual methods" — so a single-quoted name line inside a field
# section is unambiguously a field.

_FIELD_SECTION_RE = re.compile(r"^\s*(?:Static|Instance) fields\b")
_METHOD_SECTION_RE = re.compile(r"^\s*(?:Direct|Virtual) methods\b")
_DEX_FIELD_NAME_RE = re.compile(r"name\s*:\s*'([^']+)'")


def parse_dex_field_names(lines):
    """Field names from a dexdump listing, collected only inside field sections."""
    names = set()
    in_fields = False
    for line in lines:
        if _FIELD_SECTION_RE.match(line):
            in_fields = True
            continue
        if _METHOD_SECTION_RE.match(line):
            in_fields = False
            continue
        if in_fields:
            m = _DEX_FIELD_NAME_RE.search(line)
            if m:
                names.add(m.group(1))
    return names


def find_dexdump():
    """Locate dexdump: newest build-tools under ANDROID_HOME/ANDROID_SDK_ROOT, else PATH."""
    candidates = []
    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(env_var)
        if root:
            candidates.extend(glob.glob(os.path.join(root, "build-tools", "*", "dexdump")))
    if candidates:
        return sorted(candidates, reverse=True)[0]
    return shutil.which("dexdump")


def collect_dex_field_names(apk_path, dexdump):
    """Union of field names across every classes*.dex in the APK.

    Returns (names, error_or_None). dexdump stdout is streamed line-by-line:
    real release APKs are multi-dex and the dump is large, so it is never
    buffered whole in memory.
    """
    names = set()
    try:
        with zipfile.ZipFile(apk_path) as zf:
            dex_entries = [n for n in zf.namelist() if re.fullmatch(r"classes\d*\.dex", n)]
            if not dex_entries:
                return set(), f"no classes*.dex entries in {apk_path}"
            with tempfile.TemporaryDirectory() as tmp:
                for entry in dex_entries:
                    zf.extract(entry, tmp)
                    dex_path = os.path.join(tmp, entry)
                    proc = subprocess.Popen(
                        [dexdump, "-n", dex_path],
                        stdout=subprocess.PIPE,
                        stderr=subprocess.DEVNULL,
                        text=True,
                    )
                    names |= parse_dex_field_names(proc.stdout)
                    returncode = proc.wait()
                    if proc.stdout:
                        proc.stdout.close()
                    if returncode != 0:
                        return set(), f"dexdump exited {returncode} on {entry}"
    except zipfile.BadZipFile:
        return set(), f"{apk_path} is not a valid APK (bad zip)"
    except OSError as exc:
        return set(), f"cannot run dexdump at {dexdump}: {exc}"
    return names, None


def check_kotlin_profile(dex_field_names):
    """kotlinBackend probe fields: each name must be a real field in the release DEX.

    mapping.txt cannot be used here — R8 never lists reflection-only fields in
    it, even when the -keepclassmembers rules keep them in the DEX. Class names
    are deliberately not asserted: the probe reflects on `instance.javaClass`, so
    R8 renaming LXMRouter/Link itself is harmless, and the probe field names are
    unique across the DEX.
    """
    failures = []
    for cls, fields in REFLECTION_FIELD_KEEPS.items():
        for field in fields:
            if field not in dex_field_names:
                failures.append(
                    f"reflection-read field '{field}' of {cls} is missing from the "
                    "release DEX (R8 stripped or renamed it)"
                )
    if failures:
        failures.append(
            "getDeclaredField would throw NoSuchFieldException at runtime; the "
            "-keepclassmembers rules in app/proguard-rules.pro must hold these names."
        )
    return failures


def main():
    parser = argparse.ArgumentParser(
        prog="assert_bridges_kept.py",
        description="Assert reflectively-consumed members survived R8 minification.",
    )
    parser.add_argument(
        "mapping",
        nargs="?",
        help="path to R8 mapping.txt (required for --profile python, ignored for kotlin)",
    )
    parser.add_argument(
        "--profile",
        choices=PROFILES,
        default="python",
        help=(
            "python: Chaquopy bridge classes/methods via mapping.txt (pythonBackend); "
            "kotlin: reflection-read LXMF-kt/Link field names via the release DEX (kotlinBackend)"
        ),
    )
    parser.add_argument(
        "--apk",
        help="path to the release APK to dexdump (required for --profile kotlin)",
    )
    args = parser.parse_args()

    if args.profile == "kotlin":
        if not args.apk:
            parser.error("--profile kotlin requires --apk <release.apk>")
        apk_path = Path(args.apk)
        if not apk_path.is_file():
            print(f"ERROR: APK not found: {apk_path}", file=sys.stderr)
            sys.exit(2)
        dexdump = find_dexdump()
        if dexdump is None:
            print(
                "ERROR: dexdump not found (set ANDROID_HOME/ANDROID_SDK_ROOT or put dexdump on PATH)",
                file=sys.stderr,
            )
            sys.exit(2)
        dex_field_names, err = collect_dex_field_names(apk_path, dexdump)
        if err is not None:
            print(f"ERROR: {err}", file=sys.stderr)
            sys.exit(2)
        failures = check_kotlin_profile(dex_field_names)
        ok = "✓ R8 kept all kotlinBackend reflection-read field names in the release DEX."
        hint = (
            "NativeRnsBackendImpl.hasActiveLxmfResourceWork resolves these field names "
            "via getDeclaredField; a missing field breaks the kotlinBackend release at runtime."
        )
    else:
        if not args.mapping:
            parser.error("--profile python requires the mapping.txt path")
        path = Path(args.mapping)
        if not path.is_file():
            print(f"ERROR: mapping not found: {path}", file=sys.stderr)
            sys.exit(2)
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        blocks = parse_blocks(lines)
        failures = check_python_profile(blocks, lines)
        ok = "✓ R8 kept all Python<->Kotlin bridge classes/methods un-renamed."
        hint = "Chaquopy calls these by name; renaming breaks the pythonBackend release at runtime."

    if failures:
        print(f"✗ R8 keep-check FAILED ({args.profile} profile):")
        for f in failures:
            print(f"    {f}")
        print(f"\n{hint}")
        sys.exit(1)

    print(ok)


if __name__ == "__main__":
    main()