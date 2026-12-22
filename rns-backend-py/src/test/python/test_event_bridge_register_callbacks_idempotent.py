"""register_callbacks must be idempotent when a running stack gets re-wired.

`PythonRnsCore.initialize()` re-enters `register_callbacks` whenever a second
initializer (the `:reticulum` service self-init racing the UI init) finds the
stack already running, and a recreated backend re-wires against the live
runtime. The pinned RNS dedupes announce handlers by *instance identity*
(`if not handler in handlers: handlers.append(handler)` in
`Transport.register_announce_handler`), and register_callbacks builds fresh
`_AnnounceHandler` instances per call — so without deregistering the previous
batch first, every announce matches one handler per registration and the
bridge emits it once per registration. That was measured as 2x announce
receipts per launch on the python flavor (docs/battery-plans/
18-diagnostics-results.md finding F1: duplicate notification posts +
service replay-skips).

The sibling aspect-filter stub (`register_announce_handler=list.append`)
cannot see the accumulation; the fake Transport here mirrors the pinned RNS's
name-hash keying + instance-identity dedupe, so this test goes red on
pre-fix code.
"""
import importlib.util
import sys
import threading
import types
import unittest
from pathlib import Path


EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"

_LXMF_DELIVERY = "lxmf.delivery"
_LXMF_PROPAGATION = "lxmf.propagation"


class FakeCallback:
    def __init__(self):
        self.payloads = []
        self._lock = threading.Lock()

    def onEvent(self, payload):
        with self._lock:
            self.payloads.append(payload)


class FakeIdentity:
    hash = b"identity"

    def get_public_key(self):
        return b"public-key"


def _name_hash(aspect):
    """Deterministic stand-in for `RNS.Destination.name_hash` (the real one
    hashes the name bytes; only consistency between register/deregister and
    the dispatch helper matters here)."""
    if aspect is None:
        return None
    return b"nh-" + aspect.encode()


class FakeTransport:
    """Mirrors the pinned RNS Transport announce-handler table semantics.

    Handlers are keyed by the aspect's name hash and deduped by *instance
    identity* — a fresh instance for the same aspect always appends, which is
    exactly what makes a non-idempotent register_callbacks accumulate.
    """

    PATHFINDER_M = 128

    def __init__(self):
        self.announce_handlers = {}
        self.path_table = {}
        self.deregistered = []

    def hops_to(self, destination_hash):
        return 1

    def register_announce_handler(self, handler):
        # Mirrors RNS.Transport.register_announce_handler: callable check,
        # name-hash keying, dedupe by instance identity.
        if hasattr(handler, "received_announce") and callable(handler.received_announce):
            key = _name_hash(getattr(handler, "aspect_filter", None))
            handlers = self.announce_handlers.get(key, [])
            if handler not in handlers:
                handlers.append(handler)
            self.announce_handlers[key] = handlers

    def deregister_announce_handler(self, handler):
        # Mirrors RNS.Transport.deregister_announce_handler: remove every
        # instance of this handler from its aspect's bucket; pop empty bucket.
        key = _name_hash(getattr(handler, "aspect_filter", None))
        handlers = self.announce_handlers.get(key, [])
        while handler in handlers:
            handlers.remove(handler)
        if handlers:
            self.announce_handlers[key] = handlers
        else:
            self.announce_handlers.pop(key, None)
        self.deregistered.append(handler)


class RegisterCallbacksIdempotentTests(unittest.TestCase):
    def setUp(self):
        self.transport = FakeTransport()
        self.module = self._load_module()

    def tearDown(self):
        setattr(self.module, "_on_announce", None)

    def _load_module(self):
        rns = types.ModuleType("RNS")
        for level in ("LOG_DEBUG", "LOG_INFO", "LOG_WARNING", "LOG_ERROR", "LOG_EXTREME"):
            setattr(rns, level, 1)
        setattr(rns, "log", lambda *args, **kwargs: None)
        setattr(rns, "Destination", types.SimpleNamespace(
            name_hash=_name_hash,
        ))
        setattr(rns, "Transport", self.transport)
        sys.modules["RNS"] = rns
        sys.modules.setdefault("LXMF", types.ModuleType("LXMF"))

        spec = importlib.util.spec_from_file_location(
            f"event_bridge_register_idempotent_test_{id(self)}", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module

    def _register(self, callback):
        self.module.register_callbacks(
            self.transport,  # rns_transport
            None,  # lxmf_router
            callback,
            FakeCallback(),
            FakeCallback(),
            FakeCallback(),
            FakeCallback(),
        )

    def _dispatch_announce_via_table(self, aspect):
        """Deliver one announce the way RNS does: every handler registered
        under the announce's aspect name hash receives `received_announce`."""
        for handler in list(self.transport.announce_handlers.get(_name_hash(aspect), [])):
            handler.received_announce(
                b"destination", FakeIdentity(), b"app-data", b"packet-hash", False
            )

    def _bucket_sizes(self):
        return {key: len(value) for key, value in self.transport.announce_handlers.items()}

    def test_rewire_leaves_one_handler_per_aspect(self):
        self._register(FakeCallback())
        first_batch = list(self.module._announce_handlers)

        self._register(FakeCallback())

        # Exactly one live handler per tracked aspect — a re-wire must swap
        # the batch, not stack a second one on top.
        self.assertEqual(
            {key: 1 for key in (_name_hash(a) for a in self.module._KNOWN_ASPECTS)},
            self._bucket_sizes(),
        )
        # The live table holds the newest batch; the stale instances are gone.
        self.assertEqual(
            [handler.aspect_filter for handler in self.module._announce_handlers],
            list(self.module._KNOWN_ASPECTS),
        )
        for stale in first_batch:
            self.assertNotIn(stale, self.transport.announce_handlers.get(
                _name_hash(stale.aspect_filter), []))

    def test_rewire_deregisters_previous_batch(self):
        self._register(FakeCallback())
        first_batch = list(self.module._announce_handlers)

        self._register(FakeCallback())

        # The fix must actually deregister the stale batch (RNS would keep
        # dispatching to orphaned handlers for the process lifetime).
        for stale in first_batch:
            self.assertIn(stale, self.transport.deregistered)

    def test_repeated_rewire_stays_at_one_handler_per_aspect(self):
        for _ in range(3):
            self._register(FakeCallback())
        self.assertEqual(
            {key: 1 for key in (_name_hash(a) for a in self.module._KNOWN_ASPECTS)},
            self._bucket_sizes(),
        )

    def test_rewire_emits_each_announce_once(self):
        callback = FakeCallback()
        setattr(self.module, "_on_announce", callback)

        self._register(callback)
        self._register(callback)  # the second initialize() while running

        self._dispatch_announce_via_table(_LXMF_DELIVERY)
        self.assertTrue(self.module._flush_announce_queue(timeout=5.0))

        # Pre-fix: two handlers match the announce → two enqueues → two
        # emits (the F1 double receipt). Post-fix: exactly one.
        self.assertEqual(1, len(callback.payloads))
        self.assertEqual(_LXMF_DELIVERY, callback.payloads[0]["aspect"])

    def test_concurrent_registrations_leave_one_handler_per_aspect(self):
        # The remove-then-register swap must be atomic. Without a lock
        # around it, two concurrent register_callbacks calls (the service
        # self-init racing the UI init) can both finish removing the old
        # batch before either installs its replacement: two fresh batches
        # stack in RNS — every announce dispatches twice, the very bug this
        # file pins — and `_announce_handlers` remembers only the last
        # batch, so teardown orphans the other inside RNS.
        #
        # The fake Transport synchronizes the two threads: each waits for
        # the other's removal pass before its first register call, which
        # forces exactly that interleaving when the swap is unlocked. With
        # the lock, the second thread cannot start removing until the first
        # has fully swapped, so the cross-wait degrades to its bounded
        # timeout and the final table still holds exactly one batch.
        self._register(FakeCallback())  # seed the stale batch

        removals_done = {"reg-A": threading.Event(), "reg-B": threading.Event()}
        waited = {"reg-A": False, "reg-B": False}
        original_register = self.transport.register_announce_handler
        original_deregister = self.transport.deregister_announce_handler

        def synced_register(handler):
            name = threading.current_thread().name
            if waited.get(name) is False:
                waited[name] = True
                other = "reg-B" if name == "reg-A" else "reg-A"
                removals_done[other].wait(timeout=1.0)
            original_register(handler)

        def synced_deregister(handler):
            original_deregister(handler)
            event = removals_done.get(threading.current_thread().name)
            if event is not None:
                event.set()

        self.transport.register_announce_handler = synced_register
        self.transport.deregister_announce_handler = synced_deregister

        start = threading.Barrier(2, timeout=5)
        errors = []

        def run(name):
            def body():
                try:
                    start.wait()
                    self._register(FakeCallback())
                except Exception as e:  # noqa: BLE001 — surface thread failures
                    errors.append(e)

            thread = threading.Thread(target=body, name=name, daemon=True)
            thread.start()
            return thread

        threads = [run("reg-A"), run("reg-B")]
        for thread in threads:
            thread.join(timeout=15)
            self.assertFalse(thread.is_alive(), f"{thread.name} hung")
        self.assertEqual([], errors)

        # Exactly one live handler per aspect — the swap must not stack.
        self.assertEqual(
            {key: 1 for key in (_name_hash(a) for a in self.module._KNOWN_ASPECTS)},
            self._bucket_sizes(),
        )
        # The live table must match the module's remembered batch: a
        # forgotten batch is invisible to teardown.
        live = {
            handler
            for bucket in self.transport.announce_handlers.values()
            for handler in bucket
        }
        self.assertEqual(live, set(self.module._announce_handlers))

    def test_rewire_does_not_fence_queued_announce(self):
        # Re-wiring a *running* stack must not drop announce work already
        # queued: the generation fence belongs to stack teardown
        # (deregister_callbacks), not to register_callbacks.
        #
        # Park the worker inside the first dispatch so the queued announce
        # is provably still sitting in the queue when the re-wire runs —
        # otherwise the worker could drain it first and the test would
        # pass even if re-wiring fenced the queue.
        callback = FakeCallback()
        setattr(self.module, "_on_announce", callback)
        self._register(callback)

        release = threading.Event()
        entered = threading.Event()
        original_dispatch = self.module._dispatch_announce

        def parked_dispatch(*item):
            entered.set()
            release.wait(timeout=10)
            return original_dispatch(*item)

        self.module._dispatch_announce = parked_dispatch
        try:
            # Blocker: the worker picks this up and parks inside dispatch.
            self._dispatch_announce_via_table(_LXMF_PROPAGATION)
            self.assertTrue(entered.wait(timeout=5), "worker never entered dispatch")
            # Queued behind the parked worker.
            self._dispatch_announce_via_table(_LXMF_DELIVERY)
            self.assertGreaterEqual(self.module._announce_queue.qsize(), 1)

            self._register(callback)  # re-wire races the queued announce

            release.set()
            self.assertTrue(self.module._flush_announce_queue(timeout=5.0))
        finally:
            release.set()
            self.module._dispatch_announce = original_dispatch

        delivered = [p for p in callback.payloads if p["aspect"] == _LXMF_DELIVERY]
        propagated = [p for p in callback.payloads if p["aspect"] == _LXMF_PROPAGATION]
        self.assertEqual(1, len(propagated))  # the blocker dispatched
        self.assertEqual(1, len(delivered))   # the queued announce survived


if __name__ == "__main__":
    unittest.main()