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

        self._register(FakeCallback())

        # Exactly one live handler per tracked aspect — a re-wire must not
        # stack a second batch on top.
        self.assertEqual(
            {key: 1 for key in (_name_hash(a) for a in self.module._KNOWN_ASPECTS)},
            self._bucket_sizes(),
        )
        self.assertEqual(
            [handler.aspect_filter for handler in self.module._announce_handlers],
            list(self.module._KNOWN_ASPECTS),
        )
        live = {
            handler
            for bucket in self.transport.announce_handlers.values()
            for handler in bucket
        }
        self.assertEqual(live, set(self.module._announce_handlers))

    def test_rewire_reuses_existing_handlers_without_removal(self):
        self._register(FakeCallback())
        first_batch = list(self.module._announce_handlers)
        deregistered_before = list(self.transport.deregistered)

        self._register(FakeCallback())

        # Re-registering the existing instances is RNS-identity idempotent and
        # keeps every tracked bucket populated throughout the rewire. Removing
        # the batch first would open an empty-bucket window where RNS dispatch
        # can drop an announce.
        self.assertEqual(len(first_batch), len(self.module._announce_handlers))
        for live, original in zip(self.module._announce_handlers, first_batch):
            self.assertIs(live, original)
        self.assertEqual(deregistered_before, self.transport.deregistered)

    def test_rewire_delivers_announce_arriving_mid_rewire(self):
        callback = FakeCallback()
        setattr(self.module, "_on_announce", callback)
        self._register(callback)

        original_register = self.transport.register_announce_handler
        injected = {"done": False}

        def register_with_mid_rewire_dispatch(handler):
            # Simulate an announce arriving after the old code removed every
            # handler but before it installed the replacement batch.
            if not injected["done"]:
                injected["done"] = True
                self._dispatch_announce_via_table(_LXMF_DELIVERY)
            original_register(handler)

        self.transport.register_announce_handler = register_with_mid_rewire_dispatch
        self._register(callback)

        self.assertTrue(self.module._flush_announce_queue(timeout=5.0))
        self.assertEqual(1, len(callback.payloads))
        self.assertEqual(_LXMF_DELIVERY, callback.payloads[0]["aspect"])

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
        # The reconcile step must be atomic when a tracked aspect is missing
        # from the remembered batch: without the lock, two concurrent
        # register_callbacks calls (the service self-init racing the UI init)
        # can both see the aspect absent and create/register separate fresh
        # handlers — stacking two instances in RNS — while `_announce_handlers`
        # remembers only the last batch, so teardown orphans the other.
        #
        # Seed a batch missing the last tracked aspect, then force both threads
        # to reach fresh-handler creation together when the lock is absent. With
        # the lock, the second thread waits and reuses the first thread's fresh
        # handler, so only one instance is ever created and registered.
        self._register(FakeCallback())  # seed the batch
        missing_aspect = self.module._KNOWN_ASPECTS[-1]
        missing_handler = next(
            handler for handler in self.module._announce_handlers
            if handler.aspect_filter == missing_aspect
        )
        setattr(
            self.module,
            "_announce_handlers",
            [
                handler for handler in self.module._announce_handlers
                if handler.aspect_filter != missing_aspect
            ],
        )
        self.transport.deregister_announce_handler(missing_handler)

        created_for_missing = []
        original_handler_cls = self.module._AnnounceHandler
        creation_barrier = threading.Barrier(2, timeout=1.0)

        def tracked_handler(aspect):
            handler = original_handler_cls(aspect)
            if aspect == missing_aspect:
                created_for_missing.append(handler)
                try:
                    creation_barrier.wait()
                except threading.BrokenBarrierError:
                    pass
            return handler

        self.module._AnnounceHandler = tracked_handler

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

        # Exactly one live handler per aspect — the reconcile must not stack.
        self.assertEqual(
            {key: 1 for key in (_name_hash(a) for a in self.module._KNOWN_ASPECTS)},
            self._bucket_sizes(),
        )
        self.assertEqual(
            1,
            len(created_for_missing),
            "both registrations created a fresh handler for the missing "
            "aspect — the reconcile is not protected by the registration lock",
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

    def test_teardown_fences_late_handler_invocation(self):
        # RNS dispatch may snapshot the handler list before teardown removes it
        # and invoke a handler afterwards. Retirement must make that late call
        # a no-op, and the generation drain must happen after retirement, so no
        # stale announce reaches the replacement stack.
        callback = FakeCallback()
        setattr(self.module, "_on_announce", callback)
        self._register(callback)
        retired = list(self.module._announce_handlers)

        self.module.deregister_callbacks()

        late_handler = next(
            handler for handler in retired
            if handler.aspect_filter == _LXMF_DELIVERY
        )
        late_handler.received_announce(
            b"destination", FakeIdentity(), b"app-data", b"packet-hash", False
        )

        self._register(callback)  # replacement stack
        self.assertTrue(self.module._flush_announce_queue(timeout=5.0))
        self.assertEqual([], callback.payloads)

    def test_handler_retired_mid_snapshot_cannot_enqueue_with_new_generation(self):
        # Sequence: the old handler passes `_active` and enters identity
        # extraction; teardown retires it and bumps the generation; a
        # replacement stack registers a new callback; the old handler resumes
        # and enqueues. Without the handler's immutable creation-time
        # generation it would tag the item with the replacement generation and
        # deliver the old announce to the new callback.
        old_callback = FakeCallback()
        new_callback = FakeCallback()
        self._register(old_callback)
        old_handler = next(
            handler for handler in self.module._announce_handlers
            if handler.aspect_filter == _LXMF_DELIVERY
        )

        entered = threading.Event()
        release = threading.Event()
        original_snapshot_identity = self.module._snapshot_announce_identity

        def parked_snapshot_identity(identity):
            entered.set()
            release.wait(timeout=5.0)
            return original_snapshot_identity(identity)

        self.module._snapshot_announce_identity = parked_snapshot_identity
        errors = []

        def invoke_old_handler():
            try:
                old_handler.received_announce(
                    b"destination", FakeIdentity(), b"app-data", b"packet-hash", False
                )
            except Exception as e:  # noqa: BLE001 — surface thread failures
                errors.append(e)

        thread = threading.Thread(target=invoke_old_handler, daemon=True)
        thread.start()
        try:
            self.assertTrue(
                entered.wait(timeout=5.0),
                "old handler never reached identity extraction",
            )
            self.module.deregister_callbacks()
            self._register(new_callback)  # replacement stack
        finally:
            release.set()
            self.module._snapshot_announce_identity = original_snapshot_identity
            thread.join(timeout=5.0)

        self.assertFalse(thread.is_alive(), "old handler thread hung")
        self.assertEqual([], errors)
        self.assertTrue(self.module._flush_announce_queue(timeout=5.0))
        self.assertEqual([], old_callback.payloads)
        self.assertEqual([], new_callback.payloads)

    def test_worker_retired_mid_lookup_cannot_emit_to_replacement_callback(self):
        # Sequence: the worker passes the early generation check and parks in
        # `Transport.hops_to()`; teardown bumps the generation and a
        # replacement stack registers a new callback; the worker resumes.
        # Without final generation validation coordinated with callback
        # selection it reads the replacement callback and delivers the old
        # announce to it.
        old_callback = FakeCallback()
        new_callback = FakeCallback()
        self._register(old_callback)

        entered = threading.Event()
        release = threading.Event()
        original_hops_to = self.transport.hops_to

        def parked_hops_to(destination_hash):
            entered.set()
            release.wait(timeout=5.0)
            return original_hops_to(destination_hash)

        self.transport.hops_to = parked_hops_to
        try:
            self._dispatch_announce_via_table(_LXMF_DELIVERY)
            self.assertTrue(
                entered.wait(timeout=5.0),
                "worker never reached hops lookup",
            )
            self.module.deregister_callbacks()
            self._register(new_callback)  # replacement stack
        finally:
            release.set()
            self.transport.hops_to = original_hops_to

        self.assertTrue(self.module._flush_announce_queue(timeout=5.0))
        self.assertEqual([], old_callback.payloads)
        self.assertEqual([], new_callback.payloads)


if __name__ == "__main__":
    unittest.main()
