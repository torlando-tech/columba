import importlib.util
import sys
import threading
import time
import types
import unittest
from pathlib import Path


EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"

# RNS 1.6.1 `Transport.inbound()` appends one unstarted
# `threading.Thread(target=job)` per announce per matching handler to
# `Transport.pending_callbacks`, and `Transport.jobloop()` starts every queued
# thread at once. A mesh burst therefore spikes the process thread count until
# an unrelated `pthread_create` fails (Sentry COLUMBA-DP, in
# BleAdvertiser.startRefreshJob). `event_bridge` must route those callbacks to
# a bounded worker pool instead.
BURST = 300
PEAK_THREAD_BOUND = 16


class PooledPendingCallbacksTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        rns = types.ModuleType("RNS")
        for level in ("LOG_DEBUG", "LOG_INFO", "LOG_WARNING", "LOG_ERROR", "LOG_EXTREME"):
            setattr(rns, level, 1)
        cls.logs = []
        setattr(rns, "log", lambda msg, level=None: cls.logs.append((msg, level)))
        setattr(rns, "trace_exception", lambda e: None)
        cls.transport = types.SimpleNamespace(
            PATHFINDER_M=128,
            hops_to=lambda destination_hash: 1,
            path_table={},
            pending_callbacks=[],
            register_announce_handler=lambda handler: None,
            deregister_announce_handler=lambda handler: None,
        )
        setattr(rns, "Transport", cls.transport)
        sys.modules["RNS"] = rns
        sys.modules["LXMF"] = types.ModuleType("LXMF")

        spec = importlib.util.spec_from_file_location(
            "event_bridge_pooled_pending_callbacks_test", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)

    def _register(self):
        self.module.register_callbacks(
            self.transport, None, None, None, None, None, None
        )

    def _jobloop_drain(self):
        """Mirror of RNS 1.6.1 Transport.jobloop's deferred-callback launch."""
        while self.transport.pending_callbacks:
            self.transport.pending_callbacks.pop(0).start()

    def test_register_installs_pooled_list_idempotently(self):
        self._register()
        first = self.transport.pending_callbacks
        self.assertIsInstance(first, self.module._PooledCallbackList)
        self._register()
        self.assertIs(first, self.transport.pending_callbacks)

    def test_install_hands_over_queued_callbacks_exactly_once(self):
        transport = types.SimpleNamespace(pending_callbacks=[])
        runs = []
        lock = threading.Lock()
        queued = 200

        def make_job(i):
            def job(i=i):
                with lock:
                    runs.append(i)
            return job

        for i in range(queued):
            transport.pending_callbacks.append(threading.Thread(target=make_job(i), daemon=True))

        # A concurrent RNS jobloop draining whatever list is current.
        stop = threading.Event()
        started_threads = []

        def jobloop():
            while not stop.is_set():
                try:
                    while transport.pending_callbacks:
                        t = transport.pending_callbacks.pop(0)
                        t.start()
                        started_threads.append(t)
                except IndexError:
                    pass

        loop = threading.Thread(target=jobloop, daemon=True)
        loop.start()
        self.module._install_pooled_pending_callbacks(transport)
        stop.set()
        loop.join(5.0)
        for t in started_threads:
            t.join(5.0)
        self.module._callback_queue.join()

        self.assertIsInstance(transport.pending_callbacks, self.module._PooledCallbackList)
        self.assertEqual(sorted(runs), list(range(queued)), "a callback ran twice or was lost")

    def test_announce_callback_burst_does_not_scale_os_threads(self):
        self._register()
        done = []
        lock = threading.Lock()

        def make_job(i):
            def job(i=i):
                time.sleep(0.002)
                with lock:
                    done.append(i)
            return job

        peak = threading.active_count()
        for i in range(BURST):
            self.transport.pending_callbacks.append(
                threading.Thread(target=make_job(i), daemon=True)
            )
            self._jobloop_drain()
            peak = max(peak, threading.active_count())

        deadline = time.time() + 20.0
        while time.time() < deadline and len(done) < BURST:
            peak = max(peak, threading.active_count())
            time.sleep(0.001)

        self.assertEqual(BURST, len(done))
        self.assertEqual(0, len(self.transport.pending_callbacks))
        self.assertLessEqual(
            peak,
            PEAK_THREAD_BOUND,
            f"{BURST} deferred announce callbacks left {peak} OS threads alive",
        )

    def test_failing_callback_is_logged_and_worker_survives(self):
        self._register()
        ran = threading.Event()

        def boom():
            raise RuntimeError("handler exploded")

        self.transport.pending_callbacks.append(threading.Thread(target=boom))
        self.transport.pending_callbacks.append(threading.Thread(target=ran.set))
        self.assertTrue(ran.wait(5.0))
        # With several workers `ran.set` can finish before `boom` is logged;
        # wait until every submitted callback has completed.
        self.module._callback_queue.join()
        self.assertTrue(
            any("handler exploded" in str(msg) for msg, _ in self.logs),
            "callback failure was not logged",
        )

    def test_full_queue_sheds_and_logs_warning(self):
        self._register()
        self.module._callback_queue.join()
        release = threading.Event()
        started = threading.Barrier(self.module._CALLBACK_WORKERS + 1)

        def park():
            started.wait(5.0)
            release.wait(10.0)

        try:
            for _ in range(self.module._CALLBACK_WORKERS):
                self.module._submit_deferred_callback(park)
            started.wait(5.0)
            before = self.module._callback_dropped
            self.module._callback_drop_logged_at = 0.0
            for _ in range(self.module._CALLBACK_QUEUE_MAXSIZE + 10):
                self.module._submit_deferred_callback(lambda: None)
            self.assertEqual(10, self.module._callback_dropped - before)
            self.assertTrue(
                any("queue full" in str(msg) for msg, _ in self.logs),
                "queue overflow was not logged",
            )
        finally:
            release.set()
            self.module._reset_deferred_callbacks()


if __name__ == "__main__":
    unittest.main()
