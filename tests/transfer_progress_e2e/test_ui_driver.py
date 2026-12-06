from __future__ import annotations

import subprocess
import time

import pytest

from test_transfer_progress_e2e import (
    BROADCAST_RETRY_WAIT,
    FIRST_BROADCAST_TIMEOUT,
    RECEIVER,
    broadcast,
    broadcast_and_wait,
)
from ui_driver import UiSnapshot


SAMPLE_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node text="" content-desc="Attach" bounds="[900,1700][1000,1800]" clickable="true" />
  <node text="" content-desc="Transferring Resource, 10 percent" bounds="[480,1180][1020,1300]" clickable="false" />
  <node text="Transferring Resource" content-desc="" bounds="[500,1200][850,1260]" clickable="false" />
  <node text="10%" content-desc="" bounds="[900,1200][1000,1260]" clickable="false" />
</hierarchy>
"""


def test_snapshot_finds_text_and_content_description() -> None:
    snapshot = UiSnapshot.parse(SAMPLE_XML)

    assert snapshot.require_text("Transferring Resource").center == (675, 1230)
    assert snapshot.require_description("Attach").center == (950, 1750)


def test_snapshot_extracts_semantic_percentage() -> None:
    snapshot = UiSnapshot.parse(SAMPLE_XML)

    assert snapshot.semantic_percentage("Transferring Resource") == 10


def test_snapshot_rejects_percentage_from_unrelated_semantics() -> None:
    snapshot = UiSnapshot.parse(SAMPLE_XML)

    assert snapshot.semantic_percentage("Receiving messages") is None


class FakeAdbResult:
    def __init__(self, stdout: str = "") -> None:
        self.stdout = stdout
        self.returncode = 0


class FakeAdbDriver:
    """Duck-typed stand-in for AdbUiDriver: replays scripted outcomes per
    call and records each call so tests can assert budgets and retry counts."""

    def __init__(self, outcomes: list[object]) -> None:
        self.calls: list[tuple[tuple[str, ...], float]] = []
        self._outcomes = outcomes

    def adb(self, *args: str, timeout: float = 30, capture_output: bool = True) -> FakeAdbResult:
        self.calls.append((args, timeout))
        outcome = self._outcomes[len(self.calls) - 1]
        if isinstance(outcome, BaseException):
            raise outcome
        return outcome


def _timeout() -> subprocess.TimeoutExpired:
    return subprocess.TimeoutExpired(cmd="adb", timeout=30)


def test_broadcast_succeeds_first_attempt_without_retry(monkeypatch: pytest.MonkeyPatch) -> None:
    sleeps: list[float] = []
    monkeypatch.setattr(time, "sleep", sleeps.append)
    driver = FakeAdbDriver([FakeAdbResult()])

    broadcast(driver, "GET_DEST", timeout=99)

    assert driver.calls == [
        (("shell", "am", "broadcast", "-n", RECEIVER, "-a", "network.columba.test.GET_DEST"), 99)
    ]
    assert sleeps == []


def test_broadcast_retries_once_after_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    sleeps: list[float] = []
    monkeypatch.setattr(time, "sleep", sleeps.append)
    driver = FakeAdbDriver([_timeout(), FakeAdbResult()])

    broadcast(driver, "GET_DEST", timeout=45)

    assert len(driver.calls) == 2
    assert driver.calls[1][1] == 45  # the retry gets a fresh budget
    assert sleeps == [BROADCAST_RETRY_WAIT]


def test_broadcast_raises_after_second_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(time, "sleep", lambda seconds: None)
    driver = FakeAdbDriver([_timeout(), _timeout()])

    with pytest.raises(subprocess.TimeoutExpired):
        broadcast(driver, "GET_DEST")

    assert len(driver.calls) == 2  # exactly one retry, then a loud failure


def test_broadcast_does_not_retry_called_process_error(monkeypatch: pytest.MonkeyPatch) -> None:
    sleeps: list[float] = []
    monkeypatch.setattr(time, "sleep", sleeps.append)
    driver = FakeAdbDriver([subprocess.CalledProcessError(1, "adb")])

    with pytest.raises(subprocess.CalledProcessError):
        broadcast(driver, "GET_DEST")

    assert len(driver.calls) == 1
    assert sleeps == []


def test_broadcast_does_not_retry_mutating_action(monkeypatch: pytest.MonkeyPatch) -> None:
    sleeps: list[float] = []
    monkeypatch.setattr(time, "sleep", sleeps.append)
    driver = FakeAdbDriver([_timeout(), FakeAdbResult()])

    with pytest.raises(subprocess.TimeoutExpired):
        broadcast(driver, "ADD_TCP_CLIENT", name="x", host="10.0.2.2", port="1")

    assert len(driver.calls) == 1  # ADD_TCP_CLIENT is not in RETRYABLE_ACTIONS
    assert sleeps == []


def test_broadcast_and_wait_forwards_broadcast_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(time, "sleep", lambda seconds: None)
    reply = "interfaces_disabled count=3 applied=true"
    driver = FakeAdbDriver([FakeAdbResult(), FakeAdbResult(stdout=reply)])

    match = broadcast_and_wait(
        driver,
        "DISABLE_ALL_INTERFACES",
        r"interfaces_disabled\s+count=\d+\s+applied=(?:true|false)",
        timeout=45,
        broadcast_timeout=FIRST_BROADCAST_TIMEOUT,
    )

    assert match is not None
    assert driver.calls[0][1] == FIRST_BROADCAST_TIMEOUT
