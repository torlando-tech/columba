from __future__ import annotations

import hashlib
import json
import os
import re
import socket
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import TextIO

import pytest

from ui_driver import AdbUiDriver, UiSnapshot


PKG = "network.columba.app.debug"
ACTIVITY = f"{PKG}/network.columba.app.MainActivity"
RECEIVER = f"{PKG}/network.columba.app.test.TestReceiver"
FILE_NAME = "columba-progress-e2e.bin"
# 3 MiB packs into 4 RNS resource segments (MAX_EFFICIENT_SIZE is 1 MiB - 1),
# so the sender-side transfer crosses multiple `next_segment` objects. A
# progress reader pinned to the first segment freezes at 1/total_segments
# (25% here) for the rest of the transfer - the multi-segment size is the
# point of this E2E.
FILE_SIZE = 3 * 1024 * 1024

# `am broadcast` blocks until the system delivers the intent, and delivery to
# TestReceiver can require a cold start of the app process (Application + Hilt
# + :reticulum init), which on a contended runner can outlast a tight per-call
# budget - so the first post-install broadcast gets a generous budget, and
# timeout-safe actions retry once on expiry before failing.
FIRST_BROADCAST_TIMEOUT = 120.0
BROADCAST_RETRY_WAIT = 5.0
# Only actions whose handlers stay idempotent under concurrent redelivery may
# auto-retry: GET_DEST/HAS_PATH only log, and DISABLE_ALL_INTERFACES just
# clears enabled flags. ADD_TCP_CLIENT is deliberately absent - its handler
# delete-then-inserts, and two concurrent invocations can both pass the
# "not found" check and insert duplicate interfaces (the DB allows duplicate
# names), so resending it could corrupt setup instead of just re-emitting a
# log line. It keeps the single-attempt budget.
RETRYABLE_ACTIONS = frozenset({"GET_DEST", "HAS_PATH", "DISABLE_ALL_INTERFACES"})


@dataclass(frozen=True)
class HostPeer:
    receiver: subprocess.Popen[str]
    proxy: subprocess.Popen[str]
    receiver_log: TextIO
    proxy_log: TextIO
    destination: str
    result_file: Path
    proxy_port: int


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


def wait_file(path: Path, timeout: float) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if path.is_file() and path.stat().st_size:
            return
        time.sleep(0.2)
    raise TimeoutError(f"Timed out waiting for {path}")


def logcat(driver: AdbUiDriver) -> str:
    return driver.adb("logcat", "-d", "-v", "brief").stdout


def broadcast(driver: AdbUiDriver, action: str, *, timeout: float = 30, **extras: str) -> None:
    args = ["shell", "am", "broadcast", "-n", RECEIVER, "-a", f"network.columba.test.{action}"]
    for key, value in extras.items():
        args.extend(("--es", key, value))
    try:
        driver.adb(*args, timeout=timeout)
    except subprocess.TimeoutExpired:
        # Actions that are not safe to resend get no retry - see
        # RETRYABLE_ACTIONS. Otherwise give the cold-starting app a moment and
        # retry once with a fresh budget; a second expiry is re-raised, and
        # only TimeoutExpired is retried, so a real failure (`am` exiting
        # non-zero) still fails fast.
        if action not in RETRYABLE_ACTIONS:
            raise
        time.sleep(BROADCAST_RETRY_WAIT)
        driver.adb(*args, timeout=timeout)


def wait_for_log_reply(
    driver: AdbUiDriver,
    action: str,
    pattern: str,
    *,
    timeout: float = 120,
    **extras: str,
) -> re.Match[str]:
    deadline = time.monotonic() + timeout
    compiled = re.compile(pattern)
    while time.monotonic() < deadline:
        broadcast(driver, action, **extras)
        time.sleep(1.5)
        match = compiled.search(logcat(driver))
        if match is not None:
            return match
        time.sleep(0.5)
    raise TimeoutError(f"No {action} reply matching {pattern!r}")


def broadcast_and_wait(
    driver: AdbUiDriver,
    action: str,
    pattern: str,
    *,
    timeout: float = 30,
    broadcast_timeout: float = 30,
    **extras: str,
) -> re.Match[str]:
    broadcast(driver, action, timeout=broadcast_timeout, **extras)
    deadline = time.monotonic() + timeout
    compiled = re.compile(pattern)
    while time.monotonic() < deadline:
        match = compiled.search(logcat(driver))
        if match is not None:
            return match
        time.sleep(0.5)
    raise TimeoutError(f"No {action} completion matching {pattern!r}")


def dismiss_optional(driver: AdbUiDriver, text: str, *, timeout: float = 12) -> None:
    try:
        driver.click_text(text, timeout=timeout)
    except TimeoutError:
        pass


def app_running(driver: AdbUiDriver) -> bool:
    try:
        return bool(driver.adb("shell", "pidof", PKG).stdout.strip())
    except subprocess.CalledProcessError:
        # pidof exits 1 when no process matches.
        return False


def wait_app_stopped(driver: AdbUiDriver, timeout: float = 20) -> None:
    """`pm clear` returns before system_server finishes the async force-stop.
    An `am start` issued in that window launches the app and the pending clear
    then kills it, leaving the launcher on screen for the whole onboarding poll."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if not app_running(driver):
            return
        time.sleep(0.25)
    raise TimeoutError(f"{PKG} still running {timeout}s after pm clear")


def complete_onboarding(driver: AdbUiDriver, timeout: float = 90) -> None:
    """Keep advancing onboarding until the production chat list is visible."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            snapshot = driver.snapshot()
        except (subprocess.CalledProcessError, ET.ParseError):
            time.sleep(0.5)
            continue
        if not app_running(driver):
            # The app died or was cleared mid-onboarding (e.g. a late
            # clearApplicationUserData force-stop); bring it back rather than
            # polling the launcher until the deadline.
            driver.adb("shell", "am", "start", "-n", ACTIVITY)
            time.sleep(1)
            continue
        try:
            snapshot.require_text("Chats")
            return
        except LookupError:
            pass
        for label in ("Not Now", "Skip"):
            try:
                driver.tap(snapshot.require_text(label))
                break
            except LookupError:
                continue
        time.sleep(0.5)
    driver.screenshot("onboarding-timeout.png")
    raise TimeoutError("Onboarding did not reach the Chats screen")


def stop_process(process: subprocess.Popen[str] | None) -> None:
    if process is None or process.poll() is not None:
        return
    process.terminate()
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait(timeout=5)


def start_host_peer(root: Path, artifact_dir: Path) -> HostPeer:
    receiver_port = free_port()
    proxy_port = free_port()
    while proxy_port == receiver_port:
        proxy_port = free_port()
    destination_file = root / "destination.txt"
    result_file = root / "received.json"
    receiver_log = (artifact_dir / "receiver.log").open("w", encoding="utf-8")
    proxy_log = (artifact_dir / "proxy.log").open("w", encoding="utf-8")
    receiver: subprocess.Popen[str] | None = None
    proxy: subprocess.Popen[str] | None = None
    try:
        receiver = subprocess.Popen(
            [
                sys.executable,
                "tests/transfer_progress_e2e/host_receiver.py",
                "--root",
                str(root / "receiver"),
                "--port",
                str(receiver_port),
                "--destination-file",
                str(destination_file),
                "--result-file",
                str(result_file),
            ],
            stdout=receiver_log,
            stderr=subprocess.STDOUT,
            text=True,
        )
        proxy = subprocess.Popen(
            [
                sys.executable,
                "tests/transfer_progress_e2e/throttled_proxy.py",
                "--listen-port",
                str(proxy_port),
                "--upstream-port",
                str(receiver_port),
                "--bytes-per-second",
                "131072",
            ],
            stdout=proxy_log,
            stderr=subprocess.STDOUT,
            text=True,
        )
        wait_file(destination_file, 20)
        destination = destination_file.read_text(encoding="ascii").strip()
        time.sleep(1)
        if receiver.poll() is not None or proxy.poll() is not None:
            raise RuntimeError("Host LXMF receiver or throttled proxy exited during startup")
    except Exception:
        stop_process(proxy)
        stop_process(receiver)
        receiver_log.close()
        proxy_log.close()
        raise
    assert receiver is not None and proxy is not None
    return HostPeer(
        receiver=receiver,
        proxy=proxy,
        receiver_log=receiver_log,
        proxy_log=proxy_log,
        destination=destination,
        result_file=result_file,
        proxy_port=proxy_port,
    )


def enter_field(driver: AdbUiDriver, placeholder: str, value: str) -> None:
    driver.tap(driver.wait_text(placeholder))
    driver.replace_focused_text(value)
    driver.back()


def click_description_until_text(
    driver: AdbUiDriver,
    description: str,
    expected_text: str,
    *,
    timeout: float = 30,
) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        snapshot: UiSnapshot | None = None
        try:
            snapshot = driver.snapshot()
            snapshot.require_text(expected_text)
            return
        except (LookupError, subprocess.CalledProcessError, ET.ParseError):
            pass
        if snapshot is not None:
            try:
                driver.tap(snapshot.require_description(description))
            except LookupError:
                pass
        time.sleep(0.5)
    raise TimeoutError(f"Tapping {description!r} never revealed {expected_text!r}")


def outgoing_resource_percentage(snapshot: UiSnapshot) -> int | None:
    try:
        snapshot.require_text(FILE_NAME)
    except LookupError:
        return None
    return snapshot.semantic_percentage("Transferring Resource")


def sample_outgoing_progress(
    driver: AdbUiDriver,
    timeout: float = 120,
) -> tuple[list[int], bool]:
    """Sample the outgoing progress bar across the whole transfer.

    Returns (percentages observed over time, whether the bar went away).
    The bar is considered gone once it has been visible a few times and the
    "Transferring Resource" semantic stops appearing.
    """
    percentages: list[int] = []
    verified_screenshot = False
    none_streak = 0
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            percentage = outgoing_resource_percentage(driver.snapshot())
        except (subprocess.CalledProcessError, ET.ParseError):
            percentage = None
        if percentage is not None:
            none_streak = 0
            percentages.append(percentage)
            if not verified_screenshot and percentage > 60:
                screenshot = driver.screenshot("outgoing-resource-progress.png")
                if screenshot.stat().st_size > 10_000:
                    verified_screenshot = True
        else:
            none_streak += 1
            if len(percentages) >= 3 and none_streak >= 3:
                return percentages, True
        time.sleep(0.4)
    return percentages, False


@pytest.mark.timeout(420)
def test_real_resource_progress_reaches_outgoing_bubble(tmp_path: Path) -> None:
    apk = Path(os.environ["COLUMBA_E2E_APK"]).resolve()
    serial = os.environ.get("COLUMBA_EMULATOR_SERIAL", "emulator-5554")
    if not serial.startswith("emulator-"):
        pytest.fail("This destructive E2E requires a disposable Android emulator")
    artifact_dir = Path(os.environ.get("COLUMBA_E2E_ARTIFACT_DIR", "artifacts/transfer-progress-e2e"))
    artifact_dir.mkdir(parents=True, exist_ok=True)
    driver = AdbUiDriver(serial, artifact_dir)
    peer = start_host_peer(tmp_path, artifact_dir)
    destination = peer.destination

    try:
        driver.adb("install", "-r", str(apk), timeout=180)
        driver.adb("shell", "pm", "clear", PKG)
        wait_app_stopped(driver)
        driver.adb("logcat", "-c")
        driver.adb("shell", "am", "start", "-n", ACTIVITY)
        complete_onboarding(driver)

        tcp_host = os.environ.get("COLUMBA_E2E_HOST", "10.0.2.2")
        broadcast_and_wait(
            driver,
            "DISABLE_ALL_INTERFACES",
            r"interfaces_disabled\s+count=\d+\s+applied=(?:true|false)",
            timeout=45,
            broadcast_timeout=FIRST_BROADCAST_TIMEOUT,
        )
        broadcast_and_wait(
            driver,
            "ADD_TCP_CLIENT",
            r"interface_added\s+name=transfer_progress_e2e\s+.*applied=(?:true|false)",
            timeout=45,
            name="transfer_progress_e2e",
            host=tcp_host,
            port=str(peer.proxy_port),
        )
        time.sleep(1)
        driver.adb("shell", "am", "force-stop", PKG)
        driver.adb("shell", "am", "start", "-n", ACTIVITY)
        dismiss_optional(driver, "Not Now")
        driver.wait_text("Chats", timeout=60)

        wait_for_log_reply(driver, "GET_DEST", r"\bdest=([0-9a-f]{32})", timeout=120)
        wait_for_log_reply(
            driver,
            "HAS_PATH",
            rf"has_path\s+to={destination}\s+result=1",
            timeout=90,
            to=destination,
        )

        driver.click_text("Contacts")
        time.sleep(1)
        driver.wait_text("Contacts", timeout=15)
        click_description_until_text(driver, "Add contact", "Manual Entry")
        driver.click_text("Manual Entry")
        enter_field(driver, "Identity or Address", destination)
        enter_field(driver, "Nickname (optional)", "CI_Receiver")
        driver.click_text("Add")
        driver.click_text("CI_Receiver", timeout=45)
        driver.click_text("Start Chat")
        driver.wait_description("Attach", timeout=30)

        payload = hashlib.shake_256(b"columba-transfer-progress-e2e").digest(FILE_SIZE)
        payload_path = tmp_path / FILE_NAME
        payload_path.write_bytes(payload)
        expected_sha = hashlib.sha256(payload).hexdigest()
        driver.adb("push", str(payload_path), f"/sdcard/Download/{FILE_NAME}", timeout=60)
        driver.adb(
            "shell",
            "am",
            "broadcast",
            "-a",
            "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
            "-d",
            f"file:///sdcard/Download/{FILE_NAME}",
        )
        time.sleep(1)

        driver.click_description("Attach")
        time.sleep(0.75)
        click_description_until_text(driver, "File", FILE_NAME, timeout=30)
        driver.click_text(FILE_NAME, timeout=30)
        driver.wait_text(FILE_NAME, timeout=30)
        driver.click_description("Send message")

        percentages, bar_disappeared = sample_outgoing_progress(driver, timeout=120)
        assert percentages, "outgoing progress bar never appeared"
        # Progress must track the whole multi-segment transfer, not stall
        # after the first segment (which would cap it at 25% for this file).
        assert max(percentages) > 60, (
            f"progress stalled after early segments: max={max(percentages)} "
            f"samples={percentages[:20]}...{percentages[-5:]}"
        )

        wait_file(peer.result_file, 120)
        received = json.loads(peer.result_file.read_text(encoding="utf-8"))
        assert received["filename"] == FILE_NAME
        assert received["size"] == FILE_SIZE
        assert received["sha256"] == expected_sha
        assert re.fullmatch(r"[0-9a-f]{64}", received["message_hash"])

        if not bar_disappeared:
            # The terminal update lands with the receiver-side conclusion;
            # give it a moment before failing on the lingering bar.
            grace = time.monotonic() + 30
            while time.monotonic() < grace:
                time.sleep(1)
                if outgoing_resource_percentage(driver.snapshot()) is None:
                    bar_disappeared = True
                    break
        assert bar_disappeared, "progress bar did not go away after the transfer completed"
    finally:
        try:
            driver.screenshot("final-screen.png")
            (artifact_dir / "logcat.log").write_text(logcat(driver), encoding="utf-8")
            driver.adb("shell", "rm", "-f", f"/sdcard/Download/{FILE_NAME}")
            driver.adb("shell", "rm", "-f", "/sdcard/columba-e2e-window.xml")
        except (OSError, subprocess.SubprocessError):
            pass
        for process in (peer.proxy, peer.receiver):
            stop_process(process)
        peer.receiver_log.close()
        peer.proxy_log.close()
