"""Real-RNS regression for per-aspect announce filtering (PR #1264).

The stub-RNS sibling (``test_event_bridge_announce_aspect_filter.py``) proves
the module-side contract, but a stubbed ``register_announce_handler`` never
exercises RNS's own name-hash dispatch. This test drives real announces for
tracked, unrelated, path-response and discovery aspects through
``Transport._inbound`` on the pinned fork and pins the four properties the
stub cannot:

  1. a tracked announce reaches the dispatch queue with its aspect,
  2. an untracked aspect never enters the queue,
  3. path responses are delivered flagged, not dropped,
  4. ``deregister_callbacks()`` removes exactly event_bridge's handlers —
     RNS's own discovery registration (``rnstransport.discovery.interface``,
     the class Discovery.py registers) survives and keeps receiving.

Run via ``run_python_tests.py`` against the pinned wheels.

CI history: the one outer test timed out at a flat 120 s subprocess
budget (the "timed out after 120 seconds" flake family — green runs
measured 28.3 s to 119.3 s, see CHILD_TIMEOUT_S). Cause: the pinned
fork mines a proof-of-work stamp for every emitted announce inside
``Destination.announce()`` (``_await_stamp``, target
``Transport.DESTINATION_VALUE`` = 25.0, across all CPU cores), and
loaded runners pushed this file's announces past the bound. Stamp
economy is not what this test pins — ``FakeIface`` already declares
``destination_cost = 0`` — so the child asks RNS for cost-0 stamps,
streams ``[announce-aspect]`` phase timings live into the job log,
and exits via ``os._exit`` so the parent's bound is a hang net and
not a duration budget.
"""
import os
import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path

PYTHON_ROOT = Path(__file__).resolve().parents[2] / "main/python"

# Hang net for the real-RNS child — not a duration budget. Before the
# cost-0 stamp config the child mined announce PoW on every feed(): CI
# greens measured 28.3 s (PR 1479 rerun, run 47312563181) and 89.6 s /
# 98.6 s / 119.3 s (main runs 6c6b854b / d8077421 / b9ae3205 — the last
# passing with 0.7 s of margin), and loaded runners routinely crossed
# the old 120 s bound. With cost-0 stamps the child's real work is a
# few seconds (see the [announce-aspect] phase lines in every run's
# job log); 300 s leaves >60x measured headroom and still fits the
# 20-minute job budget many times over.
CHILD_TIMEOUT_S = 300.0


def _phase(mark, t0):
    """One flushed, timestamped line per phase — so the next stall in
    this file names the phase that ate the clock instead of failing as
    a bare TimeoutExpired with the child's output discarded."""
    print(f"[announce-aspect] {mark}: +{time.monotonic() - t0:.3f}s",
          file=sys.stderr, flush=True)


class AnnounceAspectRealRnsTests(unittest.TestCase):
    def test_announce_aspect_filtering_with_real_rns(self):
        # Sibling tests replace RNS in sys.modules. A clean interpreter
        # prevents those stand-ins from silently weakening this one.
        #
        # The child streams [announce-aspect] phase timings; they are
        # echoed live into the job log as they arrive and replayed in
        # the failure/timeout message, so a stalled child is
        # attributable to a phase. The wait is a poll on process
        # completion bounded by CHILD_TIMEOUT_S.
        t0 = time.monotonic()
        proc = subprocess.Popen(
            [sys.executable, str(Path(__file__).resolve()), "--real-aspect"],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
        )
        lines = []

        def _pump():
            for line in proc.stdout:
                lines.append(line)
                sys.stderr.write(line)
            sys.stderr.flush()

        reader = threading.Thread(target=_pump, daemon=True)
        reader.start()
        try:
            returncode = proc.wait(timeout=CHILD_TIMEOUT_S)
        except subprocess.TimeoutExpired as expired:
            # Unlike subprocess.run(timeout=...), Popen.wait() leaves the
            # child running when its timeout fires — kill and reap it so a
            # stalled child never outlives the test that reported it.
            proc.kill()
            proc.wait()
            reader.join(timeout=5)
            raise subprocess.TimeoutExpired(
                expired.cmd, expired.timeout, output="".join(lines),
            ) from None
        reader.join(timeout=5)
        output = "".join(lines)
        _phase(f"parent: child finished rc={returncode}", t0)
        self.assertEqual(0, returncode, output)


def _run_real_aspect_tests():
    import tempfile

    t0 = time.monotonic()
    import RNS
    import RNS.Discovery
    _phase("child: RNS imports", t0)

    sys.path.insert(0, str(PYTHON_ROOT))
    from importlib import import_module
    bridge = import_module("event_bridge")
    _phase("child: event_bridge import", t0)

    DISCOVERY_ASPECT = "rnstransport.discovery.interface"

    class FakeIface:
        # Only what Transport._inbound touches on the announce path; the
        # values are upstream defaults (no stamp cost, no rate limiting).
        name = "real-aspect"
        online = True
        reports_phy_stats = False
        destination_cost = 0
        announce_rate_target = None
        announce_rate_timeout = 300
        announce_rate_average = 0
        announce_rate_consecutive = 0
        gravity = None
        # RNS 1.6.1 reads these unconditionally on the _inbound path
        # (Transport.interface_to_shared_instance / is_local_client_interface).
        parent_interface = None
        is_local_shared_instance = False
        is_connected_to_shared_instance = False

        def get_hash(self):
            return b"fake-interface-hash"

        def __str__(self):
            return "FakeIface[real-aspect]"

    class Cb:
        def __init__(self):
            self.payloads = []

        def onEvent(self, payload):
            self.payloads.append(payload)

    class SpyDiscoveryHandler(RNS.Discovery.InterfaceAnnounceHandler):
        # Exactly the object RNS.Discovery registers itself; the spy only
        # records so the test can observe coexistence.
        def __init__(self):
            super().__init__(callback=lambda *args, **kwargs: None)
            self.seen = []

        def received_announce(self, destination_hash, announced_identity, app_data):
            self.seen.append(destination_hash)

    class RealAspectTests(unittest.TestCase):
        @classmethod
        def setUpClass(cls):
            cls.directory = tempfile.TemporaryDirectory()
            Path(cls.directory.name, "config").write_text(
                "[reticulum]\nshare_instance = no\nenable_transport = no\n"
                "\n[interfaces]\n"
                # The pinned fork gates every emitted announce on a mined
                # stamp: Destination._await_stamp() mines proof-of-work at
                # target max(_target_value, Transport.DESTINATION_VALUE)
                # (default 25.0 ≈ 2**25 hashes per announce) synchronously
                # inside announce() — seconds warm, minutes on loaded CI
                # runners, which is what blew this file's old 120 s
                # subprocess bound. This test pins event_bridge's aspect
                # filtering, not the stamp economy, and FakeIface's
                # destination_cost = 0 already accepts any stamp value on
                # the RX side, so ask RNS for cost-0 stamps on the TX side.
                "\n[stamps]\ndestination_value = 0\ndestination_cost = 0\n",
                encoding="utf-8",
            )
            cls.reticulum = RNS.Reticulum(
                configdir=cls.directory.name, loglevel=RNS.LOG_ERROR
            )
            if RNS.Transport.DESTINATION_VALUE != 0.0:
                raise RuntimeError(
                    "[stamps] destination_value was not applied by the RNS "
                    "config loader — announces here would mine PoW again, "
                    "which is exactly what made this test flake at 120 s"
                )
            _phase("child: Reticulum init (cost-0 stamps armed)", t0)
            # Stands in for RNS's own AutoInterface discovery registration,
            # registered before event_bridge — teardown must not touch it.
            cls.spy = SpyDiscoveryHandler()
            RNS.Transport.register_announce_handler(cls.spy)

        @classmethod
        def tearDownClass(cls):
            RNS.Transport.deregister_announce_handler(cls.spy)
            RNS.Transport._should_run = False
            _phase("child: exit_handler start", t0)
            RNS.Reticulum.exit_handler()
            _phase("child: exit_handler done", t0)
            cls.directory.cleanup()

        def setUp(self):
            self._t_case = time.monotonic()
            self.spy.seen.clear()
            self.cb = Cb()
            bridge.register_callbacks(
                RNS.Transport, None, self.cb, None, None, None, None,
            )

        def tearDown(self):
            bridge.deregister_callbacks()
            _phase(f"child: {self.id().rsplit('.', 1)[-1]}", self._t_case)

        def drain(self):
            # inbound_job drains Transport.pending_callbacks on the RNS
            # thread; run the same jobs synchronously, then let the
            # event_bridge dispatch worker emit.
            deadline = time.time() + 2.0
            while time.time() < deadline:
                while RNS.Transport.pending_callbacks:
                    job = RNS.Transport.pending_callbacks.pop(0)
                    job.start()
                    job.join()
                time.sleep(0.02)
                if self.cb.payloads or self.spy.seen:
                    return
            self._settle(0.3)

        def _settle(self, seconds):
            time.sleep(seconds)

        def feed(self, aspects, app_data=b"appdata", path_response=False):
            identity = RNS.Identity()
            dest = RNS.Destination(
                identity, RNS.Destination.IN, RNS.Destination.SINGLE, *aspects
            )
            t_feed = time.monotonic()
            packet = dest.announce(
                app_data=app_data, path_response=path_response, send=False
            )
            # The announce is for a remote node: unregister the IN
            # destination so Transport processes it as an inbound announce.
            RNS.Transport.deregister_destination(dest)
            packet.pack()
            rx = RNS.Packet(None, packet.raw)
            self.assertTrue(rx.unpack())
            rx.receiving_interface = FakeIface()
            RNS.Transport._inbound(rx)
            _phase(f"child: feed {'.'.join(aspects)} announce→inbound",
                   t_feed)
            return dest

        def test_tracked_announce_delivers_with_aspect(self):
            dest = self.feed(("lxmf", "delivery"))
            self.drain()
            hits = [p for p in self.cb.payloads if p["aspect"] == "lxmf.delivery"]
            self.assertEqual(1, len(hits), f"expected one lxmf.delivery payload, got {self.cb.payloads}")
            self.assertEqual(dest.hash.hex(), hits[0]["destination_hash"])
            self.assertFalse(hits[0]["is_path_response"])

        def test_unrelated_aspect_never_reaches_queue(self):
            baseline = len(self.cb.payloads)
            self.feed(("nomadnetwork", "repeater"))
            self.drain()
            self._settle(0.5)
            self.assertEqual(baseline, len(self.cb.payloads),
                             "an untracked aspect entered the dispatch queue")

        def test_path_response_flagged_and_delivered(self):
            baseline = len(self.cb.payloads)
            self.feed(("lxmf", "propagation"), path_response=True)
            self.drain()
            new = self.cb.payloads[baseline:]
            hits = [p for p in new if p["is_path_response"]]
            self.assertEqual(1, len(hits),
                             "path response was dropped or not flagged")
            self.assertEqual("lxmf.propagation", hits[0]["aspect"])

        def test_discovery_announce_goes_to_rns_handler_not_bridge(self):
            baseline = len(self.cb.payloads)
            dest = self.feed(("rnstransport", "discovery", "interface"))
            self.drain()
            self.assertEqual([dest.hash], self.spy.seen,
                             "event_bridge's registration starved RNS's own discovery handler")
            self.assertEqual(baseline, len(self.cb.payloads),
                             "a discovery announce entered event_bridge")

        def test_deregister_leaves_foreign_discovery_handler(self):
            bridge.deregister_callbacks()
            key = RNS.Destination.name_hash(DISCOVERY_ASPECT)
            self.assertIn(self.spy, RNS.Transport.announce_handlers.get(key, []),
                          "deregister_callbacks evicted another owner's handler")
            mine = [
                handler
                for handlers in RNS.Transport.announce_handlers.values()
                for handler in handlers
                if isinstance(handler, bridge._AnnounceHandler)
            ]
            self.assertEqual([], mine, "teardown left event_bridge handlers registered")

            # And the surviving registration still works after teardown.
            dest = self.feed(("rnstransport", "discovery", "interface"))
            self.drain()
            self.assertEqual([dest.hash], self.spy.seen)

    suite = unittest.defaultTestLoader.loadTestsFromTestCase(RealAspectTests)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    _phase("child: suite finished", t0)
    return 0 if result.wasSuccessful() else 1


if __name__ == "__main__":
    if "--real-aspect" in sys.argv:
        rc = _run_real_aspect_tests()
        # Deterministic exit: the suite has already reported. os._exit
        # skips any interpreter-shutdown wait on an RNS thread that
        # exit_handler() failed to reap — the parent could only ever
        # observe such a wait as a TimeoutExpired.
        sys.stdout.flush()
        sys.stderr.flush()
        os._exit(rc)
    unittest.main()
