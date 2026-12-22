#!/usr/bin/env python3
"""Assert reflectively-consumed members survived R8 minification.

R8's mapping.txt is the authoritative rename table; this reads it and fails
the build if a member that code resolves *by name* was renamed or stripped.
Two profiles, selected with --profile:

python (default) — the Chaquopy Python<->Kotlin bridge surface. Chaquopy
    resolves bridge classes/methods by name from Python, so obfuscation
    silently breaks the pythonBackend release at runtime. Asserts bridge
    classes un-renamed (@ReflectivelyKept), host-bridge methods Python calls
    un-renamed, and callback SAM (`onEvent`) implementations alive.
    Mapping source: :app:assembleNoSentryPythonBackendRelease.

kotlin — the private LXMF-kt / reticulum-kt field names that
    NativeRnsBackendImpl.hasActiveLxmfResourceWork() probes via
    getDeclaredField. Only the kotlinBackend flavor packages that code
    (:rns-backend-kt wiring in rns-host/build.gradle.kts), so the python
    profile's mapping cannot cover it. Only field *names* are asserted, not
    class names: the probe reflects on `instance.javaClass`, so R8 may rename
    the classes harmlessly. Mapping source:
    :app:assembleNoSentryKotlinBackendRelease.

Usage: assert_bridges_kept.py <path-to-mapping.txt> [--profile python|kotlin]
Exit: 0 = all kept, 1 = something obfuscated, 2 = usage/IO error.
"""
import argparse
import re
import sys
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
# pythonBackend classpath, so the python profile's mapping cannot see this
# code). Kept by the -keepclassmembers rules in app/proguard-rules.pro; this
# is the regression gate that proves R8 honored them (a probe miss degrades
# to "unknown work" and silently defers restarts). Class names are
# deliberately NOT asserted: the probe reflects on `instance.javaClass`, so
# R8 renaming LXMRouter/Link itself is harmless.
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


def kept_field_names(members):
    """Field names in a class block that R8 left un-renamed (mapped == original).

    Field lines carry no parentheses — that is what kept_method_names keys on;
    the format is `type name -> mapped`.
    """
    kept = set()
    for ln in members:
        if " -> " not in ln or "(" in ln:
            continue  # method or non-member line
        left, mapped = ln.rsplit(" -> ", 1)
        name = left.split()[-1].split(".")[-1]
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


def check_kotlin_profile(blocks):
    """kotlinBackend probe fields: names must survive for getDeclaredField lookups.

    Class names are deliberately not asserted — the probe reflects on
    `instance.javaClass`, so R8 renaming LXMRouter/Link itself is harmless.
    """
    failures = []

    for cls, fields in REFLECTION_FIELD_KEEPS.items():
        b = blocks.get(cls)
        if b is None:
            failures.append(
                f"class stripped entirely (not in mapping): {cls}  "
                "(the kotlinBackend probe reflects into it — check the flavor wiring)",
            )
            continue
        missing = sorted(set(fields) - kept_field_names(b["members"]))
        if missing:
            failures.append(
                f"fields renamed/stripped on {cls}: {missing}  "
                "(the -keepclassmembers rules in app/proguard-rules.pro must hold their "
                "names — NativeRnsBackendImpl reads them via getDeclaredField)",
            )

    return failures


def main():
    parser = argparse.ArgumentParser(
        prog="assert_bridges_kept.py",
        description="Assert reflectively-consumed members survived R8 minification.",
    )
    parser.add_argument("mapping", help="path to R8 mapping.txt from a built release APK")
    parser.add_argument(
        "--profile",
        choices=PROFILES,
        default="python",
        help=(
            "python: Chaquopy bridge classes/methods (pythonBackend APK); "
            "kotlin: reflection-read LXMF-kt/Link field names (kotlinBackend APK)"
        ),
    )
    args = parser.parse_args()
    path = Path(args.mapping)
    if not path.exists():
        print(f"ERROR: mapping not found: {path}", file=sys.stderr)
        sys.exit(2)

    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    blocks = parse_blocks(lines)

    if args.profile == "kotlin":
        failures = check_kotlin_profile(blocks)
        ok = "✓ R8 kept all kotlinBackend reflection-read field names un-renamed."
        hint = (
            "NativeRnsBackendImpl.hasActiveLxmfResourceWork resolves these field names "
            "via getDeclaredField; renaming breaks the kotlinBackend release at runtime."
        )
    else:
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
